// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.TouchPoint

/** Decoding mode requested for a single immutable decode pass. */
enum class DecodeMode {
    TAP,
    GLIDE,
    COMPLETION,
    NEXT_WORD,
}

/** Capitalization hint forwarded from the active editor and shift state. */
enum class CapitalizationHint {
    NONE,
    SENTENCE,
    WORD,
    ALL_CAPS,
}

/** Controls whether the decoder may rewrite the typed token. */
enum class VerbatimMode {
    DEFAULT,
    KEEP_VERBATIM,
    LITERAL,
}

/**
 * Privacy classification carried into every decode call.
 *
 * [SENSITIVE_PASSWORD] must short-circuit with zero dictionary reads and zero learning mutations.
 */
enum class PrivacyMode {
    NORMAL,
    INCOGNITO,
    SENSITIVE_PASSWORD,
}

/** Origin of a decoded candidate word. */
enum class CandidateSource {
    BASE_TRIE,
    NAMES_TRIE,
    PERSONAL,
    CONTRACTION,
    SPLIT,
    MERGE,
    VERBATIM,
}

/** Immutable per-request decoder options. Replaces mutable global decoder parameters. */
data class DecodeOptions(
    val maxCandidates: Int = 3,
    val autoCorrectEnabled: Boolean = true,
    val startsClause: Boolean = false,
    val adaptiveThresholdOffset: Float = 0f,
    val allowContractions: Boolean = true,
    val allowSplitRepair: Boolean = true,
    val allowEmojiSuggestion: Boolean = true,
    val localeTag: String = "en_US",
)

/** Immutable surrounding sentence context for a decode request. */
data class ContextSequence(
    val previousWord: String? = null,
    val twoWordsBack: String? = null,
    val textBeforeCaret: String? = null,
    val atSentenceStart: Boolean = false,
)

/** Lightweight tap sample decoupled from Compose/input capture internals. */
data class DecodeTapSample(
    val char: Char,
    val normalizedX: Float,
    val normalizedY: Float,
    val timestampMs: Long = 0L,
)

/** Lightweight glide trajectory sample decoupled from M4b input capture internals. */
data class DecodeGlideSample(
    val x: Float,
    val y: Float,
    val timestampMs: Long = 0L,
    val keyChar: Char? = null,
)

/**
 * Immutable input history attached to a [DecodeRequest].
 *
 * Uses lightweight tap/glide representations so M2 stays decoupled from M4b touch capture types.
 */
data class DecodeInputHistory(
    val taps: List<DecodeTapSample> = emptyList(),
    val glideSamples: List<DecodeGlideSample> = emptyList(),
    val legacyStroke: GlideStroke? = null,
    val rawTouches: List<TouchPoint> = emptyList(),
)

/** Immutable input contract passed to a [DecoderEngine] implementation. */
data class DecodeRequest(
    val requestId: Long = 0L,
    val sessionId: Int = 0,
    val generation: Int = 0,
    val mode: DecodeMode,
    val typedText: String = "",
    val context: ContextSequence = ContextSequence(),
    val inputHistory: DecodeInputHistory = DecodeInputHistory(),
    val capitalizationHint: CapitalizationHint = CapitalizationHint.NONE,
    val verbatimMode: VerbatimMode = VerbatimMode.DEFAULT,
    val privacyMode: PrivacyMode = PrivacyMode.NORMAL,
    val options: DecodeOptions = DecodeOptions(),
)
