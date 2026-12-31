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
import java.util.concurrent.atomic.AtomicInteger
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

            val pcmChunk = ShortArray(SherpaVoiceBackendFactory.VAD_WINDOW_SAMPLES)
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

            val hotwordsFile =
                if (!isIncognitoOrSensitive &&
                    spec.architecture == VoiceModelArchitecture.TRANSDUCER
                ) {
                    runCatching { hotwordsProvider?.invoke()?.absolutePath }.getOrNull()
                } else {
                    null
                }
            val recognizer =
                runCatching { obtainRecognizer(spec, modelDir, hotwordsFile) }.getOrElse { t ->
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

            if (recognizer is StreamingSpeechRecognizerBackend) {
                runStreamingDecodeLoop(
                    token = token,
                    spec = spec,
                    recognizer = recognizer,
                    audioChannel = audioChannel,
                    englishVariant = englishVariant,
                    isIncognitoOrSensitive = isIncognitoOrSensitive,
                    commitTarget = commitTarget,
                    silenceTimeoutMs = silenceTimeoutMs,
                    onAutoStopHaptic = onAutoStopHaptic,
                    onSegmentCommitted = onSegmentCommitted,
                )
                return
            }

            val vad =
                runCatching { obtainVad(manifest.vad.assetPath) }.getOrElse { t ->
                    android.util.Log.e(
                        "FluxBoardVoice",
                        "Failed to initialize voice detector (${manifest.vad.assetPath})",
                        t,
                    )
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
            val preRollBuffer = FloatArray(PRE_ROLL_SAMPLES)
            var preRollWritePos = 0
            var preRollCount = 0
            var silenceSamples = 0
            var hasDetectedSpeechInSession = false
            var trailingSilenceSamples = 0
            var totalSilentSamples = 0
            val clampedSilenceMs =
                silenceTimeoutMs.coerceIn(MIN_SILENCE_TIMEOUT_MS, MAX_SILENCE_TIMEOUT_MS)
            val silenceTimeoutSamples =
                ((clampedSilenceMs * SherpaVoiceBackendFactory.SAMPLE_RATE_HZ) / 1000L).toInt()
            var lastPartialDecodeMs = System.currentTimeMillis()
            var lastPartialText = ""

            for (frame in audioChannel) {
                if (!isCurrentToken(token)) break
                vad.acceptWaveform(frame.samples)

                val speechActive = vad.isSpeechDetected()
                if (speechActive) {
                    hasDetectedSpeechInSession = true
                    silenceSamples = 0
                    trailingSilenceSamples = 0
                    totalSilentSamples = 0
                } else {
                    if (bufferedSamples > 0) {
                        silenceSamples += frame.samples.size
                    }
                    if (hasDetectedSpeechInSession) {
                        trailingSilenceSamples += frame.samples.size
                    } else {
                        totalSilentSamples += frame.samples.size
                    }
                }

                if (!speechActive && bufferedSamples == 0) {
                    // Maintain rolling 200 ms pre-roll so soft initial consonants are kept.
                    for (s in frame.samples) {
                        preRollBuffer[preRollWritePos] = s
                        preRollWritePos = (preRollWritePos + 1) % PRE_ROLL_SAMPLES
                        if (preRollCount < PRE_ROLL_SAMPLES) preRollCount++
                    }
                }

                if (speechActive || bufferedSamples > 0) {
                    if (bufferedSamples == 0 && preRollCount > 0) {
                        val copyPreRoll = preRollCount.coerceAtMost(MAX_UTTERANCE_SAMPLES)
                        val startIdx =
                            (preRollWritePos - copyPreRoll + PRE_ROLL_SAMPLES) % PRE_ROLL_SAMPLES
                        for (j in 0 until copyPreRoll) {
                            utteranceBuffer[j] =
                                preRollBuffer[(startIdx + j) % PRE_ROLL_SAMPLES]
                        }
                        bufferedSamples += copyPreRoll
                        preRollCount = 0
                        preRollWritePos = 0
                    }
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
                    hasDetectedSpeechInSession = true
                    silenceSamples = 0
                    trailingSilenceSamples = 0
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
                                onSegmentCommitted = onSegmentCommitted,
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
                    // not keep appending and re-decoding silence.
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
                } else if (speechActive && audioChannel.isEmpty && isCurrentToken(token)) {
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
                        onSegmentCommitted = onSegmentCommitted,
                    )
                    lastPartialText = ""
                }

                // Automatic endpointing after configurable trailing silence once speech occurred.
                if (hasDetectedSpeechInSession &&
                    !speechActive &&
                    trailingSilenceSamples >= silenceTimeoutSamples
                ) {
                    commitDispatcher { onAutoStopHaptic() }
                    listening.set(false)
                    runCatching { audioSource?.stop() }
                    break
                }

                // No-speech timeout so an accidental mic tap closes gracefully.
                if (!hasDetectedSpeechInSession &&
                    totalSilentSamples >= NO_SPEECH_TIMEOUT_SAMPLES
                ) {
                    listening.set(false)
                    runCatching { audioSource?.stop() }
                    break
                }
            }

            // Flush Silero VAD tail when user or auto-endpoint stopped cleanly.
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
                            onSegmentCommitted = onSegmentCommitted,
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
                        onSegmentCommitted = onSegmentCommitted,
                    )
                } else if (isCurrentToken(token)) {
                    dispatchGuarded(token) { commitTarget.finishComposingText() }
                }
                bufferedSamples = 0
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
                ((clampedSilenceMs * SherpaVoiceBackendFactory.SAMPLE_RATE_HZ) / 1000L).toInt()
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

    private fun decodeAndCommitSegment(
        token: Long,
        samples: FloatArray,
        spec: VoiceModelSpec,
        recognizer: SpeechRecognizerBackend,
        englishVariant: EnglishVariant,
        isIncognitoOrSensitive: Boolean,
        commitTarget: VoiceCommitTarget,
        onSegmentCommitted: (String) -> Unit,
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
            onSegmentCommitted(personalized)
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
        private const val PRE_ROLL_SAMPLES = 3_200 // 200 ms @ 16 kHz
        private const val MAX_UTTERANCE_SAMPLES = 16_000 * 15 // 15 s rolling cap
        private const val DEFAULT_SILENCE_TIMEOUT_MS = 1_800L
        private const val MIN_SILENCE_TIMEOUT_MS = 1_000L
        private const val MAX_SILENCE_TIMEOUT_MS = 4_000L
        private const val NO_SPEECH_TIMEOUT_SAMPLES = 16_000 * 5 // 5 s @ 16 kHz
        private const val STREAMING_SPEECH_RMS_THRESHOLD = 0.06f
        private const val SLOW_DECODE_DEMOTE_STREAK = 2
        private const val IDLE_UNLOAD_DELAY_MS = 60_000L
        const val DEFAULT_TINYASR_BEAM_WIDTH = 4
    }
}
