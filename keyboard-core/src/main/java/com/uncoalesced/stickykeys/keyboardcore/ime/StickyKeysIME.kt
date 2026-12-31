// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.LatencyTracker
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.RustDecoderEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.haptics.ProvideHapticIndication
import com.uncoalesced.stickykeys.keyboardcore.ime.ic.InputConnectionController
import com.uncoalesced.stickykeys.keyboardcore.voice.DeviceVoiceProfile
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceCommitTarget
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceDownloadBridge
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceManifestLoader
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelStore
import com.uncoalesced.stickykeys.keyboardcore.voice.VoicePersonalizer
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceQualityPreference
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceSessionController
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceSessionState
import com.uncoalesced.stickykeys.stickercore.data.file.StickerFileManager
import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Optional
import javax.inject.Inject

@AndroidEntryPoint
class StickyKeysIME :
    InputMethodService(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner,
    KeyboardController {
    @Inject
    lateinit var fileManager: StickerFileManager

    @Inject
    lateinit var repository: StickerRepository

    @Inject
    lateinit var predictionEngine: PredictionEngine

    @Inject
    lateinit var keyboardPreferences: KeyboardPreferences

    @Inject
    lateinit var themeManager: com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager

    @Inject
    lateinit var layoutManager: com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager

    @Inject
    lateinit var clipboardHistoryManager:
        com.uncoalesced.stickykeys.keyboardcore.clipboard.ClipboardHistoryManager

    @Inject
    lateinit var clipChipTracker: com.uncoalesced.stickykeys.keyboardcore.clipboard.ClipChipTracker

    @Inject
    lateinit var clipboardDao: com.uncoalesced.stickykeys.keyboardcore.data.local.dao.ClipboardDao

    @Inject
    lateinit var hapticsManager: com.uncoalesced.stickykeys.keyboardcore.haptics.HapticsManager

    @Inject
    lateinit var incognitoState: IncognitoState

    @Inject
    lateinit var emojiRepository:
        com.uncoalesced.stickykeys.keyboardcore.emoji.EmojiRepository

    @Inject
    lateinit var usageLog: com.uncoalesced.stickykeys.keyboardcore.diagnostics.UsageRecorder

    @Inject
    lateinit var typingStats:
        com.uncoalesced.stickykeys.keyboardcore.diagnostics.TypingStatsStore

    @Inject
    lateinit var voiceDownloadBridge: Optional<VoiceDownloadBridge>

    @Inject
    lateinit var voiceModelStore: VoiceModelStore

    /**
     * Owns editor strategy selection, composing state, phantom space, caret prediction,
     * API 33/34 dispatch, and password/PIN privacy isolation.
     */
    internal val inputConnectionController =
        InputConnectionController(
            onCaretPredicted = { LatencyTracker.markCommitted() },
        )

    override val phantomSpace
        get() = inputConnectionController.phantomSpace

    override val allowsAutoSpace: Boolean
        get() = inputConnectionController.allowsAutoSpace

    private val _hasClipboardContent = MutableStateFlow(false)
    private var primaryClipListener:
        android.content.ClipboardManager.OnPrimaryClipChangedListener? = null

    override val hasSelection: StateFlow<Boolean>
        get() = inputConnectionController.hasSelection

    override val hasClipboardContent: StateFlow<Boolean>
        get() = _hasClipboardContent.asStateFlow()

    override fun refreshEditState() {
        inputConnectionController.refreshSelection(currentInputConnection)
        _hasClipboardContent.value = readHasClipboardContent()
    }

    private fun readHasClipboardContent(): Boolean =
        runCatching {
            val cm =
                getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as? android.content.ClipboardManager
            cm?.hasPrimaryClip() == true &&
                (cm.primaryClipDescription?.mimeTypeCount ?: 0) > 0
        }.getOrDefault(false)

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    /** Sends a tapped sticker into the focused editor. Built on first use, after injection. */
    private val stickerCommit by lazy { StickerCommit(fileManager, hapticsManager) }

    private val viewModelFactory by lazy {
        ImeViewModelFactory(
            predictionEngine = predictionEngine,
            keyboardPreferences = keyboardPreferences,
            themeManager = themeManager,
            layoutManager = layoutManager,
            hapticsManager = hapticsManager,
            incognitoState = incognitoState,
            usageLog = usageLog,
            typingStats = typingStats,
            clipboardDao = clipboardDao,
            repository = repository,
            emojiRepository = emojiRepository,
            clipChip = clipChipTracker,
        )
    }

    private var activeVariant: EnglishVariant = EnglishVariant.US
    private var rustDecoderEngine: RustDecoderEngine? = null
    private var pendingVoiceAfterPermission = false

    private val voiceManifest by lazy { VoiceManifestLoader.loadFromAssets(assets) }
    private val voiceUiState = MutableStateFlow<VoiceSessionState>(VoiceSessionState.Idle)
    private var voiceControllerInstance: VoiceSessionController? = null
    private var voiceStateMirrorJob: Job? = null
    private var voiceDownloadJob: Job? = null
    private var voiceInitJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        val nativeEngine = RustDecoderEngine(applicationContext)
        rustDecoderEngine = nativeEngine
        typingViewModel().attachNativeDecoderEngine(nativeEngine)
        clipboardHistoryManager.startListening()
        _hasClipboardContent.value = readHasClipboardContent()
        runCatching {
            val cm =
                getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as? android.content.ClipboardManager
            val listener =
                android.content.ClipboardManager.OnPrimaryClipChangedListener {
                    _hasClipboardContent.value = readHasClipboardContent()
                }
            cm?.addPrimaryClipChangedListener(listener)
            primaryClipListener = listener
        }
        refreshEnglishVariant()
        lifecycleScope.launch {
            keyboardPreferences.englishVariantOverride.collect {
                refreshEnglishVariant()
            }
        }
        lifecycleScope.launch {
            keyboardPreferences.privateModeEnabled.collect { enabled ->
                inputConnectionController.manualPrivateMode = enabled
            }
        }
        lifecycleScope.launch {
            incognitoState.active.collect { active ->
                if (active) {
                    voiceDownloadJob?.cancel()
                    voiceInitJob?.cancel()
                    finishComposingText()
                    voiceControllerInstance?.invalidateAndStopNow()
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshEnglishVariant(newConfig)
    }

    private fun refreshEnglishVariant(config: Configuration = resources.configuration) {
        val variant =
            EnglishVariant.resolve(
                config.locales,
                keyboardPreferences.englishVariantOverride.value,
            )
        activeVariant = variant
        lifecycleScope.launch {
            predictionEngine.setEnglishVariant(variant)
        }
        typingViewModel().setEnglishVariant(variant)
    }

    /**
     * Asks the display for its fastest mode while the keyboard is up.
     *
     * A window gets 60Hz unless it says otherwise. The system only raises the refresh rate
     * for windows that ask, so on a 120Hz panel every animation this keyboard runs -- key
     * colour transitions, the mode crossfade, the toolbar reveal -- was being sampled at 60,
     * which is what reads as stutter. Nothing about the animation code was wrong; it was
     * being shown half the frames it produced.
     *
     * `preferredDisplayModeId` rather than `preferredRefreshRate`: the latter is a hint the
     * compositor may ignore, while naming a concrete mode at the *current resolution* is
     * honoured. Filtering by resolution matters -- some devices expose high-refresh modes
     * only at a reduced resolution, and switching those would visibly resize the display.
     */
    private fun requestHighRefreshRate() {
        val win = window?.window ?: return
        val display = win.decorView.display ?: return
        val current = display.mode
        val best =
            display.supportedModes
                .filter {
                    it.physicalWidth == current.physicalWidth &&
                        it.physicalHeight == current.physicalHeight
                }.maxByOrNull { it.refreshRate }
                ?: return
        if (best.modeId != current.modeId) {
            win.attributes =
                win.attributes.apply { preferredDisplayModeId = best.modeId }
        }
    }

    override fun onCreateInputView(): View {
        // The owners go on the IME window's decor view, not on the ComposeView.
        //
        // setInputView() adds whatever this returns into the framework's own decor
        // (android:id/inputArea, inside parentPanel). AbstractComposeView then resolves its
        // window recomposer by walking UP from that decor root, so tags set on our own view
        // are never in the search path. With them only on the ComposeView the process died
        // the moment the keyboard was asked to show:
        //
        //     IllegalStateException: ViewTreeLifecycleOwner not found from
        //         android.widget.LinearLayout{... android:id/parentPanel}
        //         at AbstractComposeView.onAttachedToWindow
        //         at InputMethodService.setInputView
        //
        // Setting them on the decor view puts them above every view Compose will inspect --
        // both this one and anything the composition itself looks up (rememberSaveable
        // resolves LocalSavedStateRegistryOwner the same way).
        window.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeViewModelStoreOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }

        // Wrapped once, outside composition: a new flow per recomposition would reset collectAsState().
        val voiceState = voiceUiState.asStateFlow()
        val view =
            ComposeView(this).apply {
                setContent {
                    val typingViewModel =
                        ViewModelProvider(
                            this@StickyKeysIME,
                            viewModelFactory,
                        )[TypingViewModel::class.java]
                    val clipboardViewModel =
                        ViewModelProvider(
                            this@StickyKeysIME,
                            viewModelFactory,
                        )[ClipboardIMEViewModel::class.java]
                    val emojiPickerViewModel =
                        ViewModelProvider(
                            this@StickyKeysIME,
                            viewModelFactory,
                        )[EmojiPickerViewModel::class.java]

                    CompositionLocalProvider(LocalUsageRecorder provides usageLog) {
                        ProvideHapticIndication(hapticsManager) {
                            MainIMEView(
                                keyboardController = this@StickyKeysIME,
                                typingViewModel = typingViewModel,
                                clipboardIMEViewModel = clipboardViewModel,
                                emojiPickerViewModel = emojiPickerViewModel,
                                fileManager = fileManager,
                                onStickerClick = { stickerCommit.commit(this@StickyKeysIME, it) },
                                voiceState = voiceState,
                                onMicClick = ::onMicClick,
                                onVoiceStopClick = ::onVoiceStopClick,
                                onVoiceCancelClick = ::onVoiceCancelClick,
                            )
                        }
                    }
                }
            }
        return view
    }

    /**
     * Never take over the window with the extracted-text editor.
     *
     * The default implementation switches to fullscreen whenever the window is short --
     * which is exactly what landscape and split-screen produce. In that mode the IME
     * covers the host app entirely and substitutes its own text field, so in a split-screen
     * pair the user loses sight of the app they are typing into. Refusing fullscreen keeps
     * the keyboard docked to its own strip in every window configuration.
     */
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInput(
        attribute: EditorInfo?,
        restarting: Boolean,
    ) {
        super.onStartInput(attribute, restarting)
        inputConnectionController.onStartInput(attribute, restarting)
    }

    override fun onStartInputView(
        editorInfo: EditorInfo?,
        restarting: Boolean,
    ) {
        super.onStartInputView(editorInfo, restarting)
        stopVoiceIfActive(commitComposing = false)
        // Capitalization follows the field's own CAP_* flags and is tracked locally from here
        // on, with the platform's rules (capsModeAt) applied to text this keyboard already
        // has. Deliberately NOT InputConnection.getCursorCapsMode(): that is a synchronous
        // IPC into the host app's UI thread, and calling it per keystroke freezes this
        // keyboard whenever the host is busy. LatinIME and FlorisBoard seed-and-track for
        // the same reason.
        val info = editorInfo ?: currentInputEditorInfo
        // Preserve a fresher onUpdateSelection caret when onStartInputView fires for the same
        // editor session already initialized in onStartInput.
        inputConnectionController.onStartInputView(info, restarting)
        if (voiceUiState.value is VoiceSessionState.PermissionRequired) {
            voiceControllerInstance?.resetStateToIdle()
            voiceUiState.value = VoiceSessionState.Idle
            if (pendingVoiceAfterPermission &&
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                pendingVoiceAfterPermission = false
                onMicClick()
            }
        }
        clipboardHistoryManager.pruneExpiredIfDue()
        refreshEnglishVariant()
        typingViewModel().onInputStarted(
            initialCapsMode = info?.initialCapsMode ?: 0,
            capsFlags = capsFlagsFor(info?.inputType ?: 0),
            fieldKind = fieldKindFor(info?.inputType ?: 0),
            noPersonalizedLearning = noPersonalizedLearning(info),
            enterIsNewline =
                info != null && enterInsertsNewline(info.inputType, info.imeOptions),
            enterAction =
                (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION,
            literalField = isLiteralField(info?.inputType ?: 0),
            numpadColumn =
                numpadColumnFor(
                    info?.inputType ?: 0,
                    activeVariant.decimalSeparator,
                ),
        )
        // A field can be focused with the caret already inside a word -- editing an existing
        // draft, or a search box being corrected. onInputStarted clears the word tracker, so
        // without this the first suggestion tap in such a field would size its replacement
        // against an empty word. One read per session, not per keystroke. A read the host does
        // not answer leaves the initialCapsMode seed in place.
        typingViewModel().onEditorContextChanged(readTextBeforeCursor(WORD_CONTEXT_CHARS))
    }

    private fun typingViewModel(): TypingViewModel =
        ViewModelProvider(this, viewModelFactory)[TypingViewModel::class.java]

    /**
     * Whether the host asked not to be learned from.
     *
     * The sanctioned mechanism, and deliberately not joined by any app/package heuristic. It
     * used to be the *only* trigger for incognito, which was the hole the password fix closed:
     * the flag has to be set by the host app and Android's own `TextView` does not set it for
     * password fields. The field's own type and the user's manual switch are now folded in
     * beside it, in `TypingViewModel.publishPrivacy` -- one combination, in one place, rather
     * than a second copy of the decision here.
     */
    private fun noPersonalizedLearning(info: EditorInfo?): Boolean =
        info != null &&
            (info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        stopVoiceIfActive(commitComposing = false)
        inputConnectionController.onFinishInput()
        // Scope the host's flag and the field's type to the field actually being edited: once
        // this input session ends they must not linger over unrelated clipboard copies. The
        // user's manual switch deliberately survives -- see TypingViewModel.onInputFinished.
        typingViewModel().onInputFinished()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        stopVoiceIfActive(commitComposing = false)
        inputConnectionController.onFinishInput()
        typingViewModel().onInputFinished()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd,
        )
        // The framework tells us where the caret is whenever it moves, including moves the
        // user made by tapping in the host app. Tracking it here is what lets moveCursor
        // compute a target without an IPC round-trip per step.
        //
        // It also answers a second question the typing model needs: was this move ours?
        // TypingViewModel keeps a running copy of the word being typed, appended to on each
        // key and shortened on each backspace, because reading the field per keystroke would
        // be a blocking IPC into the host. That copy is only correct while this keyboard is
        // the sole editor. Tapping into the middle of a word, pasting, selecting and retyping,
        // or an autofill write all leave it describing text that is no longer there -- and the
        // suggestion strip then deletes `word.length` characters of whatever *is* there.
        //
        // Every edit made here predicts its own caret, so a mismatch means something else
        // moved it. Only then is the field re-read, which keeps this off the keystroke path.
        val external =
            inputConnectionController.onUpdateSelection(
                oldSelStart = oldSelStart,
                oldSelEnd = oldSelEnd,
                newSelStart = newSelStart,
                newSelEnd = newSelEnd,
                candidatesStart = candidatesStart,
                candidatesEnd = candidatesEnd,
            )
        if (external) {
            typingViewModel().onEditorContextChanged(readTextBeforeCursor(WORD_CONTEXT_CHARS))
        }
        // No getCursorCapsMode() call here on purpose -- see onStartInputView.
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (voiceUiState.value is VoiceSessionState.PermissionRequired) {
            voiceControllerInstance?.resetStateToIdle()
            voiceUiState.value = VoiceSessionState.Idle
            if (pendingVoiceAfterPermission &&
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                pendingVoiceAfterPermission = false
                onMicClick()
            }
        }
        usageLog.onSessionStart()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        // Here, not in onCreate: the decor view has no display until the window is attached,
        // so the request made from onCreate returned early and never reached the compositor.
        requestHighRefreshRate()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        stopVoiceIfActive(commitComposing = true)
        // Flushed when the keyboard goes away rather than on a timer: an IME process can be
        // killed at any moment, and a session that only existed in memory would be lost.
        usageLog.onSessionEnd()
        // Same reason as the line above: an IME process can be killed at any moment, so
        // counters that only ever existed in memory would be lost with it.
        typingStats.flush()
        predictionEngine.flushPendingSaves()
        // Keyboard no longer shown -> no field-driven incognito any more. A manual private
        // mode stays on: clipboard capture keeps running while the keyboard is hidden, and
        // that is precisely the window a user who threw the switch wants covered.
        typingViewModel().onInputFinished()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        voiceControllerInstance?.onTrimMemory(level)
    }

    override fun onDestroy() {
        super.onDestroy()
        voiceDownloadJob?.cancel()
        voiceInitJob?.cancel()
        voiceStateMirrorJob?.cancel()
        voiceControllerInstance?.shutdown()
        typingViewModel().detachNativeDecoderEngine()
        rustDecoderEngine?.close()
        rustDecoderEngine = null
        predictionEngine.flushPendingSaves()
        clipboardHistoryManager.stopListening()
        primaryClipListener?.let { listener ->
            runCatching {
                val cm =
                    getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as? android.content.ClipboardManager
                cm?.removePrimaryClipChangedListener(listener)
            }
            primaryClipListener = null
        }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }

    private fun stopVoiceIfActive(commitComposing: Boolean) {
        voiceInitJob?.cancel()
        val controller = voiceControllerInstance
        if (controller == null && voiceUiState.value is VoiceSessionState.Idle) return
        if (commitComposing && controller != null) {
            controller.stopListening(
                commitPending = true,
                commitTarget = VoiceCommitTarget(::setComposingText, ::finishComposingText),
            )
            return
        }
        if (commitComposing) {
            finishComposingText()
        }
        controller?.invalidateAndStopNow()
        voiceUiState.value = VoiceSessionState.Idle
    }

    private var voicePersonalizerInstance: VoicePersonalizer? = null

    private suspend fun ensureVoiceController(): VoiceSessionController {
        voiceControllerInstance?.let { return it }
        val learning = predictionEngine.personalLearningEngine
        val personalizer =
            withContext(Dispatchers.IO) {
                VoicePersonalizer.fromAssets(
                    assets = assets,
                    lexicon = learning.lexicon,
                    bigramCache = learning.bigramCache,
                    trigramCache = learning.trigramCache,
                    surfaceForms = learning.surfaceForms,
                    styleProfile = learning.styleProfile,
                )
            }
        voicePersonalizerInstance = personalizer
        val created =
            VoiceSessionController(
                context = applicationContext,
                store = voiceModelStore,
                personalizer = personalizer,
                onLatencyDemotion = { lower -> keyboardPreferences.setVoiceDemotedTier(lower) },
            )
        voiceControllerInstance = created
        voiceStateMirrorJob?.cancel()
        voiceStateMirrorJob =
            lifecycleScope.launch {
                created.state.collect { voiceUiState.value = it }
            }
        return created
    }

    private fun onMicClick() {
        if (incognitoState.active.value ||
            typingViewModel().fieldKind.value == FieldKind.PIN
        ) {
            return
        }
        when (voiceUiState.value) {
            is VoiceSessionState.Listening -> {
                onVoiceStopClick()
                return
            }
            is VoiceSessionState.Processing,
            is VoiceSessionState.DownloadingRequired,
            -> return
            else -> Unit
        }
        voiceInitJob?.cancel()
        voiceInitJob =
            lifecycleScope.launch {
                try {
                    val controller = ensureVoiceController()
                    if (incognitoState.active.value ||
                        typingViewModel().fieldKind.value == FieldKind.PIN
                    ) {
                        return@launch
                    }
                    if (ContextCompat.checkSelfPermission(
                            this@StickyKeysIME,
                            Manifest.permission.RECORD_AUDIO,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        pendingVoiceAfterPermission = true
                        controller.reportPermissionRequired()
                        runCatching {
                            startActivity(
                                Intent(ACTION_REQUEST_RECORD_AUDIO)
                                    .setPackage(packageName)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                        return@launch
                    }
                    pendingVoiceAfterPermission = false
                    val (assessment, installed) =
                        withContext(Dispatchers.IO) {
                            DeviceVoiceProfile.probe(applicationContext) to
                                voiceModelStore.installedModelIds(voiceManifest)
                        }
                    val pref =
                        VoiceQualityPreference.fromPref(
                            keyboardPreferences.voiceQualityPreference.value,
                        )
                    val chosenId =
                        DeviceVoiceProfile.chooseActiveModelId(
                            assessment = assessment,
                            preference = pref,
                            manualOverrideModelId = keyboardPreferences.voiceModelOverride.value,
                            demotedTierModelId = keyboardPreferences.voiceDemotedTier.value,
                            benchmarkLatency5sMs =
                                keyboardPreferences.voiceBenchmarkLatencyMs.value,
                            thermalStatus =
                                DeviceVoiceProfile.currentThermalStatus(applicationContext),
                            installedModelIds = installed,
                            benchmarkModelId = keyboardPreferences.voiceBenchmarkModelId.value,
                        )
                    val spec = voiceManifest.findModel(chosenId)
                    if (spec == null || chosenId !in installed) {
                        val bridge = voiceDownloadBridge.orElse(null)
                        if (bridge != null) {
                            val targetId = spec?.id ?: assessment.recommendedModelId
                            val wifiOnly = keyboardPreferences.voiceWifiOnlyDownloads.value
                            bridge.enqueueDownload(targetId, allowMetered = !wifiOnly)
                            voiceDownloadJob?.cancel()
                            voiceDownloadJob =
                                lifecycleScope.launch {
                                    var sawRunning = false
                                    bridge.observeDownload(targetId).collect { progress ->
                                        val err = progress.errorMessage
                                        if (progress.isRunning) {
                                            sawRunning = true
                                            controller.updateDownloadProgress(
                                                progress.modelId,
                                                progress.progressPercent,
                                            )
                                        } else if (err != null) {
                                            if (sawRunning ||
                                                err.contains("Wi-Fi", ignoreCase = true)
                                            ) {
                                                controller.reportError(err)
                                                voiceDownloadJob?.cancel()
                                            }
                                        } else {
                                            val nowInstalled =
                                                withContext(Dispatchers.IO) {
                                                    voiceModelStore.isModelInstalled(
                                                        voiceManifest,
                                                        targetId,
                                                    )
                                                }
                                            if (nowInstalled) {
                                                controller.resetStateToIdle()
                                                voiceDownloadJob?.cancel()
                                                onMicClick()
                                            }
                                        }
                                    }
                                }
                        } else {
                            controller.reportModelMissing(assessment.recommendedModelId)
                        }
                        return@launch
                    }
                    val vm = typingViewModel()
                    hapticsManager.performVoiceStartHaptic()
                    val hotwordsFileTarget =
                        java.io.File(applicationContext.cacheDir, "bloom_hotwords.txt")
                    controller.startSession(
                        manifest = voiceManifest,
                        spec = spec,
                        englishVariant = activeVariant,
                        isIncognitoOrSensitive = incognitoState.active.value,
                        commitTarget = VoiceCommitTarget(::setComposingText, ::finishComposingText),
                        silenceTimeoutMs = keyboardPreferences.voiceAutoStopDelayMs.value,
                        hotwordsProvider = {
                            voicePersonalizerInstance?.writeHotwordsFile(hotwordsFileTarget)
                        },
                        onAutoStopHaptic = { hapticsManager.performVoiceStopHaptic() },
                        onSegmentCommitted = { committed ->
                            vm.onVoiceTextCommitted(
                                text = committed,
                                isSensitiveOrPrivate =
                                    incognitoState.active.value || vm.fieldKind.value.isSensitive,
                            )
                        },
                    )
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    android.util.Log.e("FluxBoardVoice", "Voice startup failed", t)
                    voiceUiState.value = VoiceSessionState.Error("Voice input unavailable")
                }
            }
    }

    private fun onVoiceStopClick() {
        voiceControllerInstance?.stopListening(
            commitPending = true,
            commitTarget = VoiceCommitTarget(::setComposingText, ::finishComposingText),
        )
    }

    private fun onVoiceCancelClick() {
        voiceInitJob?.cancel()
        voiceDownloadJob?.cancel()
        val bridge = voiceDownloadBridge.orElse(null)
        val state = voiceUiState.value
        if (state is VoiceSessionState.DownloadingRequired) {
            bridge?.cancelDownload(state.modelId)
        }
        finishComposingText()
        voiceControllerInstance?.stopListening(commitPending = false, commitTarget = null)
        voiceControllerInstance?.resetStateToIdle()
        voiceUiState.value = VoiceSessionState.Idle
    }

    override fun commitText(text: String) {
        inputConnectionController.commitText(currentInputConnection, text)
    }

    override fun setComposingText(text: String) {
        inputConnectionController.setComposingText(currentInputConnection, text)
    }

    override fun finishComposingText() {
        inputConnectionController.finishComposingText(currentInputConnection)
    }

    override fun replaceTextBeforeCursor(
        charCount: Int,
        replacement: String,
    ) {
        inputConnectionController.replaceTextBeforeCursor(
            currentInputConnection,
            charCount,
            replacement,
        )
    }

    override fun sendDelete() {
        inputConnectionController.sendDelete(currentInputConnection)
    }

    override fun deleteBefore(charCount: Int) {
        inputConnectionController.deleteBefore(currentInputConnection, charCount)
    }

    override fun textBeforeCursor(maxChars: Int): String = readTextBeforeCursor(maxChars) ?: ""

    /** Null when there is no connection or the host did not answer, which is not an empty field. */
    private fun readTextBeforeCursor(maxChars: Int): String? =
        inputConnectionController.readTextBeforeCursor(currentInputConnection, maxChars)

    override fun sendEnter() {
        inputConnectionController.sendEnter(currentInputConnection, currentInputEditorInfo)
    }

    override fun switchMode(mode: AppMode) {
        // Mode state is mostly handled internally in MainIMEView
    }

    override fun moveCursor(
        move: CursorMove,
        extend: Boolean,
    ) {
        inputConnectionController.moveCursor(
            ic = currentInputConnection,
            move = move,
            extend = extend,
            onLimitRefused = { hapticsManager.performCaretLimitHaptic() },
        )
    }

    override fun performEditAction(actionId: Int) {
        if (actionId == android.R.id.paste) {
            clipChipTracker.onPasted()
        }
        inputConnectionController.performContextMenuAction(currentInputConnection, actionId)
        if (actionId == android.R.id.copy ||
            actionId == android.R.id.cut ||
            actionId == android.R.id.paste
        ) {
            _hasClipboardContent.value = readHasClipboardContent()
            if (actionId == android.R.id.copy || actionId == android.R.id.cut) {
                lifecycleScope.launch {
                    kotlinx.coroutines.delay(150L)
                    _hasClipboardContent.value = readHasClipboardContent()
                }
            }
        }
    }

    override fun showInputMethodPicker() {
        val imm =
            getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager
        imm?.showInputMethodPicker()
    }

    private companion object {
        const val ACTION_REQUEST_RECORD_AUDIO =
            "com.uncoalesced.stickykeys.action.REQUEST_RECORD_AUDIO"
    }
}
