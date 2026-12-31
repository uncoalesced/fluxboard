// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.util.Log
import com.uncoalesced.stickykeys.nativecore.TinyAsrNative
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

data class StreamingAsrUpdate(
    val committedText: String = "",
    val partialText: String = "",
    val openText: String = "",
    val tailText: String = "",
    val hasCommit: Boolean = false,
    val hasPartial: Boolean = false,
    val isReplace: Boolean = false,
    val eouDetected: Boolean = false,
    val eouProbability: Float = 0f,
) {
    companion object {
        val EMPTY = StreamingAsrUpdate()

        fun parseJson(json: String?): StreamingAsrUpdate {
            if (json.isNullOrBlank()) return EMPTY
            return runCatching {
                val obj = JSONObject(json)
                StreamingAsrUpdate(
                    committedText = obj.optString("committed", ""),
                    partialText = obj.optString("partial", ""),
                    openText = obj.optString("open", ""),
                    tailText = obj.optString("tail", ""),
                    hasCommit = obj.optBoolean("has_commit", false),
                    hasPartial = obj.optBoolean("has_partial", false),
                    isReplace = obj.optBoolean("is_replace", false),
                    eouDetected = obj.optBoolean("eou", false),
                    eouProbability = obj.optDouble("eou_p", 0.0).toFloat(),
                )
            }.getOrDefault(EMPTY)
        }
    }
}

interface StreamingSpeechRecognizerBackend : SpeechRecognizerBackend {
    fun startStream(
        langCode: String,
        beamWidth: Int = TinyAsrNative.DEFAULT_BEAM_WIDTH,
    ): Long

    fun feedStream(
        sessionHandle: Long,
        samples: FloatArray,
        length: Int = samples.size,
    ): StreamingAsrUpdate

    fun finishStream(sessionHandle: Long): StreamingAsrUpdate

    fun destroyStream(sessionHandle: Long)
}

/**
 * On-device streaming + full-context second-pass ASR engine backed by Telegram's
 * Apache-2.0 TinyASR Rust core inside `libfluxboard_core.so`.
 */
class TinyAsrEngine(
    asrModelFile: File,
    vadModelFile: File,
    private val defaultLangCode: String = TinyAsrManifest.DEFAULT_LANGUAGE_CODE,
    private val defaultBeamWidth: Int = TinyAsrNative.DEFAULT_BEAM_WIDTH,
) : StreamingSpeechRecognizerBackend {
    private val closed = AtomicBoolean(false)
    private val lock = Any()
    private val modelHandle: Long

    init {
        require(asrModelFile.isFile) { "TinyASR model file missing: ${asrModelFile.absolutePath}" }
        require(vadModelFile.isFile) { "Silero VAD file missing: ${vadModelFile.absolutePath}" }
        val handle = TinyAsrNative.load(asrModelFile.absolutePath, vadModelFile.absolutePath)
        if (handle <= 0L) {
            throw IllegalStateException("Failed to load TinyASR model: ${asrModelFile.name}")
        }
        modelHandle = handle
        val threads = TinyAsrNative.configureThreads(handle)
        Log.i(TAG, "Loaded TinyASR ${asrModelFile.name} with $threads thread(s)")
    }

    override fun startStream(
        langCode: String,
        beamWidth: Int,
    ): Long =
        synchronized(lock) {
            if (closed.get()) return 0L
            val normalized =
                TinyAsrPackSpec.normalizeLang(langCode)
                    ?: throw IllegalArgumentException(
                        "TinyASR requires a single non-empty language code (got '$langCode')",
                    )
            val safeBeam = if (beamWidth > 0) beamWidth else defaultBeamWidth
            val session = TinyAsrNative.sessionStart(modelHandle, normalized, safeBeam)
            if (session <= 0L) {
                throw IllegalStateException(
                    "Failed to start TinyASR session for language '$normalized'",
                )
            }
            session
        }

    override fun feedStream(
        sessionHandle: Long,
        samples: FloatArray,
        length: Int,
    ): StreamingAsrUpdate {
        if (closed.get() || sessionHandle <= 0L || length <= 0) return StreamingAsrUpdate.EMPTY
        val raw = TinyAsrNative.sessionFeed(sessionHandle, samples, length)
        return StreamingAsrUpdate.parseJson(raw)
    }

    override fun finishStream(sessionHandle: Long): StreamingAsrUpdate {
        if (closed.get() || sessionHandle <= 0L) return StreamingAsrUpdate.EMPTY
        val raw = TinyAsrNative.sessionFinish(sessionHandle)
        return StreamingAsrUpdate.parseJson(raw)
    }

    override fun destroyStream(sessionHandle: Long) {
        if (sessionHandle <= 0L) return
        TinyAsrNative.sessionDestroy(sessionHandle)
    }

    /**
     * Offline/benchmark entry point conforming to [SpeechRecognizerBackend]: feeds audio in
     * streaming chunks and runs the full-context second pass via [finishStream].
     */
    override fun transcribe(
        samples: FloatArray,
        sampleRate: Int,
    ): String {
        if (closed.get() || samples.isEmpty()) return ""
        val session = startStream(defaultLangCode, defaultBeamWidth)
        if (session <= 0L) return ""
        return try {
            val committed = StringBuilder()
            var offset = 0
            while (offset < samples.size && !closed.get()) {
                val chunkLen = minOf(BENCHMARK_CHUNK_SAMPLES, samples.size - offset)
                val chunk = samples.copyOfRange(offset, offset + chunkLen)
                val update = feedStream(session, chunk, chunkLen)
                if (update.hasCommit && update.committedText.isNotBlank()) {
                    if (update.isReplace) {
                        committed.clear()
                    } else if (committed.isNotEmpty()) {
                        committed.append(' ')
                    }
                    committed.append(update.committedText.trim())
                }
                offset += chunkLen
            }
            val finalUpdate = finishStream(session)
            if (finalUpdate.hasCommit && finalUpdate.committedText.isNotBlank()) {
                if (finalUpdate.isReplace) {
                    committed.clear()
                } else if (committed.isNotEmpty()) {
                    committed.append(' ')
                }
                committed.append(finalUpdate.committedText.trim())
            }
            committed.toString().trim()
        } finally {
            destroyStream(session)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            synchronized(lock) {
                TinyAsrNative.unload(modelHandle)
            }
        }
    }

    companion object {
        private const val TAG = "FluxBoardVoice"
        private const val BENCHMARK_CHUNK_SAMPLES = 3200 // 200 ms @ 16 kHz
    }
}
