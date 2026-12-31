// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

interface SpeechRecognizerBackend : AutoCloseable {
    fun transcribe(
        samples: FloatArray,
        sampleRate: Int,
    ): String

    override fun close()
}

interface VadBackend : AutoCloseable {
    fun acceptWaveform(samples: FloatArray)

    fun isSpeechDetected(): Boolean

    fun hasSegment(): Boolean

    fun popSegment(): FloatArray?

    fun flush()

    fun reset()

    override fun close()
}

interface VoiceBackendFactory {
    fun createRecognizer(
        spec: VoiceModelSpec,
        modelDir: File,
        threads: Int,
    ): SpeechRecognizerBackend

    fun createRecognizer(
        spec: VoiceModelSpec,
        modelDir: File,
        threads: Int,
        hotwordsFile: String?,
    ): SpeechRecognizerBackend = createRecognizer(spec, modelDir, threads)

    fun createVad(
        assets: AssetManager,
        vadAssetPath: String,
    ): VadBackend
}

data class VoiceBenchmarkResult(
    val modelId: String,
    val elapsedMs: Long,
    val transcript: String,
    val passes500MsCap: Boolean,
    val parakeetProjectedOk: Boolean,
)

object SherpaVoiceBackendFactory : VoiceBackendFactory {
    override fun createRecognizer(
        spec: VoiceModelSpec,
        modelDir: File,
        threads: Int,
    ): SpeechRecognizerBackend = createRecognizer(spec, modelDir, threads, null)

    override fun createRecognizer(
        spec: VoiceModelSpec,
        modelDir: File,
        threads: Int,
        hotwordsFile: String?,
    ): SpeechRecognizerBackend {
        if (spec.architecture == VoiceModelArchitecture.TINYASR) {
            val localName = spec.files.firstOrNull()?.localName ?: "${spec.id}.tzf"
            val asrFile = File(modelDir, localName)
            val vadFile =
                File(
                    File(modelDir.parentFile, VoiceModelStore.SHARED_VAD_DIR),
                    VoiceModelStore.SHARED_VAD_FILENAME,
                )
            val langCode =
                spec.supportedLanguages.firstOrNull { it.equals("en", ignoreCase = true) }
                    ?: spec.languageTag.ifBlank { TinyAsrManifest.DEFAULT_LANGUAGE_CODE }
            return TinyAsrEngine(
                asrModelFile = asrFile,
                vadModelFile = vadFile,
                defaultLangCode = langCode,
            )
        }

        val tokensPath = File(modelDir, "tokens.txt").absolutePath
        val safeThreads = threads.coerceIn(1, 4)

        val modelConfig =
            when (spec.architecture) {
                VoiceModelArchitecture.TINYASR -> error("Handled above")
                VoiceModelArchitecture.MOONSHINE_V2 -> {
                    OfflineModelConfig(
                        moonshine =
                            OfflineMoonshineModelConfig(
                                encoder = File(modelDir, "encoder_model.ort").absolutePath,
                                mergedDecoder =
                                    File(modelDir, "decoder_model_merged.ort").absolutePath,
                            ),
                        tokens = tokensPath,
                        numThreads = safeThreads,
                        provider = "cpu",
                        debug = false,
                    )
                }

                VoiceModelArchitecture.TRANSDUCER -> {
                    OfflineModelConfig(
                        transducer =
                            OfflineTransducerModelConfig(
                                encoder = File(modelDir, "encoder.int8.onnx").absolutePath,
                                decoder = File(modelDir, "decoder.int8.onnx").absolutePath,
                                joiner = File(modelDir, "joiner.int8.onnx").absolutePath,
                            ),
                        modelType = "nemo_transducer",
                        tokens = tokensPath,
                        numThreads = safeThreads,
                        provider = "cpu",
                        debug = false,
                    )
                }
            }

        val validHotwords =
            hotwordsFile?.takeIf {
                spec.architecture == VoiceModelArchitecture.TRANSDUCER &&
                    it.isNotBlank() &&
                    File(it).let { f -> f.isFile && f.length() > 0L }
            }
        val config =
            if (validHotwords != null) {
                OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE_HZ, featureDim = 80),
                    modelConfig = modelConfig,
                    decodingMethod = "modified_beam_search",
                    maxActivePaths = 4,
                    hotwordsFile = validHotwords,
                    hotwordsScore = 1.5f,
                )
            } else {
                OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE_HZ, featureDim = 80),
                    modelConfig = modelConfig,
                    decodingMethod = "greedy_search",
                )
            }
        val recognizer = OfflineRecognizer(null, config)
        return SherpaSpeechRecognizer(recognizer)
    }

    override fun createVad(
        assets: AssetManager,
        vadAssetPath: String,
    ): VadBackend {
        val silero =
            SileroVadModelConfig(
                model = vadAssetPath,
                threshold = VAD_THRESHOLD,
                minSilenceDuration = VAD_MIN_SILENCE_S,
                minSpeechDuration = VAD_MIN_SPEECH_S,
                windowSize = VAD_WINDOW_SAMPLES,
                maxSpeechDuration = VAD_MAX_SPEECH_S,
            )
        val config =
            VadModelConfig(
                sileroVadModelConfig = silero,
                sampleRate = SAMPLE_RATE_HZ,
                numThreads = 1,
                provider = "cpu",
                debug = false,
            )
        return SherpaVadBackend(Vad(assets, config))
    }

    const val SAMPLE_RATE_HZ = 16_000
    const val VAD_WINDOW_SAMPLES = 512
    const val VAD_THRESHOLD = 0.35f
    const val VAD_MIN_SILENCE_S = 0.35f
    const val VAD_MIN_SPEECH_S = 0.15f
    const val VAD_MAX_SPEECH_S = 15.0f
}

