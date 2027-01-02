// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Serializes decode requests onto a confined single-thread CPU lane with stale-request
 * cancellation, readiness guards, and transparent native-to-Kotlin fallback.
 *
 * Strictly executes off `Dispatchers.IO` via `Dispatchers.Default.limitedParallelism(1)`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DecodeCoordinator(
    private val kotlinEngine: DecoderEngine,
    nativeEngine: DecoderEngine? = null,
    private val decodeDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
    initialUseNativeDecoder: Boolean = true,
) {
    @Volatile
    private var nativeEngine: DecoderEngine? = nativeEngine

    /** Runtime kill-switch selecting the native decoder when loaded and ready. */
    @Volatile
    var useNativeDecoder: Boolean = initialUseNativeDecoder

    /** Attaches or clears the native [DecoderEngine] at runtime without recreating the coordinator. */
    fun attachNativeEngine(engine: DecoderEngine?) {
        nativeEngine = engine
    }

    private val requestCounter = AtomicLong(0L)
    private val stripRequestCounter = AtomicLong(0L)
    private val boundaryRequestCounter = AtomicLong(0L)
    private val cancelEpoch = AtomicLong(0L)
    private val jobLock = Any()
    private var stripActiveJob: Job? = null
    private var boundaryActiveJob: Job? = null

    /** Returns the highest request id assigned so far. */
    fun lastRequestId(): Long = requestCounter.get()

    /** Returns the identifier of the engine currently selected and ready for touch decoding. */
    fun activeEngineId(): String =
        if (shouldPreferNative()) {
            nativeEngine!!.engineId
        } else {
            kotlinEngine.engineId
        }

    /** Cancels any active or queued decode request immediately (e.g. on focus or privacy shift). */
    fun cancelActive() {
        cancelEpoch.incrementAndGet()
        synchronized(jobLock) {
            stripActiveJob?.cancel()
            stripActiveJob = null
            boundaryActiveJob?.cancel()
            boundaryActiveJob = null
        }
    }

    /**
     * Dispatches a lightweight cache-warming hint on the confined lane when the active engine
     * reports touch readiness.
     */
    suspend fun preemptiveWarm(
        context: ContextSequence,
        firstChar: Char?,
    ) {
        val engine = selectEngineForWarm()
        if (!engine.isReadyForTouch()) return
        withContext(decodeDispatcher) {
            currentCoroutineContext().ensureActive()
            try {
                engine.preemptiveWarm(context, firstChar)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Warm-up is strictly opportunistic and must never disrupt typing.
            }
        }
    }

    /**
     * Runs [request] on the confined single-thread decode lane.
     *
     * Cancels any previously active request, assigns a monotonic `requestId`, enforces privacy
     * short-circuiting, guards on engine readiness, falls back to [kotlinEngine] if the native
     * engine is unavailable or throws, and always rethrows [CancellationException].
     */
    suspend fun decode(request: DecodeRequest): DecodeResponse {
        val assignedId = requestCounter.incrementAndGet()
        val taggedRequest = request.copy(requestId = assignedId)

        if (taggedRequest.privacyMode == PrivacyMode.SENSITIVE_PASSWORD) {
            cancelActive()
            return DecodeResponse.empty(
                requestId = assignedId,
                sessionId = taggedRequest.sessionId,
                generation = taggedRequest.generation,
                engineId = "privacy-gate",
                privacyShortCircuited = true,
            )
        }

        val isStripPreview =
            taggedRequest.mode == DecodeMode.COMPLETION ||
                taggedRequest.mode == DecodeMode.NEXT_WORD
        val laneCounter = if (isStripPreview) stripRequestCounter else boundaryRequestCounter
        val laneId = laneCounter.incrementAndGet()
        val epoch = cancelEpoch.get()
        val callerJob = currentCoroutineContext().job
        val priorJob =
            synchronized(jobLock) {
                if (isStripPreview) {
                    val prev = stripActiveJob
                    stripActiveJob = callerJob
                    prev
                } else {
                    val prev = boundaryActiveJob
                    boundaryActiveJob = callerJob
                    prev
                }
            }
        if (priorJob !== callerJob) {
            priorJob?.cancel()
        }

        return withContext(decodeDispatcher) {
            val myJob = currentCoroutineContext().job
            synchronized(jobLock) {
                if (isStripPreview) {
                    if (stripActiveJob === callerJob) {
                        stripActiveJob = myJob
                    }
                } else {
                    if (boundaryActiveJob === callerJob) {
                        boundaryActiveJob = myJob
                    }
                }
            }
            try {
                currentCoroutineContext().ensureActive()
                if (laneId < laneCounter.get() || cancelEpoch.get() != epoch) {
                    throw CancellationException(
                        "Superseded or cancelled decode request $assignedId",
                    )
                }
                executeWithFallback(taggedRequest)
            } catch (e: CancellationException) {
                throw e
            } finally {
                synchronized(jobLock) {
                    if (isStripPreview) {
                        if (stripActiveJob === myJob || stripActiveJob === callerJob) {
                            stripActiveJob = null
                        }
                    } else {
                        if (boundaryActiveJob === myJob || boundaryActiveJob === callerJob) {
                            boundaryActiveJob = null
                        }
                    }
                }
            }
        }
    }

    /**
     * Returns `true` only when [response] matches the live editor `(sessionId, generation)`.
     */
    fun isResultCurrent(
        response: DecodeResponse,
        currentSessionId: Int,
        currentGeneration: Int,
    ): Boolean =
        response.metadata.sessionId == currentSessionId &&
            response.metadata.generation == currentGeneration

    /**
     * Invokes [onApply] on the caller's thread only if [response] still matches
     * `(currentSessionId, currentGeneration)`. Returns `true` when applied.
     */
    inline fun applyIfCurrent(
        response: DecodeResponse,
        currentSessionId: Int,
        currentGeneration: Int,
        onApply: (DecodeResponse) -> Unit,
    ): Boolean {
        if (!isResultCurrent(response, currentSessionId, currentGeneration)) return false
        onApply(response)
        return true
    }

    private suspend fun executeWithFallback(request: DecodeRequest): DecodeResponse {
        val startNanos = System.nanoTime()
        val nativeRequested = useNativeDecoder && nativeEngine != null
        val isLiteral = request.verbatimMode == VerbatimMode.LITERAL

        if (nativeRequested) {
            val primary = nativeEngine!!
            val nativeReady =
                if (isLiteral) primary.isReadyForLiteral() else primary.isReadyForTouch()
            if (nativeReady) {
                try {
                    currentCoroutineContext().ensureActive()
                    val response = primary.decode(request)
                    currentCoroutineContext().ensureActive()
                    return stampElapsedIfMissing(response, startNanos, usedFallback = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Transparent runtime fallback to the Kotlin engine on native failure.
                }
            }
            return runKotlinEngine(
                request = request,
                startNanos = startNanos,
                usedFallback = true,
            )
        }

        return runKotlinEngine(
            request = request,
            startNanos = startNanos,
            usedFallback = false,
        )
    }

    private suspend fun runKotlinEngine(
        request: DecodeRequest,
        startNanos: Long,
        usedFallback: Boolean,
    ): DecodeResponse {
        val isLiteral = request.verbatimMode == VerbatimMode.LITERAL
        val ready =
            if (isLiteral) {
                kotlinEngine.isReadyForLiteral()
            } else {
                kotlinEngine.isReadyForTouch()
            }
        if (!ready) {
            return safeFallbackResponse(
                request = request,
                engineId = kotlinEngine.engineId,
                startNanos = startNanos,
                usedFallback = usedFallback,
            )
        }

        return try {
            currentCoroutineContext().ensureActive()
            val response = kotlinEngine.decode(request)
            currentCoroutineContext().ensureActive()
            stampElapsedIfMissing(response, startNanos, usedFallback = usedFallback)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            safeFallbackResponse(
                request = request,
                engineId = kotlinEngine.engineId,
                startNanos = startNanos,
                usedFallback = usedFallback,
            )
        }
    }

    private fun stampElapsedIfMissing(
        response: DecodeResponse,
        startNanos: Long,
        usedFallback: Boolean,
    ): DecodeResponse {
        val elapsedMicros =
            if (response.metadata.elapsedMicros > 0L) {
                response.metadata.elapsedMicros
            } else {
                ((System.nanoTime() - startNanos) / 1_000L).coerceAtLeast(0L)
            }
        return response.copy(
            metadata =
                response.metadata.copy(
                    elapsedMicros = elapsedMicros,
                    usedFallback = response.metadata.usedFallback || usedFallback,
                ),
        )
    }

    private fun safeFallbackResponse(
        request: DecodeRequest,
        engineId: String,
        startNanos: Long,
        usedFallback: Boolean,
    ): DecodeResponse {
        val elapsedMicros = ((System.nanoTime() - startNanos) / 1_000L).coerceAtLeast(0L)
        return if (request.typedText.isNotEmpty()) {
            DecodeResponse.verbatim(
                text = request.typedText,
                requestId = request.requestId,
                sessionId = request.sessionId,
                generation = request.generation,
                engineId = engineId,
                elapsedMicros = elapsedMicros,
                degraded = true,
                usedFallback = usedFallback,
            )
        } else {
            DecodeResponse.empty(
                requestId = request.requestId,
                sessionId = request.sessionId,
                generation = request.generation,
                engineId = engineId,
                elapsedMicros = elapsedMicros,
                degraded = true,
                usedFallback = usedFallback,
            )
        }
    }

    private fun shouldPreferNative(): Boolean {
        val engine = nativeEngine
        return useNativeDecoder && engine != null && engine.isReadyForTouch()
    }

    private fun selectEngineForWarm(): DecoderEngine {
        val engine = nativeEngine
        return if (useNativeDecoder && engine != null && engine.isReadyForTouch()) {
            engine
        } else {
            kotlinEngine
        }
    }
}
