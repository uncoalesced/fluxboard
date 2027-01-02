// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DecodeCoordinatorTest {
    @Test
    fun `strip completion or next-word request never cancels an active boundary TAP decode`() =
        runTest {
            val tapStarted = CompletableDeferred<Unit>()
            val releaseTap = CompletableDeferred<Unit>()
            var tapCancelled = false

            val fakeEngine =
                object : DecoderEngine {
                    override val engineId: String = "fake-lane-engine"

                    override fun isReadyForTouch(): Boolean = true

                    override fun isReadyForLiteral(): Boolean = true

                    override suspend fun preemptiveWarm(
                        context: ContextSequence,
                        firstChar: Char?,
                    ) = Unit

                    override suspend fun warmup(localeTag: String) = Unit

                    override suspend fun decode(request: DecodeRequest): DecodeResponse =
                        when (request.mode) {
                            DecodeMode.TAP -> {
                                tapStarted.complete(Unit)
                                try {
                                    releaseTap.await()
                                } catch (e: CancellationException) {
                                    tapCancelled = true
                                    throw e
                                }
                                DecodeResponse(
                                    candidates =
                                        listOf(
                                            DecodeCandidate(
                                                text = "hello",
                                                score = 0.99f,
                                                confidenceMargin = 0.99f,
                                                source = CandidateSource.BASE_TRIE,
                                            ),
                                        ),
                                )
                            }
                            DecodeMode.COMPLETION,
                            DecodeMode.NEXT_WORD,
                            ->
                                DecodeResponse(
                                    candidates =
                                        listOf(
                                            DecodeCandidate(
                                                text = "there",
                                                score = 0.8f,
                                                confidenceMargin = 0.8f,
                                                source = CandidateSource.BASE_TRIE,
                                            ),
                                        ),
                                )
                            DecodeMode.GLIDE -> DecodeResponse.empty()
                        }
                }

            val coordinator =
                DecodeCoordinator(
                    kotlinEngine = fakeEngine,
                    decodeDispatcher = StandardTestDispatcher(testScheduler),
                )
            val tapDeferred =
                async {
                    coordinator.decode(
                        DecodeRequest(mode = DecodeMode.TAP, typedText = "helo"),
                    )
                }
            tapStarted.await()

            // A speculative strip query arriving while Space TAP is in flight must not cancel it.
            val stripResponse =
                coordinator.decode(
                    DecodeRequest(
                        mode = DecodeMode.NEXT_WORD,
                        context = ContextSequence(previousWord = "hello"),
                    ),
                )
            assertEquals("there", stripResponse.candidates.first().text)

            releaseTap.complete(Unit)
            val tapResponse = tapDeferred.await()
            assertFalse("Boundary TAP must not be cancelled by strip query", tapCancelled)
            assertEquals("hello", tapResponse.candidates.first().text)
        }
}
