// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** How the image maps into the target export bounding box. */
enum class ResizeMode(
    val label: String,
) {
    ASPECT_FIT("Fit"),
    PAD_TO_SQUARE("Pad 1:1"),
}

/**
 * Export configuration for the unified mini sticker editor.
 *
 * Adapted from ImageToolbox's `AndroidWeightImageScaler` (Apache License 2.0, T8RIN):
 * supports explicit dimension presets (`512`, `256`, `100`, or custom px), lossless/lossy
 * WebP encoding, and iterative size-budget compression when [targetMaxBytes] is specified.
 */
data class StickerExportConfig(
    val maxSidePx: Int = DEFAULT_MAX_SIDE_PX,
    val resizeMode: ResizeMode = ResizeMode.ASPECT_FIT,
    val quality: Int = DEFAULT_QUALITY,
    val targetMaxBytes: Int? = WHATSAPP_MAX_BYTES,
) {
    companion object {
        const val DEFAULT_MAX_SIDE_PX = 512
        const val DEFAULT_QUALITY = 90
        const val WHATSAPP_MAX_BYTES = 100 * 1024
        const val MIN_SIDE_PX = 64
        const val MAX_SIDE_PX = 1024
        val PRESET_SIDES = listOf(512, 256, 100)
    }
}

/** Computed pixel dimensions for an export pass. */
data class ExportDimensions(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val drawLeft: Float,
    val drawTop: Float,
    val drawWidth: Float,
    val drawHeight: Float,
)

/**
 * Pure geometry helper computing target canvas and draw rect for [ResizeMode.ASPECT_FIT]
 * and [ResizeMode.PAD_TO_SQUARE]. Never upscales past [maxSidePx].
 */
fun computeTargetDimensions(
    sourceWidth: Int,
    sourceHeight: Int,
    maxSidePx: Int,
    resizeMode: ResizeMode,
): ExportDimensions {
    val safeMax =
        maxSidePx.coerceIn(
            StickerExportConfig.MIN_SIDE_PX,
            StickerExportConfig.MAX_SIDE_PX,
        )
    val srcW = max(1, sourceWidth).toFloat()
    val srcH = max(1, sourceHeight).toFloat()
    val scale = min(1f, safeMax / max(srcW, srcH))
    val scaledW = max(1, (srcW * scale).roundToInt())
    val scaledH = max(1, (srcH * scale).roundToInt())
    return when (resizeMode) {
        ResizeMode.ASPECT_FIT ->
            ExportDimensions(
                canvasWidth = scaledW,
                canvasHeight = scaledH,
                drawLeft = 0f,
                drawTop = 0f,
                drawWidth = scaledW.toFloat(),
                drawHeight = scaledH.toFloat(),
            )
        ResizeMode.PAD_TO_SQUARE -> {
            val side = min(safeMax, max(scaledW, scaledH))
            val fitScale = side / max(srcW, srcH)
            val dw = srcW * fitScale
            val dh = srcH * fitScale
            ExportDimensions(
                canvasWidth = side,
                canvasHeight = side,
                drawLeft = (side - dw) * 0.5f,
                drawTop = (side - dh) * 0.5f,
                drawWidth = dw,
                drawHeight = dh,
            )
        }
    }
}

/** Renders [source] to the dimensions specified by [maxSidePx] and [resizeMode]. */
fun renderForExport(
    source: Bitmap,
    maxSidePx: Int,
    resizeMode: ResizeMode,
): Bitmap {
    val dims = computeTargetDimensions(source.width, source.height, maxSidePx, resizeMode)
    val out = Bitmap.createBitmap(dims.canvasWidth, dims.canvasHeight, Bitmap.Config.ARGB_8888)
    out.setHasAlpha(true)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val dest =
        RectF(
            dims.drawLeft,
            dims.drawTop,
            dims.drawLeft + dims.drawWidth,
            dims.drawTop + dims.drawHeight,
        )
    Canvas(out).drawBitmap(source, null, dest, paint)
    return out
}

/**
 * Encodes [source] as WebP following [config]. When [StickerExportConfig.targetMaxBytes] is
 * set and the initial encode exceeds the budget, iteratively steps down quality and finally
 * scales down slightly until it fits (adapted from ImageToolbox's weight-based scaler).
 */
fun encodeStickerWithConfig(
    source: Bitmap,
    config: StickerExportConfig,
): ByteArray {
    val baseQuality = config.quality.coerceIn(10, 100)
    val budget = config.targetMaxBytes
    var workingSide =
        config.maxSidePx.coerceIn(
            StickerExportConfig.MIN_SIDE_PX,
            StickerExportConfig.MAX_SIDE_PX,
        )
    var best = ByteArray(0)

    repeat(4) { pass ->
        val rendered = renderForExport(source, workingSide, config.resizeMode)
        try {
            if (pass == 0 && baseQuality >= 98) {
                val lossless = compressWebpBytes(rendered, lossless = true, quality = 100)
                if (best.isEmpty() || lossless.size < best.size) best = lossless
                if (budget == null || lossless.size <= budget) return lossless
            }

            val initial = compressWebpBytes(rendered, lossless = false, quality = baseQuality)
            if (best.isEmpty() || initial.size < best.size) best = initial
            if (budget == null || initial.size <= budget) return initial

            var q = baseQuality - 10
            while (q >= 30) {
                val attempt = compressWebpBytes(rendered, lossless = false, quality = q)
                if (attempt.size < best.size) best = attempt
                if (attempt.size <= budget) return attempt
                q -= 10
            }
        } finally {
            if (!rendered.isRecycled) rendered.recycle()
        }
        val nextSide =
            (workingSide * 0.85f).roundToInt().coerceAtLeast(
                StickerExportConfig.MIN_SIDE_PX,
            )
        if (nextSide == workingSide) return best
        workingSide = nextSide
    }
    return best
}

private fun compressWebpBytes(
    bitmap: Bitmap,
    lossless: Boolean,
    quality: Int,
): ByteArray =
    ByteArrayOutputStream()
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val fmt =
                    if (lossless) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    }
                check(bitmap.compress(fmt, quality, this)) { "WebP encode failed" }
            } else {
                @Suppress("DEPRECATION")
                check(bitmap.compress(Bitmap.CompressFormat.WEBP, quality, this)) {
                    "WebP encode failed"
                }
            }
        }.toByteArray()
