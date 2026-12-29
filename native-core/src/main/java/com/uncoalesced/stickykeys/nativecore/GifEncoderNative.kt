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

    @JvmStatic
    private external fun nativeAbiVersion(): Int

    @JvmStatic
    private external fun nativeEncodeFrame(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        delayCs: Int,
    ): ByteArray?
}
