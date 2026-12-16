// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
    private var recorder: AudioRecord? = null

    @SuppressLint("MissingPermission")
    override fun start(): Boolean {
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
        return rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
    }

    override fun readChunk(dest: ShortArray): Int {
        val rec = recorder ?: return -1
        return rec.read(dest, 0, dest.size)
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
 * Coordinates 16 kHz microphone capture, Silero VAD segmentation, partial composing updates,
 * runtime 500 ms latency demotion, strict input-session guards, and idle model release.
 */
class VoiceSessionController(
    private val context: Context,
    private val store: VoiceModelStore,
    private val personalizer: VoicePersonalizer,
    private val backendFactory: VoiceBackendFactory = SherpaVoiceBackendFactory,
    private val audioSourceFactory: () -> PcmAudioSource = {
        AndroidPcmAudioSourceFactory.create()
    },
    private val onLatencyDemotion: (String) -> Unit = {},
) {
    private val dispatcher =
        Executors
            .newSingleThreadExecutor { r ->
                Thread(r, "fluxboard-voice").apply {
                    isDaemon = true
                }
            }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _state = MutableStateFlow<VoiceSessionState>(VoiceSessionState.Idle)
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    private val sessionCounter = AtomicLong(0L)
    private val listening = AtomicBoolean(false)
    private val consecutiveSlowDecodes = AtomicInteger(0)

    @Volatile
    private var activeSessionToken: Long = 0L
    private var captureJob: Job? = null
    private var idleUnloadJob: Job? = null

    private var cachedRecognizer: SpeechRecognizerBackend? = null
    private var cachedModelId: String? = null
    private var cachedVad: VadBackend? = null

    @Volatile
    private var audioSource: PcmAudioSource? = null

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
        stopInternal(commitPending = false, commitTarget = null)

        val token = sessionCounter.incrementAndGet()
        activeSessionToken = token
        listening.set(true)
        _state.value = VoiceSessionState.Listening(0f, "", spec.id)

        captureJob =
            scope.launch {
                runCaptureLoop(
                    token = token,
                    manifest = manifest,
                    spec = spec,
                    englishVariant = englishVariant,
                    isIncognitoOrSensitive = isIncognitoOrSensitive,
                    commitTarget = commitTarget,
                )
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

    fun resetStateToIdle() {
        if (!listening.get()) {
            _state.value = VoiceSessionState.Idle
        }
    }

    /**
     * Stops active microphone capture immediately on the caller thread so a blocking `readChunk`
     * never delays teardown. When [commitPending] is false or session token has rolled (field switch
     * or window hidden), nothing is written to the editor.
     */
    fun stopListening(
        commitPending: Boolean,
        commitTarget: VoiceCommitTarget? = null,
    ) {
        if (!commitPending) {
            activeSessionToken = sessionCounter.incrementAndGet()
        }
        listening.set(false)
        runCatching { audioSource?.stop() }
        if (!commitPending) {
            _state.value = VoiceSessionState.Idle
            scheduleIdleUnload()
        } else if (
            captureJob?.isActive != true &&
            commitTarget != null &&
            isCurrentToken(activeSessionToken)
        ) {
            commitTarget.finishComposingText()
            _state.value = VoiceSessionState.Idle
            scheduleIdleUnload()
        }
    }

    /**
     * Synchronous-safe abort for `onWindowHidden`, `onStartInputView` field change, and `onDestroy`.
     */
    fun invalidateAndStopNow() {
        activeSessionToken = sessionCounter.incrementAndGet()
        listening.set(false)
        captureJob?.cancel()
        runCatching { audioSource?.close() }
        audioSource = null
        _state.value = VoiceSessionState.Idle
        scheduleIdleUnload()
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            releaseLoadedModelsNow()
        }
    }

    fun releaseLoadedModelsNow() {
        invalidateAndStopNow()
        scope.launch {
            unloadBackendsInternal()
        }
    }

    fun shutdown() {
        invalidateAndStopNow()
        scope.launch {
            unloadBackendsInternal()
        }
    }

    private suspend fun runCaptureLoop(
        token: Long,
        manifest: VoiceModelManifest,
        spec: VoiceModelSpec,
        englishVariant: EnglishVariant,
        isIncognitoOrSensitive: Boolean,
        commitTarget: VoiceCommitTarget,
    ) {
        val source = audioSourceFactory()
        audioSource = source
        if (!source.start()) {
            source.close()
            audioSource = null
            listening.set(false)
            if (isCurrentToken(token)) {
                _state.value = VoiceSessionState.Error("Microphone unavailable")
            }
            return
        }

        val modelDir = store.modelDir(spec.id)
        if (!store.isModelInstalled(manifest, spec.id)) {
            source.close()
            audioSource = null
            listening.set(false)
            if (isCurrentToken(token)) {
                _state.value = VoiceSessionState.ModelMissing(spec.id)
            }
            return
        }

        val recognizer =
            runCatching { obtainRecognizer(spec, modelDir) }.getOrElse {
                source.close()
                audioSource = null
                listening.set(false)
                if (isCurrentToken(token)) {
                    _state.value = VoiceSessionState.Error("Failed to initialize speech engine")
                }
                return
            }
        val vad =
            runCatching { obtainVad(manifest.vad.assetPath) }.getOrElse {
                source.close()
                audioSource = null
                listening.set(false)
                if (isCurrentToken(token)) {
                    _state.value = VoiceSessionState.Error("Failed to initialize voice detector")
                }
                return
            }

        vad.reset()
        val pcmChunk = ShortArray(SherpaVoiceBackendFactory.VAD_WINDOW_SAMPLES)
        val floatChunk = FloatArray(SherpaVoiceBackendFactory.VAD_WINDOW_SAMPLES)
        val utteranceBuffer = FloatArray(MAX_UTTERANCE_SAMPLES)
        var bufferedSamples = 0
        var lastPartialDecodeMs = System.currentTimeMillis()
        var lastPartialText = ""

        try {
            while (listening.get() && isCurrentToken(token)) {
                val read = source.readChunk(pcmChunk)
                if (read <= 0) {
                    delay(10)
                    continue
                }
                var sumSq = 0.0
                for (i in 0 until read) {
                    val v = pcmChunk[i] / 32768.0f
                    floatChunk[i] = v
                    sumSq += v * v
                }
                val rms = sqrt(sumSq / read).toFloat().coerceIn(0f, 1f)
                val slice = if (read == floatChunk.size) floatChunk else floatChunk.copyOf(read)
                vad.acceptWaveform(slice)

                if (vad.isSpeechDetected() || bufferedSamples > 0) {
                    val copyCount = read.coerceAtMost(MAX_UTTERANCE_SAMPLES - bufferedSamples)
                    if (copyCount > 0) {
                        System.arraycopy(slice, 0, utteranceBuffer, bufferedSamples, copyCount)
                        bufferedSamples += copyCount
                    }
                }

                // Completed Silero speech segment -> decode & commit immediately
                if (vad.hasSegment()) {
                    val segment = vad.popSegment()
                    bufferedSamples = 0
                    if (segment != null && segment.isNotEmpty() && isCurrentToken(token)) {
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
                } else {
                    val now = System.currentTimeMillis()
                    if (bufferedSamples >= MIN_PARTIAL_SAMPLES &&
                        now - lastPartialDecodeMs >= PARTIAL_INTERVAL_MS &&
                        isCurrentToken(token)
                    ) {
                        lastPartialDecodeMs = now
                        val partialRaw =
                            runDecodeTimed(
                                spec,
                                recognizer,
                                utteranceBuffer.copyOf(bufferedSamples),
                            )
                        if (partialRaw.isNotBlank() && isCurrentToken(token)) {
                            val personalized =
                                personalizer
                                    .personalize(
                                        partialRaw,
                                        englishVariant,
                                        isIncognitoOrSensitive,
                                    ).finalText
                            if (personalized != lastPartialText) {
                                lastPartialText = personalized
                                commitTarget.setComposingText(personalized)
                            }
                        }
                    }
                }

                if (isCurrentToken(token)) {
                    _state.value = VoiceSessionState.Listening(rms, lastPartialText, spec.id)
                }

                if (bufferedSamples >= MAX_UTTERANCE_SAMPLES) {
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

            // Flush any trailing audio on user stop if token still valid
            if (isCurrentToken(token) && bufferedSamples >= MIN_FINAL_SAMPLES) {
                _state.value = VoiceSessionState.Processing(spec.id)
                val tail = utteranceBuffer.copyOf(bufferedSamples)
                decodeAndCommitSegment(
                    token = token,
                    samples = tail,
                    spec = spec,
                    recognizer = recognizer,
                    englishVariant = englishVariant,
                    isIncognitoOrSensitive = isIncognitoOrSensitive,
                    commitTarget = commitTarget,
                )
            }
        } finally {
            source.close()
            audioSource = null
            listening.set(false)
            if (isCurrentToken(token) && _state.value !is VoiceSessionState.Error) {
                _state.value = VoiceSessionState.Idle
            }
            scheduleIdleUnload()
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
        if (raw.isBlank() || !isCurrentToken(token)) return
        val personalized =
            personalizer.personalize(raw, englishVariant, isIncognitoOrSensitive).finalText
        if (!isCurrentToken(token) || personalized.isBlank()) return
        commitTarget.setComposingText("$personalized ")
        commitTarget.finishComposingText()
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

    private fun stopInternal(
        commitPending: Boolean,
        commitTarget: VoiceCommitTarget?,
    ) {
        if (!commitPending) {
            activeSessionToken = sessionCounter.incrementAndGet()
        }
        listening.set(false)
        runCatching { audioSource?.stop() }
        if (commitPending && commitTarget != null && isCurrentToken(activeSessionToken)) {
            commitTarget.finishComposingText()
        }
        _state.value = VoiceSessionState.Idle
        scheduleIdleUnload()
    }

    private fun obtainRecognizer(
        spec: VoiceModelSpec,
        modelDir: java.io.File,
    ): SpeechRecognizerBackend {
        val existing = cachedRecognizer
        if (existing != null && cachedModelId == spec.id) {
            return existing
        }
        cachedRecognizer?.close()
        store.activeModelId = spec.id
        val created =
            backendFactory.createRecognizer(
                spec = spec,
                modelDir = modelDir,
                threads = DEFAULT_THREADS,
            )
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

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob =
            scope.launch {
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

    companion object {
        private const val DEFAULT_THREADS = 2
        private const val PARTIAL_INTERVAL_MS = 300L
        private const val MIN_PARTIAL_SAMPLES = 4800 // 300 ms @ 16 kHz
        private const val MIN_FINAL_SAMPLES = 2400 // 150 ms @ 16 kHz
        private const val MAX_UTTERANCE_SAMPLES = 16_000 * 30 // 30 s cap
        private const val SLOW_DECODE_DEMOTE_STREAK = 2
        private const val IDLE_UNLOAD_DELAY_MS = 60_000L
    }
}
