// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.policy

import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeCandidate
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.DecodeResponse

/** Configurable thresholds for [AutoCorrectPolicy]; calibrated empirically via M3 replay. */
data class AutoCorrectPolicyConfig(
    val minScoreForAutoCommit: Float = 0.45f,
    val minConfidenceMargin: Float = 0.08f,
    val minScoreForLivePreview: Float = 0.30f,
    val livePreviewEnabled: Boolean = false,
)

/** Immutable per-boundary evaluation context supplied to [AutoCorrectPolicy.evaluate]. */
data class PolicyContext(
    val autoCorrectEnabled: Boolean,
    val isSensitiveOrLiteral: Boolean,
    val isRevertedVerbatim: Boolean = false,
    val isComposingPreviewAllowed: Boolean = false,
    val adaptiveThresholdOffset: Float = 0f,
    val typedText: String = "",
)

/** Explains why [AutoCorrectPolicy] declined to rewrite the user's input. */
enum class KeepVerbatimReason {
    AUTO_CORRECT_DISABLED,
    SENSITIVE_OR_LITERAL,
    REVERTED_VERBATIM,
    REJECTED_VETOED,
    EXACT_MATCH,
    EMPTY_RESPONSE,
    LOW_CONFIDENCE,
}

/** Outcome of pure autocorrect policy evaluation. */
sealed interface PolicyDecision {
    /** Automatically commit [candidate] on word boundary. */
    data class AutoCommit(
        val candidate: DecodeCandidate,
    ) : PolicyDecision

    /** Stage [candidate] as a composing preview without finalizing it. */
    data class LivePreview(
        val candidate: DecodeCandidate,
    ) : PolicyDecision

    /** Leave typed text intact and surface [candidates] in the suggestion strip. */
    data class OfferInStrip(
        val candidates: List<DecodeCandidate>,
    ) : PolicyDecision

    /** Preserve [text] verbatim without committing or offering a rewrite. */
    data class KeepVerbatim(
        val text: String,
        val reason: KeepVerbatimReason,
    ) : PolicyDecision
}

/**
 * Pure, stateless mapping from `(DecodeResponse, PolicyContext)` to [PolicyDecision].
 *
 * Enforces privacy isolation, revert suppression, rejection vetoes, exact-match preservation,
 * and adaptive confidence-margin gating with zero side effects or global mutable state.
 */
class AutoCorrectPolicy(
    private val config: AutoCorrectPolicyConfig = AutoCorrectPolicyConfig(),
) {
    fun evaluate(
        response: DecodeResponse,
        context: PolicyContext,
    ): PolicyDecision {
        if (context.isSensitiveOrLiteral) {
            return PolicyDecision.KeepVerbatim(
                text = context.typedText,
                reason = KeepVerbatimReason.SENSITIVE_OR_LITERAL,
            )
        }

        if (response.metadata.privacyShortCircuited || response.candidates.isEmpty()) {
            return PolicyDecision.KeepVerbatim(
                text = context.typedText,
                reason = KeepVerbatimReason.EMPTY_RESPONSE,
            )
        }

        if (context.isRevertedVerbatim) {
            return PolicyDecision.KeepVerbatim(
                text = context.typedText,
                reason = KeepVerbatimReason.REVERTED_VERBATIM,
            )
        }

        val finite =
            response.candidates.filter { it.score.isFinite() && it.confidenceMargin.isFinite() }
        if (finite.isEmpty()) {
            return PolicyDecision.KeepVerbatim(
                text = context.typedText,
                reason = KeepVerbatimReason.EMPTY_RESPONSE,
            )
        }

        val topRaw = finite.first()
        val eligible = finite.filterNot { it.flags.isRejectedVetoed }
        val stripOffers = eligible.filterNot { it.flags.isVerbatim }

        if (topRaw.flags.isRejectedVetoed) {
            return if (stripOffers.isNotEmpty()) {
                PolicyDecision.OfferInStrip(stripOffers)
            } else {
                PolicyDecision.KeepVerbatim(
                    text = context.typedText,
                    reason = KeepVerbatimReason.REJECTED_VETOED,
                )
            }
        }

        val top =
            eligible.firstOrNull()
                ?: return PolicyDecision.KeepVerbatim(
                    text = context.typedText,
                    reason = KeepVerbatimReason.REJECTED_VETOED,
                )

        if (top.flags.isVerbatim || top.flags.isExactMatchPromoted) {
            return PolicyDecision.KeepVerbatim(
                text = top.text,
                reason = KeepVerbatimReason.EXACT_MATCH,
            )
        }

        if (!context.autoCorrectEnabled) {
            return if (stripOffers.isNotEmpty()) {
                PolicyDecision.OfferInStrip(stripOffers)
            } else {
                PolicyDecision.KeepVerbatim(
                    text = context.typedText,
                    reason = KeepVerbatimReason.AUTO_CORRECT_DISABLED,
                )
            }
        }

        val scoreFloor = config.minScoreForAutoCommit * MIN_THRESHOLD_FACTOR
        val marginFloor = config.minConfidenceMargin * MIN_THRESHOLD_FACTOR
        val offset =
            if (context.adaptiveThresholdOffset.isFinite()) {
                context.adaptiveThresholdOffset
            } else {
                0f
            }
        val requiredScore = (config.minScoreForAutoCommit + offset).coerceAtLeast(scoreFloor)
        val requiredMargin = (config.minConfidenceMargin + offset).coerceAtLeast(marginFloor)

        if (top.score >= requiredScore && top.confidenceMargin >= requiredMargin) {
            return PolicyDecision.AutoCommit(top)
        }

        if (context.isComposingPreviewAllowed &&
            config.livePreviewEnabled &&
            top.score >= config.minScoreForLivePreview
        ) {
            return PolicyDecision.LivePreview(top)
        }

        return if (stripOffers.isNotEmpty()) {
            PolicyDecision.OfferInStrip(stripOffers)
        } else {
            PolicyDecision.KeepVerbatim(
                text = context.typedText,
                reason = KeepVerbatimReason.LOW_CONFIDENCE,
            )
        }
    }

    private companion object {
        const val MIN_THRESHOLD_FACTOR = 0.5f
    }
}
