// Engineered by uncoalesced
package com.uncoalesced.stickykeys.nativecore

/**
 * Processed ARGB pixel buffer returned by [StickerFxNative.processCutout].
 */
data class StickerFxResult(
    val argbPixels: IntArray,
    val width: Int,
    val height: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is StickerFxResult) return false
        return width == other.width &&
            height == other.height &&
            argbPixels.contentEquals(other.argbPixels)
    }

    override fun hashCode(): Int {
        var result = argbPixels.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        return result
    }
}

/**
 * Configuration matching `rust/fluxboard-core/src/sticker_fx/jni.rs`.
 */
data class StickerFxParams(
    val letterboxPadX: Int = 0,
    val letterboxPadY: Int = 0,
    val letterboxContentWidth: Int = 1,
    val letterboxContentHeight: Int = 1,
    val letterboxTargetWidth: Int = 1,
    val letterboxTargetHeight: Int = 1,
    val applySigmoid: Boolean = false,
    val minMaxNormalize: Boolean = true,
    val featherRadiusPx: Int = 1,
    val minSpeckleAreaPx: Int = 16,
    val maxHoleAreaPx: Int = 32,
    val defringeEnabled: Boolean = true,
    val outlineRadiusPx: Int = 0,
    val outlineArgb: Int = 0xFFFFFFFF.toInt(),
    val shadowOffsetX: Int = 0,
    val shadowOffsetY: Int = 0,
    val shadowBlurPx: Int = 0,
    val shadowAlpha: Int = 0,
    val autoCropEnabled: Boolean = false,
    val cropPaddingPx: Int = 0,
    val maxSidePx: Int = DEFAULT_MAX_SIDE_PX,
) {
    fun toPackedIntArray(): IntArray {
        var flags = 0
        if (applySigmoid) flags = flags or FLAG_APPLY_SIGMOID
        if (minMaxNormalize) flags = flags or FLAG_MIN_MAX_NORMALIZE
        if (defringeEnabled) flags = flags or FLAG_DEFRINGE_ENABLED
        if (autoCropEnabled) flags = flags or FLAG_AUTO_CROP_ENABLED
        return intArrayOf(
            letterboxPadX,
            letterboxPadY,
            letterboxContentWidth,
            letterboxContentHeight,
            letterboxTargetWidth,
            letterboxTargetHeight,
            flags,
            featherRadiusPx,
            minSpeckleAreaPx,
            maxHoleAreaPx,
            outlineRadiusPx,
            outlineArgb,
            shadowOffsetX,
            shadowOffsetY,
            shadowBlurPx,
            shadowAlpha,
            cropPaddingPx,
            maxSidePx,
        )
    }

    companion object {
        const val DEFAULT_MAX_SIDE_PX = 512
        private const val FLAG_APPLY_SIGMOID = 1 shl 0
        private const val FLAG_MIN_MAX_NORMALIZE = 1 shl 1
        private const val FLAG_DEFRINGE_ENABLED = 1 shl 2
        private const val FLAG_AUTO_CROP_ENABLED = 1 shl 3
    }
}

/**
 * Safe Kotlin JNI bridge for the Rust `sticker_fx` post-processing pipeline.
 *
 * Every call routes through [FluxBoardNative.runOrFallback] so missing native
 * libraries, `-PskipRust=true`, or caught Rust panics fall back seamlessly to
 * pure-Kotlin post-processing.
 */
object StickerFxNative {
    fun abiVersion(): Int? =
        FluxBoardNative.runOrFallback(fallback = { null }) {
            nativeAbiVersion()
        }

    /**
     * Runs the single-call native cleanup pipeline on [sourceRgba]. Pass `null`
     * for [rawMatte] when cleaning an image whose alpha channel is already baked
     * in (for example after manual erasing). Returns `null` when native code is
     * unavailable or fails, allowing callers to invoke their Kotlin fallback.
     */
    fun processCutout(
        sourceRgba: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        rawMatte: FloatArray?,
        matteWidth: Int,
        matteHeight: Int,
        params: StickerFxParams,
    ): StickerFxResult? {
        if (srcWidth <= 0 || srcHeight <= 0) return null
        val expectedSrc = srcWidth.toLong() * srcHeight.toLong()
        if (expectedSrc != sourceRgba.size.toLong()) return null
        return FluxBoardNative.runOrFallback(fallback = { null }) {
            val outDims = IntArray(2)
            val packedParams = params.toPackedIntArray()
            val pixels =
                nativeProcessCutout(
                    sourceRgba = sourceRgba,
                    srcWidth = srcWidth,
                    srcHeight = srcHeight,
                    rawMatte = rawMatte,
                    matteWidth = matteWidth,
                    matteHeight = matteHeight,
                    params = packedParams,
                    outDims = outDims,
                ) ?: return@runOrFallback null
            val outW = outDims[0]
            val outH = outDims[1]
            val expectedOut = outW.toLong() * outH.toLong()
            if (outW <= 0 || outH <= 0 || expectedOut != pixels.size.toLong()) {
                return@runOrFallback null
            }
            StickerFxResult(argbPixels = pixels, width = outW, height = outH)
        }
    }

    @JvmStatic
    private external fun nativeAbiVersion(): Int

    @JvmStatic
    private external fun nativeProcessCutout(
        sourceRgba: IntArray,
        srcWidth: Int,
        srcHeight: Int,
        rawMatte: FloatArray?,
        matteWidth: Int,
        matteHeight: Int,
        params: IntArray,
        outDims: IntArray,
    ): IntArray?
}