private class SherpaSpeechRecognizer(
    private val recognizer: OfflineRecognizer,
) : SpeechRecognizerBackend {
    private var closed = false

    override fun transcribe(
        samples: FloatArray,
        sampleRate: Int,
    ): String {
        if (closed || samples.isEmpty()) return ""
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, sampleRate)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    override fun close() {
        if (!closed) {
            closed = true
            recognizer.release()
        }
    }
}

private class SherpaVadBackend(
    private val vad: Vad,
) : VadBackend {
    private var closed = false

    override fun acceptWaveform(samples: FloatArray) {
        if (!closed) vad.acceptWaveform(samples)
    }

    override fun isSpeechDetected(): Boolean = !closed && vad.isSpeechDetected()

    override fun hasSegment(): Boolean = !closed && !vad.empty()

    override fun popSegment(): FloatArray? {
        if (closed || vad.empty()) return null
        val seg = vad.front().samples
        vad.pop()
        return seg
    }

    override fun flush() {
        if (!closed) vad.flush()
    }

    override fun reset() {
        if (!closed) {
            vad.clear()
            vad.reset()
        }
    }

    override fun close() {
        if (!closed) {
            closed = true
            vad.release()
        }
    }
}

object VoiceBenchmarkRunner {
    const val BENCHMARK_WAV_ASSET = "voice/voice_benchmark_5s.wav"

    fun loadNormalizedWavSamples(
        assets: AssetManager,
        assetPath: String = BENCHMARK_WAV_ASSET,
    ): FloatArray {
        val bytes = assets.open(assetPath).use { it.readBytes() }
        // Standard 44-byte RIFF PCM16 mono header
        val headerBytes = 44
        if (bytes.size <= headerBytes) return FloatArray(0)
        val sampleCount = (bytes.size - headerBytes) / 2
        val out = FloatArray(sampleCount)
        val buf =
            ByteBuffer
                .wrap(bytes, headerBytes, sampleCount * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            out[i] = buf.short / 32768.0f
        }
        return out
    }

    fun run5sBenchmark(
        assets: AssetManager,
        factory: VoiceBackendFactory,
        spec: VoiceModelSpec,
        modelDir: File,
        threads: Int,
    ): VoiceBenchmarkResult {
        val samples = loadNormalizedWavSamples(assets)
        factory.createRecognizer(spec, modelDir, threads).use { recognizer ->
            val startNs = System.nanoTime()
            val transcript =
                recognizer.transcribe(samples, SherpaVoiceBackendFactory.SAMPLE_RATE_HZ)
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            return VoiceBenchmarkResult(
                modelId = spec.id,
                elapsedMs = elapsedMs,
                transcript = transcript,
                passes500MsCap = elapsedMs <= DeviceVoiceProfile.TARGET_MAX_LATENCY_MS,
                parakeetProjectedOk = DeviceVoiceProfile.isParakeetPassingBenchmark(elapsedMs),
            )
        }
    }
}
