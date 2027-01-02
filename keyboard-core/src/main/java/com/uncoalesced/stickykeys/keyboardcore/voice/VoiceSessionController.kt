// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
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
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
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

    @Volatile
    private var agcEffect: AutomaticGainControl? = null

    @Volatile
    private var nsEffect: NoiseSuppressor? = null

    @SuppressLint("MissingPermission")
    override fun start(): Boolean =
        runCatching {
            val minBytes =
                AudioRecord
                    .getMinBufferSize(
                        TinyAsrVoiceBackendFactory.SAMPLE_RATE_HZ,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    ).coerceAtLeast(8192)
            val rec =
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    TinyAsrVoiceBackendFactory.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBytes * 2,
                )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            val sessionId = rec.audioSessionId
            agcEffect =
                runCatching {
                    if (AutomaticGainControl.isAvailable()) {
                        AutomaticGainControl.create(sessionId)?.apply { enabled = true }
                    } else {
                        null
                    }
                }.getOrNull()
            nsEffect =
                runCatching {
                    if (NoiseSuppressor.isAvailable()) {
                        NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                    } else {
                        null
                    }
                }.getOrNull()
            recorder = rec
            rec.startRecording()
            rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
        }.getOrElse {
            releaseEffects()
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
        releaseEffects()
        runCatching { recorder?.release() }
        recorder = null
    }

    private fun releaseEffects() {
        runCatching { agcEffect?.release() }
        agcEffect = null
        runCatching { nsEffect?.release() }
        nsEffect = null
    }
}

/**
 * Adaptive software AGC + noise-floor gate + soft-knee limiter for arm's-length voice capture.
 * Leaves quiet ambient noise below [NOISE_FLOOR_RMS] unamplified so Silero VAD does not false-fire.
 */
