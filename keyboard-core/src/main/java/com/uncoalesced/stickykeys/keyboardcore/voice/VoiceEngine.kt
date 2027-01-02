// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.res.AssetManager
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
}

data class VoiceBenchmarkResult(
    val modelId: String,
    val elapsedMs: Long,
    val transcript: String,
    val passes500MsCap: Boolean,
)

object TinyAsrVoiceBackendFactory : VoiceBackendFactory {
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

    const val SAMPLE_RATE_HZ = 16_000
    const val VAD_WINDOW_SAMPLES = 512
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
                recognizer.transcribe(samples, TinyAsrVoiceBackendFactory.SAMPLE_RATE_HZ)
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            return VoiceBenchmarkResult(
                modelId = spec.id,
                elapsedMs = elapsedMs,
                transcript = transcript,
                passes500MsCap = elapsedMs <= DeviceVoiceProfile.TARGET_MAX_LATENCY_MS,
            )
        }
    }
}
