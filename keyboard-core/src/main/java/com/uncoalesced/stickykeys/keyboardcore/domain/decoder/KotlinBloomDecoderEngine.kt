// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import com.uncoalesced.stickykeys.keyboardcore.domain.engine.CorrectionDecision
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.Suggestion
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.TouchPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val ENGINE_ID_KOTLIN_BLOOM = "kotlin-bloom"
private const val MAX_DICTIONARY_SCORE = 255f
private const val AUTO_COMMIT_DEFAULT_SCORE = 0.85f
private const val AUTO_COMMIT_DEFAULT_MARGIN = 0.20f
private const val OFFER_BASE_SCORE = 0.35f
private const val OFFER_RANK_STEP = 0.04f
private const val GLIDE_TOP_SCORE = 0.85f
private const val GLIDE_RANK_STEP = 0.12f
private const val NEXT_WORD_TOP_SCORE = 0.70f
private const val NEXT_WORD_RANK_STEP = 0.10f

/**
 * Adapter wrapping [PredictionEngine] behind the engine-agnostic [DecoderEngine] contract.
 *
 * Remains compiled and tested as the runtime fallback engine when native decoding is disabled
 * or unavailable. Reads immutable [DecodeOptions] per request and never mutates global state.
 *
 * Note: [DecodeOptions.maxCandidates], [DecodeOptions.autoCorrectEnabled], and
 * [DecodeOptions.startsClause] are applied directly. [DecodeOptions.adaptiveThresholdOffset],
 * [DecodeOptions.allowContractions], [DecodeOptions.allowSplitRepair],
 * [DecodeOptions.allowEmojiSuggestion], and [DecodeOptions.localeTag] are deferred to the
 * native M4b decoder (the legacy Kotlin engine still reads its own internal settings).
 * [DecodeInputHistory.glideSamples] is likewise deferred; glide requests here use
 * [DecodeInputHistory.legacyStroke].
 */
