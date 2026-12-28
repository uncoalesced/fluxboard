// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import com.uncoalesced.stickykeys.nativecore.StickerFxNative
import com.uncoalesced.stickykeys.nativecore.StickerFxParams
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Configuration for sticker outline (EDT via Rust `sticker_fx`) and soft drop shadow.
 */
data class OutlineShadowConfig(
    val outlineRadiusPx: Int = 0,
    val outlineArgb: Int = Color.WHITE,
    val shadowEnabled: Boolean = false,
    val shadowOffsetX: Int = 0,
    val shadowOffsetY: Int = 8,
    val shadowBlurPx: Int = 10,
    val shadowAlpha: Int = 128,
) {
    val isIdentity: Boolean
        get() = outlineRadiusPx <= 0 && !shadowEnabled
}

/**
 * Applies outline and drop shadow via the single-call Rust `sticker_fx` native pipeline,
 * falling back cleanly to a pure-Kotlin Canvas outline/shadow renderer when native code
 * is unavailable (e.g. `-PskipRust=true` or unit tests).
 */
fun applyOutlineAndShadow(
    source: Bitmap,
    config: OutlineShadowConfig,
    maxSidePx: Int = StickerFxParams.DEFAULT_MAX_SIDE_PX,
): Bitmap {
    if (config.isIdentity) {
        return checkNotNull(source.copy(Bitmap.Config.ARGB_8888, true)) {
            "Failed to copy bitmap for outline effect"
        }.apply { setHasAlpha(true) }
    }
    val w = source.width
    val h = source.height
    val pixels = IntArray(w * h)
    source.getPixels(pixels, 0, w, 0, 0, w, h)

    val params =
        StickerFxParams(
            applySigmoid = false,
            minMaxNormalize = false,
            featherRadiusPx = 0,
            minSpeckleAreaPx = 0,
            maxHoleAreaPx = 0,
            defringeEnabled = false,
            outlineRadiusPx = config.outlineRadiusPx.coerceIn(0, 32),
            outlineArgb = config.outlineArgb,
            shadowOffsetX = if (config.shadowEnabled) config.shadowOffsetX else 0,
            shadowOffsetY = if (config.shadowEnabled) config.shadowOffsetY else 0,
            shadowBlurPx = if (config.shadowEnabled) config.shadowBlurPx.coerceIn(0, 32) else 0,
            shadowAlpha = if (config.shadowEnabled) config.shadowAlpha.coerceIn(0, 255) else 0,
            autoCropEnabled = false,
            cropPaddingPx = 0,
            maxSidePx = maxSidePx,
        )

    val nativeResult =
        StickerFxNative.processCutout(
            sourceRgba = pixels,
            srcWidth = w,
            srcHeight = h,
            rawMatte = null,
            matteWidth = 0,
            matteHeight = 0,
            params = params,
        )

    if (nativeResult != null) {
        val out =
            Bitmap.createBitmap(
                nativeResult.width,
                nativeResult.height,
                Bitmap.Config.ARGB_8888,
            )
        out.setHasAlpha(true)
        out.setPixels(
            nativeResult.argbPixels,
            0,
            nativeResult.width,
            0,
            0,
            nativeResult.width,
            nativeResult.height,
        )
        return out
    }

    return applyOutlineAndShadowFallback(source, config)
}

private fun applyOutlineAndShadowFallback(
    source: Bitmap,
    config: OutlineShadowConfig,
): Bitmap {
    val radius = config.outlineRadiusPx.coerceIn(0, 32)
    val blurPx = config.shadowBlurPx.coerceIn(0, 32)
    val shadowPad =
        if (config.shadowEnabled) {
            blurPx + maxOf(abs(config.shadowOffsetX), abs(config.shadowOffsetY))
        } else {
            0
        }
    val pad = radius + shadowPad
    val outW = source.width + pad * 2
    val outH = source.height + pad * 2
    val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    out.setHasAlpha(true)
    val canvas = Canvas(out)
    val alphaMask = source.extractAlpha()
    try {
        if (config.shadowEnabled) {
            val shadowColor = Color.argb(config.shadowAlpha.coerceIn(0, 255), 0, 0, 0)
            val shadowPaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    colorFilter = PorterDuffColorFilter(shadowColor, PorterDuff.Mode.SRC_IN)
                    if (blurPx > 0) {
                        maskFilter = BlurMaskFilter(blurPx.toFloat(), BlurMaskFilter.Blur.NORMAL)
                    }
                }
            canvas.drawBitmap(
                alphaMask,
                (pad + config.shadowOffsetX).toFloat(),
                (pad + config.shadowOffsetY).toFloat(),
                shadowPaint,
            )
        }
        if (radius > 0) {
            val outlinePaint =
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    colorFilter = PorterDuffColorFilter(config.outlineArgb, PorterDuff.Mode.SRC_IN)
                }
            val steps = 16
            for (i in 0 until steps) {
                val angle = (2.0 * Math.PI * i) / steps
                val dx = (cos(angle) * radius).toFloat()
                val dy = (sin(angle) * radius).toFloat()
                canvas.drawBitmap(alphaMask, pad + dx, pad + dy, outlinePaint)
            }
        }
        canvas.drawBitmap(source, pad.toFloat(), pad.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG))
    } finally {
        alphaMask.recycle()
    }
    return out
}
