// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.animation

import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin, zero-dependency animated WebP RIFF muxer (RFC 9649).
 *
 * Combines single-frame WebP payloads produced by Android's built-in
 * `Bitmap.compress(WEBP_LOSSY / WEBP)` encoder into a spec-compliant animated
 * WebP container, eliminating the unaligned 4 KB native libraries bundled by
 * third-party WebP encoder artifacts.
 */
object AnimatedWebPMuxer {
    private const val VP8X_FLAG_ALPHA = 0x10
    private const val VP8X_FLAG_ANIMATION = 0x02

    // RFC 9649 ANMF flags: bit 0 = dispose to background (1), bit 1 = do not blend (1).
    private const val ANMF_FLAG_DISPOSE_AND_REPLACE = 0x03

    private const val MAX_CANVAS_SIDE = 0x100_0000
    private const val MAX_DURATION_MS = 0xFF_FFFF
    private const val MAX_LOOP_COUNT = 0xFFFF

    private val RIFF_BYTES = "RIFF".toByteArray(Charsets.US_ASCII)
    private val WEBP_BYTES = "WEBP".toByteArray(Charsets.US_ASCII)
    private val VP8X_BYTES = "VP8X".toByteArray(Charsets.US_ASCII)
    private val ANIM_BYTES = "ANIM".toByteArray(Charsets.US_ASCII)
    private val ANMF_BYTES = "ANMF".toByteArray(Charsets.US_ASCII)
    private val ALPH_BYTES = "ALPH".toByteArray(Charsets.US_ASCII)
    private val VP8_BYTES = "VP8 ".toByteArray(Charsets.US_ASCII)
    private val VP8L_BYTES = "VP8L".toByteArray(Charsets.US_ASCII)

    private class FrameChunks(
        val alphPayload: ByteArray?,
        val bitstreamFourCc: ByteArray,
        val bitstreamPayload: ByteArray,
        val hasAlpha: Boolean,
    )

    /**
     * Muxes [frames] using a uniform [frameDurationMs] per frame.
     */
    fun mux(
        frames: List<ByteArray>,
        canvasWidth: Int,
        canvasHeight: Int,
        frameDurationMs: Int,
        loopCount: Int = 0,
    ): ByteArray =
        mux(
            frames = frames,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            frameDurationsMs = List(frames.size) { frameDurationMs },
            loopCount = loopCount,
        )

    /**
     * Muxes [frames] with per-frame [frameDurationsMs] into an animated WebP container.
     *
     * Requires at least 2 valid single-frame WebP payloads and matching duration counts.
     */
    fun mux(
        frames: List<ByteArray>,
        canvasWidth: Int,
        canvasHeight: Int,
        frameDurationsMs: List<Int>,
        loopCount: Int = 0,
    ): ByteArray {
        require(frames.size >= 2) {
            "Animated WebP requires at least 2 frames, got ${frames.size}"
        }
        require(frameDurationsMs.size == frames.size) {
            "frameDurationsMs size (${frameDurationsMs.size}) != frames size (${frames.size})"
        }
        require(canvasWidth in 1..MAX_CANVAS_SIDE && canvasHeight in 1..MAX_CANVAS_SIDE) {
            "Invalid animated WebP canvas dimensions: ${canvasWidth}x$canvasHeight"
        }
        require(canvasWidth.toLong() * canvasHeight.toLong() <= 0xFFFF_FFFFL) {
            "Animated WebP canvas area exceeds 32-bit limit: ${canvasWidth}x$canvasHeight"
        }

        val parsedFrames =
            frames.mapIndexed { index, frameBytes ->
                extractFrameChunks(frameBytes, index)
            }
        val anyAlpha = parsedFrames.any { it.hasAlpha }

        val body = ByteArrayOutputStream()
        body.write(WEBP_BYTES)

        // VP8X (10-byte payload).
        val vp8xFlags =
            VP8X_FLAG_ANIMATION or if (anyAlpha) VP8X_FLAG_ALPHA else 0
        val vp8xPayload = ByteArrayOutputStream(10)
        vp8xPayload.write(vp8xFlags)
        vp8xPayload.write(0)
        vp8xPayload.write(0)
        vp8xPayload.write(0)
        writeUInt24Le(vp8xPayload, canvasWidth - 1)
        writeUInt24Le(vp8xPayload, canvasHeight - 1)
        writeChunk(body, VP8X_BYTES, vp8xPayload.toByteArray())

        // ANIM (6-byte payload: ARGB bgColor = 0, loopCount u16 LE).
        val animPayload = ByteArrayOutputStream(6)
        writeUInt32Le(animPayload, 0)
        val clampedLoop = loopCount.coerceIn(0, MAX_LOOP_COUNT)
        animPayload.write(clampedLoop and 0xFF)
        animPayload.write((clampedLoop ushr 8) and 0xFF)
        writeChunk(body, ANIM_BYTES, animPayload.toByteArray())

        // ANMF chunk per frame.
        for (i in parsedFrames.indices) {
            val frame = parsedFrames[i]
            val duration = frameDurationsMs[i].coerceIn(1, MAX_DURATION_MS)
            val anmfPayload = ByteArrayOutputStream()
            writeUInt24Le(anmfPayload, 0) // frameX / 2
            writeUInt24Le(anmfPayload, 0) // frameY / 2
            writeUInt24Le(anmfPayload, canvasWidth - 1)
            writeUInt24Le(anmfPayload, canvasHeight - 1)
            writeUInt24Le(anmfPayload, duration)
            anmfPayload.write(ANMF_FLAG_DISPOSE_AND_REPLACE)

            if (frame.alphPayload != null) {
                writeChunk(anmfPayload, ALPH_BYTES, frame.alphPayload)
            }
            writeChunk(anmfPayload, frame.bitstreamFourCc, frame.bitstreamPayload)
            writeChunk(body, ANMF_BYTES, anmfPayload.toByteArray())
        }

        val bodyBytes = body.toByteArray()
        val riff = ByteArrayOutputStream(bodyBytes.size + 8)
        riff.write(RIFF_BYTES)
        writeUInt32Le(riff, bodyBytes.size)
        riff.write(bodyBytes)
        return riff.toByteArray()
    }