internal class SoftwareAgc(
    private val noiseFloorRms: Float = NOISE_FLOOR_RMS,
    private val targetRms: Float = TARGET_RMS,
    private val minGain: Float = MIN_GAIN,
    private val maxGain: Float = MAX_GAIN,
) {
    private var currentGain: Float = minGain

    fun processFrame(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSq = 0.0
        for (s in samples) {
            sumSq += s * s
        }
        val inputRms = sqrt(sumSq / samples.size).toFloat()
        if (inputRms < noiseFloorRms) {
            currentGain += (minGain - currentGain) * 0.08f
            return inputRms.coerceIn(0f, 1f)
        }
        val desiredGain = (targetRms / inputRms).coerceIn(minGain, maxGain)
        val alpha = if (desiredGain < currentGain) 0.35f else 0.18f
        currentGain += (desiredGain - currentGain) * alpha

        var outSumSq = 0.0
        for (i in samples.indices) {
            val amplified = samples[i] * currentGain
            val limited = softLimit(amplified)
            samples[i] = limited
            outSumSq += limited * limited
        }
        return sqrt(outSumSq / samples.size).toFloat().coerceIn(0f, 1f)
    }

    private fun softLimit(x: Float): Float {
        val mag = abs(x)
        if (mag <= SOFT_KNEE) return x
        val excess = mag - SOFT_KNEE
        val compressed = SOFT_KNEE + 0.15f * (excess / (1f + excess))
        return (if (x >= 0f) compressed else -compressed).coerceIn(-1f, 1f)
    }

    companion object {
        const val NOISE_FLOOR_RMS = 0.008f
        const val TARGET_RMS = 0.18f
        const val MIN_GAIN = 1.0f
        const val MAX_GAIN = 4.0f
        private const val SOFT_KNEE = 0.85f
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
    private val backendFactory: VoiceBackendFactory = TinyAsrVoiceBackendFactory,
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
    private val tinyAsrBeamWidth: Int = DEFAULT_TINYASR_BEAM_WIDTH,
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

    @Volatile
    private var activeSessionToken: Long = 0L

    @Volatile
    private var audioSource: PcmAudioSource? = null

    private var readerJob: Job? = null
    private var decodeJob: Job? = null
    private var idleUnloadJob: Job? = null

    private var cachedRecognizer: SpeechRecognizerBackend? = null
    private var cachedModelId: String? = null

    @Volatile
    var isModelLoaded: Boolean = false
        private set

    fun startSession(
        manifest: VoiceModelManifest,
        spec: VoiceModelSpec,
        englishVariant: EnglishVariant,
        isIncognitoOrSensitive: Boolean,
        commitTarget: VoiceCommitTarget,
        silenceTimeoutMs: Long = DEFAULT_SILENCE_TIMEOUT_MS,
        hotwordsProvider: (() -> File?)? = null,
        onAutoStopHaptic: () -> Unit = {},
        onSegmentCommitted: (String) -> Unit = {},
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
                    silenceTimeoutMs = silenceTimeoutMs,
                    hotwordsProvider = hotwordsProvider,
                    onAutoStopHaptic = onAutoStopHaptic,
                    onSegmentCommitted = onSegmentCommitted,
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
        invalidateAndStopNow()
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        readerScope.cancel()
        decodeScope.launch {
            try {
                unloadBackendsInternal()
            } finally {
                decodeScope.cancel()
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

            val pcmChunk = ShortArray(TinyAsrVoiceBackendFactory.VAD_WINDOW_SAMPLES)
            val agc = SoftwareAgc()
            while (listening.get() && isCurrentToken(token)) {
                val read = source.readChunk(pcmChunk)
                if (read < 0) {
                    android.util.Log.e(
                        "FluxBoardVoice",
                        "AudioRecord read failed with code=$read",
                    )
                    if (listening.get() && isCurrentToken(token)) {
                        _state.value = VoiceSessionState.Error("Microphone capture error")
                    }
                    listening.set(false)
                    break
                }
                if (read == 0) {
                    delay(10)
                    continue
                }
                val floats = FloatArray(read)
                for (i in 0 until read) {
                    floats[i] = pcmChunk[i] / 32768.0f
                }
                val rms = agc.processFrame(floats)
                audioChannel.trySend(AudioFrame(floats, rms))
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            if (listening.get() && isCurrentToken(token)) {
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
        silenceTimeoutMs: Long,
        hotwordsProvider: (() -> File?)?,
        onAutoStopHaptic: () -> Unit,
        onSegmentCommitted: (String) -> Unit,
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
                runCatching { obtainRecognizer(spec, modelDir, null) }.getOrElse { t ->
                    android.util.Log.e(
                        "FluxBoardVoice",
                        "Failed to initialize speech engine for ${spec.id}",
                        t,
                    )
                    listening.set(false)
                    if (isCurrentToken(token)) {
                        _state.value = VoiceSessionState.Error("Failed to initialize speech engine")
                    }
                    return
                }

            val streaming = recognizer as? StreamingSpeechRecognizerBackend
            if (streaming == null) {
                listening.set(false)
                if (isCurrentToken(token)) {
                    _state.value = VoiceSessionState.Error("Unsupported speech engine backend")
                }
                return
            }
            runStreamingDecodeLoop(
                token = token,
                spec = spec,
                recognizer = streaming,
                audioChannel = audioChannel,
                englishVariant = englishVariant,
                isIncognitoOrSensitive = isIncognitoOrSensitive,
                commitTarget = commitTarget,
                silenceTimeoutMs = silenceTimeoutMs,
                onAutoStopHaptic = onAutoStopHaptic,
                onSegmentCommitted = onSegmentCommitted,
            )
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

    private suspend fun runStreamingDecodeLoop(
        token: Long,
        spec: VoiceModelSpec,
        recognizer: StreamingSpeechRecognizerBackend,
        audioChannel: Channel<AudioFrame>,
        englishVariant: EnglishVariant,
        isIncognitoOrSensitive: Boolean,
        commitTarget: VoiceCommitTarget,
        silenceTimeoutMs: Long,
        onAutoStopHaptic: () -> Unit,
        onSegmentCommitted: (String) -> Unit,
    ) {
        val langCode =
            spec.supportedLanguages.firstOrNull { it.equals("en", ignoreCase = true) }
                ?: spec.languageTag.ifBlank { TinyAsrManifest.DEFAULT_LANGUAGE_CODE }
        val streamHandle =
            runCatching { recognizer.startStream(langCode, tinyAsrBeamWidth) }.getOrElse { t ->
                android.util.Log.e(
                    "FluxBoardVoice",
                    "Failed to start streaming ASR session for ${spec.id} ($langCode)",
                    t,
                )
                listening.set(false)
                if (isCurrentToken(token)) {
                    _state.value = VoiceSessionState.Error("Failed to start speech session")
                }
                return
            }

        try {
            val clampedSilenceMs =
                silenceTimeoutMs.coerceIn(MIN_SILENCE_TIMEOUT_MS, MAX_SILENCE_TIMEOUT_MS)
            val silenceTimeoutSamples =
                ((clampedSilenceMs * TinyAsrVoiceBackendFactory.SAMPLE_RATE_HZ) / 1000L).toInt()
            var hasDetectedSpeechInSession = false
            var trailingSilenceSamples = 0
            var totalSilentSamples = 0
            var lastPartialText = ""

            for (frame in audioChannel) {
                if (!isCurrentToken(token)) break
                val update = recognizer.feedStream(streamHandle, frame.samples, frame.samples.size)
                if (!isCurrentToken(token)) break

                val rmsActive = frame.rms >= STREAMING_SPEECH_RMS_THRESHOLD
                val textActive =
                    (update.hasCommit && update.committedText.isNotBlank()) ||
                        (update.hasPartial && update.partialText.isNotBlank())

                if (textActive || rmsActive) {
                    if (textActive) {
                        hasDetectedSpeechInSession = true
                    }
                    trailingSilenceSamples = 0
                    totalSilentSamples = 0
                } else {
                    if (hasDetectedSpeechInSession) {
                        trailingSilenceSamples += frame.samples.size
                    } else {
                        totalSilentSamples += frame.samples.size
                    }
                }

                if (update.hasCommit && update.committedText.isNotBlank()) {
                    hasDetectedSpeechInSession = true
                    val personalized =
                        personalizer.personalize(
                            update.committedText,
                            englishVariant,
                            isIncognitoOrSensitive,
                        )
                    if (personalized.isNotBlank() && isCurrentToken(token)) {
                        lastPartialText = ""
                        dispatchGuarded(token) {
                            commitTarget.setComposingText("$personalized ")
                            commitTarget.finishComposingText()
                            onSegmentCommitted(personalized)
                        }
                    }
                }

                if (update.hasPartial) {
                    val rawPartial = update.partialText.trim()
                    val personalizedPartial =
                        if (rawPartial.isNotEmpty()) {
                            personalizer.personalize(
                                rawPartial,
                                englishVariant,
                                isIncognitoOrSensitive,
                            )
                        } else {
                            ""
                        }
                    if (personalizedPartial.isNotEmpty()) {
                        hasDetectedSpeechInSession = true
                    }
                    if (personalizedPartial != lastPartialText && isCurrentToken(token)) {
                        lastPartialText = personalizedPartial
                        dispatchGuarded(token) {
                            commitTarget.setComposingText(personalizedPartial)
                        }
                    }
                }

                if (isCurrentToken(token)) {
                    _state.value = VoiceSessionState.Listening(frame.rms, lastPartialText, spec.id)
                }

                // End-of-utterance trigger from TinyASR's EOU head or trailing silence timeout.
                if (update.eouDetected && hasDetectedSpeechInSession) {
                    commitDispatcher { onAutoStopHaptic() }
                    listening.set(false)
                    runCatching { audioSource?.stop() }
                    break
                }

                if (hasDetectedSpeechInSession &&
                    trailingSilenceSamples >= silenceTimeoutSamples
                ) {
                    commitDispatcher { onAutoStopHaptic() }
                    listening.set(false)
                    runCatching { audioSource?.stop() }
                    break
                }

                if (!hasDetectedSpeechInSession &&
                    totalSilentSamples >= NO_SPEECH_TIMEOUT_SAMPLES
                ) {
                    listening.set(false)
                    runCatching { audioSource?.stop() }
                    break
                }
            }

            // Full-context second pass on user tap-stop or EOU trigger.
            if (isCurrentToken(token)) {
                _state.value = VoiceSessionState.Processing(spec.id)
                val t0 = System.nanoTime()
                val finalUpdate = recognizer.finishStream(streamHandle)
                val secondPassMs = (System.nanoTime() - t0) / 1_000_000L
                android.util.Log.i(
                    "FluxBoardVoice",
                    "TinyASR second pass (${spec.id}, beam=$tinyAsrBeamWidth) took ${secondPassMs}ms",
                )
                if (isCurrentToken(token)) {
                    val committedText =
                        if (finalUpdate.hasCommit && finalUpdate.committedText.isNotBlank()) {
                            personalizer.personalize(
                                finalUpdate.committedText,
                                englishVariant,
                                isIncognitoOrSensitive,
                            )
                        } else {
                            ""
                        }
                    if (committedText.isNotBlank() && isCurrentToken(token)) {
                        lastPartialText = ""
                        dispatchGuarded(token) {
                            commitTarget.setComposingText("$committedText ")
                            commitTarget.finishComposingText()
                            onSegmentCommitted(committedText)
                        }
                    } else {
                        val hadPartial = lastPartialText.isNotEmpty()
                        lastPartialText = ""
                        dispatchGuarded(token) {
                            if (hadPartial) {
                                commitTarget.setComposingText("")
                            }
                            commitTarget.finishComposingText()
                        }
                    }
                }
            }
        } finally {
            runCatching { recognizer.destroyStream(streamHandle) }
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

    private fun obtainRecognizer(
        spec: VoiceModelSpec,
        modelDir: File,
        hotwordsFile: String? = null,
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
                    hotwordsFile = hotwordsFile,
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

    private fun scheduleIdleUnloadIfLoaded() {
        idleUnloadJob?.cancel()
        if (cachedRecognizer == null) return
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
        private const val DEFAULT_SILENCE_TIMEOUT_MS = 1_800L
        private const val MIN_SILENCE_TIMEOUT_MS = 1_000L
        private const val MAX_SILENCE_TIMEOUT_MS = 4_000L
        private const val NO_SPEECH_TIMEOUT_SAMPLES = 16_000 * 5 // 5 s @ 16 kHz
        private const val STREAMING_SPEECH_RMS_THRESHOLD = 0.06f
        private const val IDLE_UNLOAD_DELAY_MS = 60_000L
        const val DEFAULT_TINYASR_BEAM_WIDTH = 4
    }
}