class KotlinBloomDecoderEngine(
    private val predictionEngine: PredictionEngine,
) : DecoderEngine {
    override val engineId: String = ENGINE_ID_KOTLIN_BLOOM

    override fun isReadyForTouch(): Boolean = predictionEngine.isReadyForTouch()

    override fun isReadyForLiteral(): Boolean = predictionEngine.isReadyForLiteral()

    override suspend fun preemptiveWarm(
        context: ContextSequence,
        firstChar: Char?,
    ) {
        if (!isReadyForTouch()) return
        currentCoroutineContext().ensureActive()
        if (firstChar != null && firstChar.isLetter()) {
            try {
                predictionEngine.getBaseSuggestions(firstChar.lowercaseChar().toString(), 4)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Opportunistic warm-up must never fail a key press.
            }
        }
    }

    override suspend fun warmup(localeTag: String) {
        currentCoroutineContext().ensureActive()
        predictionEngine.initialize()
    }

    override suspend fun decode(request: DecodeRequest): DecodeResponse {
        val startNanos = System.nanoTime()

        if (request.privacyMode == PrivacyMode.SENSITIVE_PASSWORD) {
            return DecodeResponse.empty(
                requestId = request.requestId,
                sessionId = request.sessionId,
                generation = request.generation,
                engineId = engineId,
                elapsedMicros = elapsedMicrosSince(startNanos),
                privacyShortCircuited = true,
            )
        }

        if (request.verbatimMode == VerbatimMode.LITERAL) {
            return DecodeResponse.verbatim(
                text = request.typedText,
                requestId = request.requestId,
                sessionId = request.sessionId,
                generation = request.generation,
                engineId = engineId,
                elapsedMicros = elapsedMicrosSince(startNanos),
            )
        }

        currentCoroutineContext().ensureActive()

        val candidates =
            when (request.mode) {
                DecodeMode.TAP -> decodeTap(request)
                DecodeMode.GLIDE -> decodeGlide(request)
                DecodeMode.COMPLETION -> decodeCompletion(request)
                DecodeMode.NEXT_WORD -> decodeNextWord(request)
            }

        currentCoroutineContext().ensureActive()

        return DecodeResponse(
            candidates = candidates.take(request.options.maxCandidates.coerceAtLeast(1)),
            metadata =
                DecodeMetadata(
                    requestId = request.requestId,
                    sessionId = request.sessionId,
                    generation = request.generation,
                    engineId = engineId,
                    elapsedMicros = elapsedMicrosSince(startNanos),
                ),
        )
    }

    private suspend fun decodeTap(request: DecodeRequest): List<DecodeCandidate> {
        val typed = request.typedText.trim()
        if (typed.isEmpty()) return emptyList()
        val normalized = typed.lowercase()
        val isReverted = predictionEngine.isReverted(normalized)

        if (!request.options.autoCorrectEnabled ||
            request.verbatimMode == VerbatimMode.KEEP_VERBATIM
        ) {
            val completions = decodeCompletion(request)
            return if (completions.isNotEmpty()) {
                completions
            } else {
                listOf(verbatimCandidate(typed, isRejectedVetoed = isReverted))
            }
        }

        val touches = resolveTouches(request.inputHistory)
        val decision =
            predictionEngine.evaluateCorrection(
                typedWord = typed,
                previousWord = request.context.previousWord,
                startsClause = request.options.startsClause,
                touches = touches,
                twoWordsBack = request.context.twoWordsBack,
            )

        return when (decision) {
            is CorrectionDecision.AutoCommit -> {
                val word = decision.word
                val isExact = word == typed
                val isSameWordIgnoreCase = word.equals(typed, ignoreCase = true)
                val isSpaceInferred = word.contains(' ')
                val isAutoCap = isAutoCapitalized(typed, word, request.capitalizationHint)
                val source = classifyCorrectionSource(typed, word, isSpaceInferred)
                val flags =
                    CandidateFlags(
                        isVerbatim = isExact,
                        isExactMatchPromoted = isExact,
                        isKeypressCorrected = !isSameWordIgnoreCase && !isSpaceInferred,
                        isSpaceInferred = isSpaceInferred,
                        isAutoCapitalized = isAutoCap,
                        isRejectedVetoed = isReverted && !isExact,
                    )
                val primary =
                    DecodeCandidate(
                        text = word,
                        displayText = word,
                        replacementText = word,
                        score = AUTO_COMMIT_DEFAULT_SCORE,
                        confidenceMargin = AUTO_COMMIT_DEFAULT_MARGIN,
                        source = source,
                        flags = flags,
                    )
                if (isExact) {
                    listOf(primary)
                } else {
                    listOf(primary, verbatimCandidate(typed, score = 0.65f))
                }
            }
            is CorrectionDecision.Offers -> {
                val offers =
                    decision.offers.mapIndexed { index, offer ->
                        val score =
                            (OFFER_BASE_SCORE - index * OFFER_RANK_STEP).coerceAtLeast(0.10f)
                        DecodeCandidate(
                            text = offer,
                            displayText = offer,
                            replacementText = offer,
                            score = score,
                            confidenceMargin = 0f,
                            source = CandidateSource.BASE_TRIE,
                            flags =
                                CandidateFlags(
                                    isKeypressCorrected = !offer.equals(typed, ignoreCase = true),
                                    isAutoCapitalized =
                                        isAutoCapitalized(typed, offer, request.capitalizationHint),
                                    isRejectedVetoed =
                                        isReverted && !offer.equals(typed, ignoreCase = true),
                                ),
                        )
                    }
                offers + verbatimCandidate(typed, score = 0.40f)
            }
            CorrectionDecision.None -> {
                listOf(
                    DecodeCandidate(
                        text = typed,
                        score = 1f,
                        confidenceMargin = 0f,
                        source = CandidateSource.VERBATIM,
                        flags =
                            CandidateFlags(
                                isVerbatim = true,
                                isExactMatchPromoted = !isReverted,
                                isRejectedVetoed = isReverted,
                            ),
                    ),
                )
            }
        }
    }

    private suspend fun decodeGlide(request: DecodeRequest): List<DecodeCandidate> {
        val stroke = request.inputHistory.legacyStroke ?: return emptyList()
        val words =
            predictionEngine.decodeGlide(
                stroke = stroke,
                previousWord = request.context.previousWord,
                twoWordsBack = request.context.twoWordsBack,
            )
        if (words.isEmpty()) return emptyList()
        return words.mapIndexed { index, word ->
            val score = (GLIDE_TOP_SCORE - index * GLIDE_RANK_STEP).coerceAtLeast(0.15f)
            val nextScore =
                if (index + 1 < words.size) {
                    (GLIDE_TOP_SCORE - (index + 1) * GLIDE_RANK_STEP).coerceAtLeast(0.15f)
                } else {
                    0f
                }
            DecodeCandidate(
                text = word,
                score = score,
                confidenceMargin = (score - nextScore).coerceAtLeast(0f),
                source = CandidateSource.BASE_TRIE,
                flags =
                    CandidateFlags(
                        isAutoCapitalized =
                            request.capitalizationHint != CapitalizationHint.NONE &&
                                word.firstOrNull()?.isUpperCase() == true,
                    ),
                trailingSeparator = " ",
            )
        }
    }

    private suspend fun decodeCompletion(request: DecodeRequest): List<DecodeCandidate> {
        val prefix = request.typedText.trim()
        if (prefix.isEmpty()) return emptyList()
        val scored: List<Suggestion> =
            predictionEngine.getScoredSuggestions(
                prefix = prefix,
                previousWord = request.context.previousWord,
                limit = request.options.maxCandidates.coerceAtLeast(1),
            )
        if (scored.isEmpty()) return emptyList()
        val topRaw = scored.maxOf { it.score }.coerceAtLeast(1f)
        val scale = maxOf(MAX_DICTIONARY_SCORE, topRaw)
        return scored.mapIndexed { index, suggestion ->
            val normalizedScore = (suggestion.score / scale).coerceIn(0f, 1f)
            val nextScore =
                if (index + 1 < scored.size) {
                    (scored[index + 1].score / scale).coerceIn(0f, 1f)
                } else {
                    0f
                }
            val isVerbatim = suggestion.word.equals(prefix, ignoreCase = true)
            DecodeCandidate(
                text = suggestion.word,
                score = normalizedScore,
                confidenceMargin = (normalizedScore - nextScore).coerceAtLeast(0f),
                source =
                    when {
                        suggestion.word.contains('\'') && !prefix.contains('\'') ->
                            CandidateSource.CONTRACTION
                        isVerbatim -> CandidateSource.VERBATIM
                        else -> CandidateSource.BASE_TRIE
                    },
                flags =
                    CandidateFlags(
                        isVerbatim = isVerbatim,
                        isExactMatchPromoted = isVerbatim,
                        isAutoCapitalized =
                            isAutoCapitalized(prefix, suggestion.word, request.capitalizationHint),
                    ),
            )
        }
    }

    private suspend fun decodeNextWord(request: DecodeRequest): List<DecodeCandidate> {
        val followers =
            predictionEngine.getNextWordSuggestions(
                previousWord = request.context.previousWord,
                twoWordsBack = request.context.twoWordsBack,
            )
        if (followers.isEmpty()) return emptyList()
        return followers.mapIndexed { index, word ->
            val score = (NEXT_WORD_TOP_SCORE - index * NEXT_WORD_RANK_STEP).coerceAtLeast(0.15f)
            val nextScore =
                if (index + 1 < followers.size) {
                    (NEXT_WORD_TOP_SCORE - (index + 1) * NEXT_WORD_RANK_STEP).coerceAtLeast(0.15f)
                } else {
                    0f
                }
            DecodeCandidate(
                text = word,
                score = score,
                confidenceMargin = (score - nextScore).coerceAtLeast(0f),
                source = CandidateSource.BASE_TRIE,
            )
        }
    }

    private fun resolveTouches(history: DecodeInputHistory): List<TouchPoint>? {
        if (history.rawTouches.isNotEmpty()) return history.rawTouches
        if (history.taps.isEmpty()) return null
        return history.taps.map { TouchPoint(it.char, it.normalizedX, it.normalizedY) }
    }

    private fun verbatimCandidate(
        text: String,
        score: Float = 1f,
        isRejectedVetoed: Boolean = false,
    ): DecodeCandidate =
        DecodeCandidate(
            text = text,
            score = score,
            confidenceMargin = 0f,
            source = CandidateSource.VERBATIM,
            flags =
                CandidateFlags(
                    isVerbatim = true,
                    isRejectedVetoed = isRejectedVetoed,
                ),
        )

    private fun classifyCorrectionSource(
        typed: String,
        corrected: String,
        isSpaceInferred: Boolean,
    ): CandidateSource =
        when {
            corrected.equals(typed, ignoreCase = true) -> CandidateSource.VERBATIM
            isSpaceInferred -> CandidateSource.SPLIT
            corrected.contains('\'') && !typed.contains('\'') -> CandidateSource.CONTRACTION
            else -> CandidateSource.BASE_TRIE
        }

    private fun isAutoCapitalized(
        typed: String,
        candidate: String,
        hint: CapitalizationHint,
    ): Boolean {
        if (hint == CapitalizationHint.NONE) return false
        val typedFirst = typed.firstOrNull() ?: return false
        val candFirst = candidate.firstOrNull() ?: return false
        return typedFirst.isLowerCase() && candFirst.isUpperCase()
    }

    private fun elapsedMicrosSince(startNanos: Long): Long =
        ((System.nanoTime() - startNanos) / 1_000L).coerceAtLeast(0L)
}
