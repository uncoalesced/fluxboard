// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.ml

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import kotlin.math.cos
import kotlin.math.sin

/**
 * Generates an iconic physical die-cut vinyl sticker contour with a solid white border
 * and subtle drop shadow around transparent sticker cutouts.
 */
object StickerDieCutStroker {

    private const val DEFAULT_STROKE_WIDTH_PX = 14f
    private const val SHADOW_BLUR_PX = 6f
    private const val SHADOW_OFFSET_Y_PX = 3f

    /**
     * Applies a die-cut white outline and subtle depth shadow to [sourceCutout].
     *
     * @param sourceCutout A transparent ARGB_8888 bitmap containing the isolated subject.
     * @param strokeWidthPx Thickness of the white border in pixels.
     * @param strokeColor Color of the border outline (defaults to solid white).
     * @param withShadow Whether to render a soft, realistic drop shadow beneath the outline.
     * @return A new [Bitmap] containing the outlined sticker.
     */
    fun applyDieCut(
        sourceCutout: Bitmap,
        strokeWidthPx: Float = DEFAULT_STROKE_WIDTH_PX,
        strokeColor: Int = Color.WHITE,
        withShadow: Boolean = true,
    ): Bitmap {
        if (sourceCutout.width <= 0 || sourceCutout.height <= 0) return sourceCutout

        val pad = (strokeWidthPx + SHADOW_BLUR_PX * 2 + SHADOW_OFFSET_Y_PX).toInt() + 4
        val targetWidth = sourceCutout.width + pad * 2
        val targetHeight = sourceCutout.height + pad * 2

        val output = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)

        // Extract alpha channel mask
        val alphaMask = sourceCutout.extractAlpha()

        // 1. Render drop shadow if enabled
        if (withShadow) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(45, 0, 0, 0)
                colorFilter = PorterDuffColorFilter(Color.argb(45, 0, 0, 0), PorterDuff.Mode.SRC_IN)
            }
            val shadowRadius = strokeWidthPx * 0.75f
            for (i in 0 until 6) {
                val angle = (2.0 * Math.PI * i / 6).toFloat()
                val dx = pad.toFloat() + cos(angle) * shadowRadius
                val dy = pad.toFloat() + sin(angle) * shadowRadius + SHADOW_OFFSET_Y_PX
                canvas.drawBitmap(alphaMask, dx, dy, shadowPaint)
            }
        }

        // 2. Render solid white die-cut stroke via optimized radial dilation
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeColor
            colorFilter = PorterDuffColorFilter(strokeColor, PorterDuff.Mode.SRC_IN)
        }

        // Outer ring (12 radial samples guarantee gap-free continuous vinyl contour)
        for (i in 0 until 12) {
            val angle = (2.0 * Math.PI * i / 12).toFloat()
            val dx = pad.toFloat() + cos(angle) * strokeWidthPx
            val dy = pad.toFloat() + sin(angle) * strokeWidthPx
            canvas.drawBitmap(alphaMask, dx, dy, strokePaint)
        }

        // Inner ring (6 radial samples for dense interior fill)
        val innerRadius = strokeWidthPx * 0.5f
        for (i in 0 until 6) {
            val angle = (2.0 * Math.PI * i / 6).toFloat()
            val dx = pad.toFloat() + cos(angle) * innerRadius
            val dy = pad.toFloat() + sin(angle) * innerRadius
            canvas.drawBitmap(alphaMask, dx, dy, strokePaint)
        }

        // Center fill of stroke
        canvas.drawBitmap(alphaMask, pad.toFloat(), pad.toFloat(), strokePaint)

        // 3. Render original cutout directly on top
        val compositePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(sourceCutout, pad.toFloat(), pad.toFloat(), compositePaint)

        alphaMask.recycle()

        // 4. Crop away excess padding
        return BoundingBoxCropper.cropToContent(output, padding = 4)
    }
}
