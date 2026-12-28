// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.view.KeyCharacterMap
import android.view.KeyEvent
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
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.haptics.ProvideHapticIndication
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
     * Where the caret is, mirrored from [onUpdateSelection].
     *
     * Held rather than queried so [moveCursor] costs no binder round-trip in the common case;
     * re-seeded from `EditorInfo` at the start of every input session, because a new field
     * never reports its initial selection through onUpdateSelection.
     */
    private var selStart = 0
    private var selEnd = 0
    private val pendingCarets = ArrayDeque<Pair<Int, Int>>()

    /**
     * Whether the last caret move was refused because there was nowhere to go.
     *
     * Held so the limit haptic fires once per arrival at an end rather than once per refused
     * step. Cleared by any move that succeeds, so leaving the end and coming back buzzes again.
     */
    private var caretMoveRefused = false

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
        clipboardHistoryManager.startListening()
        refreshEnglishVariant()
        lifecycleScope.launch {
            keyboardPreferences.englishVariantOverride.collect {
                refreshEnglishVariant()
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
        // A fresh field reports its caret here and nowhere else -- onUpdateSelection only
        // fires on subsequent moves -- so without this the first cursor move of every session
        // would be computed against a stale position from the previous field.
        pendingCarets.clear()
        selStart = (info?.initialSelStart ?: 0).coerceAtLeast(0)
        selEnd = (info?.initialSelEnd ?: 0).coerceAtLeast(selStart)
        if (voiceUiState.value is VoiceSessionState.PermissionRequired) {
            voiceControllerInstance?.resetStateToIdle()
            voiceUiState.value = VoiceSessionState.Idle
        }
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
        // Scope the host's flag and the field's type to the field actually being edited: once
        // this input session ends they must not linger over unrelated clipboard copies. The
        // user's manual switch deliberately survives -- see TypingViewModel.onInputFinished.
        typingViewModel().onInputFinished()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        stopVoiceIfActive(commitComposing = false)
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
        val incoming = newSelStart to newSelEnd
        val matchIdx = pendingCarets.indexOf(incoming)
        val external: Boolean
        if (matchIdx >= 0) {
            repeat(matchIdx + 1) { pendingCarets.removeFirst() }
            if (pendingCarets.isEmpty()) {
                selStart = newSelStart
                selEnd = newSelEnd
            }
            external = false
        } else {
            external = newSelStart != selStart || newSelEnd != selEnd
            pendingCarets.clear()
            selStart = newSelStart
            selEnd = newSelEnd
        }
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
        predictionEngine.flushPendingSaves()
        clipboardHistoryManager.stopListening()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }

    private fun stopVoiceIfActive(commitComposing: Boolean) {
        voiceInitJob?.cancel()
        if (voiceControllerInstance == null && voiceUiState.value is VoiceSessionState.Idle) return
        if (commitComposing) {
            finishComposingText()
        }
        voiceControllerInstance?.invalidateAndStopNow()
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
                        benchmarkLatency5sMs = keyboardPreferences.voiceBenchmarkLatencyMs.value,
                        thermalStatus = DeviceVoiceProfile.currentThermalStatus(applicationContext),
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
                                bridge.observeDownload(targetId).collect { progress ->
                                    val err = progress.errorMessage
                                    if (progress.isRunning) {
                                        controller.updateDownloadProgress(
                                            progress.modelId,
                                            progress.progressPercent,
                                        )
                                    } else if (err != null) {
                                        controller.reportError(err)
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
        val ic = currentInputConnection ?: return
        ic.commitText(text, 1)
        // A commit replaces any selection, so the caret lands at the selection's start plus
        // what was inserted. Predicting it here is what lets onUpdateSelection tell this
        // keyboard's own edits apart from the user's -- see there for why that matters.
        predictCaret(minOf(selStart, selEnd) + text.length)
    }

    override fun setComposingText(text: String) {
        currentInputConnection?.setComposingText(text, 1)
    }

    override fun finishComposingText() {
        currentInputConnection?.finishComposingText()
    }

    override fun replaceTextBeforeCursor(
        charCount: Int,
        replacement: String,
    ) {
        val ic = currentInputConnection ?: return
        // beginBatchEdit keeps the host editor from rendering the intermediate state.
        ic.beginBatchEdit()
        try {
            if (charCount > 0) {
                ic.deleteSurroundingText(charCount, 0)
            }
            ic.commitText(replacement, 1)
        } finally {
            ic.endBatchEdit()
        }
        val caret = minOf(selStart, selEnd)
        predictCaret((caret - charCount).coerceAtLeast(0) + replacement.length)
    }

    /**
     * Backspace, as a structured edit rather than a synthetic key event.
     *
     * This used to send a bare `KEYCODE_DEL` down/up pair built with the two-argument
     * `KeyEvent` constructor, which leaves `downTime`/`eventTime` at zero -- the same shape
     * `sendRawEnter` was rewritten away from, because several editors treat a zero-timestamp
     * event as stale and drop it. A dropped delete is invisible from here: `predictCaret`
     * assumed it landed either way, so the tracked caret drifted by one and the user saw a
     * dead keypress until `onUpdateSelection` noticed the mismatch and resynced. That is the
     * "takes a few tries to delete one letter" report. `deleteSurroundingText` is the call
     * the InputConnection API actually provides for this, the way `moveCursor` uses
     * `setSelection` instead of a DPAD event.
     */
    override fun sendDelete() {
        val ic = currentInputConnection ?: return
        if (selStart != selEnd) {
            // A selection deletes as a unit, same as a physical Delete key over a highlighted
            // range. commitText("", 1) replaces the selection with nothing --
            // deleteSurroundingText explicitly ignores any active selection, so it is the
            // wrong call here. No caret prediction: the typing model only knows the text up to
            // the selection end, so the host's report must read as external and resync it.
            ic.commitText("", 1)
            return
        }
        val before = ic.getTextBeforeCursor(2, 0)?.toString() ?: ""
        val charCount = backspaceLengthFor(before)
        if (charCount == 0) return
        ic.deleteSurroundingText(charCount, 0)
        predictCaret((selEnd - charCount).coerceAtLeast(0))
    }

    override fun deleteBefore(charCount: Int) {
        if (charCount <= 0) return
        val ic = currentInputConnection ?: return
        if (selStart != selEnd) {
            // A selection deletes as a unit and its size is its own, not the caller's. Left
            // unpredicted for the same reason as in sendDelete.
            ic.commitText("", 1)
            return
        }
        ic.deleteSurroundingText(charCount, 0)
        predictCaret((selEnd - charCount).coerceAtLeast(0))
    }

    override fun textBeforeCursor(maxChars: Int): String = readTextBeforeCursor(maxChars) ?: ""

    /** Null when there is no connection or the host did not answer, which is not an empty field. */
    private fun readTextBeforeCursor(maxChars: Int): String? =
        currentInputConnection?.getTextBeforeCursor(maxChars, 0)?.toString()

    /**
     * Records where this keyboard's own edit should have left the caret.
     *
     * Not an optimization -- it is the discriminator. `onUpdateSelection` fires for every
     * change including the ones made here, so without a prediction to compare against, either
     * every keystroke looks like an external edit (and re-reading the field on each one is the
     * blocking-IPC-per-key that this codebase forbids) or none of them do (and a caret the
     * user moved by hand is never noticed at all).
     */
    private fun predictCaret(position: Int) {
        if (pendingCarets.size >= 32) {
            pendingCarets.removeFirst()
        }
        pendingCarets.addLast(position to position)
        selStart = position
        selEnd = position
        // Every edit this keyboard makes to the host passes through here -- that is the whole
        // reason it exists -- so it is also the one place that can say "this keyboard's work
        // for that key press is finished" without a mark in each of commitText, sendDelete,
        // replaceTextBeforeCursor, deleteBefore and the newline path, and without the next
        // edit primitive added being quietly left out of the measurement.
        //
        // Silent unless a key press is actually outstanding, so a suggestion tap, a paste or
        // an autocorrect follow-up is not timed against whatever the finger last did.
        LatencyTracker.markCommitted()
    }

    /**
     * What the Enter key does, decided from the field rather than assumed.
     *
     * Four defects lived in the previous version, and between them they account for Enter
     * behaving differently in every app:
     *
     * 1. `currentInputEditorInfo ?: return` meant Enter did **nothing at all** in any field
     *    that had not published an EditorInfo yet -- a real state during the first frames of
     *    a newly focused field, and permanent in a few hosts.
     * 2. `IME_ACTION_UNSPECIFIED` is 0 and `IME_ACTION_NONE` is 1, so the old
     *    `actionId != IME_ACTION_NONE` test treated *unspecified* as a real action and called
     *    `performEditorAction(0)`. Most editors ignore that, so Enter silently did nothing;
     *    a few treat it as Done and dismissed the keyboard. Unspecified is the default for
     *    plain text fields, which is why this was so widespread.
     * 3. Multi-line fields were never checked. A note or a message composer that also carries
     *    an action would send instead of inserting a line break.
     * 4. `performEditorAction` returns whether the editor handled it, and that was discarded,
     *    so a refusal left the keypress with no effect rather than falling back.
     */
    override fun sendEnter() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo

        if (info == null) {
            sendRawEnter(ic)
            return
        }

        // A field that accepts line breaks always gets one. Its action, if it declares any,
        // belongs to a button in the host's own UI -- not to the return key.
        //
        // The test lives in `enterInsertsNewline` rather than here because the typing model
        // needs the same answer to decide whether Enter may learn the word it just ended, and
        // two copies of this arithmetic would eventually disagree about the same field.
        if (enterInsertsNewline(info.inputType, info.imeOptions)) {
            sendRawEnter(ic)
            // A newline is this keyboard's own edit and has to say so, exactly like commitText.
            //
            // Without this, onUpdateSelection cannot match the caret to anything predicted and
            // treats it as the user having edited elsewhere, so it re-reads the field and
            // bumps the generation token -- a blocking IPC on every Enter, which is the thing
            // this codebase avoids everywhere else. It also made the token stale immediately,
            // which is how the fact that Enter had *ended* a word arrived after the model had
            // already been told the text moved.
            //
            // If a host does something other than insert one character the prediction simply
            // misses and the existing resync path handles it, which is the behaviour this
            // replaces rather than a new risk.
            predictCaret(minOf(selStart, selEnd) + 1)
            return
        }
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        val actionable =
            action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        // The return value matters: an editor that declines the action leaves the keypress
        // with no effect unless something else happens, which reads as a dead Enter key.
        if (!actionable || !ic.performEditorAction(action)) {
            sendRawEnter(ic)
        }
    }

    /**
     * A literal Enter keypress.
     *
     * Built with real timestamps and the soft-keyboard flags rather than the two-argument
     * `KeyEvent` constructor, which leaves `downTime`/`eventTime` at zero. Several editors
     * treat a zero-timestamp event as stale and drop it, and `FLAG_SOFT_KEYBOARD` is how a
     * host distinguishes an on-screen keyboard from a physical one -- some suppress their
     * hardware-keyboard shortcut handling on the strength of it.
     */
    private fun sendRawEnter(ic: android.view.inputmethod.InputConnection) {
        val now = android.os.SystemClock.uptimeMillis()
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        ic.sendKeyEvent(
            KeyEvent(
                now,
                now,
                KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                flags,
            ),
        )
        ic.sendKeyEvent(
            KeyEvent(
                now,
                now,
                KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                flags,
            ),
        )
    }

    override fun switchMode(mode: AppMode) {
        // Mode state is mostly handled internally in MainIMEView
    }

    /**
     * The field's full length, for End. [moveCursor]'s read is capped at [MAX_SCAN], so End in a
     * long note stopped 2000 characters down. One larger read, on a button press only.
     */
    private fun docEnd(ic: android.view.inputmethod.InputConnection): Int? =
        ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)?.let {
            it.startOffset + (it.text?.length ?: 0)
        }

    /**
     * Moves the caret entirely inside the InputConnection.
     *
     * This replaces `sendKeyEvent(KEYCODE_DPAD_*)`, which was the focus-escape bug. Android
     * routes a DPAD key event to the focused view first and, when that view does not consume
     * it, to the window's focus search -- so an arrow sent while the caret is already at the
     * end of the text stops being a caret movement and becomes "move focus to the next view",
     * landing somewhere else in the host app. A scrub that ran off the end of a message
     * therefore ended with the text field no longer focused. Nothing about scoping the gesture
     * to this view hierarchy could have prevented that: the event is delivered to the host
     * process on purpose, and only never producing one fixes it.
     *
     * Positions come from [selStart]/[selEnd], which the framework keeps current through
     * [onUpdateSelection], so the common case costs no IPC at all. The surrounding text is
     * requested only where the target genuinely depends on it, and always with a bounded
     * length -- an unbounded `getExtractedText` per scrub step would pull the whole field
     * across a binder transaction dozens of times a second.
     */
    override fun moveCursor(
        move: CursorMove,
        extend: Boolean,
    ) {
        val ic = currentInputConnection ?: return
        val caret = if (extend) selEnd else maxOf(selStart, selEnd)
        val anchor = if (extend) selStart else caret

        // One character either side is enough for the two moves that make up a scrub, which is
        // the only path that runs at speed. The wider read is taken only for moves that
        // genuinely depend on where the line boundaries are.
        // Two, not one: an emoji is two UTF-16 units, and a one-unit step stops between them.
        val scan = if (move == CursorMove.LEFT || move == CursorMove.RIGHT) 2 else MAX_SCAN
        var before = ic.getTextBeforeCursor(scan, 0)?.toString() ?: return
        var after = ic.getTextAfterCursor(scan, 0)?.toString() ?: return
        // Selection mode only: the reads sit on the outer edges, but the end that moves is selEnd.
        if (extend && selStart != selEnd) {
            val selected = ic.getSelectedText(0)?.toString().orEmpty()
            val around = textAroundSelectionEnd(before, after, selected, selStart, selEnd, scan)
            before = around.first
            after = around.second
        }

        val target =
            (if (move == CursorMove.DOC_END) docEnd(ic)?.takeIf { it > caret } else null)
                ?: cursorTargetFor(before, after, caret, move)?.coerceAtLeast(0)
        if (target == null) {
            // Fired on the transition into "stuck", not on every refused step. A held scrub at
            // the end of the text asks for a move every few milliseconds, and an unthrottled
            // buzz there stops being a signal and becomes one continuous vibration -- the same
            // reason the scrub's own step haptic is throttled.
            if (!caretMoveRefused) {
                caretMoveRefused = true
                hapticsManager.performCaretLimitHaptic()
            }
            return
        }
        caretMoveRefused = false

        if (extend) {
            ic.setSelection(anchor, target)
            if (pendingCarets.size >= 32) pendingCarets.removeFirst()
            pendingCarets.addLast(anchor to target)
            selStart = anchor
            selEnd = target
        } else {
            ic.setSelection(target, target)
            if (pendingCarets.size >= 32) pendingCarets.removeFirst()
            pendingCarets.addLast(target to target)
            selStart = target
            selEnd = target
        }
    }

    override fun performEditAction(actionId: Int) {
        if (actionId == android.R.id.paste) {
            clipChipTracker.onPasted()
        }
        currentInputConnection?.performContextMenuAction(actionId)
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

        /**
         * Upper bound on how much surrounding text a single cursor move will pull across IPC.
         *
         * Line-relative moves genuinely need the text, but an unbounded request would copy
         * the whole field through a binder transaction -- and a large one throws
         * `TransactionTooLargeException` rather than merely being slow. Two thousand
         * characters covers any realistic line while staying far inside that limit.
         */
        const val MAX_SCAN = 2000
    }
}
