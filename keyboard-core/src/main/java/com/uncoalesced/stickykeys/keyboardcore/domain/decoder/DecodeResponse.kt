// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

/** Behavioral flags attached to a [DecodeCandidate] for downstream policy evaluation. */
data class CandidateFlags(
    val isVerbatim: Boolean = false,
    val isExactMatchPromoted: Boolean = false,
    val isKeypressCorrected: Boolean = false,
    val isSpaceInferred: Boolean = false,
    val isAutoCapitalized: Boolean = false,
    val isRejectedVetoed: Boolean = false,
)

/**
 * Engine-agnostic scored candidate returned by a [DecoderEngine].
 *
 * Higher [score] values indicate stronger candidates on a normalized scale. [confidenceMargin]
 * captures the score gap over the runner-up or verbatim baseline.
 */
data class DecodeCandidate(
    val text: String,
    val displayText: String = text,
    val replacementText: String = text,
    val score: Float,
    val confidenceMargin: Float = 0f,
    val source: CandidateSource,
    val flags: CandidateFlags = CandidateFlags(),
    val trailingSeparator: String? = null,
    val editCost: Float = 0f,
)

/** Telemetry-free diagnostic metadata describing how a [DecodeResponse] was produced. */
data class DecodeMetadata(
    val requestId: Long = 0L,
    val sessionId: Int = 0,
    val generation: Int = 0,
    val engineId: String = "",
    val elapsedMicros: Long = 0L,
    val degraded: Boolean = false,
    val usedFallback: Boolean = false,
    val privacyShortCircuited: Boolean = false,
)

/** Immutable result returned by a [DecoderEngine] or [DecodeCoordinator]. */
data class DecodeResponse(
    val candidates: List<DecodeCandidate> = emptyList(),
    val metadata: DecodeMetadata = DecodeMetadata(),
) {
    companion object {
        fun empty(
            requestId: Long = 0L,
            sessionId: Int = 0,
            generation: Int = 0,
            engineId: String = "",
            elapsedMicros: Long = 0L,
            degraded: Boolean = false,
            usedFallback: Boolean = false,
            privacyShortCircuited: Boolean = false,
        ): DecodeResponse =
            DecodeResponse(
                candidates = emptyList(),
                metadata =
                    DecodeMetadata(
                        requestId = requestId,
                        sessionId = sessionId,
                        generation = generation,
                        engineId = engineId,
                        elapsedMicros = elapsedMicros,
                        degraded = degraded,
                        usedFallback = usedFallback,
                        privacyShortCircuited = privacyShortCircuited,
                    ),
            )

        fun verbatim(
            text: String,
            requestId: Long = 0L,
            sessionId: Int = 0,
            generation: Int = 0,
            engineId: String = "",
            elapsedMicros: Long = 0L,
            degraded: Boolean = false,
            usedFallback: Boolean = false,
        ): DecodeResponse =
            if (text.isEmpty()) {
                empty(
                    requestId = requestId,
                    sessionId = sessionId,
                    generation = generation,
                    engineId = engineId,
                    elapsedMicros = elapsedMicros,
                    degraded = degraded,
                    usedFallback = usedFallback,
                )
            } else {
                DecodeResponse(
                    candidates =
                        listOf(
                            DecodeCandidate(
                                text = text,
                                score = 1f,
                                confidenceMargin = 0f,
                                source = CandidateSource.VERBATIM,
                                flags = CandidateFlags(isVerbatim = true),
                            ),
                        ),
                    metadata =
                        DecodeMetadata(
                            requestId = requestId,
                            sessionId = sessionId,
                            generation = generation,
                            engineId = engineId,
                            elapsedMicros = elapsedMicros,
                            degraded = degraded,
                            usedFallback = usedFallback,
                        ),
                )
            }
    }
}
