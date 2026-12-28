// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import com.uncoalesced.stickykeys.keyboardcore.domain.policy.AutoCorrectPolicy
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.AutoCorrectPolicyConfig
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.KeepVerbatimReason
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PolicyContext
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PolicyDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCorrectPolicyTest {
    private val policy =
        AutoCorrectPolicy(
            AutoCorrectPolicyConfig(
                minScoreForAutoCommit = 0.50f,
                minConfidenceMargin = 0.10f,
                minScoreForLivePreview = 0.35f,
                livePreviewEnabled = true,
            ),
        )

    private fun candidate(
        text: String,
        score: Float = 0.85f,
        margin: Float = 0.25f,
        source: CandidateSource = CandidateSource.BASE_TRIE,
        flags: CandidateFlags = CandidateFlags(isKeypressCorrected = true),
    ) = DecodeCandidate(
        text = text,
        score = score,
        confidenceMargin = margin,
        source = source,
        flags = flags,
    )

    private fun responseOf(vararg candidates: DecodeCandidate) =
        DecodeResponse(candidates = candidates.toList())

    @Test
    fun `sensitive or literal field always keeps verbatim`() {
        val decision =
            policy.evaluate(
                responseOf(candidate("the")),
                PolicyContext(
                    autoCorrectEnabled = true,
                    isSensitiveOrLiteral = true,
                    typedText = "teh",
                ),
            )
        assertEquals(
            PolicyDecision.KeepVerbatim("teh", KeepVerbatimReason.SENSITIVE_OR_LITERAL),
            decision,
        )
    }

    @Test
    fun `reverted verbatim suppresses autocorrect`() {
        val decision =
            policy.evaluate(
                responseOf(candidate("bye")),
                PolicyContext(
                    autoCorrectEnabled = true,
                    isSensitiveOrLiteral = false,
                    isRevertedVerbatim = true,
                    typedText = "bhai",
                ),
            )
        assertEquals(
            PolicyDecision.KeepVerbatim("bhai", KeepVerbatimReason.REVERTED_VERBATIM),
            decision,
        )
    }

    @Test
    fun `rejected veto blocks auto-commit and falls back to verbatim when no alternatives`() {
        val vetoed =
            candidate(
                text = "bye",
                score = 0.99f,
                margin = 0.50f,
                flags = CandidateFlags(isRejectedVetoed = true),
            )
        val decision =
            policy.evaluate(
                responseOf(vetoed),
                PolicyContext(
                    autoCorrectEnabled = true,
                    isSensitiveOrLiteral = false,
                    typedText = "bhai",
                ),
            )
        assertEquals(
            PolicyDecision.KeepVerbatim("bhai", KeepVerbatimReason.REJECTED_VETOED),
            decision,
        )
    }

    @Test
    fun `rejected veto never auto-commits top candidate even when alternatives exist`() {
        val vetoed =
            candidate(
                text = "bye",
                score = 0.99f,
                margin = 0.50f,
                flags = CandidateFlags(isRejectedVetoed = true),
            )
        val alt = candidate(text = "bay", score = 0.60f, margin = 0.15f)
        val decision =
            policy.evaluate(
                responseOf(vetoed, alt),
                PolicyContext(
                    autoCorrectEnabled = true,
                    isSensitiveOrLiteral = false,
                    typedText = "bhai",
                ),
            )
        assertEquals(PolicyDecision.OfferInStrip(listOf(alt)), decision)
    }

    @Test
    fun `verbatim and exact match promoted candidates keep verbatim`() {
        val verbatim =
            candidate(
                text = "hello",
                source = CandidateSource.VERBATIM,
                flags = CandidateFlags(isVerbatim = true),
            )
        val exact =
            candidate(
                text = "world",
                flags = CandidateFlags(isExactMatchPromoted = true),
            )
        val ctx =
            PolicyContext(
                autoCorrectEnabled = true,
                isSensitiveOrLiteral = false,
                typedText = "hello",
            )

        assertEquals(
            PolicyDecision.KeepVerbatim("hello", KeepVerbatimReason.EXACT_MATCH),
            policy.evaluate(responseOf(verbatim), ctx),
        )
        assertEquals(
            PolicyDecision.KeepVerbatim("world", KeepVerbatimReason.EXACT_MATCH),
            policy.evaluate(responseOf(exact), ctx.copy(typedText = "world")),
        )
    }

    @Test
    fun `autoCorrectDisabled offers strip candidates without auto-committing`() {
        val fix = candidate(text = "the", score = 0.95f, margin = 0.40f)
        val decision =
            policy.evaluate(
                responseOf(fix),
                PolicyContext(
                    autoCorrectEnabled = false,
                    isSensitiveOrLiteral = false,
                    typedText = "teh",
                ),
            )
        assertEquals(PolicyDecision.OfferInStrip(listOf(fix)), decision)
    }

    @Test
    fun `confidence margin and adaptiveThresholdOffset gate auto-commit`() {
        val borderline = candidate(text = "hello", score = 0.60f, margin = 0.12f)
        val baseCtx =
            PolicyContext(
                autoCorrectEnabled = true,
                isSensitiveOrLiteral = false,
                typedText = "helo",
            )

        val autoCommitted = policy.evaluate(responseOf(borderline), baseCtx)
        assertTrue(autoCommitted is PolicyDecision.AutoCommit)

        val tightened =
            policy.evaluate(
                responseOf(borderline),
                baseCtx.copy(adaptiveThresholdOffset = 0.05f),
            )
        assertEquals(PolicyDecision.OfferInStrip(listOf(borderline)), tightened)

        val livePreview =
            policy.evaluate(
                responseOf(borderline),
                baseCtx.copy(
                    adaptiveThresholdOffset = 0.05f,
                    isComposingPreviewAllowed = true,
                ),
            )
        assertEquals(PolicyDecision.LivePreview(borderline), livePreview)
    }

    @Test
    fun `non-finite and negative scores never auto-commit`() {
        val ctx =
            PolicyContext(
                autoCorrectEnabled = true,
                isSensitiveOrLiteral = false,
                typedText = "teh",
            )
        val nanScore = candidate(text = "the", score = Float.NaN, margin = 0.50f)
        assertEquals(
            PolicyDecision.KeepVerbatim("teh", KeepVerbatimReason.EMPTY_RESPONSE),
            policy.evaluate(responseOf(nanScore), ctx),
        )

        val infMargin = candidate(text = "the", score = 0.90f, margin = Float.POSITIVE_INFINITY)
        assertEquals(
            PolicyDecision.KeepVerbatim("teh", KeepVerbatimReason.EMPTY_RESPONSE),
            policy.evaluate(responseOf(infMargin), ctx),
        )

        val negativeScore = candidate(text = "the", score = -0.10f, margin = 0.50f)
        assertEquals(
            PolicyDecision.OfferInStrip(listOf(negativeScore)),
            policy.evaluate(responseOf(negativeScore), ctx),
        )
    }

    @Test
    fun `empty typedText with vetoed candidate never echoes vetoed text`() {
        val vetoed =
            candidate(
                text = "bye",
                score = 0.99f,
                margin = 0.50f,
                flags = CandidateFlags(isRejectedVetoed = true),
            )
        val decision =
            policy.evaluate(
                responseOf(vetoed),
                PolicyContext(
                    autoCorrectEnabled = true,
                    isSensitiveOrLiteral = false,
                    typedText = "",
                ),
            )
        assertEquals(
            PolicyDecision.KeepVerbatim("", KeepVerbatimReason.REJECTED_VETOED),
            decision,
        )
    }

    @Test
    fun `large negative adaptiveThresholdOffset cannot drop floor to zero`() {
        val zeroScore = candidate(text = "the", score = 0f, margin = 0f)
        val decision =
            policy.evaluate(
                responseOf(zeroScore),
                PolicyContext(
                    autoCorrectEnabled = true,
                    isSensitiveOrLiteral = false,
                    adaptiveThresholdOffset = -10f,
                    typedText = "teh",
                ),
            )
        assertEquals(PolicyDecision.OfferInStrip(listOf(zeroScore)), decision)
    }
}
