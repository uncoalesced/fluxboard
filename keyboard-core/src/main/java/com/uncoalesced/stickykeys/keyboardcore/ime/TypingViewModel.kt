// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.keyboardcore.clipboard.ClipChipTracker
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.TypingStatsStore
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.UsageRecorder
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.ContextSequence
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeCoordinator
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeGlideSample
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeInputHistory
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeMode
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeOptions
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeRequest
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeResponse
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecoderEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.KotlinBloomDecoderEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.PrivacyMode
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.RustDecoderEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.SmartKeyHitbox
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.TouchPoint
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.AutoCorrectPolicy
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PolicyContext
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PolicyDecision
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.UndoCoordinator
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.UndoEntry
import com.uncoalesced.stickykeys.keyboardcore.emoji.EmojiRepository
import com.uncoalesced.stickykeys.keyboardcore.emoji.EmojiSuggestionEngine
import com.uncoalesced.stickykeys.keyboardcore.haptics.HapticsManager
import com.uncoalesced.stickykeys.keyboardcore.layout.KeyboardLayoutConfig
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyboardTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

data class UndoAction(
    val original: String,
    val corrected: String,
    val priorWord: String? = null,
    val suffix: String = " ",
)

/**
 * Single-pass word-boundary decode outcome carried from Space/punctuation evaluation into
 * commit handling so `offerCorrectionsOrPredict` never issues a redundant (or wrong-mode)
 * decode call.
 */
data class BoundaryDecodeOutcome(
    val autoCommit: String? = null,
    val declinedOffers: List<String> = emptyList(),
)

