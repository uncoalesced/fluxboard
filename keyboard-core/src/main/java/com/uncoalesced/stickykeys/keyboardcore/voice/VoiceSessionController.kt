// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

interface PcmAudioSource : AutoCloseable {
    fun start(): Boolean

    fun readChunk(dest: ShortArray): Int

    fun stop()

    override fun close()
}

object AndroidPcmAudioSourceFactory {
    @SuppressLint("MissingPermission")
    fun create(): PcmAudioSource = AndroidAudioRecordSource()
}

private class AndroidAudioRecordSource : PcmAudioSource {
    @Volatile
    private var recorder: AudioRecord? = null

    @SuppressLint("MissingPermission")
    override fun start(): Boolean =
        runCatching {
            val minBytes =
                AudioRecord
                    .getMinBufferSize(
                        SherpaVoiceBackendFactory.SAMPLE_RATE_HZ,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    ).coerceAtLeast(8192)
            val rec =
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SherpaVoiceBackendFactory.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBytes * 2,
                )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            recorder = rec
            rec.startRecording()
            rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrElse {
            runCatching { recorder?.release() }
            recorder = null
            false
        }

    override fun readChunk(dest: ShortArray): Int {
        val rec = recorder ?: return -1
        return runCatching { rec.read(dest, 0, dest.size) }.getOrDefault(-1)
    }

    override fun stop() {
        runCatching { recorder?.stop() }
    }

    override fun close() {
        stop()
        runCatching { recorder?.release() }
        recorder = null
    }
}

data class VoiceCommitTarget(
    val setComposingText: (String) -> Unit,
    val finishComposingText: () -> Unit,
)

/**
 * Coordinates 16 kHz microphone capture on a dedicated reader thread, Silero VAD segmentation
 * and ONNX decode on a worker coroutine, Main-thread InputConnection marshaling under a strict
 * session token, runtime 500 ms latency demotion, and idle memory unload.
 */
