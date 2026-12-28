// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import com.uncoalesced.stickykeys.keyboardcore.domain.engine.CorrectionDecision
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.Suggestion
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.AutoCorrectPolicy
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PolicyContext
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PolicyDecision
import io.mockk.Called
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KotlinBloomDecoderEngineTest {
    @Test
    fun `sensitive password mode returns empty response with zero engine calls`() =
        runBlocking {
            val engine = mockk<PredictionEngine>(relaxed = true)
            val adapter = KotlinBloomDecoderEngine(engine)

            val response =
                adapter.decode(
                    DecodeRequest(
                        mode = DecodeMode.TAP,
                        typedText = "secret123",
                        privacyMode = PrivacyMode.SENSITIVE_PASSWORD,
                    ),
                )

            assertTrue(response.metadata.privacyShortCircuited)
            assertTrue(response.candidates.isEmpty())
            assertEquals("kotlin-bloom", response.metadata.engineId)
            verify { engine wasNot Called }
        }

    @Test
    fun `literal verbatim mode returns typed text verbatim without autocorrect`() =
        runBlocking {
            val engine = mockk<PredictionEngine>(relaxed = true)
            val adapter = KotlinBloomDecoderEngine(engine)

            val response =
                adapter.decode(
                    DecodeRequest(
                        mode = DecodeMode.TAP,
                        typedText = "teh@example.com",
                        verbatimMode = VerbatimMode.LITERAL,
                    ),
                )

            assertEquals(1, response.candidates.size)
            assertEquals("teh@example.com", response.candidates.single().text)
            assertTrue(
                response.candidates
                    .single()
                    .flags.isVerbatim,
            )
            assertEquals(CandidateSource.VERBATIM, response.candidates.single().source)
            coVerify(exactly = 0) { engine.evaluateCorrection(any(), any(), any(), any(), any()) }
        }

    @Test
    fun `tap decode populates rich flags and confidence margin for split repair`() =
        runBlocking {
            val engine = mockk<PredictionEngine>(relaxed = true)
            every { engine.isReverted(any()) } returns false
            coEvery {
                engine.evaluateCorrection("alot", any(), any(), any(), any())
            } returns CorrectionDecision.AutoCommit("a lot")

            val adapter = KotlinBloomDecoderEngine(engine)
            val response =
                adapter.decode(
                    DecodeRequest(
                        mode = DecodeMode.TAP,
                        typedText = "alot",
                    ),
                )

            val top = response.candidates.first()
            assertEquals("a lot", top.text)
            assertEquals(CandidateSource.SPLIT, top.source)
            assertTrue(top.flags.isSpaceInferred)
            assertTrue(top.confidenceMargin > 0f)
            assertEquals("alot", response.candidates[1].text)
            assertTrue(response.candidates[1].flags.isVerbatim)
        }

    @Test
    fun `tap decode marks offers with descending scores and rejected veto flag when reverted`() =
        runBlocking {
            val engine = mockk<PredictionEngine>(relaxed = true)
            every { engine.isReverted("helo") } returns true
            coEvery {
                engine.evaluateCorrection("helo", any(), any(), any(), any())
            } returns CorrectionDecision.Offers(listOf("help", "hello"))

            val adapter = KotlinBloomDecoderEngine(engine)
            val response =
                adapter.decode(
                    DecodeRequest(mode = DecodeMode.TAP, typedText = "helo"),
                )

            assertEquals(3, response.candidates.size)
            assertTrue(response.candidates[0].score > response.candidates[1].score)
            assertEquals(0f, response.candidates[0].confidenceMargin)
            assertTrue(response.candidates[0].flags.isRejectedVetoed)
            assertTrue(response.candidates[0].flags.isKeypressCorrected)
            assertEquals("helo", response.candidates[2].text)
            assertTrue(response.candidates[2].flags.isVerbatim)
        }

    @Test
    fun `single offer never auto-commits through AutoCorrectPolicy`() =
        runBlocking {
            val engine = mockk<PredictionEngine>(relaxed = true)
            every { engine.isReverted("helo") } returns false
            coEvery {
                engine.evaluateCorrection("helo", any(), any(), any(), any())
            } returns CorrectionDecision.Offers(listOf("hello"))

            val adapter = KotlinBloomDecoderEngine(engine)
            val response =
                adapter.decode(
                    DecodeRequest(mode = DecodeMode.TAP, typedText = "helo"),
                )

            val decision =
                AutoCorrectPolicy().evaluate(
                    response,
                    PolicyContext(
                        autoCorrectEnabled = true,
                        isSensitiveOrLiteral = false,
                        typedText = "helo",
                    ),
                )

            assertTrue(decision is PolicyDecision.OfferInStrip)
            assertEquals("hello", (decision as PolicyDecision.OfferInStrip).candidates.first().text)
        }

    @Test
    fun `mid-sentence i to I is not suppressed as exact match`() =
        runBlocking {
            val engine = mockk<PredictionEngine>(relaxed = true)
            every { engine.isReverted("i") } returns false
            coEvery {
                engine.evaluateCorrection("i", any(), any(), any(), any())
            } returns CorrectionDecision.AutoCommit("I")

            val adapter = KotlinBloomDecoderEngine(engine)
            val response =
                adapter.decode(
                    DecodeRequest(
                        mode = DecodeMode.TAP,
                        typedText = "i",
                        capitalizationHint = CapitalizationHint.NONE,
                    ),
                )

            assertFalse(
                response.candidates
                    .first()
                    .flags.isExactMatchPromoted,
            )
            assertFalse(
                response.candidates
                    .first()
                    .flags.isVerbatim,
            )
            val decision =
                AutoCorrectPolicy().evaluate(
                    response,
                    PolicyContext(
                        autoCorrectEnabled = true,
                        isSensitiveOrLiteral = false,
                        typedText = "i",
                    ),
                )
            assertTrue(decision is PolicyDecision.AutoCommit)
            assertEquals("I", (decision as PolicyDecision.AutoCommit).candidate.text)
        }

    @Test
    fun `completion decode preserves exact match and contraction source flags`() =
        runBlocking {
            val engine = mockk<PredictionEngine>(relaxed = true)
            coEvery {
                engine.getScoredSuggestions("ill", null, 3)
            } returns listOf(Suggestion("ill", 200f), Suggestion("i'll", 180f))

            val adapter = KotlinBloomDecoderEngine(engine)
            val response =
                adapter.decode(
                    DecodeRequest(
                        mode = DecodeMode.COMPLETION,
                        typedText = "ill",
                    ),
                )

            assertEquals(2, response.candidates.size)
            assertEquals(CandidateSource.VERBATIM, response.candidates[0].source)
            assertTrue(response.candidates[0].flags.isExactMatchPromoted)
            assertEquals(CandidateSource.CONTRACTION, response.candidates[1].source)
            assertTrue(response.candidates[0].confidenceMargin > 0f)
        }

    @Test
    fun `glide decode produces scored candidates with trailing space`() =
        runBlocking {
            val engine = mockk<PredictionEngine>(relaxed = true)
            val stroke = GlideStroke("hgfdertyuiklo".toList(), setOf(0, 4, 11, 12))
            coEvery {
                engine.decodeGlide(stroke, "say", null)
            } returns listOf("hello", "hell")

            val adapter = KotlinBloomDecoderEngine(engine)
            val response =
                adapter.decode(
                    DecodeRequest(
                        mode = DecodeMode.GLIDE,
                        context = ContextSequence(previousWord = "say"),
                        inputHistory = DecodeInputHistory(legacyStroke = stroke),
                    ),
                )

            assertEquals(2, response.candidates.size)
            assertEquals("hello", response.candidates[0].text)
            assertEquals(" ", response.candidates[0].trailingSeparator)
            assertTrue(response.candidates[0].confidenceMargin > 0f)
        }

    @Test
    fun `readiness guards and preemptiveWarm delegate safely`() =
        runBlocking {
            val engine = mockk<PredictionEngine>(relaxed = true)
            every { engine.isReadyForTouch() } returns false
            every { engine.isReadyForLiteral() } returns true

            val adapter = KotlinBloomDecoderEngine(engine)
            assertFalse(adapter.isReadyForTouch())
            assertTrue(adapter.isReadyForLiteral())

            adapter.preemptiveWarm(ContextSequence(), 't')
            coVerify(exactly = 0) { engine.getBaseSuggestions(any(), any()) }
        }
}
