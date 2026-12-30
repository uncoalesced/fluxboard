// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class DecodeCoordinatorTest {
    private class FakeEngine(
        override val engineId: String,
        private val readyTouch: Boolean = true,
        private val readyLiteral: Boolean = true,
        private val onDecode: suspend (DecodeRequest) -> DecodeResponse = { req ->
            DecodeResponse.verbatim(
                text = req.typedText,
                requestId = req.requestId,
                sessionId = req.sessionId,
                generation = req.generation,
                engineId = engineId,
            )
        },
    ) : DecoderEngine {
        val decodeCalls = AtomicInteger(0)
        val warmCalls = AtomicInteger(0)

        override fun isReadyForTouch(): Boolean = readyTouch

        override fun isReadyForLiteral(): Boolean = readyLiteral

        override suspend fun preemptiveWarm(
            context: ContextSequence,
            firstChar: Char?,
        ) {
            warmCalls.incrementAndGet()
        }

        override suspend fun decode(request: DecodeRequest): DecodeResponse {
            decodeCalls.incrementAndGet()
            return onDecode(request)
        }

        override suspend fun warmup(localeTag: String) = Unit
    }

    @Test
    fun `stale request is cancelled when a newer request arrives`() =
        runBlocking {
            val firstStarted = CompletableDeferred<Unit>()
            val firstCancelled = CompletableDeferred<Unit>()
            val kotlinEngine =
                FakeEngine(
                    engineId = "kotlin-test",
                    onDecode = { req ->
                        if (req.typedText == "first") {
                            firstStarted.complete(Unit)
                            try {
                                delay(5_000L)
                            } catch (e: CancellationException) {
                                firstCancelled.complete(Unit)
                                throw e
                            }
                        }
                        DecodeResponse.verbatim(
                            text = req.typedText,
                            requestId = req.requestId,
                            sessionId = req.sessionId,
                            generation = req.generation,
                            engineId = "kotlin-test",
                        )
                    },
                )
            val coordinator = DecodeCoordinator(kotlinEngine = kotlinEngine)

            val firstJob =
                async(Dispatchers.Default) {
                    coordinator.decode(
                        DecodeRequest(mode = DecodeMode.TAP, typedText = "first"),
                    )
                }
            firstStarted.await()

            val secondResult =
                coordinator.decode(
                    DecodeRequest(mode = DecodeMode.TAP, typedText = "second"),
                )
            firstCancelled.await()
            firstJob.join()

            assertEquals("second", secondResult.candidates.single().text)
            assertTrue(firstJob.isCancelled)
            assertTrue(secondResult.metadata.requestId > 1L)
        }

    @Test
    fun `default limitedParallelism(1) lane never executes two decodes concurrently`() =
        runBlocking {
            val inFlight = AtomicInteger(0)
            val peakInFlight = AtomicInteger(0)
            val kotlinEngine =
                FakeEngine(
                    engineId = "kotlin-serial",
                    onDecode = { req ->
                        val active = inFlight.incrementAndGet()
                        peakInFlight.accumulateAndGet(active, ::maxOf)
                        try {
                            delay(25L)
                        } finally {
                            inFlight.decrementAndGet()
                        }
                        DecodeResponse.verbatim(
                            text = req.typedText,
                            requestId = req.requestId,
                            engineId = "kotlin-serial",
                        )
                    },
                )
            val coordinator = DecodeCoordinator(kotlinEngine = kotlinEngine)

            val j1 =
                async(Dispatchers.Default) {
                    coordinator.decode(DecodeRequest(mode = DecodeMode.TAP, typedText = "one"))
                }
            val j2 =
                async(Dispatchers.Default) {
                    coordinator.decode(DecodeRequest(mode = DecodeMode.TAP, typedText = "two"))
                }
            runCatching { j1.await() }
            runCatching { j2.await() }

            assertEquals(1, peakInFlight.get())
        }

    @Test
    fun `unready engine falls back safely to degraded verbatim response`() =
        runBlocking {
            val kotlinEngine = FakeEngine(engineId = "kotlin-cold", readyTouch = false)
            val coordinator = DecodeCoordinator(kotlinEngine = kotlinEngine)

            val response =
                coordinator.decode(
                    DecodeRequest(
                        mode = DecodeMode.TAP,
                        typedText = "hello",
                        sessionId = 2,
                        generation = 7,
                    ),
                )

            assertEquals(0, kotlinEngine.decodeCalls.get())
            assertTrue(response.metadata.degraded)
            assertEquals("hello", response.candidates.single().text)
            assertTrue(
                response.candidates
                    .single()
                    .flags.isVerbatim,
            )
        }

    @Test
    fun `unready engine with empty typed text returns degraded empty response`() =
        runBlocking {
            val kotlinEngine = FakeEngine(engineId = "kotlin-cold", readyTouch = false)
            val coordinator = DecodeCoordinator(kotlinEngine = kotlinEngine)

            val response =
                coordinator.decode(
                    DecodeRequest(mode = DecodeMode.NEXT_WORD, typedText = ""),
                )

            assertEquals(0, kotlinEngine.decodeCalls.get())
            assertTrue(response.metadata.degraded)
            assertTrue(response.candidates.isEmpty())
        }

    @Test
    fun `CancellationException from engine is rethrown rather than swallowed`() =
        runBlocking {
            val kotlinEngine =
                FakeEngine(
                    engineId = "kotlin-cancel",
                    onDecode = { throw CancellationException("cancelled") },
                )
            val coordinator = DecodeCoordinator(kotlinEngine = kotlinEngine)

            var caughtCancellation = false
            try {
                coordinator.decode(DecodeRequest(mode = DecodeMode.TAP, typedText = "abc"))
            } catch (_: CancellationException) {
                caughtCancellation = true
            }

            assertTrue(caughtCancellation)
        }

    @Test
    fun `useNativeDecoder routes to native when ready and falls back to kotlin on failure`() =
        runBlocking {
            val kotlinEngine = FakeEngine(engineId = "kotlin-fallback")
            val nativeOk = FakeEngine(engineId = "native-ok", readyTouch = true)
            val coordinatorOk =
                DecodeCoordinator(
                    kotlinEngine = kotlinEngine,
                    nativeEngine = nativeOk,
                    initialUseNativeDecoder = true,
                )

            val okResponse =
                coordinatorOk.decode(DecodeRequest(mode = DecodeMode.TAP, typedText = "hi"))
            assertEquals("native-ok", okResponse.metadata.engineId)
            assertFalse(okResponse.metadata.usedFallback)
            assertEquals(1, nativeOk.decodeCalls.get())
            assertEquals(0, kotlinEngine.decodeCalls.get())

            val nativeThrowing =
                FakeEngine(
                    engineId = "native-boom",
                    readyTouch = true,
                    onDecode = { throw IllegalStateException("jni error") },
                )
            val coordinatorFallback =
                DecodeCoordinator(
                    kotlinEngine = kotlinEngine,
                    nativeEngine = nativeThrowing,
                    initialUseNativeDecoder = true,
                )

            val fallbackResponse =
                coordinatorFallback.decode(
                    DecodeRequest(mode = DecodeMode.TAP, typedText = "hello"),
                )
            assertEquals("kotlin-fallback", fallbackResponse.metadata.engineId)
            assertTrue(fallbackResponse.metadata.usedFallback)
            assertEquals(1, nativeThrowing.decodeCalls.get())
            assertEquals(1, kotlinEngine.decodeCalls.get())
        }

    @Test
    fun `useNativeDecoder falls back to kotlin when native engine is null or unready`() =
        runBlocking {
            val kotlinEngine = FakeEngine(engineId = "kotlin-fb")
            val nativeCold = FakeEngine(engineId = "native-cold", readyTouch = false)

            val nullNative =
                DecodeCoordinator(
                    kotlinEngine = kotlinEngine,
                    nativeEngine = null,
                    initialUseNativeDecoder = true,
                )
            val resNull = nullNative.decode(DecodeRequest(mode = DecodeMode.TAP, typedText = "ok"))
            assertEquals("kotlin-fb", resNull.metadata.engineId)
            assertFalse(resNull.metadata.usedFallback)

            val coldNative =
                DecodeCoordinator(
                    kotlinEngine = kotlinEngine,
                    nativeEngine = nativeCold,
                    initialUseNativeDecoder = true,
                )
            val resCold = coldNative.decode(DecodeRequest(mode = DecodeMode.TAP, typedText = "ok"))
            assertEquals("kotlin-fb", resCold.metadata.engineId)
            assertTrue(resCold.metadata.usedFallback)
        }

    @Test
    fun `sessionId and generation mismatch drops stale response`() {
        val kotlinEngine = FakeEngine(engineId = "kotlin-test")
        val coordinator = DecodeCoordinator(kotlinEngine = kotlinEngine)
        val response =
            DecodeResponse.verbatim(
                text = "word",
                requestId = 3L,
                sessionId = 4,
                generation = 9,
            )

        var applied = false
        assertFalse(
            coordinator.applyIfCurrent(response, currentSessionId = 4, currentGeneration = 10) {
                applied = true
            },
        )
        assertFalse(applied)

        assertFalse(
            coordinator.applyIfCurrent(response, currentSessionId = 5, currentGeneration = 9) {
                applied = true
            },
        )
        assertFalse(applied)

        assertTrue(
            coordinator.applyIfCurrent(response, currentSessionId = 4, currentGeneration = 9) {
                applied = true
            },
        )
        assertTrue(applied)
    }

    @Test
    fun `sensitive password mode short-circuits without calling either engine`() =
        runBlocking {
            val kotlinEngine = FakeEngine(engineId = "kotlin-test")
            val nativeEngine = FakeEngine(engineId = "native-test")
            val coordinator =
                DecodeCoordinator(
                    kotlinEngine = kotlinEngine,
                    nativeEngine = nativeEngine,
                    initialUseNativeDecoder = true,
                )

            val response =
                coordinator.decode(
                    DecodeRequest(
                        mode = DecodeMode.TAP,
                        typedText = "hunter2",
                        privacyMode = PrivacyMode.SENSITIVE_PASSWORD,
                    ),
                )

            assertTrue(response.metadata.privacyShortCircuited)
            assertTrue(response.candidates.isEmpty())
            assertEquals(0, kotlinEngine.decodeCalls.get())
            assertEquals(0, nativeEngine.decodeCalls.get())
        }

    @Test
    fun `cancelActive cancels a request queued behind an active decode`() =
        runBlocking {
            val firstStarted = CountDownLatch(1)
            val releaseFirst = CountDownLatch(1)
            val queuedRan = AtomicInteger(0)
            val kotlinEngine =
                FakeEngine(
                    engineId = "kotlin-queue",
                    onDecode = { req ->
                        if (req.typedText == "first") {
                            firstStarted.countDown()
                            releaseFirst.await(2, TimeUnit.SECONDS)
                        } else {
                            queuedRan.incrementAndGet()
                        }
                        DecodeResponse.verbatim(
                            text = req.typedText,
                            requestId = req.requestId,
                            engineId = "kotlin-queue",
                        )
                    },
                )
            val coordinator = DecodeCoordinator(kotlinEngine = kotlinEngine)

            val firstJob =
                async(Dispatchers.Default) {
                    runCatching {
                        coordinator.decode(
                            DecodeRequest(mode = DecodeMode.TAP, typedText = "first"),
                        )
                    }
                }
            assertTrue(firstStarted.await(2, TimeUnit.SECONDS))

            val secondJob =
                async(Dispatchers.Default) {
                    coordinator.decode(
                        DecodeRequest(mode = DecodeMode.TAP, typedText = "second"),
                    )
                }
            delay(30L)
            coordinator.cancelActive()
            releaseFirst.countDown()

            firstJob.await()
            var secondCancelled = false
            try {
                secondJob.await()
            } catch (_: CancellationException) {
                secondCancelled = true
            }

            assertTrue(secondCancelled)
            assertEquals(0, queuedRan.get())
        }

    @Test
    fun `activeEngineId and preemptiveWarm honor native readiness`() =
        runBlocking {
            val kotlinEngine = FakeEngine(engineId = "kotlin-ready", readyTouch = true)
            val nativeCold = FakeEngine(engineId = "native-cold", readyTouch = false)
            val coordinator =
                DecodeCoordinator(
                    kotlinEngine = kotlinEngine,
                    nativeEngine = nativeCold,
                    initialUseNativeDecoder = true,
                )

            assertEquals("kotlin-ready", coordinator.activeEngineId())
            coordinator.preemptiveWarm(ContextSequence(), 'a')
            assertEquals(0, nativeCold.warmCalls.get())
            assertEquals(1, kotlinEngine.warmCalls.get())
        }
}