class VoiceSessionController(
    private val context: Context,
    private val store: VoiceModelStore,
    private val personalizer: VoicePersonalizer,
    private val backendFactory: VoiceBackendFactory = SherpaVoiceBackendFactory,
    private val audioSourceFactory: () -> PcmAudioSource = {
        AndroidPcmAudioSourceFactory.create()
    },
    private val commitDispatcher: (() -> Unit) -> Unit = { block ->
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    },
    private val onLatencyDemotion: (String) -> Unit = {},
) {
    private val releaseHook: () -> Unit = { releaseLoadedModelsBlocking() }

    init {
        store.registerSessionReleaseHook(releaseHook)
    }

    private val readerDispatcher =
        Executors
            .newSingleThreadExecutor { r ->
                Thread(r, "fluxboard-voice-audio").apply { isDaemon = true }
            }.asCoroutineDispatcher()
    private val decodeDispatcher =
        Executors
            .newSingleThreadExecutor { r ->
                Thread(r, "fluxboard-voice-decode").apply { isDaemon = true }
            }.asCoroutineDispatcher()

    private val readerScope = CoroutineScope(SupervisorJob() + readerDispatcher)
    private val decodeScope = CoroutineScope(SupervisorJob() + decodeDispatcher)

    private val _state = MutableStateFlow<VoiceSessionState>(VoiceSessionState.Idle)
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    private val sessionCounter = AtomicLong(0L)
    private val listening = AtomicBoolean(false)
    private val consecutiveSlowDecodes = AtomicInteger(0)

    @Volatile
    private var activeSessionToken: Long = 0L

    @Volatile
    private var audioSource: PcmAudioSource? = null

    private var readerJob: Job? = null
    private var decodeJob: Job? = null
    private var idleUnloadJob: Job? = null

    private var cachedRecognizer: SpeechRecognizerBackend? = null
    private var cachedModelId: String? = null
    private var cachedVad: VadBackend? = null

    @Volatile
    var isModelLoaded: Boolean = false
        private set

    fun startSession(
        manifest: VoiceModelManifest,
        spec: VoiceModelSpec,
        englishVariant: EnglishVariant,
        isIncognitoOrSensitive: Boolean,
        commitTarget: VoiceCommitTarget,
    ) {
        if (isIncognitoOrSensitive) return
        idleUnloadJob?.cancel()
        invalidateAndStopNow()

        val token = sessionCounter.incrementAndGet()
        activeSessionToken = token
        listening.set(true)
        _state.value = VoiceSessionState.Listening(0f, "", spec.id)

        val audioChannel =
            Channel<AudioFrame>(
                capacity = AUDIO_CHANNEL_CAPACITY,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )

        decodeJob =
            decodeScope.launch {
                runDecodeLoop(
                    token = token,
                    manifest = manifest,
                    spec = spec,
                    audioChannel = audioChannel,
                    englishVariant = englishVariant,
                    isIncognitoOrSensitive = isIncognitoOrSensitive,
                    commitTarget = commitTarget,
                )
            }

        readerJob =
            readerScope.launch {
                runReaderLoop(token = token, audioChannel = audioChannel)
            }
    }

    fun updateDownloadProgress(
        modelId: String,
        progressPercent: Int,
    ) {
        _state.value =
            VoiceSessionState.DownloadingRequired(
                modelId,
                progressPercent.coerceIn(0, 100),
            )
    }

    fun reportPermissionRequired() {
        _state.value = VoiceSessionState.PermissionRequired
    }

    fun reportModelMissing(recommendedModelId: String) {
        _state.value = VoiceSessionState.ModelMissing(recommendedModelId)
    }

    fun reportError(message: String) {
        _state.value = VoiceSessionState.Error(message)
    }

    fun resetStateToIdle() {
        if (!listening.get()) {
            _state.value = VoiceSessionState.Idle
        }
    }

    /**
     * Stops microphone capture. When [commitPending] is true, leaves [activeSessionToken] intact
     * so the decoder flushes trailing speech and closes the composing span cleanly; when false,
     * invalidates immediately so no further editor mutations occur.
     */
    fun stopListening(
        commitPending: Boolean,
        commitTarget: VoiceCommitTarget? = null,
    ) {
        if (!commitPending) {
            invalidateAndStopNow()
            return
        }
        listening.set(false)
        runCatching { audioSource?.stop() }
        if (decodeJob?.isActive != true) {
            val token = activeSessionToken
            if (commitTarget != null) {
                dispatchGuarded(token) { commitTarget.finishComposingText() }
            }
            _state.value = VoiceSessionState.Idle
            scheduleIdleUnloadIfLoaded()
        }
    }

    /**
     * Synchronous-safe abort for `onWindowHidden`, `onStartInputView` field change, and `onDestroy`.
     * Never calls `AudioRecord.release()` across threads; signals `stop()` so the reader's `finally`
     * owns native teardown after `readChunk` unblocks.
     */
    fun invalidateAndStopNow() {
        activeSessionToken = sessionCounter.incrementAndGet()
        listening.set(false)
        runCatching { audioSource?.stop() }
        readerJob?.cancel()
        decodeJob?.cancel()
        _state.value = VoiceSessionState.Idle
        scheduleIdleUnloadIfLoaded()
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            releaseLoadedModelsNow()
        }
    }

    fun releaseLoadedModelsNow() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        invalidateAndStopNow()
        decodeScope.launch {
            unloadBackendsInternal()
        }
    }

    internal fun releaseLoadedModelsBlocking(timeoutMs: Long = 2_000L) {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        invalidateAndStopNow()
        val done = java.util.concurrent.CountDownLatch(1)
        decodeScope.launch {
            try {
                unloadBackendsInternal()
            } finally {
                done.countDown()
            }
        }
        runCatching { done.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }

    fun shutdown() {
        store.clearSessionReleaseHook(releaseHook)
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        invalidateAndStopNow()
        readerScope.cancel()
        decodeScope.launch {
            try {
                unloadBackendsInternal()
            } finally {
                runCatching { readerDispatcher.close() }
                runCatching { decodeDispatcher.close() }
            }
        }
    }

    private suspend fun runReaderLoop(
        token: Long,
        audioChannel: Channel<AudioFrame>,
    ) {
        val source = audioSourceFactory()
        audioSource = source
        try {
            if (!runCatching { source.start() }.getOrDefault(false)) {
                if (isCurrentToken(token)) {
                    _state.value = VoiceSessionState.Error("Microphone unavailable")
                }
                listening.set(false)
                audioChannel.close()
                return
            }

            val pcmChunk = ShortArray(SherpaVoiceBackendFactory.VAD_WINDOW_SAMPLES)
            while (listening.get() && isCurrentToken(token)) {
                val read = source.readChunk(pcmChunk)
                if (read <= 0) {
                    delay(10)
                    continue
                }
                val floats = FloatArray(read)
                var sumSq = 0.0
                for (i in 0 until read) {
                    val v = pcmChunk[i] / 32768.0f
                    floats[i] = v
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / read).toFloat().coerceIn(0f, 1f)
                audioChannel.trySend(AudioFrame(floats, rms))
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            if (isCurrentToken(token)) {
                _state.value = VoiceSessionState.Error("Microphone capture error")
            }
        } finally {
            runCatching { source.close() }
            if (audioSource === source) {
                audioSource = null
            }
            audioChannel.close()
        }
    }

    private suspend fun runDecodeLoop(
        token: Long,
        manifest: VoiceModelManifest,
        spec: VoiceModelSpec,
        audioChannel: Channel<AudioFrame>,
        englishVariant: EnglishVariant,
        isIncognitoOrSensitive: Boolean,
        commitTarget: VoiceCommitTarget,
    ) {
        try {
            val modelDir = store.modelDir(spec.id)
            if (!store.isModelInstalled(manifest, spec.id)) {
                listening.set(false)
                if (isCurrentToken(token)) {
                    _state.value = VoiceSessionState.ModelMissing(spec.id)
                }
                return
            }

            val recognizer =
                runCatching { obtainRecognizer(spec, modelDir) }.getOrElse {
                    listening.set(false)
                    if (isCurrentToken(token)) {
                        _state.value = VoiceSessionState.Error("Failed to initialize speech engine")
                    }
                    return
                }
            val vad =
                runCatching { obtainVad(manifest.vad.assetPath) }.getOrElse {
                    listening.set(false)
                    if (isCurrentToken(token)) {
                        _state.value =
                            VoiceSessionState.Error("Failed to initialize voice detector")
                    }
                    return
                }

            vad.reset()
            val utteranceBuffer = FloatArray(MAX_UTTERANCE_SAMPLES)
            var bufferedSamples = 0
            var silenceSamples = 0
            var lastPartialDecodeMs = System.currentTimeMillis()
            var lastPartialText = ""

            for (frame in audioChannel) {
                if (!isCurrentToken(token)) break
                vad.acceptWaveform(frame.samples)

                val speechActive = vad.isSpeechDetected()
                if (speechActive) {
                    silenceSamples = 0
                } else if (bufferedSamples > 0) {
                    silenceSamples += frame.samples.size
                }

                if (speechActive || bufferedSamples > 0) {
                    val copyCount =
                        frame.samples.size.coerceAtMost(MAX_UTTERANCE_SAMPLES - bufferedSamples)
                    if (copyCount > 0) {
                        System.arraycopy(
                            frame.samples,
                            0,
                            utteranceBuffer,
                            bufferedSamples,
                            copyCount,
                        )
                        bufferedSamples += copyCount
                    }
                }

                if (vad.hasSegment()) {
                    silenceSamples = 0
                    while (vad.hasSegment() && isCurrentToken(token)) {
                        val segment = vad.popSegment()
                        bufferedSamples = 0
                        if (segment != null && segment.isNotEmpty()) {
                            decodeAndCommitSegment(
                                token = token,
                                samples = segment,
                                spec = spec,
                                recognizer = recognizer,
                                englishVariant = englishVariant,
                                isIncognitoOrSensitive = isIncognitoOrSensitive,
                                commitTarget = commitTarget,
                            )
                            lastPartialText = ""
                        }
                    }
                } else if (
                    !speechActive &&
                    bufferedSamples > 0 &&
                    silenceSamples >= SILENCE_RESET_SAMPLES
                ) {
                    // Drop single-frame noise triggers that never produced a speech segment so we do
                    // not keep appending and re-decoding 30 seconds of silence.
                    bufferedSamples = 0
                    silenceSamples = 0
                    if (lastPartialText.isNotEmpty() && isCurrentToken(token)) {
                        lastPartialText = ""
                        dispatchGuarded(token) {
                            commitTarget.setComposingText("")
                            commitTarget.finishComposingText()
                        }
                    } else {
                        lastPartialText = ""
                    }
                } else if (audioChannel.isEmpty && isCurrentToken(token)) {
                    val now = System.currentTimeMillis()
                    if (bufferedSamples >= MIN_PARTIAL_SAMPLES &&
                        now - lastPartialDecodeMs >= PARTIAL_INTERVAL_MS
                    ) {
                        lastPartialDecodeMs = now
                        val partialRaw =
                            recognizer.transcribe(
                                utteranceBuffer.copyOf(bufferedSamples),
                                SherpaVoiceBackendFactory.SAMPLE_RATE_HZ,
                            )
                        if (partialRaw.isNotBlank() && isCurrentToken(token)) {
                            val personalized =
                                personalizer.personalize(
                                    partialRaw,
                                    englishVariant,
                                    isIncognitoOrSensitive,
                                )
                            if (personalized != lastPartialText) {
                                lastPartialText = personalized
                                dispatchGuarded(token) {
                                    commitTarget.setComposingText(personalized)
                                }
                            }
                        }
                    }
                }

                if (isCurrentToken(token)) {
                    _state.value = VoiceSessionState.Listening(frame.rms, lastPartialText, spec.id)
                }

                if (bufferedSamples >= MAX_UTTERANCE_SAMPLES && isCurrentToken(token)) {
                    val full = utteranceBuffer.copyOf(bufferedSamples)
                    bufferedSamples = 0
                    vad.reset()
                    decodeAndCommitSegment(
                        token = token,
                        samples = full,
                        spec = spec,
                        recognizer = recognizer,
                        englishVariant = englishVariant,
                        isIncognitoOrSensitive = isIncognitoOrSensitive,
                        commitTarget = commitTarget,
                    )
                    lastPartialText = ""
                }
            }

            // Flush Silero VAD tail when user stopped cleanly while session token is still valid.
            if (isCurrentToken(token)) {
                _state.value = VoiceSessionState.Processing(spec.id)
                vad.flush()
                var flushedAny = false
                while (vad.hasSegment() && isCurrentToken(token)) {
                    val segment = vad.popSegment()
                    if (segment != null && segment.isNotEmpty()) {
                        flushedAny = true
                        decodeAndCommitSegment(
                            token = token,
                            samples = segment,
                            spec = spec,
                            recognizer = recognizer,
                            englishVariant = englishVariant,
                            isIncognitoOrSensitive = isIncognitoOrSensitive,
                            commitTarget = commitTarget,
                        )
                    }
                }
                if (!flushedAny && bufferedSamples >= MIN_FINAL_SAMPLES && isCurrentToken(token)) {
                    decodeAndCommitSegment(
                        token = token,
                        samples = utteranceBuffer.copyOf(bufferedSamples),
                        spec = spec,
                        recognizer = recognizer,
                        englishVariant = englishVariant,
                        isIncognitoOrSensitive = isIncognitoOrSensitive,
                        commitTarget = commitTarget,
                    )
                } else if (isCurrentToken(token)) {
                    dispatchGuarded(token) { commitTarget.finishComposingText() }
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            if (isCurrentToken(token)) {
                _state.value = VoiceSessionState.Error("Speech recognition error")
            }
        } finally {
            listening.set(false)
            audioChannel.close()
            if (isCurrentToken(token) && _state.value !is VoiceSessionState.Error) {
                _state.value = VoiceSessionState.Idle
            }
            scheduleIdleUnloadIfLoaded()
        }
    }

    private fun decodeAndCommitSegment(
        token: Long,
        samples: FloatArray,
        spec: VoiceModelSpec,
        recognizer: SpeechRecognizerBackend,
        englishVariant: EnglishVariant,
        isIncognitoOrSensitive: Boolean,
        commitTarget: VoiceCommitTarget,
    ) {
        val raw = runDecodeTimed(spec, recognizer, samples)
        if (!isCurrentToken(token)) return
        if (raw.isBlank()) {
            dispatchGuarded(token) { commitTarget.finishComposingText() }
            return
        }
        val personalized =
            personalizer.personalize(raw, englishVariant, isIncognitoOrSensitive)
        if (!isCurrentToken(token)) return
        if (personalized.isBlank()) {
            dispatchGuarded(token) { commitTarget.finishComposingText() }
            return
        }
        dispatchGuarded(token) {
            commitTarget.setComposingText("$personalized ")
            commitTarget.finishComposingText()
        }
    }

    private fun dispatchGuarded(
        token: Long,
        block: () -> Unit,
    ) {
        commitDispatcher {
            if (isCurrentToken(token)) {
                block()
            }
        }
    }

    private fun runDecodeTimed(
        spec: VoiceModelSpec,
        recognizer: SpeechRecognizerBackend,
        samples: FloatArray,
    ): String {
        val t0 = System.nanoTime()
        val text = recognizer.transcribe(samples, SherpaVoiceBackendFactory.SAMPLE_RATE_HZ)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        if (elapsedMs > DeviceVoiceProfile.TARGET_MAX_LATENCY_MS) {
            if (consecutiveSlowDecodes.incrementAndGet() >= SLOW_DECODE_DEMOTE_STREAK) {
                consecutiveSlowDecodes.set(0)
                val lower = DeviceVoiceProfile.nextLowerTierModel(spec.id)
                if (lower != spec.id) {
                    onLatencyDemotion(lower)
                }
            }
        } else {
            consecutiveSlowDecodes.set(0)
        }
        return text
    }

    private fun obtainRecognizer(
        spec: VoiceModelSpec,
        modelDir: File,
    ): SpeechRecognizerBackend {
        val existing = cachedRecognizer
        if (existing != null && cachedModelId == spec.id) {
            return existing
        }
        cachedRecognizer?.close()
        cachedRecognizer = null
        cachedModelId = null
        store.activeModelId = spec.id
        val created =
            try {
                backendFactory.createRecognizer(
                    spec = spec,
                    modelDir = modelDir,
                    threads = DEFAULT_THREADS,
                )
            } catch (t: Throwable) {
                store.activeModelId = null
                isModelLoaded = false
                throw t
            }
        cachedRecognizer = created
        cachedModelId = spec.id
        isModelLoaded = true
        return created
    }

    private fun obtainVad(vadAssetPath: String): VadBackend {
        val existing = cachedVad
        if (existing != null) return existing
        val created = backendFactory.createVad(context.assets, vadAssetPath)
        cachedVad = created
        return created
    }

    private fun scheduleIdleUnloadIfLoaded() {
        idleUnloadJob?.cancel()
        if (cachedRecognizer == null && cachedVad == null) return
        idleUnloadJob =
            decodeScope.launch {
                delay(IDLE_UNLOAD_DELAY_MS)
                if (!listening.get()) {
                    unloadBackendsInternal()
                }
            }
    }

    private fun unloadBackendsInternal() {
        cachedRecognizer?.close()
        cachedRecognizer = null
        cachedModelId = null
        cachedVad?.close()
        cachedVad = null
        store.activeModelId = null
        isModelLoaded = false
    }

    private fun isCurrentToken(token: Long): Boolean = token == activeSessionToken

    private data class AudioFrame(
        val samples: FloatArray,
        val rms: Float,
    )

    companion object {
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
        private const val DEFAULT_THREADS = 2
        private const val AUDIO_CHANNEL_CAPACITY = 32
        private const val PARTIAL_INTERVAL_MS = 300L
        private const val MIN_PARTIAL_SAMPLES = 4800 // 300 ms @ 16 kHz
        private const val MIN_FINAL_SAMPLES = 2400 // 150 ms @ 16 kHz

        // 1.0 s > Silero minSilenceDuration (0.35 s)
        private const val SILENCE_RESET_SAMPLES = 16_000
        private const val MAX_UTTERANCE_SAMPLES = 16_000 * 30 // 30 s cap
        private const val SLOW_DECODE_DEMOTE_STREAK = 2
        private const val IDLE_UNLOAD_DELAY_MS = 60_000L
    }
}
