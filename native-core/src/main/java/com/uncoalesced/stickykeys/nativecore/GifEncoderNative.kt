// Engineered by uncoalesced
package com.uncoalesced.stickykeys.nativecore

/**
 * Safe Kotlin JNI bridge for the Rust `gif_encoder` GIF89a frame encoder.
 *
 * Every call routes through [FluxBoardNative.runOrFallback] so missing native
 * libraries, `-PskipRust=true`, or caught Rust panics fall back seamlessly to
 * the pure-Kotlin frame encoder.
 */
object GifEncoderNative {
    private const val MAX_GIF_DIM = 65_535

    fun abiVersion(): Int? =
        FluxBoardNative.runOrFallback(fallback = { null }) {
            nativeAbiVersion()
        }

    /**
     * Encodes one packed ARGB (`0xAARRGGBB`) frame into a GIF89a Graphic Control
     * Extension + Image Descriptor + 256-entry local color table + LZW data block.
     * Returns `null` when native code is unavailable or fails.
     */
    fun encodeFrame(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        delayCs: Int,
    ): ByteArray? {
        if (width !in 1..MAX_GIF_DIM || height !in 1..MAX_GIF_DIM) return null
        if (width.toLong() * height.toLong() != argbPixels.size.toLong()) return null
        return FluxBoardNative.runOrFallback(fallback = { null }) {
            nativeEncodeFrame(
                argbPixels = argbPixels,
                width = width,
                height = height,
                delayCs = delayCs.coerceIn(0, MAX_GIF_DIM),
            )
        }
    }

    /**
     * Encodes a batch of packed ARGB frames packed contiguously in [packedArgb]
     * using bounded multi-threading in Rust. Returns `null` when native code is
     * unavailable, fails, or returns malformed framing.
     */
    fun encodeFramesBatch(
        packedArgb: IntArray,
        frameCount: Int,
        width: Int,
        height: Int,
        delaysCs: IntArray,
    ): List<ByteArray>? {
        if (frameCount <= 0) return null
        if (width !in 1..MAX_GIF_DIM || height !in 1..MAX_GIF_DIM) return null
        val framePixels = width.toLong() * height.toLong()
        if (framePixels <= 0L || framePixels > Int.MAX_VALUE.toLong() / frameCount.toLong()) {
            return null
        }
        val totalPixels = framePixels * frameCount.toLong()
        if (packedArgb.size.toLong() != totalPixels) return null
        if (delaysCs.size != frameCount) return null

        val clampedDelays = IntArray(frameCount) { delaysCs[it].coerceIn(0, MAX_GIF_DIM) }
        val serialized =
            FluxBoardNative.runOrFallback(fallback = { null }) {
                nativeEncodeFramesBatch(
                    packedArgb = packedArgb,
                    frameCount = frameCount,
                    width = width,
                    height = height,
                    delaysCs = clampedDelays,
                )
            } ?: return null

        return parseBatchChunks(serialized, frameCount)
    }

    internal fun parseBatchChunks(
        serialized: ByteArray,
        expectedCount: Int,
    ): List<ByteArray>? {
        if (expectedCount <= 0) return null
        val chunks = ArrayList<ByteArray>(expectedCount)
        var pos = 0
        val totalLen = serialized.size
        while (chunks.size < expectedCount) {
            if (pos > totalLen - 4) return null
            val chunkLen =
                (serialized[pos].toInt() and 0xFF) or
                    ((serialized[pos + 1].toInt() and 0xFF) shl 8) or
                    ((serialized[pos + 2].toInt() and 0xFF) shl 16) or
                    ((serialized[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            if (chunkLen < 0 || chunkLen > totalLen - pos) return null
            chunks.add(serialized.copyOfRange(pos, pos + chunkLen))
            pos += chunkLen
        }
        if (pos != totalLen) return null
        return chunks
    }

    @JvmStatic
    private external fun nativeAbiVersion(): Int

    @JvmStatic
    private external fun nativeEncodeFrame(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        delayCs: Int,
    ): ByteArray?

    @JvmStatic
    private external fun nativeEncodeFramesBatch(
        packedArgb: IntArray,
        frameCount: Int,
        width: Int,
        height: Int,
        delaysCs: IntArray,
    ): ByteArray?
}