    private fun extractFrameChunks(
        bytes: ByteArray,
        frameIndex: Int,
    ): FrameChunks {
        require(bytes.size >= 12) {
            "Frame $frameIndex is too short to be a WebP file (${bytes.size} bytes)"
        }
        require(fourCcEquals(bytes, 0, RIFF_BYTES) && fourCcEquals(bytes, 8, WEBP_BYTES)) {
            "Frame $frameIndex is not a valid RIFF/WEBP container"
        }

        var alphPayload: ByteArray? = null
        var bitstreamFourCc: ByteArray? = null
        var bitstreamPayload: ByteArray? = null
        var hasVp8lAlpha = false

        var offset = 12L
        val totalSize = bytes.size.toLong()
        while (offset + 8L <= totalSize) {
            val off = offset.toInt()
            val chunkSize = readUInt32Le(bytes, off + 4).toLong() and 0xFFFF_FFFFL
            val payloadStart = offset + 8L
            val payloadEnd = payloadStart + chunkSize
            require(payloadEnd <= totalSize) {
                "Frame $frameIndex has truncated chunk at offset $off"
            }

            when {
                fourCcEquals(bytes, off, ALPH_BYTES) -> {
                    alphPayload = bytes.copyOfRange(payloadStart.toInt(), payloadEnd.toInt())
                }
                fourCcEquals(bytes, off, VP8_BYTES) -> {
                    bitstreamFourCc = VP8_BYTES
                    bitstreamPayload = bytes.copyOfRange(payloadStart.toInt(), payloadEnd.toInt())
                }
                fourCcEquals(bytes, off, VP8L_BYTES) -> {
                    val payload = bytes.copyOfRange(payloadStart.toInt(), payloadEnd.toInt())
                    bitstreamFourCc = VP8L_BYTES
                    bitstreamPayload = payload
                    hasVp8lAlpha = vp8lHasAlpha(payload)
                }
                // Skip VP8X, ICCP, EXIF, XMP, and other container metadata wrappers.
            }

            val paddedSize = chunkSize + (chunkSize and 1L)
            offset = payloadStart + paddedSize
        }

        require(bitstreamFourCc != null && bitstreamPayload != null) {
            "Frame $frameIndex does not contain a VP8 or VP8L image chunk"
        }
        val finalAlph = if (bitstreamFourCc === VP8_BYTES) alphPayload else null
        return FrameChunks(
            alphPayload = finalAlph,
            bitstreamFourCc = bitstreamFourCc,
            bitstreamPayload = bitstreamPayload,
            hasAlpha = finalAlph != null || hasVp8lAlpha,
        )
    }

    /**
     * Checks the VP8L header `alpha_is_used` flag (RFC 9649 Section 3.3: signature `0x2F`
     * followed by 32-bit LE header where bit 28 is `alpha_is_used`).
     */
    private fun vp8lHasAlpha(payload: ByteArray): Boolean {
        if (payload.size < 5) return false
        if ((payload[0].toInt() and 0xFF) != 0x2F) return false
        return (payload[4].toInt() and 0x10) != 0
    }

    private fun writeChunk(
        out: ByteArrayOutputStream,
        fourCc: ByteArray,
        payload: ByteArray,
    ) {
        out.write(fourCc)
        writeUInt32Le(out, payload.size)
        out.write(payload)
        if ((payload.size and 1) == 1) {
            out.write(0)
        }
    }

    private fun writeUInt24Le(
        out: ByteArrayOutputStream,
        value: Int,
    ) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
    }

    private fun writeUInt32Le(
        out: ByteArrayOutputStream,
        value: Int,
    ) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    internal fun readUInt32Le(
        bytes: ByteArray,
        offset: Int,
    ): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun fourCcEquals(
        bytes: ByteArray,
        offset: Int,
        expected: ByteArray,
    ): Boolean =
        bytes[offset] == expected[0] &&
            bytes[offset + 1] == expected[1] &&
            bytes[offset + 2] == expected[2] &&
            bytes[offset + 3] == expected[3]
}