@HiltViewModel
class TypingViewModel
    @Inject
    constructor(
        private val predictionEngine: PredictionEngine,
        private val keyboardPreferences: KeyboardPreferences,
        private val themeManager: ThemeManager,
        private val layoutManager: LayoutManager,
        private val hapticsManager: HapticsManager,
        private val incognitoState: IncognitoState,
        private val usageLog: UsageRecorder,
        private val typingStats: TypingStatsStore,
        private val clipChipTracker: ClipChipTracker = ClipChipTracker(),
        private val emojiRepository: EmojiRepository? = null,
    ) : ViewModel() {
        private val _suggestions = MutableStateFlow<List<String>>(emptyList())
        val suggestions: StateFlow<List<String>> = _suggestions

        private val _emojiSuggestions = MutableStateFlow<List<String>>(emptyList())
        val emojiSuggestions: StateFlow<List<String>> = _emojiSuggestions.asStateFlow()

        private val emojiEngineMutex = kotlinx.coroutines.sync.Mutex()

        @Volatile
        private var emojiSuggestionEngine: EmojiSuggestionEngine? = null

        internal fun attachEmojiSuggestionEngine(engine: EmojiSuggestionEngine) {
            emojiSuggestionEngine = engine
        }

        private suspend fun ensureEmojiSuggestionEngine(): EmojiSuggestionEngine? {
            emojiSuggestionEngine?.let { return it }
            val repo = emojiRepository ?: return null
            return emojiEngineMutex.lock().let {
                try {
                    emojiSuggestionEngine?.let { return it }
                    val groups = repo.groups()
                    kotlinx.coroutines
                        .withContext(kotlinx.coroutines.Dispatchers.Default) {
                            EmojiSuggestionEngine(groups)
                        }.also { emojiSuggestionEngine = it }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } finally {
                    emojiEngineMutex.unlock()
                }
            }
        }

        private val undoCoordinator = UndoCoordinator()
        private val autoCorrectPolicy = AutoCorrectPolicy()
        private val kotlinDecoderEngine: DecoderEngine =
            KotlinBloomDecoderEngine(predictionEngine)
        private var decodeCoordinator = DecodeCoordinator(kotlinEngine = kotlinDecoderEngine)

        @Volatile
        private var rustDecoderEngine: RustDecoderEngine? = null

        @Volatile
        private var nativeDecodeLogEmitted = false

        /** Attaches and warms up the native Rust decoder, keeping Kotlin Bloom as fallback. */
        fun attachNativeDecoderEngine(engine: RustDecoderEngine) {
            rustDecoderEngine = engine
            decodeCoordinator.attachNativeEngine(engine)
            predictionEngine.personalLearningEngine.onNativeBloomCleared = { engine.clearBloom() }
            val localeTag = _englishVariant.value.tag
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { engine.warmup(localeTag) }
                if (engine.isReadyForTouch()) {
                    runCatching {
                        predictionEngine.initializePersonalOnly()
                        engine.hydrateBloomFrom(predictionEngine.personalLearningEngine)
                    }
                    android.util.Log.i(
                        "FluxBoardDecoder",
                        "RustDecoderEngine active for locale=$localeTag",
                    )
                } else {
                    android.util.Log.w(
                        "FluxBoardDecoder",
                        "RustDecoderEngine unavailable; falling back to KotlinBloomDecoderEngine",
                    )
                    predictionEngine.initialize()
                }
            }
        }

        /** Syncs keyboard geometry centroids into the native decoder for tap & glide scoring. */
        fun syncNativeKeyLayout(keyCentroids: Map<Char, Pair<Float, Float>>) {
            if (keyCentroids.isEmpty()) return
            val engine = rustDecoderEngine ?: return
            if (!engine.isReadyForTouch()) return
            engine.syncKeyLayout(keyCentroids)
        }

        /** Detaches the native Rust decoder engine cleanly (e.g. on service teardown). */
        fun detachNativeDecoderEngine() {
            predictionEngine.personalLearningEngine.onNativeBloomCleared = null
            decodeCoordinator.attachNativeEngine(null)
            rustDecoderEngine = null
        }

        /**
         * Test/internal hook allowing unit tests to inject a fake native [DecoderEngine]
         * without requiring JNI library loading on the JVM.
         */
        internal fun attachDecoderEngineForTest(
            engine: DecoderEngine?,
            decodeDispatcher: kotlinx.coroutines.CoroutineDispatcher? = null,
        ) {
            if (decodeDispatcher != null) {
                decodeCoordinator =
                    DecodeCoordinator(
                        kotlinEngine = kotlinDecoderEngine,
                        nativeEngine = engine,
                        decodeDispatcher = decodeDispatcher,
                    )
            } else {
                decodeCoordinator.attachNativeEngine(engine)
            }
            nativeDecoderOverrideForTest = engine
        }

        @Volatile
        private var nativeDecoderOverrideForTest: DecoderEngine? = null

        private fun isNativeDecoderActive(): Boolean {
            val engine = rustDecoderEngine ?: nativeDecoderOverrideForTest ?: return false
            return decodeCoordinator.useNativeDecoder && engine.isReadyForTouch()
        }

        private fun effectivePrivacyMode(): PrivacyMode =
            when {
                _fieldKind.value.isSensitive -> PrivacyMode.SENSITIVE_PASSWORD
                incognitoState.active.value -> PrivacyMode.INCOGNITO
                else -> PrivacyMode.NORMAL
            }

        private fun buildGlideSamples(
            stroke: com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke,
        ): List<DecodeGlideSample> {
            val traj = stroke.bloomTrajectory
            if (traj != null && traj.count >= 2) {
                return List(traj.count) { i ->
                    DecodeGlideSample(
                        x = traj.getX(i),
                        y = traj.getY(i),
                        timestampMs = i.toLong() * 10L,
                    )
                }
            }
            if (stroke.keys.size >= 2 && stroke.keyCentroids.isNotEmpty()) {
                val out = mutableListOf<DecodeGlideSample>()
                stroke.keys.forEachIndexed { i, ch ->
                    val pt = stroke.keyCentroids[ch.lowercaseChar()] ?: return@forEachIndexed
                    out.add(
                        DecodeGlideSample(
                            x = pt.first,
                            y = pt.second,
                            timestampMs = i * 20L,
                            keyChar = ch,
                        ),
                    )
                }
                if (out.size >= 2) return out
            }
            return emptyList()
        }

        /**
         * Hook invoked when a non-incognito autocorrection is undone or backspace-reverted.
         */
        var onAutocorrectRevertedHook:
            ((original: String, corrected: String, priorWord: String?) -> Unit)? =
            { orig, corr, prior ->
                if (!incognitoState.active.value &&
                    !_fieldKind.value.isSensitive &&
                    !literalField
                ) {
                    predictionEngine.personalLearningEngine.onAutocorrectReverted(
                        priorWord = prior,
                        twoWordsBack = twoWordsBack,
                        typed = orig,
                        wrong = corr,
                    )
                    rustDecoderEngine?.recordOverrideOrRevert(
                        typedWord = orig,
                        rejectedCorrection = corr,
                        prevWord = prior,
                        twoWordsBack = twoWordsBack,
                        privacyMode = effectivePrivacyMode(),
                    )
                }
            }

        /**
         * Hook invoked when the user explicitly selects the verbatim chip over an offered fix.
         */
        var onVerbatimOverrideHook:
            ((typed: String, offered: String, priorWord: String?) -> Unit)? =
            { typed, offered, prior ->
                if (!incognitoState.active.value &&
                    !_fieldKind.value.isSensitive &&
                    !literalField
                ) {
                    predictionEngine.personalLearningEngine.onVerbatimOverride(
                        priorWord = prior,
                        twoWordsBack = twoWordsBack,
                        typed = typed,
                        offeredCorrection = offered,
                    )
                    rustDecoderEngine?.recordOverrideOrRevert(
                        typedWord = typed,
                        rejectedCorrection = offered,
                        prevWord = prior,
                        twoWordsBack = twoWordsBack,
                        privacyMode = effectivePrivacyMode(),
                    )
                }
            }

        private fun clearOfferedCorrections() {
            lastOfferedWord = null
            lastOfferedWordForOverride = null
            lastOfferedCorrections = emptyList()
            lastOfferedPriorWord = null
            lastOfferedGeneration = -1
        }

        private val _undoState = MutableStateFlow<UndoAction?>(null)
        val undoState: StateFlow<UndoAction?> = _undoState

        private fun UndoEntry.toUndoAction(): UndoAction =
            UndoAction(
                original = original,
                corrected = corrected,
                priorWord = priorWord,
                suffix = suffix,
            )

        private fun clearUndoState() {
            undoCoordinator.clear()
            clearOfferedCorrections()
            _undoState.value = null
        }

        private fun recordUndoState(
            original: String,
            corrected: String,
            priorWord: String?,
            suffix: String,
        ) {
            val entry = undoCoordinator.record(original, corrected, priorWord, suffix)
            _undoState.value = entry.toUndoAction()
        }

        private fun consumeUndoState(): UndoEntry? {
            val entry = undoCoordinator.consume()
            _undoState.value = null
            return entry
        }

        /** Evaluates [AutoCorrectPolicy] purely against live ViewModel gates. */
        fun evaluateAutoCorrectPolicy(
            response: DecodeResponse,
            typedText: String,
            isRevertedVerbatim: Boolean = false,
            isComposingPreviewAllowed: Boolean = false,
        ): PolicyDecision =
            autoCorrectPolicy.evaluate(
                response = response,
                context =
                    PolicyContext(
                        autoCorrectEnabled =
                            keyboardPreferences.autoCorrectEnabled.value && !noAutoCommitField,
                        isSensitiveOrLiteral = _fieldKind.value.isSensitive || literalField,
                        isRevertedVerbatim = isRevertedVerbatim,
                        isComposingPreviewAllowed = isComposingPreviewAllowed,
                        adaptiveThresholdOffset = predictionEngine.adaptiveThresholdOffset(),
                        typedText = typedText,
                    ),
            )

        /** Signals that the user chose [typed] verbatim over an offered correction [offered]. */
        fun notifyVerbatimOverride(
            typed: String,
            offered: String,
            priorWord: String? = previousWord,
        ) {
            if (incognitoState.active.value || _fieldKind.value.isSensitive || literalField) return
            onVerbatimOverrideHook?.invoke(typed, offered, priorWord)
        }

        private val _shouldAutoCapitalize = MutableStateFlow(false)
        val shouldAutoCapitalize: StateFlow<Boolean> = _shouldAutoCapitalize

        /**
         * True while nothing typed may be written to the dictionary or the clipboard history.
         *
         * Three separate things raise it and they are combined in exactly one place,
         * [publishPrivacy]: the focused editor setting IME_FLAG_NO_PERSONALIZED_LEARNING, the
         * field declaring itself a password or a PIN through `inputType`, and the user's own
         * manual switch. Backed by the shared [IncognitoState] that also gates clipboard
         * capture, so there is still only one flag in the process.
         */
        val incognito: StateFlow<Boolean> = incognitoState.active

        /** Whether the manual privacy switch is on. Drawn as a toggle in the quick-access row. */
        val privateMode: StateFlow<Boolean> = keyboardPreferences.privateModeEnabled

        val activeTheme: StateFlow<KeyboardTheme?> = themeManager.activeTheme

        val activeLayout: StateFlow<KeyboardLayoutConfig> = layoutManager.activeLayout

        /** Whether the always-visible digit row is drawn above the letters. */
        val showNumberRow: StateFlow<Boolean> = keyboardPreferences.showNumberRow

        /** Whether the optional bottom navigation arrow row is drawn below the spacebar row. */
        val showArrowRow: StateFlow<Boolean> = keyboardPreferences.showArrowRow

        /** Developer Mode master toggle and terminal/diagnostics sub-toggles. */
        val developerModeEnabled: StateFlow<Boolean> =
            safeBooleanFlow(keyboardPreferences.developerModeEnabled, default = false)
        val termuxCliRowEnabled: StateFlow<Boolean> =
            safeBooleanFlow(keyboardPreferences.termuxCliRowEnabled, default = true)
        val termuxCliRowAllApps: StateFlow<Boolean> =
            safeBooleanFlow(keyboardPreferences.termuxCliRowAllApps, default = false)
        val devShowDiagnosticsOverlay: StateFlow<Boolean> =
            safeBooleanFlow(keyboardPreferences.devShowDiagnosticsOverlay, default = false)

        private fun safeBooleanFlow(
            flow: StateFlow<Boolean>,
            default: Boolean,
        ): StateFlow<Boolean> {
            val raw: StateFlow<Any?> = flow
            return if (raw.value is Boolean) flow else MutableStateFlow(default)
        }

        private val _editorPackageName = MutableStateFlow<String?>(null)
        val editorPackageName: StateFlow<String?> = _editorPackageName.asStateFlow()

        /** Current one-handed docking mode (`OFF`, `LEFT`, or `RIGHT`). */
        val oneHandedMode:
            StateFlow<com.uncoalesced.stickykeys.keyboardcore.data.local.OneHandedMode> =
            keyboardPreferences.oneHandedMode

        /** Width fraction applied while in left/right one-handed mode (`0.65f..0.95f`). */
        val oneHandedWidthFraction: StateFlow<Float> = keyboardPreferences.oneHandedWidthFraction

        /** Whether the media volume capsule sits on the left side instead of the right. */
        val volumeControlsOnLeft: StateFlow<Boolean> = keyboardPreferences.volumeControlsOnLeft

        fun setOneHandedMode(
            mode: com.uncoalesced.stickykeys.keyboardcore.data.local.OneHandedMode,
        ) = keyboardPreferences.setOneHandedMode(mode)

        fun setOneHandedWidthFraction(fraction: Float) =
            keyboardPreferences.setOneHandedWidthFraction(fraction)

        fun resetOneHandedSize() = keyboardPreferences.resetOneHandedSize()

        /** Whether keys draw their corner symbol. Presentation only; long-press is unaffected. */
        val showKeyHints: StateFlow<Boolean> = keyboardPreferences.showKeyHints

        /** Whether swiping across the letters decodes into a word. */
        val glideTypingEnabled: StateFlow<Boolean> = keyboardPreferences.glideTypingEnabled

        private fun isBiomechanicalLearningEnabled(): Boolean {
            // Tests using relaxed mock preferences omit stubbing this flow, whose erased
            // StateFlow.value returns java.lang.Object instead of Boolean.
            val flow: StateFlow<Any?> = keyboardPreferences.bloomTypeBiomechanicalLearning
            return flow.value as? Boolean ?: false
        }

        private fun isEmojiSuggestionsEnabled(): Boolean {
            val flow: StateFlow<Any?> = keyboardPreferences.suggestEmojisEnabled
            return flow.value as? Boolean ?: false
        }

        /** Panel sizing, chosen by the user rather than fixed. See `ImePanelHeight`. */
        val keyboardHeightPercent: StateFlow<Int> = keyboardPreferences.keyboardHeightPercent
        val keyboardBottomPaddingDp: StateFlow<Int> = keyboardPreferences.keyboardBottomPaddingDp

        /** How large a key is drawn inside its cell. Independent of the panel height. */
        val keySizePercent: StateFlow<Int> = keyboardPreferences.keySizePercent

        /**
         * Height, written live by the resize panel.
         *
         * The same preference the settings slider writes, deliberately: the panel is a second
         * way to reach one setting, not a second setting. Two stores would drift the moment a
         * user touched one and then the other.
         */
        fun setKeyboardHeightPercent(percent: Int) =
            keyboardPreferences.setKeyboardHeightPercent(percent)

        /** The resize panel's Reset control. */
        fun resetKeyboardSize() = keyboardPreferences.resetKeyboardSize()

        /**
         * Whether the resize handles are showing.
         *
         * Deliberately not a preference. It is something the user is *doing*, not something
         * they have configured, so it must not survive the keyboard being dismissed -- coming
         * back to a field and finding the keys covered in drag handles would read as a bug.
         * Cleared by [onInputStarted] along with every other session-scoped latch.
         */
        private val _resizeMode = MutableStateFlow(false)
        val resizeMode: StateFlow<Boolean> = _resizeMode.asStateFlow()

        fun setResizeMode(on: Boolean) {
            _resizeMode.value = on
        }

        private var suggestionJob: Job? = null
        private var emojiSuggestionJob: Job? = null
        private var currentWord = ""
        private var currentNumericToken = ""
        private val currentWordTouches = mutableListOf<TouchPoint>()
        private val continuationScoreScratch = FloatArray(2)

        /**
         * The word a run of backspaces is eating, kept so it can be offered back.
         *
         * A backspace is the one edit with no undo of its own, and the two ways of losing a
         * whole word are the two where the strip goes empty and leaves nothing to tap: undoing
         * a glide, which removes the entire word in one press, and deleting a typed word down
         * to its last character. Retyping is the only recovery, which for a glide means typing
         * out by hand the word the gesture existed to avoid typing.
         *
         * Captured at the *start* of a run rather than per press: by the time the word is gone
         * the mirror has already shrunk to nothing, so the last thing it held is a single
         * letter rather than the word that was lost.
         */
        private var backspacedWord: String? = null

        /**
         * The word the user last finished, used to rank what comes next.
         *
         * Exactly the same tier as [currentWord]: in memory, in this ViewModel, for this input
         * session. Never persisted, never in a backup scope, never anywhere a dictionary write
         * would go -- it is one word of sentence context, and the moment it outlives the
         * session it becomes a record of what was typed.
         *
         * Set only from [learn], which is the single write gate into the personal dictionary.
         * That placement is the whole safety argument: on a password field, or in incognito,
         * or with the manual privacy switch on, [learn] returns before assigning, so context
         * tracking inherits every existing gate without adding a check that could disagree
         * with them later.
         */
        private var previousWord: String? = null
        private var twoWordsBack: String? = null

        init {
            viewModelScope.launch {
                predictionEngine.initializePersonalOnly()
            }
            if (isEmojiSuggestionsEnabled()) {
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                    ensureEmojiSuggestionEngine()
                }
            }
        }

        /**
         * Monotonic input token. Bumped by anything that changes what sits before the
         * cursor, so a slow async autocorrect can tell whether the text it was computed
         * against is still there before it rewrites it.
         */
        private var generation = 0

        /** True when the next letter should be capitalized, tracked locally (no IPC). */
        private var atSentenceStart = true

        /** What [atSentenceStart] was before the press currently under the finger. */
        private var atSentenceStartBeforeKey = true

        /**
         * The field's `TYPE_TEXT_FLAG_CAP_*` bits, from [capsFlagsFor]. 0 means the field asked
         * for no capitals and gets none. Sentences until a session says otherwise.
         */
        private var capsFlags = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

        /**
         * The last few characters before the caret, as this keyboard last wrote or read them.
         *
         * Kept only so [atSentenceStart] can be asked of [capsModeAt] after every key -- the
         * same question, with the same answer, as a resync that reads the field. Two flags
         * patched per key could not see `e.g.` or `...`; a short tail can. A mirror like
         * [currentWord], and replaced from the field whenever something else edits it.
         */
        private var textTail = ""

        private val _capsCharacters = MutableStateFlow(false)

        /** The field wants every letter in capitals, so its sessions open in caps lock. */
        val capsCharacters: StateFlow<Boolean> = _capsCharacters

        private val _numpadColumn = MutableStateFlow<List<String>?>(null)

        /**
         * The symbols beside the number pad for this field, or null when it is not a number,
         * phone or date field. Non-null is also what opens the session on the pad: one value,
         * so the pad can never open without knowing what the field accepts.
         */
        val numpadColumn: StateFlow<List<String>?> = _numpadColumn

        private val _englishVariant = MutableStateFlow(EnglishVariant.US)

        /** Resolved regional English variant driving dictionary, currency and decimal format. */
        val englishVariant: StateFlow<EnglishVariant> = _englishVariant

        /** Updates the active regional variant and swaps the engine's mapped dictionary. */
        fun setEnglishVariant(variant: EnglishVariant) {
            if (_englishVariant.value == variant) return
            _englishVariant.value = variant
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                predictionEngine.setEnglishVariant(variant)
                val engine = rustDecoderEngine ?: return@launch
                runCatching { engine.warmup(variant.tag) }
                if (engine.isReadyForTouch()) {
                    runCatching {
                        predictionEngine.initializePersonalOnly()
                        engine.hydrateBloomFrom(predictionEngine.personalLearningEngine)
                    }
                    android.util.Log.i(
                        "FluxBoardDecoder",
                        "RustDecoderEngine active for locale=${variant.tag}",
                    )
                }
            }
        }

        /**
         * The last copy, offered in the strip as a one-tap paste. The strip still filters it
         * through `visibleClip`, which knows the field and the privacy state.
         */
        val clipChip: StateFlow<String?> = clipChipTracker.clip

        /** Anything was pasted: the chip's offer is used up and prior touch points are stale. */
        fun onClipPasted() {
            clipChipTracker.onPasted()
            synchronized(currentWordTouches) { currentWordTouches.clear() }
        }

        /** Withdraws the chip if it has outlived its age limit; returns ms until it will. */
        fun expireStaleClip(nowMs: Long): Long {
            clipChipTracker.expireIfStale(nowMs)
            return clipChipTracker.msUntilStale(nowMs)
        }

        private fun setTail(text: String) {
            textTail = text.takeLast(CAPS_TAIL_CHARS)
        }

        private fun appendTail(text: String) = setTail(textTail + text)

        /** The caret sits after a sentence end ("Hello. |"), or at the start of the field. */
        private fun pastSentenceEnd(): Boolean {
            val trimmed = textTail.trimEnd()
            if (trimmed.isEmpty()) return false
            val last = trimmed.last()
            if (last == '!' || last == '?') return true
            if (last != '.') return false
            return capsModeAt("$trimmed ", InputType.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0
        }

        /**
         * Whether the next letter after [text] should be a capital. CAP_CHARACTERS is left out:
         * caps lock serves it, and a one-shot shift re-armed after every letter would not.
         */
        private fun capitalAfter(text: CharSequence): Boolean =
            capsModeAt(text, capsFlags and SHIFT_CAPS_FLAGS) != 0

        /**
         * Bumped once per input session, so the view can tell "a different field is now
         * focused" from an ordinary recomposition.
         *
         * The keyboard's latch state lives in the view, not here, and nothing was telling the
         * view a new session had begun -- so a caps lock left on in one app was still on in
         * the next field the user tapped, in a different app.
         */
        private val _inputSession = MutableStateFlow(0)
        val inputSession: StateFlow<Int> = _inputSession

        /**
         * The symbols page the `?123` key opens on. Outlives [inputSession] on purpose: the page
         * showing resets with the session, the user's choice of page does not.
         */
        internal val symbolsPageMemory = SymbolsPageMemory()

        /**
         * What kind of input is in front of the user, after the manual switch is folded in.
         *
         * Drives the digits-only PIN grid and, together with [incognito], everything that must
         * not happen on a secret. Never assigned directly -- see [publishPrivacy].
         */
        private val _fieldKind = MutableStateFlow(FieldKind.NORMAL)
        val fieldKind: StateFlow<FieldKind> = _fieldKind

        /** What the field itself declared, before the manual switch. */
        private var detectedFieldKind = FieldKind.NORMAL

        /** Whether the host asked not to be learned from, for the current session. */
        private var hostNoLearning = false

        /**
         * A URL, email, terminal, or `TYPE_NULL` field: text the user means letter for letter.
         * No autocorrect, key swap, suggestions or learning, but not sensitive.
         */
        private var literalField = false

        /**
         * A prose field carrying `TYPE_TEXT_FLAG_NO_SUGGESTIONS`: disables automatic autocorrect
         * commits on Space while keeping non-intrusive strip suggestions and next-word prediction.
         */
        private var noAutoCommitField = false

        init {
            // The switch can be thrown from the keyboard mid-sentence or from the settings
            // screen, and both have to take effect without waiting for the next field focus --
            // a privacy control that only arms itself later is one the user cannot trust.
            viewModelScope.launch {
                keyboardPreferences.privateModeEnabled.collect { publishPrivacy() }
            }
        }

        /** Called from the IME when a new input session starts. [initialCapsMode] comes
         *  from EditorInfo.initialCapsMode -- non-zero means the field wants a capital.
         *  [capsFlags] is [capsFlagsFor] of the field's input type.
         *  [noPersonalizedLearning] is the host's IME_FLAG_NO_PERSONALIZED_LEARNING. */
        fun onInputStarted(
            initialCapsMode: Int,
            capsFlags: Int = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            fieldKind: FieldKind = FieldKind.NORMAL,
            noPersonalizedLearning: Boolean = false,
            enterIsNewline: Boolean = false,
            enterAction: Int = EditorInfo.IME_ACTION_UNSPECIFIED,
            literalField: Boolean = false,
            numpadColumn: List<String>? = null,
            noAutoCommit: Boolean = false,
            editorPackageName: String? = null,
        ) {
            _resizeMode.value = false
            _editorPackageName.value = editorPackageName
            _numpadColumn.value = numpadColumn
            this.literalField = literalField
            this.noAutoCommitField = noAutoCommit || literalField
            backspacedWord = null
            currentWord = ""
            currentNumericToken = ""
            // A different field is a different sentence, in a different app. Carrying the last
            // word over would rank the first suggestion of a new message off whatever the user
            // happened to be writing somewhere else.
            twoWordsBack = null
            previousWord = null
            _suggestions.value = emptyList()
            _emojiSuggestions.value = emptyList()
            lastOfferedWord = null
            lastOfferedWordForOverride = null
            lastOfferedCorrections = emptyList()
            clearUndoState()
            decodeCoordinator.cancelActive()
            synchronized(currentWordTouches) {
                currentWordTouches.clear()
            }
            predictionEngine.clearReverts()
            generation++
            detectedFieldKind = fieldKind
            hostNoLearning = noPersonalizedLearning
            enterInsertsNewline = enterIsNewline
            _enterAction.value = enterAction
            publishPrivacy()
            this.capsFlags = capsFlags
            _capsCharacters.value =
                capsFlags and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0
            textTail = ""
            atSentenceStart = initialCapsMode != 0
            publishAutoCapitalize()
            _inputSession.value += 1
        }

        /**
         * Whether the return key inserts a newline in this field rather than submitting.
         *
         * Decides whether Enter is allowed to finish a word. On a submit-style field it is
         * not: Enter deliberately does not autocorrect there, because there is no safe moment
         * to do it -- before needs a blocking lookup, after is too late in a field that has
         * already sent. Learning anyway meant every typo the user *sent* went into the
         * personal dictionary unchecked, and after two sightings `PredictionEngine` treats a
         * word as deliberate and stops correcting it. Measured on device: two sends of "teh"
         * and the keyboard stops fixing it, permanently, and starts suggesting it.
         *
         * Where Enter is a newline there is no send and therefore no race, so the word is
         * ended exactly the way the space bar ends one.
         */
        private var enterInsertsNewline = false

        /**
         * The action this field declared, straight from `EditorInfo.IME_MASK_ACTION`.
         *
         * Drives the Enter key's artwork only; what the key *does* is still decided in
         * `StickyKeysIME.sendEnter` from the same EditorInfo, so the two cannot disagree
         * about the field. Published per session because that is when it can change.
         */
        private val _enterAction = MutableStateFlow(EditorInfo.IME_ACTION_UNSPECIFIED)
        val enterAction: StateFlow<Int> = _enterAction.asStateFlow()

        fun enterEndsAWord(): Boolean = enterInsertsNewline

        /**
         * The input session ended: the keyboard was hidden, or focus left the field.
         *
         * Drops what the *field* said and keeps what the *user* said. The host's flag and the
         * field's type describe one editor and must not linger over the next one, but the
         * manual switch is persistent by design -- clearing it here would silently disarm it
         * every time the keyboard was dismissed, which is the exact failure it exists to avoid.
         */
        fun onInputFinished() {
            detectedFieldKind = FieldKind.NORMAL
            _editorPackageName.value = null
            hostNoLearning = false
            literalField = false
            noAutoCommitField = false
            twoWordsBack = null
            previousWord = null
            synchronized(currentWordTouches) {
                currentWordTouches.clear()
            }
            predictionEngine.clearReverts()
            lastOfferedWord = null
            lastOfferedWordForOverride = null
            lastOfferedCorrections = emptyList()
            clearUndoState()
            decodeCoordinator.cancelActive()
            publishPrivacy()
        }

        /** Throws the manual privacy switch. Persisted; [publishPrivacy] runs off the flow. */
        fun setPrivateMode(enabled: Boolean) {
            keyboardPreferences.setPrivateMode(enabled)
        }

        /**
         * The single place the three privacy inputs are combined.
         *
         * Everything downstream reads one of the two values written here and nothing
         * recomputes the decision for itself -- which is what keeps a future third caller from
         * arriving at a different answer than the suggestion strip did.
         */
        private fun publishPrivacy() {
            val effective =
                effectiveFieldKind(detectedFieldKind, keyboardPreferences.privateModeEnabled.value)
            _fieldKind.value = effective
            val isPrivate = hostNoLearning || effective.isSensitive
            incognitoState.set(isPrivate)
            predictionEngine.personalLearningEngine.isIncognitoOrPassword = isPrivate
            if (effective.isSensitive) {
                generation++
                decodeCoordinator.cancelActive()
                _suggestions.value = emptyList()
                _emojiSuggestions.value = emptyList()
            }
        }

        fun isCurrent(token: Int): Boolean = token == generation

        /**
         * Decodes a finished glide, or null if nothing plausible came out of it.
         *
         * Suppressed entirely on a secret, for the same two reasons the suggestion strip is:
         * the decode is a dictionary lookup over what is being typed, and the result would be
         * committed into a field the user cannot read back to check.
         */
        suspend fun decodeGlide(
            stroke: com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke,
        ): List<String> {
            if (_fieldKind.value.isSensitive) return emptyList()
            if (isNativeDecoderActive()) {
                val trajectory =
                    stroke.bloomTrajectory
                        ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                            PendingGlideStore.peekOrBuildTrajectory(stroke)
                        }
                val samples =
                    if (trajectory != null && trajectory.isUsable && trajectory.count >= 2) {
                        List(trajectory.count) { i ->
                            DecodeGlideSample(
                                x = trajectory.getX(i),
                                y = trajectory.getY(i),
                                timestampMs = i.toLong() * 10L,
                            )
                        }
                    } else {
                        buildGlideSamples(stroke)
                    }
                if (samples.size >= 2) {
                    if (stroke.keyCentroids.isNotEmpty()) {
                        rustDecoderEngine?.syncKeyLayout(stroke.keyCentroids)
                    }
                    val req =
                        DecodeRequest(
                            sessionId = _inputSession.value,
                            generation = generation,
                            mode = DecodeMode.GLIDE,
                            context =
                                ContextSequence(
                                    previousWord = previousWord,
                                    twoWordsBack = twoWordsBack,
                                    textBeforeCaret = textTail.ifEmpty { null },
                                    atSentenceStart = atSentenceStart,
                                ),
                            inputHistory =
                                DecodeInputHistory(
                                    glideSamples = samples,
                                    legacyStroke = stroke,
                                ),
                            privacyMode = effectivePrivacyMode(),
                            options =
                                DecodeOptions(
                                    maxCandidates = 4,
                                    autoCorrectEnabled =
                                        keyboardPreferences.autoCorrectEnabled.value,
                                    localeTag = _englishVariant.value.tag,
                                ),
                        )
                    val resp = decodeCoordinator.decode(req)
                    if (!nativeDecodeLogEmitted && resp.metadata.engineId == "rust-native-core") {
                        nativeDecodeLogEmitted = true
                        android.util.Log.i(
                            "FluxBoardDecoder",
                            "RustDecoderEngine served live glide decode",
                        )
                    }
                    if (!resp.metadata.degraded && !resp.metadata.usedFallback) {
                        return resp.candidates.map { it.text }
                    }
                }
            }
            return predictionEngine.decodeGlide(stroke, previousWord, twoWordsBack)
        }

        /**
         * A glided word was committed.
         *
         * Learned like any other finished word, because a glide the user accepted is evidence
         * of how they write. Routed through the same gate, so incognito and private mode
         * suppress it without needing to know glide exists.
         */
        fun onGlideCommitted(
            word: String,
            alternatives: List<String>,
            stroke: com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke? = null,
        ) {
            currentWord = ""
            clearUndoState()
            generation++
            // The glide wrote the word and its own trailing space.
            appendTail("$word ")
            atSentenceStart = capitalAfter(textTail)
            publishAutoCapitalize()
            learn(word)
            typingStats.recordGlideWord()
            // The vault stores the word with its path, so it obeys the same write gates as
            // learn(): incognito and literal fields write nothing.
            if (stroke != null &&
                !_fieldKind.value.isSensitive &&
                !incognitoState.active.value &&
                !literalField &&
                isBiomechanicalLearningEnabled()
            ) {
                val trajectory = stroke.bloomTrajectory ?: PendingGlideStore.trajectoryFor(stroke)
                if (trajectory != null && stroke.keyCentroids.isNotEmpty()) {
                    predictionEngine.learnGlideWord(
                        word = word,
                        trajectory = trajectory,
                        keyCentroids = { c -> stroke.keyCentroids[c.lowercaseChar()] },
                        isSensitive = false,
                    )
                }
            }
            // The readings that lost stay in the strip.
            //
            // A glide is wrong more often than a tap -- several real words are usually valid
            // readings of the same path, and the engine picks one. Leaving the runners-up
            // where the user is already looking turns a wrong guess into one tap instead of
            // deleting a word and gliding again. This is what the decoder keeps five
            // candidates *for*; without it they were computed and thrown away.
            val runnersUp = alternatives.filter { it != word }.take(MAX_STRIP_SUGGESTIONS)
            lastGlideCommit = word
            lastGlideGeneration = generation
            lastGlideStroke = stroke
            if (runnersUp.isNotEmpty()) {
                _suggestions.value = runnersUp
            } else {
                updateSuggestions()
            }
        }

        private var lastGlideCommit: String? = null
        private var lastGlideGeneration = -1
        private var lastGlideStroke:
            com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke? = null
        private var lastConsumedGlide:
            Pair<String, com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke?>? = null

        /**
         * The word a glide just committed, if the text has not moved since.
         *
         * A glide commits "word " including the trailing space, so the caret sits *after* a
         * space and `wordUnderCaret` correctly reports nothing. Tapping an alternative would
         * then insert rather than replace, leaving both readings in the text. The span has to
         * come from what the glide wrote.
         *
         * Gated on the generation token rather than cleared from every path that could
         * invalidate it. Everything that changes the text bumps that token -- a keystroke, a
         * delete, a space, punctuation, an edit made outside this keyboard -- so one check
         * covers all of them, where a list of explicit clears would silently miss whichever
         * path was added next.
         */
        fun consumeGlideCommit(): String? {
            val word = lastGlideCommit ?: return null
            lastGlideCommit = null
            val valid = if (lastGlideGeneration == generation) word else null
            if (valid != null) {
                lastConsumedGlide = Pair(valid, lastGlideStroke)
            }
            return valid
        }

        /** When the shift key was last tapped, for the caps-lock double-tap window. */
        private var lastShiftTapAt = 0L

        /**
         * How long since the previous shift tap, recording this one.
         *
         * Lives here rather than in the view because the view's mode state is rebuilt on every
         * input session, and a timestamp that resets with it would make the first shift tap in
         * a new field behave differently from every other one.
         *
         * Returns [Long.MAX_VALUE] when there is no previous tap, so the first tap of a session
         * can never be read as the second half of a double tap.
         */
        fun consumeShiftTapGap(): Long {
            val now = System.currentTimeMillis()
            val gap = if (lastShiftTapAt == 0L) Long.MAX_VALUE else now - lastShiftTapAt
            lastShiftTapAt = now
            return gap
        }

        /** When the last space was committed, for the double-space window. */
        private var lastSpaceAt = 0L

        /**
         * True when this space arrived quickly enough after the previous one to count as a
         * double tap, and the feature is on.
         *
         * Consumes the timestamp either way, so three spaces in a row produce one substitution
         * and then a plain space rather than a second one. The window is the platform's own
         * double-tap timeout, so it matches every other double tap on the device and there is
         * nothing here to tune wrongly.
         */
        fun consumeDoubleSpace(): Boolean {
            val now = System.currentTimeMillis()
            val quick = now - lastSpaceAt <= DOUBLE_TAP_WINDOW_MS
            lastSpaceAt = if (quick) 0L else now
            // Not in a password: the full stop would land invisibly in text the user cannot read.
            return quick &&
                keyboardPreferences.doubleSpacePeriodEnabled.value &&
                !_fieldKind.value.isCredential
        }

        private fun publishAutoCapitalize() {
            _shouldAutoCapitalize.value =
                atSentenceStart &&
                keyboardPreferences.autoCapitalizeEnabled.value &&
                // Only where the field asked for capitals. Without this an empty URL bar,
                // email or search box armed shift too: "Google.com".
                capsFlags and SHIFT_CAPS_FLAGS != 0 &&
                // Never on a credential field. A password field once armed shift and the first
                // character of the password was silently not the one the user pressed --
                // observed on device as "correcthorse" entered as "Correcthorse". In a masked
                // field that is invisible, which makes it worse rather than more forgivable:
                // the user gets a failed login and no way to see why. The caps-flag gate above
                // covers most password fields too; this one stays for those that declare caps.
                //
                // Gated on isCredential, not isSensitive: the manual privacy switch also makes
                // a field sensitive, and it must not stop capitalizing ordinary sentences.
                !_fieldKind.value.isCredential
        }

        /**
         * Driven by the editor's IME_FLAG_NO_PERSONALIZED_LEARNING for the current session.
         *
         * Routed through [publishPrivacy] rather than writing [IncognitoState] directly: the
         * host's flag is now one of three inputs, and a direct write here would be undone by
         * the next thing that recomputed the combination.
         */
        fun onIncognitoChanged(enabled: Boolean) {
            hostNoLearning = enabled
            publishPrivacy()
        }

        /**
         * The single write path into the personal dictionary. Reading (suggestions,
         * autocorrect) is unaffected by incognito -- only writes are suspended.
         *
         * Also where [previousWord] is set, deliberately after the incognito gate rather than
         * beside it. Every path that finishes a word already routes through here, so context
         * tracking picks up all of them at once and none of them can grow a second, divergent
         * privacy check later.
         */
        private fun learn(
            word: String,
            updateContext: Boolean = true,
        ) {
            typingStats.recordWord()
            clipChipTracker.onWordFinished()
            if (_fieldKind.value.isSensitive || literalField) return
            val prev = previousWord
            val twoBack = twoWordsBack
            val wasSentenceStart = atSentenceStartBeforeKey

            // Update transient in-session sentence context even in IME_FLAG_NO_PERSONALIZED_LEARNING
            // fields (read-only next-word predictions stay functional without persisting a single byte).
            // Cleared on onInputStarted/onInputFinished; never written to disk or Rust BloomOverlay.
            if (updateContext) {
                if (word.contains(' ')) {
                    val parts = word.trim().split(' ').filter { it.isNotBlank() }
                    if (parts.isEmpty()) return
                    var t2 = twoBack
                    var p = prev
                    for (part in parts) {
                        t2 = p
                        p = part.lowercase()
                    }
                    twoWordsBack = t2
                    previousWord = p
                } else {
                    twoWordsBack = prev
                    previousWord = word.lowercase()
                }
            }

            if (incognitoState.active.value) return
            rustDecoderEngine?.recordCommit(
                word = word,
                prevWord = prev,
                twoWordsBack = twoBack,
                privacyMode = effectivePrivacyMode(),
            )
            if (word.contains(' ')) {
                val parts = word.trim().split(' ').filter { it.isNotBlank() }
                if (parts.isEmpty()) return
                viewModelScope.launch {
                    var bt2 = twoBack
                    var bp = prev
                    var first = true
                    for (part in parts) {
                        predictionEngine.learnWordAndBigram(
                            previousWord = bp,
                            word = part,
                            twoWordsBack = bt2,
                            atSentenceStart = first && wasSentenceStart,
                        )
                        first = false
                        bt2 = bp
                        bp = part.lowercase()
                    }
                }
                return
            }
            viewModelScope.launch {
                predictionEngine.learnWordAndBigram(
                    previousWord = prev,
                    word = word,
                    twoWordsBack = twoBack,
                    atSentenceStart = wasSentenceStart,
                )
            }
        }

        /** Records word-to-emoji affinity when the user sends an emoji right after a word. */
        fun onEmojiCommitted(glyph: String) {
            if (glyph.isBlank() ||
                incognitoState.active.value ||
                _fieldKind.value.isSensitive ||
                literalField
            ) {
                return
            }
            val prev = previousWord ?: return
            viewModelScope.launch {
                predictionEngine.learnEmojiAffinity(prev, glyph)
            }
        }

        /**
         * Two-way Voice -> Bloom integration: updates local context & next-word predictions
         * immediately after dictation commits, and learns dictated vocabulary/phrases into
         * Bloom when allowed.
         */
        fun onVoiceTextCommitted(
            text: String,
            isSensitiveOrPrivate: Boolean,
        ) {
            if (text.isBlank()) return
            currentWord = ""
            backspacedWord = null
            clearUndoState()
            generation++
            appendTail("$text ")
            atSentenceStart = capitalAfter(textTail)
            publishAutoCapitalize()

            val words =
                text
                    .trim()
                    .split(Regex("\\s+"))
                    .map { it.trim(',', '.', '!', '?', ';', ':', '"', '(', ')') }
                    .filter { it.isNotEmpty() }
            if (words.isEmpty()) {
                updateSuggestions()
                return
            }
            if (isSensitiveOrPrivate ||
                incognitoState.active.value ||
                _fieldKind.value.isSensitive ||
                literalField
            ) {
                updateSuggestions()
                return
            }

            val seedPrev = previousWord
            val seedTwoBack = twoWordsBack
            var t2 = seedTwoBack
            var p = seedPrev
            for (w in words) {
                t2 = p
                p = w.lowercase()
            }
            twoWordsBack = t2
            previousWord = p
            updateSuggestions()

            if (!keyboardPreferences.personalizedLearningEnabled.value) return
            viewModelScope.launch {
                var bt2 = seedTwoBack
                var bp = seedPrev
                var first = true
                for (w in words) {
                    predictionEngine.learnWord(w)
                    if (!bp.isNullOrBlank()) {
                        predictionEngine.learnBigram(bp, w)
                    }
                    predictionEngine.learnStyleSignals(
                        twoWordsBack = bt2,
                        previousWord = bp,
                        rawWord = w,
                        atSentenceStart = first && seedPrev == null,
                    )
                    first = false
                    bt2 = bp
                    bp = w.lowercase()
                }
            }
        }

        fun consumeWordTouches(): List<TouchPoint> =
            synchronized(currentWordTouches) {
                val snapshot = currentWordTouches.toList()
                currentWordTouches.clear()
                snapshot
            }

        /**
         * Context-weighted spatial hit-testing: resolves an off-center border tap onto its
         * nearest QWERTY neighbor when the current word prefix strongly supports that
         * continuation over the nominally pressed key.
         */
        fun resolveContextWeightedKey(
            keyLabel: String,
            touchPoint: TouchPoint?,
        ): Pair<String, TouchPoint?> {
            if (touchPoint == null ||
                keyLabel.length != 1 ||
                !keyLabel[0].isLetter() ||
                _fieldKind.value.isSensitive ||
                literalField ||
                !keyboardPreferences.autoCorrectEnabled.value ||
                !predictionEngine.isReadyForTouch() ||
                currentWord.isEmpty() ||
                (abs(touchPoint.normalizedX) < 0.28f && abs(touchPoint.normalizedY) < 0.28f)
            ) {
                return keyLabel to touchPoint
            }

            val typedLower = keyLabel[0].lowercaseChar()
            val (neighborChar, neighborDist) =
                SmartKeyHitbox.nearestNeighborInDirection(
                    typedLower,
                    touchPoint,
                    maxDist = 0.85f,
                ) ?: return keyLabel to touchPoint

            predictionEngine.continuationScoresPair(
                currentWord,
                typedLower,
                neighborChar,
                continuationScoreScratch,
            )
            val typedScore = continuationScoreScratch[0]
            val neighborScore = continuationScoreScratch[1]
            val shouldFlip =
                (typedScore <= 0f && neighborScore > 0f && neighborDist <= 0.82f) ||
                    (
                        typedScore > 0f &&
                            neighborScore >= typedScore * 1.8f &&
                            neighborScore >= 180f &&
                            neighborDist <= 0.72f
                    )
            if (!shouldFlip) {
                return keyLabel to touchPoint
            }

            val resolvedChar =
                if (keyLabel[0].isUpperCase()) neighborChar.uppercaseChar() else neighborChar
            val (adjX, adjY) = SmartKeyHitbox.reprojectTouchOffset(touchPoint, neighborChar)
            return resolvedChar.toString() to
                touchPoint.copy(
                    char = resolvedChar,
                    normalizedX = adjX,
                    normalizedY = adjY,
                )
        }

        fun recordKeystroke() {
            // Counted here rather than inside performKeyPressHaptic so keystrokes are still
            // recorded when down-haptics already fired on pointer-down.
            usageLog.onKeystroke()
            // The same event, counted a second time for the user's own stats. Two recorders
            // rather than one because only one of them exists in a release build.
            typingStats.recordKeystroke()
        }

        fun performKeyPressHaptic() {
            hapticsManager.performKeyPressHaptic()
        }

        fun onKeyPressed(
            char: String,
            touchPoint: TouchPoint? = null,
        ) {
            // Saved because the key that was just pressed may turn out not to be a keystroke
            // at all -- see onKeyRevoked. One level deep is all that is ever needed: only the
            // press still under the finger can be taken back.
            atSentenceStartBeforeKey = atSentenceStart
            // Typing again means the delete was meant. Holding the word past this point would
            // put a word the user has moved on from at the front of the strip.
            backspacedWord = null
            currentWord += char
            currentNumericToken = ""
            if (char.length == 1) {
                synchronized(currentWordTouches) {
                    currentWordTouches.add(touchPoint ?: TouchPoint(char[0], 0f, 0f))
                }
            }
            clearUndoState() // Typing clears undo state
            generation++
            appendTail(char)
            atSentenceStart = capitalAfter(textTail)
            publishAutoCapitalize()
            updateSuggestions()
        }

        /**
         * The letter [onKeyPressed] just committed was not a keystroke after all.
         *
         * Letters now reach the screen when the finger lands rather than when it lifts, which
         * is what removed the dwell-shaped lag from the press-to-letter path. The cost is that
         * two gestures only reveal themselves later: a press that leaves the key is the start
         * of a glide, and one that stays past the long-press window is a hold that commits an
         * alternate instead. Both take the letter back through here.
         *
         * The mirror is un-appended rather than rebuilt, and [atSentenceStart] is restored
         * rather than recomputed, so the state is exactly what it was before the press. The
         * generation still moves: any suggestion lookup dispatched for the letter that is now
         * gone must not be allowed to land.
         *
         * The caller deletes the character from the editor. Nothing is learned or unlearned --
         * a letter that was never a keystroke never reached a word boundary.
         */
        fun onKeyRevoked(char: String) {
            currentWord = currentWord.dropLast(char.length)
            synchronized(currentWordTouches) {
                repeat(char.length.coerceAtMost(currentWordTouches.size)) {
                    if (currentWordTouches.isNotEmpty()) {
                        currentWordTouches.removeAt(currentWordTouches.size - 1)
                    }
                }
            }
            textTail = textTail.dropLast(char.length)
            atSentenceStart = atSentenceStartBeforeKey
            generation++
            publishAutoCapitalize()
            updateSuggestions()
        }

        /**
         * A non-letter character was committed directly (punctuation, digits, symbols).
         *
         * Clears the in-progress word and returns the input token to validate against later,
         * exactly like [onSpacePressed], and for the same reason: it deliberately does **not**
         * learn the word. It used to be paired with a preceding [onWordFinished], which learned
         * whatever had been typed the instant a full stop arrived -- so a misspelling ending in
         * punctuation was committed to the personal dictionary before anything had a chance to
         * decide whether it needed correcting. The caller now makes that call once the
         * correction lookup resolves.
         */
        fun onSymbolCommitted(text: String): Int {
            currentWord = ""
            synchronized(currentWordTouches) {
                currentWordTouches.clear()
            }
            _suggestions.value = emptyList()
            clearUndoState()
            // A terminator opens a sentence only once a space follows it: "google.com", "3.5".
            appendTail(text)
            atSentenceStart = capitalAfter(textTail)
            publishAutoCapitalize()
            val token = ++generation
            if (text.length == 1 && text[0].isDigit()) {
                if (currentNumericToken.length < MAX_NUMERIC_EMOJI_TOKEN_LENGTH) {
                    currentNumericToken += text
                }
                requestEmojiSuggestions(currentNumericToken, token)
            } else {
                currentNumericToken = ""
                _emojiSuggestions.value = emptyList()
            }
            return token
        }

        /**
         * How many characters this backspace should remove.
         *
         * Normally 1, meaning an ordinary single-character delete. Immediately after a glide
         * it is the whole committed word plus the space the glide wrote, so one gesture is
         * undone by one press -- a glide put the word there in a single movement and taking
         * it back letter by letter is eight presses to undo one.
         *
         * The count is returned rather than issued here because a ViewModel holds no
         * controller. A caller seeing 1 must still go through `sendDelete`, which sizes the
         * delete against the text itself so a surrogate pair does not lose half of itself.
         *
         * [textBeforeCursor] is the editor's text as it stands **before** this delete lands,
         * with the characters about to be removed still present -- the same shape
         * [onEditorContextChanged] takes, and read by the caller for the same reason.
         *
         * Roadmap 4G.7: every branch below used to guess `atSentenceStart` from [currentWord],
         * a local mirror that is always empty straight after punctuation was committed. So
         * deleting *any* punctuation mark read as landing on a sentence start, and the next
         * letter capitalized mid-word. Whether the caret ends up at a boundary is a property
         * of the text, and only the editor knows it.
         *
         * Defaults to `""` for callers with no editor to read. An empty field is where a
         * sentence starts -- exactly what all three branches used to hard-code, so a caller
         * that only wants the returned count is unaffected.
         */
        internal fun canDeleteLocally(): Boolean =
            lastGlideCommit == null &&
                undoCoordinator.current() == null &&
                currentWord.isNotEmpty() &&
                textTail.isNotEmpty()

        internal fun localLastTwoChars(): String = textTail.takeLast(2)

        internal fun onDeleteLocal(deleteLen: Int) {
            usageLog.onBackspace()
            typingStats.recordBackspace()
            generation++
            if (backspacedWord == null && !_fieldKind.value.isSensitive) {
                backspacedWord = currentWord
            }
            currentWord = currentWord.dropLast(deleteLen)
            synchronized(currentWordTouches) {
                repeat(deleteLen.coerceAtMost(currentWordTouches.size)) {
                    if (currentWordTouches.isNotEmpty()) {
                        currentWordTouches.removeAt(currentWordTouches.size - 1)
                    }
                }
            }
            textTail = textTail.dropLast(deleteLen)
            atSentenceStart = capitalAfter(textTail)
            publishAutoCapitalize()
            updateSuggestions()
        }

        fun onDelete(textBeforeCursor: String = ""): Int {
            usageLog.onBackspace()
            typingStats.recordBackspace()
            // Read before the token moves. `consumeGlideCommit` is valid only while the
            // generation still matches the one the glide committed under, so bumping first
            // would make this return null every time -- and the whole feature silently
            // degrade to an ordinary backspace with nothing looking broken.
            val glided = consumeGlideCommit()
            generation++
            if (glided != null) {
                currentNumericToken = ""
                val remaining = textBeforeCursor.dropLast(glided.length + 1)
                val prior = if (textBeforeCursor.isNotEmpty()) precedingWord(remaining) else null
                predictionEngine.revertGlideWord(glided)
                predictionEngine.personalLearningEngine.onWordReverted(prior, glided)
                // A glide clears currentWord and commits its own trailing space, so there is
                // no partial word here to fall through to. Whether the word being undone sat
                // at a sentence start is a property of the text in front of it, not of the
                // glide -- so drop the word and its trailing space and ask about the rest.
                if (textBeforeCursor.isNotEmpty()) {
                    currentWord = wordUnderCaret(remaining)
                    previousWord = prior
                } else {
                    previousWord = null
                }
                setTail(remaining)
                atSentenceStart = capitalAfter(remaining)
                publishAutoCapitalize()
                // One press removed a whole word, so one tap has to be able to put it back.
                backspacedWord = glided
                _suggestions.value = listOf(glided)
                return glided.length + 1
            }
            if (currentWord.isNotEmpty()) {
                currentNumericToken = ""
                // The first backspace of a run is the only moment the whole word is still
                // known. Later presses must not overwrite it with the shrinking remainder.
                // Never in a sensitive field: the strip would show the deleted password.
                if (backspacedWord == null && !_fieldKind.value.isSensitive) {
                    backspacedWord = currentWord
                }
                val remaining =
                    if (textBeforeCursor.isNotEmpty()) {
                        val deleteLen =
                            backspaceLengthFor(textBeforeCursor.takeLast(2)).coerceAtLeast(1)
                        textBeforeCursor.dropLast(deleteLen)
                    } else {
                        ""
                    }
                currentWord =
                    if (textBeforeCursor.isNotEmpty()) {
                        previousWord = precedingWord(remaining)
                        wordUnderCaret(remaining)
                    } else {
                        currentWord.dropLast(1)
                    }
                synchronized(currentWordTouches) {
                    if (currentWordTouches.isNotEmpty()) {
                        currentWordTouches.removeAt(currentWordTouches.size - 1)
                    }
                }
                // Deleting back to nothing puts the caret where a sentence would start again,
                // so capitalization has to come back with it. Forcing this false
                // unconditionally meant clearing a message and retyping it produced a
                // lower-case first letter every time -- but an empty mirror is not the same
                // fact as an empty field, which is what asking the text settles.
                setTail(remaining)
                atSentenceStart = capitalAfter(remaining)
                publishAutoCapitalize()
                if (currentWord.isEmpty()) {
                    if (clipChip.value != null) {
                        // When a clip chip is visible and the user deletes back to empty, let the
                        // clip chip reclaim full strip width rather than holding a stale/restored word.
                        backspacedWord = null
                        if (previousWord == null || pastSentenceEnd()) {
                            _suggestions.value = emptyList()
                            _emojiSuggestions.value = emptyList()
                        } else {
                            updateSuggestions()
                        }
                    } else {
                        // Nothing left to predict from, so the strip would otherwise be empty.
                        // While the word was still shrinking the ordinary prefix suggestions cover
                        // this already -- "hello" is among the completions of "hell".
                        _suggestions.value = listOfNotNull(backspacedWord)
                        _emojiSuggestions.value = emptyList()
                    }
                } else {
                    updateSuggestions()
                }
                return 1
            }
            // The mirror was already empty going in; the common case is straight after
            // a space or punctuation committed and cleared it. If the editor text is known,
            // re-derive the surviving word under the caret and its preceding context so
            // backspacing into a word or after a symbol keeps the prefix intact.
            val deleteLen =
                if (textBeforeCursor.isNotEmpty()) {
                    backspaceLengthFor(textBeforeCursor.takeLast(2)).coerceAtLeast(1)
                } else {
                    1
                }
            val remaining = textBeforeCursor.dropLast(deleteLen)
            if (textBeforeCursor.isNotEmpty()) {
                currentWord = wordUnderCaret(remaining)
                currentNumericToken =
                    if (currentWord.isEmpty()) numericTokenUnderCaret(remaining) else ""
                previousWord = precedingWord(remaining)
            } else if (currentNumericToken.isNotEmpty()) {
                currentNumericToken = currentNumericToken.dropLast(1)
            }
            setTail(remaining)
            atSentenceStart = capitalAfter(remaining)
            publishAutoCapitalize()
            if (currentWord.isNotEmpty()) {
                updateSuggestions()
            } else if (currentNumericToken.isNotEmpty()) {
                _suggestions.value = emptyList()
                _emojiSuggestions.value = emptyList()
                requestEmojiSuggestions(currentNumericToken, generation)
            } else if (previousWord == null || pastSentenceEnd()) {
                _suggestions.value = emptyList()
                _emojiSuggestions.value = emptyList()
            } else {
                updateSuggestions()
            }
            return 1
        }

        /**
         * Clears the in-progress word for a space press and returns the input token to
         * validate against later. Deliberately does NOT learn the word: the caller
         * decides that once the async autocorrect check resolves.
         */
        fun onSpacePressed(): Int {
            backspacedWord = null
            currentWord = ""
            currentNumericToken = ""
            _suggestions.value = emptyList()
            _emojiSuggestions.value = emptyList()
            _undoState.value =
                undoCoordinator.extendSuffixOnSpace(::endsAWord)?.toUndoAction()
            // The space is what turns "Hello." into a sentence start, and "John" into a word
            // start in a name field. It must never simply clear the flag: that was once why
            // the letter after a full stop was never capitalized.
            appendTail(" ")
            atSentenceStart = capitalAfter(textTail)
            publishAutoCapitalize()
            return ++generation
        }

        /**
         * A new sentence begins: the message was sent, or a newline was inserted.
         *
         * Distinct from [onWordFinished], which only ends a word. Enter both commits and
         * starts fresh, and without this the shift state carried over from the message just
         * sent into the one being started.
         *
         * Returns the new generation token, so a correction dispatched afterwards can check it
         * is still the current one before rewriting anything.
         */
        fun onSentenceStarted(): Int {
            currentWord = ""
            currentNumericToken = ""
            synchronized(currentWordTouches) {
                currentWordTouches.clear()
            }
            // The last word of the previous sentence does not predict the first word of the
            // next one -- a bigram across a full stop is two unrelated words that happened to
            // be adjacent, which is exactly the pairing the corpus counts and the user did not
            // mean.
            twoWordsBack = null
            previousWord = null
            _suggestions.value = emptyList()
            _emojiSuggestions.value = emptyList()
            clearUndoState()
            // A new line, or a double-space full stop: either way nothing before it matters.
            textTail = ""
            atSentenceStart = true
            publishAutoCapitalize()
            return ++generation
        }

        /**
         * Refreshes strip suggestions (next-word predictions when no word is in progress),
         * e.g. after Space following a comma or closing bracket.
         */
        fun refreshSuggestions() {
            updateSuggestions()
        }

        /**
         * Updates transient in-memory next-word context when the host editor declined
         * `getTextBeforeCursor` (returning `null`). Deliberately performs NO dictionary write
         * and NO destructive rewrite -- read-only next-word suggestions only.
         */
        fun onUnansweredEditorWordEnded(localWord: String) {
            currentWord = ""
            if (_fieldKind.value.isSensitive || literalField || localWord.isBlank()) {
                updateSuggestions()
                return
            }
            twoWordsBack = previousWord
            previousWord = localWord.lowercase()
            updateSuggestions()
        }

        /**
         * Learns a word the user kept as-is (no correction applied).
         *
         * [offerCorrections] is true only when a space ended the word, because only then does
         * the text end in exactly "word " -- the span a tapped offer replaces.
         *
         * [precomputedOffers], when non-null, carries the declined spelling offers already
         * evaluated by [evaluateBoundaryWord] on the same Space press, avoiding a second JNI
         * decode call and ensuring valid words proceed straight to next-word prediction.
         */
        fun onWordAccepted(
            word: String,
            offerCorrections: Boolean = false,
            touchesSnapshot: List<TouchPoint>? = null,
            updateContext: Boolean = true,
            precomputedOffers: List<String>? = null,
        ) {
            if (word.isNotBlank()) {
                val touches = touchesSnapshot ?: consumeWordTouches()
                if (touches.isNotEmpty()) {
                    if (!_fieldKind.value.isSensitive &&
                        !literalField &&
                        !incognitoState.active.value &&
                        isBiomechanicalLearningEnabled()
                    ) {
                        SmartKeyHitbox.adaptWord(touches)
                        predictionEngine.saveBloomTapProfileAsync()
                    }
                }
                val priorWordBeforeLearn = previousWord
                learn(word, updateContext = updateContext)
                if (offerCorrections && !_fieldKind.value.isSensitive && !literalField) {
                    if (precomputedOffers != null) {
                        applyOffersOrPredict(word, priorWordBeforeLearn, precomputedOffers)
                    } else {
                        offerCorrectionsOrPredict(word, priorWordBeforeLearn)
                    }
                    return
                }
                if (updateContext) {
                    updateSuggestions()
                }
            } else if (touchesSnapshot == null) {
                synchronized(currentWordTouches) {
                    currentWordTouches.clear()
                }
            }
        }

        private fun applyOffersOrPredict(
            word: String,
            priorWord: String?,
            offers: List<String>,
        ) {
            if (offers.isEmpty()) {
                clearOfferedCorrections()
                updateSuggestions()
                return
            }
            _suggestions.value = offers.take(MAX_STRIP_SUGGESTIONS)
            lastOfferedWord = word
            lastOfferedWordForOverride = word
            lastOfferedCorrections = offers
            lastOfferedPriorWord = priorWord
            lastOfferedGeneration = generation
        }

        /**
         * Puts the corrections autocorrect declined for [word] in the strip, or the ordinary
         * next-word predictions when there are none.
         *
         * Uses [DecodeMode.TAP] + [AutoCorrectPolicy] (never [DecodeMode.COMPLETION], which
         * returns prefix extensions of already-finished valid words and blocks next-word
         * prediction).
         */
        private fun offerCorrectionsOrPredict(
            word: String,
            priorWord: String?,
        ) {
            val token = generation
            viewModelScope.launch {
                val offers =
                    if (isNativeDecoderActive()) {
                        val req =
                            DecodeRequest(
                                sessionId = _inputSession.value,
                                generation = token,
                                mode = DecodeMode.TAP,
                                typedText = word,
                                context =
                                    ContextSequence(
                                        previousWord = priorWord,
                                        twoWordsBack = twoWordsBack,
                                        atSentenceStart = atSentenceStart,
                                    ),
                                privacyMode = effectivePrivacyMode(),
                                options =
                                    DecodeOptions(
                                        maxCandidates = MAX_STRIP_SUGGESTIONS,
                                        autoCorrectEnabled = true,
                                        localeTag = _englishVariant.value.tag,
                                    ),
                            )
                        val resp = decodeCoordinator.decode(req)
                        if (!resp.metadata.degraded && !resp.metadata.usedFallback) {
                            when (
                                val decision =
                                    evaluateAutoCorrectPolicy(
                                        response = resp,
                                        typedText = word,
                                        isRevertedVerbatim =
                                            predictionEngine.isReverted(word.lowercase()),
                                    )
                            ) {
                                is PolicyDecision.OfferInStrip ->
                                    decision.candidates
                                        .map { it.replacementText }
                                        .filter { !it.equals(word, ignoreCase = true) }
                                else -> emptyList()
                            }
                        } else {
                            predictionEngine.getCorrectionOffers(word)
                        }
                    } else {
                        predictionEngine.getCorrectionOffers(word)
                    }
                if (token != generation || _fieldKind.value.isSensitive || literalField) {
                    return@launch
                }
                applyOffersOrPredict(word, priorWord, offers)
            }
        }

        private var lastOfferedWord: String? = null
        private var lastOfferedWordForOverride: String? = null
        private var lastOfferedCorrections: List<String> = emptyList()
        private var lastOfferedPriorWord: String? = null
        private var lastOfferedGeneration = -1

        /**
         * The word the strip is currently offering corrections for, if the text has not moved
         * since. Same contract as [consumeGlideCommit]: the caller replaces "word " with the
         * tapped offer, and any edit in between invalidates it through the generation token.
         *
         * Deliberately separate from the glide state. A backspace straight after a glide
         * removes the whole word, because one gesture put it there; a backspace after a typed
         * word that merely has offers showing must stay an ordinary one-character delete.
         */
        fun consumeOfferedWord(): String? {
            val word = lastOfferedWord ?: return null
            lastOfferedWord = null
            if (lastOfferedGeneration != generation) {
                clearOfferedCorrections()
                return null
            }
            return word
        }

        /**
         * Single-pass word-boundary evaluation returning both an optional auto-commit replacement
         * and any declined spelling offers, eliminating a second decode on Space.
         */
        suspend fun evaluateBoundaryWord(
            word: String,
            startsClause: Boolean = false,
            touchesSnapshot: List<TouchPoint>? = null,
        ): BoundaryDecodeOutcome {
            if (_fieldKind.value.isSensitive || literalField || word.isBlank()) {
                return BoundaryDecodeOutcome()
            }
            if (!keyboardPreferences.autoCorrectEnabled.value) {
                return BoundaryDecodeOutcome()
            }
            val touches =
                touchesSnapshot ?: synchronized(currentWordTouches) { currentWordTouches.toList() }
            if (isNativeDecoderActive()) {
                val req =
                    DecodeRequest(
                        sessionId = _inputSession.value,
                        generation = generation,
                        mode = DecodeMode.TAP,
                        typedText = word,
                        context =
                            ContextSequence(
                                previousWord = previousWord,
                                twoWordsBack = twoWordsBack,
                                textBeforeCaret = textTail.ifEmpty { null },
                                atSentenceStart = atSentenceStart,
                            ),
                        inputHistory =
                            DecodeInputHistory(
                                taps = emptyList(),
                                rawTouches = touches,
                            ),
                        privacyMode = effectivePrivacyMode(),
                        options =
                            DecodeOptions(
                                maxCandidates = 3,
                                autoCorrectEnabled = true,
                                startsClause = startsClause,
                                adaptiveThresholdOffset =
                                    predictionEngine.adaptiveThresholdOffset(),
                                localeTag = _englishVariant.value.tag,
                            ),
                    )
                val resp = decodeCoordinator.decode(req)
                if (!resp.metadata.degraded && !resp.metadata.usedFallback) {
                    val decision =
                        evaluateAutoCorrectPolicy(
                            response = resp,
                            typedText = word,
                            isRevertedVerbatim = predictionEngine.isReverted(word.lowercase()),
                        )
                    return when (decision) {
                        is PolicyDecision.AutoCommit ->
                            BoundaryDecodeOutcome(autoCommit = decision.candidate.replacementText)
                        is PolicyDecision.OfferInStrip ->
                            BoundaryDecodeOutcome(
                                declinedOffers =
                                    decision.candidates
                                        .map { it.replacementText }
                                        .filter { !it.equals(word, ignoreCase = true) },
                            )
                        else -> BoundaryDecodeOutcome()
                    }
                }
            }
            if (noAutoCommitField) {
                return BoundaryDecodeOutcome(
                    declinedOffers = predictionEngine.getCorrectionOffers(word),
                )
            }
            val corrected =
                predictionEngine.getAutoCorrection(
                    word,
                    previousWord,
                    startsClause,
                    touches,
                    twoWordsBack,
                )
            return if (corrected != null) {
                BoundaryDecodeOutcome(autoCommit = corrected)
            } else {
                BoundaryDecodeOutcome(
                    declinedOffers = predictionEngine.getCorrectionOffers(word),
                )
            }
        }

        /**
         * Autocorrect lookup against an explicit word, so it cannot race [currentWord].
         * [startsClause] is read from the editor by the caller; see `startsClause`.
         */
        suspend fun getAutoCorrectionFor(
            word: String,
            startsClause: Boolean = false,
            touchesSnapshot: List<TouchPoint>? = null,
        ): String? = evaluateBoundaryWord(word, startsClause, touchesSnapshot).autoCommit

        fun onAutoCorrected(
            original: String,
            corrected: String,
            suffix: String = " ",
            touchesSnapshot: List<TouchPoint>? = null,
        ) {
            usageLog.onAutocorrectAccepted()
            typingStats.recordAutocorrectAccepted()
            val touches =
                if (touchesSnapshot != null) {
                    synchronized(currentWordTouches) {
                        currentWordTouches.clear()
                    }
                    touchesSnapshot
                } else {
                    consumeWordTouches()
                }
            recordUndoState(
                original = original,
                corrected = corrected,
                priorWord = previousWord,
                suffix = suffix,
            )
            currentWord = ""
            currentNumericToken = ""
            _suggestions.value = emptyList()
            _emojiSuggestions.value = emptyList()
            if (!incognitoState.active.value) {
                val learnSpatial =
                    !_fieldKind.value.isSensitive &&
                        isBiomechanicalLearningEnabled()
                predictionEngine.recordAutoCorrectAccepted(
                    touches = touches,
                    targetWord = corrected,
                    learnSpatial = learnSpatial,
                )
            }
            learn(corrected)
            updateSuggestions()
        }

        /**
         * The undo chip put [original] back.
         *
         * Undoing a correction is the user saying the word is real, so it is kept: see
         * [PredictionEngine.keepWord]. Without this the correction learned the replacement and
         * nothing learned the original, so undoing "zorbly" -> "only" taught the dictionary
         * "only" and the same correction fired again on the next "zorbly" (roadmap 4R.3).
         */
        fun onUndoApplied(original: String) {
            usageLog.onAutocorrectUndone()
            typingStats.recordAutocorrectUndone()
            val undoneAction = consumeUndoState()
            if (undoneAction != null) {
                if (!incognitoState.active.value) {
                    predictionEngine.recordAutoCorrectReverted(original)
                    onAutocorrectRevertedHook?.invoke(
                        original,
                        undoneAction.corrected,
                        undoneAction.priorWord,
                    )
                } else {
                    predictionEngine.recordRevert(original)
                }
                revertLearnedWords(undoneAction.priorWord, undoneAction.corrected)
            }
            keep(original)
            previousWord = original.lowercase()
            updateSuggestions()
        }

        /**
         * The correction a backspace pressed now should take back, or null for an ordinary
         * delete.
         *
         * Only straight after the correction, while the text still ends in exactly what the
         * trigger wrote (`corrected + suffix`). Anything typed, deleted or moved since clears the
         * undo state or changes that ending, so a later backspace is never mistaken for one.
         */
        fun autocorrectToRevert(textBeforeCursor: String): UndoAction? =
            undoCoordinator.pendingToRevert(textBeforeCursor)?.toUndoAction()

        /**
         * A backspace took back a correction: the caller replaced `corrected + suffix` with
         * [original], with the caret at the end of it, so the user can keep editing the word they
         * typed.
         *
         * Kept, like an undo from the chip, so pressing space again does not re-apply the same
         * correction. The word under the caret is [original] again, and the strip follows it.
         */
        fun onAutocorrectReverted(original: String) {
            usageLog.onBackspace()
            typingStats.recordBackspace()
            usageLog.onAutocorrectUndone()
            typingStats.recordAutocorrectUndone()
            val undoneAction = consumeUndoState()
            backspacedWord = null
            currentWord = original
            currentNumericToken = ""
            if (undoneAction != null) {
                previousWord = undoneAction.priorWord
            }
            synchronized(currentWordTouches) {
                currentWordTouches.clear()
            }
            generation++
            // The correction and its trailing space/punctuation are gone; the typed word is back.
            val updatedTail =
                when {
                    undoneAction == null -> textTail.trimEnd(' ')
                    textTail.endsWith(undoneAction.corrected + undoneAction.suffix) ->
                        textTail.dropLast(
                            undoneAction.corrected.length + undoneAction.suffix.length,
                        ) + original
                    textTail.endsWith(undoneAction.original + undoneAction.suffix) ->
                        textTail.dropLast(
                            undoneAction.original.length + undoneAction.suffix.length,
                        ) + original
                    textTail.endsWith(undoneAction.suffix) ->
                        textTail.dropLast(undoneAction.suffix.length)
                    else -> textTail.trimEnd(' ')
                }
            setTail(updatedTail)
            atSentenceStart = capitalAfter(textTail)
            publishAutoCapitalize()
            if (!incognitoState.active.value) {
                predictionEngine.recordAutoCorrectReverted(original)
                if (undoneAction != null) {
                    onAutocorrectRevertedHook?.invoke(
                        original,
                        undoneAction.corrected,
                        undoneAction.priorWord,
                    )
                }
            } else {
                predictionEngine.recordRevert(original)
            }
            if (undoneAction != null) {
                revertLearnedWords(undoneAction.priorWord, undoneAction.corrected)
            }
            keep(original)
            updateSuggestions()
        }

        private fun revertLearnedWords(
            priorWord: String?,
            corrected: String,
        ) {
            if (!corrected.contains(' ')) {
                predictionEngine.personalLearningEngine.onWordReverted(priorWord, corrected)
                return
            }
            val parts = corrected.trim().split(' ').filter { it.isNotBlank() }
            var prev = priorWord
            for (part in parts) {
                predictionEngine.personalLearningEngine.onWordReverted(prev, part)
                prev = part.lowercase()
            }
        }

        /** [PredictionEngine.keepWord] behind the same incognito gate as [learn]. */
        private fun keep(word: String) {
            if (word.isBlank() || incognitoState.active.value) return
            viewModelScope.launch {
                predictionEngine.keepWord(word)
            }
        }

        /**
         * Ends the current word and learns [word].
         *
         * [word] is a parameter rather than [currentWord] on purpose, and this is the root fix
         * for a defect found on device: typing `qwxzj` into a `TYPE_CLASS_PHONE` field left
         * the field **empty** -- the editor's own input filter dropped every letter -- and put
         * `qwxzj` in the personal dictionary. Nothing had gone wrong with the keyboard; it had
         * simply learned its own running buffer rather than the text that exists.
         *
         * That buffer is a local mirror, built by appending on each key press because reading
         * the editor per keystroke would be a blocking IPC. Destructive edits were already
         * taught not to trust it -- the suggestion strip sizes its replacement with
         * `currentWordSpan(controller)`, which re-reads the field. Learning was the other half
         * of the same gap. Every caller now derives the word from the editor with
         * `currentWordText(controller)`, so the mirror is no longer an input to learning at
         * all: a field that rejects a character cannot teach it.
         */
        fun onWordFinished(word: String) {
            currentWord = ""
            currentNumericToken = ""
            _suggestions.value = emptyList()
            _emojiSuggestions.value = emptyList()
            if (word.isNotBlank()) {
                learn(word)
            }
        }

        /**
         * Drops the in-progress word without learning it.
         *
         * Distinct from [onWordFinished], and the distinction is the whole point. A word is
         * only evidence of how the user writes if they finished writing it; a half-typed one
         * that the caret then moved away from is not. The space-bar scrub called
         * [onWordFinished] on *every step* of the drag, so scrubbing out of the middle of a
         * word taught the personal dictionary the fragment under the caret at that moment.
         * Those fragments then compete in suggestions, and once one has been seen twice
         * `PredictionEngine` treats it as deliberate and permanently refuses to autocorrect it
         * -- so the damage accumulates silently and outlives the gesture that caused it.
         */
        fun onWordAbandoned() {
            currentWord = ""
            currentNumericToken = ""
            synchronized(currentWordTouches) {
                currentWordTouches.clear()
            }
            _suggestions.value = emptyList()
            _emojiSuggestions.value = emptyList()
        }

        /**
         * Synchronizes word context after a word-wise backspace delete without learning.
         */
        fun onWordDeleted(remainingTextBeforeCursor: String) {
            currentWord = wordUnderCaret(remainingTextBeforeCursor)
            currentNumericToken =
                if (currentWord.isEmpty()) {
                    numericTokenUnderCaret(remainingTextBeforeCursor)
                } else {
                    ""
                }
            previousWord = precedingWord(remainingTextBeforeCursor)
            synchronized(currentWordTouches) {
                currentWordTouches.clear()
            }
            backspacedWord = null
            clearUndoState()
            generation++
            setTail(remainingTextBeforeCursor)
            atSentenceStart = capitalAfter(remainingTextBeforeCursor)
            publishAutoCapitalize()
            updateSuggestions()
        }

        /**
         * Re-derives the word under the caret from what the editor actually contains.
         *
         * Called only when something other than this keyboard changed the text or moved the
         * caret -- see `StickyKeysIME.onUpdateSelection`, which uses a predicted caret to tell
         * the two apart so that this never runs on the keystroke path.
         *
         * [currentWord] is otherwise a local mirror built by appending on each key press, which
         * is correct exactly while this keyboard is the only editor. After a caret tap, a
         * paste, or a selection replaced by the host, it describes text that is no longer
         * there, and the suggestion strip sizes a deletion from its length.
         */
        fun onEditorContextChanged(textBeforeCursor: String?) {
            if (textBeforeCursor == null) {
                // The host did not answer (a busy WebView times reads out). That says nothing
                // about where the caret is, so capitalization keeps what it had; reading it as
                // an empty field armed shift in the middle of a sentence. The word is unknown.
                currentWord = ""
                currentNumericToken = ""
                twoWordsBack = null
                previousWord = null
                generation++
                clearUndoState()
                updateSuggestions()
                return
            }
            currentWord = wordUnderCaret(textBeforeCursor)
            currentNumericToken =
                if (currentWord.isEmpty()) numericTokenUnderCaret(textBeforeCursor) else ""
            // Re-derived from the editor for the same reason [currentWord] is: after a caret
            // tap or a paste, whatever this keyboard last learned describes a sentence the
            // caret is no longer in, and ranking the next word off it is worse than having no
            // context at all.
            previousWord = precedingWord(textBeforeCursor)
            twoWordsBack = twoWordsBackOf(textBeforeCursor)
            // Anything in flight was computed against text that has since moved.
            generation++
            clearUndoState()
            // Capitalization comes from the same source rather than being left at whatever the
            // last keystroke decided: a caret moved into the middle of a sentence must not
            // leave the board latched to upper case.
            setTail(textBeforeCursor)
            atSentenceStart = capitalAfter(textBeforeCursor)
            publishAutoCapitalize()
            updateSuggestions()
        }

        fun onSuggestionSelected(suggestion: String) {
            val pendingUndo = undoCoordinator.current()
            val offersStillCurrent = lastOfferedGeneration == generation
            val pendingOffers = lastOfferedCorrections
            val offeredWord = lastOfferedWordForOverride
            val offeredPriorWord = lastOfferedPriorWord
            clearOfferedCorrections()
            val consumedGlide = lastConsumedGlide
            lastConsumedGlide = null
            if (pendingUndo != null &&
                suggestion.equals(pendingUndo.original, ignoreCase = true) &&
                !suggestion.equals(pendingUndo.corrected, ignoreCase = true)
            ) {
                notifyVerbatimOverride(suggestion, pendingUndo.corrected, pendingUndo.priorWord)
            } else if (offersStillCurrent && pendingOffers.isNotEmpty() && offeredWord != null) {
                val rejectedOffer =
                    pendingOffers.firstOrNull { !it.equals(suggestion, ignoreCase = true) }
                if (rejectedOffer != null &&
                    suggestion.equals(offeredWord, ignoreCase = true)
                ) {
                    notifyVerbatimOverride(suggestion, rejectedOffer, offeredPriorWord)
                }
            }
            if (consumedGlide != null) {
                val (wrongWord, stroke) = consumedGlide
                val trajectory =
                    stroke?.bloomTrajectory ?: stroke?.let { PendingGlideStore.trajectoryFor(it) }
                if (stroke != null &&
                    trajectory != null &&
                    stroke.keyCentroids.isNotEmpty() &&
                    !_fieldKind.value.isSensitive &&
                    !literalField &&
                    isBiomechanicalLearningEnabled()
                ) {
                    predictionEngine.correctGlideLearning(
                        wrongWord = wrongWord,
                        chosenWord = suggestion,
                        trajectory = trajectory,
                        keyCentroids = { c -> stroke.keyCentroids[c.lowercaseChar()] },
                        isSensitive = false,
                    )
                }
            }
            currentWord = ""
            currentNumericToken = ""
            _suggestions.value = emptyList()
            _emojiSuggestions.value = emptyList()
            // The tap replaced the word under the caret with the suggestion and a space, so it
            // ends a word the way the space bar does: a shift still armed from a sentence start
            // would otherwise capitalize the word after it.
            setTail(textTail.dropLastWhile { !it.isWhitespace() } + suggestion + " ")
            atSentenceStart = capitalAfter(textTail)
            publishAutoCapitalize()
            learn(suggestion)
            // The tap wrote the word and its trailing space, so the caret is where it would be
            // after a space bar press and the strip should say the same thing it would there.
            // Without this, taking a suggestion left the strip permanently blank until the next
            // keystroke -- which reads as the tap having broken something.
            updateSuggestions()
        }

        /**
         * Handles an explicit tap on an emoji suggestion chip in the suggestion strip.
         *
         * Emojis are strictly opt-in via tap and never auto-committed on Spacebar.
         */
        fun onEmojiSuggestionSelected(glyph: String) {
            if (glyph.isBlank()) return
            val replacedWord = currentWord
            clearOfferedCorrections()
            lastConsumedGlide = null
            currentWord = ""
            currentNumericToken = ""
            _suggestions.value = emptyList()
            _emojiSuggestions.value = emptyList()
            if (!incognitoState.active.value && !_fieldKind.value.isSensitive) {
                keyboardPreferences.recordEmojiUse(glyph, freezeOrder = false)
            }
            if (replacedWord.isNotBlank() &&
                !incognitoState.active.value &&
                !_fieldKind.value.isSensitive &&
                !literalField
            ) {
                viewModelScope.launch {
                    predictionEngine.learnEmojiAffinity(replacedWord, glyph)
                }
            }
            setTail(textTail.dropLastWhile { !it.isWhitespace() } + glyph + " ")
            atSentenceStart = capitalAfter(textTail)
            publishAutoCapitalize()
            updateSuggestions()
        }

        /**
         * The keyboard's running copy of the word being typed. **Never use this for learning
         * or for sizing a destructive edit** -- see [onWordFinished]. It exists so suggestions
         * can be looked up without an IPC per keystroke, and it is correct only while this
         * keyboard is the sole editor.
         */
        fun getCurrentWord(): String = currentWord

        private fun updateSuggestions() {
            // A secret is never looked up and never displayed. Note this is a *read* gate, so
            // it cannot be folded into incognito: incognito deliberately suspends writes only,
            // leaving suggestions working, which is right for a field the host merely asked
            // not to learn from and wrong for a password. Drawing dictionary matches for a
            // password prefix in a strip above the keyboard is a shoulder-surfing hazard on
            // its own, before any of it reaches storage.
            if (_fieldKind.value.isSensitive || literalField) {
                suggestionJob?.cancel()
                suggestionJob = null
                emojiSuggestionJob?.cancel()
                emojiSuggestionJob = null
                _suggestions.value = emptyList()
                _emojiSuggestions.value = emptyList()
                return
            }
            // Captured before the lookup is dispatched and re-checked before the result is
            // published. Cancelling the previous job stops concurrent trie/DB walks from
            // piling up when typing faster than suggestions return.
            val token = generation
            val prefix = currentWord
            suggestionJob?.cancel()
            emojiSuggestionJob?.cancel()
            suggestionJob =
                viewModelScope.launch {
                    val results =
                        if (prefix.isBlank()) {
                            // Nothing typed: predict rather than complete. Suppressed at a sentence
                            // boundary, where the previous word is on the far side of a full stop --
                            // the corpus counts that pair because they were adjacent, not because
                            // one follows the other, and it is the same reason `onSentenceStarted`
                            // drops the context outright. Asked of the text, not of the caps flag:
                            // a field without caps flags still has sentences.
                            if (pastSentenceEnd()) {
                                emptyList()
                            } else if (isNativeDecoderActive()) {
                                val resp =
                                    decodeCoordinator.decode(
                                        DecodeRequest(
                                            sessionId = _inputSession.value,
                                            generation = token,
                                            mode = DecodeMode.NEXT_WORD,
                                            typedText = "",
                                            context =
                                                ContextSequence(
                                                    previousWord = previousWord,
                                                    twoWordsBack = twoWordsBack,
                                                    atSentenceStart = atSentenceStart,
                                                ),
                                            privacyMode = effectivePrivacyMode(),
                                            options =
                                                DecodeOptions(
                                                    maxCandidates = MAX_STRIP_SUGGESTIONS,
                                                    localeTag = _englishVariant.value.tag,
                                                ),
                                        ),
                                    )
                                if (!resp.metadata.degraded && !resp.metadata.usedFallback) {
                                    resp.candidates.map { it.text }
                                } else {
                                    predictionEngine.getNextWordSuggestions(
                                        previousWord,
                                        twoWordsBack,
                                    )
                                }
                            } else {
                                predictionEngine.getNextWordSuggestions(previousWord, twoWordsBack)
                            }
                        } else if (isNativeDecoderActive()) {
                            val resp =
                                decodeCoordinator.decode(
                                    DecodeRequest(
                                        sessionId = _inputSession.value,
                                        generation = token,
                                        mode = DecodeMode.COMPLETION,
                                        typedText = prefix,
                                        context =
                                            ContextSequence(
                                                previousWord = previousWord,
                                                twoWordsBack = twoWordsBack,
                                                atSentenceStart = atSentenceStart,
                                            ),
                                        privacyMode = effectivePrivacyMode(),
                                        options =
                                            DecodeOptions(
                                                maxCandidates = MAX_STRIP_SUGGESTIONS,
                                                localeTag = _englishVariant.value.tag,
                                            ),
                                    ),
                                )
                            if (!resp.metadata.degraded && !resp.metadata.usedFallback) {
                                resp.candidates.map { it.text }
                            } else {
                                predictionEngine.getSuggestions(prefix, previousWord)
                            }
                        } else {
                            predictionEngine.getSuggestions(prefix, previousWord)
                        }
                    if (token == generation && !_fieldKind.value.isSensitive && !literalField) {
                        // Publish word suggestions immediately without waiting for emoji engine init.
                        _suggestions.value = results
                    } else if (_fieldKind.value.isSensitive || literalField) {
                        _suggestions.value = emptyList()
                        _emojiSuggestions.value = emptyList()
                    }
                }
            val emojiPrefix = currentWord.ifBlank { currentNumericToken }
            requestEmojiSuggestions(emojiPrefix, token)
        }

        private fun requestEmojiSuggestions(
            prefix: String,
            token: Int,
        ) {
            emojiSuggestionJob?.cancel()
            if (_fieldKind.value.isSensitive || literalField || !isEmojiSuggestionsEnabled()) {
                emojiSuggestionJob = null
                _emojiSuggestions.value = emptyList()
                return
            }
            if (prefix.isNotBlank()) {
                emojiSuggestionJob =
                    viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                        val emojiResults =
                            ensureEmojiSuggestionEngine()
                                ?.suggestFor(prefix, EmojiSuggestionEngine.DEFAULT_LIMIT)
                                .orEmpty()
                        if (token == generation &&
                            !_fieldKind.value.isSensitive &&
                            !literalField &&
                            isEmojiSuggestionsEnabled()
                        ) {
                            _emojiSuggestions.value = emojiResults
                        } else if (_fieldKind.value.isSensitive ||
                            literalField ||
                            !isEmojiSuggestionsEnabled()
                        ) {
                            _emojiSuggestions.value = emptyList()
                        }
                    }
            } else {
                emojiSuggestionJob = null
                _emojiSuggestions.value = emptyList()
            }
        }
    }

/** How many losing glide readings the suggestion strip holds. */
private const val MAX_STRIP_SUGGESTIONS = 3

/** Maximum length of a trailing digit run sent to inline emoji lookup (e.g. "100", "1234"). */
private const val MAX_NUMERIC_EMOJI_TOKEN_LENGTH = 8

/**
 * How much of the text before the caret [TypingViewModel] keeps for capitalization. Enough to
 * see back past `e.g.` or a closing quote; [capsModeAt] never looks further than one word.
 */
private const val CAPS_TAIL_CHARS = 32

/** The caps requests a one-shot shift serves; CAP_CHARACTERS is caps lock's. */
private const val SHIFT_CAPS_FLAGS =
    InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
