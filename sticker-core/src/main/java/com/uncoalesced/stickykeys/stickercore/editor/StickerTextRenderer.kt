// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.max

/** Built-in system typeface choices for sticker text overlays (zero bundled font bloat). */
enum class StickerFontStyle(
    val label: String,
) {
    SANS("Sans"),
    BOLD("Bold"),
    SERIF("Serif"),
    MONO("Mono"),
    CONDENSED("Tall"),
    ;

    fun toTypeface(): Typeface =
        when (this) {
            SANS -> Typeface.SANS_SERIF
            BOLD -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            SERIF -> Typeface.SERIF
            MONO -> Typeface.MONOSPACE
            CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
}

/** State describing a single draggable/scalable/rotatable sticker text overlay. */
data class StickerTextOverlay(
    val text: String = "",
    val fontStyle: StickerFontStyle = StickerFontStyle.BOLD,
    val fillColorArgb: Int = Color.WHITE,
    val strokeColorArgb: Int = Color.BLACK,
    val strokeWidthPx: Float = 8f,
    val normX: Float = 0.5f,
    val normY: Float = 0.80f,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
)

/** Renders [overlay] onto a copy of [source] with crisp outer stroke and filled glyphs. */
fun renderTextOverlay(
    source: Bitmap,
    overlay: StickerTextOverlay,
): Bitmap {
    val result =
        checkNotNull(source.copy(Bitmap.Config.ARGB_8888, true)) {
            "Failed to copy bitmap for text overlay"
        }
    result.setHasAlpha(true)
    if (overlay.text.isBlank()) return result

    val canvas = Canvas(result)
    val baseSize = max(24f, minOf(result.width, result.height) * 0.14f)
    val textSize = baseSize * overlay.scale.coerceIn(0.4f, 4f)
    val typeface = overlay.fontStyle.toTypeface()
    val lines = overlay.text.split('\n')

    val cx = overlay.normX.coerceIn(0.05f, 0.95f) * result.width
    val cy = overlay.normY.coerceIn(0.05f, 0.95f) * result.height

    val strokePaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            color = overlay.strokeColorArgb
            strokeWidth = overlay.strokeWidthPx.coerceIn(0f, 36f)
            textAlign = Paint.Align.CENTER
            this.textSize = textSize
            this.typeface = typeface
        }
    val fillPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = overlay.fillColorArgb
            textAlign = Paint.Align.CENTER
            this.textSize = textSize
            this.typeface = typeface
        }

    val lineHeight = textSize * 1.15f
    val totalHeight = lineHeight * lines.size
    val startY = -(totalHeight * 0.5f) + textSize * 0.82f

    canvas.save()
    canvas.translate(cx, cy)
    canvas.rotate(overlay.rotationDeg)
    lines.forEachIndexed { index, line ->
        val y = startY + index * lineHeight
        if (overlay.strokeWidthPx > 0.5f) {
            canvas.drawText(line, 0f, y, strokePaint)
        }
        canvas.drawText(line, 0f, y, fillPaint)
    }
    canvas.restore()
    return result
}
