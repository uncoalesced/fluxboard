// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/** Pure color-matrix filter presets for the unified mini sticker editor. */
enum class StickerFilterPreset(
    val label: String,
) {
    NONE("None"),
    VIVID("Vivid"),
    BW("B&W"),
    WARM("Warm"),
    COOL("Cool"),
    VINTAGE("Vintage"),
    HIGH_CONTRAST("Punch"),
    PASTEL("Pastel"),
}

/**
 * Color filter configuration combining a preset and fine-grain sliders.
 * - [brightness]: `-1f..1f` (`0f` = neutral)
 * - [contrast]: `0.5f..2f` (`1f` = neutral)
 * - [saturation]: `0f..2f` (`1f` = neutral)
 */
data class FilterAdjustments(
    val preset: StickerFilterPreset = StickerFilterPreset.NONE,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
) {
    val isIdentity: Boolean
        get() =
            preset == StickerFilterPreset.NONE &&
                brightness == 0f &&
                contrast == 1f &&
                saturation == 1f
}

/**
 * Builds a 4x5 row-major Android color matrix (20 floats) cleanly in pure Kotlin so
 * unit tests can validate every preset and adjustment mathematically on the JVM.
 */
fun buildColorMatrixValues(adjustments: FilterAdjustments): FloatArray {
    val base = presetMatrix(adjustments.preset)
    val sat = saturationMatrix(adjustments.saturation.coerceIn(0f, 2f))
    val con =
        contrastBrightnessMatrix(
            contrast = adjustments.contrast.coerceIn(0.5f, 2f),
            brightness = adjustments.brightness.coerceIn(-1f, 1f),
        )
    return multiplyColorMatrices(con, multiplyColorMatrices(sat, base))
}

/** Applies [adjustments] to [source] preserving the alpha channel completely. */
fun applyColorFilter(
    source: Bitmap,
    adjustments: FilterAdjustments,
): Bitmap {
    if (adjustments.isIdentity) {
        return checkNotNull(source.copy(Bitmap.Config.ARGB_8888, true)) {
            "Failed to copy bitmap for color filter"
        }.apply { setHasAlpha(true) }
    }
    val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    out.setHasAlpha(true)
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(buildColorMatrixValues(adjustments)))
        }
    Canvas(out).drawBitmap(source, 0f, 0f, paint)
    return out
}

private fun identityMatrix(): FloatArray =
    floatArrayOf(
        1f,
        0f,
        0f,
        0f,
        0f,
        0f,
        1f,
        0f,
        0f,
        0f,
        0f,
        0f,
        1f,
        0f,
        0f,
        0f,
        0f,
        0f,
        1f,
        0f,
    )

private fun saturationMatrix(sat: Float): FloatArray {
    val inv = 1f - sat
    val r = 0.213f * inv
    val g = 0.715f * inv
    val b = 0.072f * inv
    return floatArrayOf(
        r + sat,
        g,
        b,
        0f,
        0f,
        r,
        g + sat,
        b,
        0f,
        0f,
        r,
        g,
        b + sat,
        0f,
        0f,
        0f,
        0f,
        0f,
        1f,
        0f,
    )
}

private fun contrastBrightnessMatrix(
    contrast: Float,
    brightness: Float,
): FloatArray {
    val shift = 128f * (1f - contrast) + brightness * 90f
    return floatArrayOf(
        contrast,
        0f,
        0f,
        0f,
        shift,
        0f,
        contrast,
        0f,
        0f,
        shift,
        0f,
        0f,
        contrast,
        0f,
        shift,
        0f,
        0f,
        0f,
        1f,
        0f,
    )
}

private fun presetMatrix(preset: StickerFilterPreset): FloatArray =
    when (preset) {
        StickerFilterPreset.NONE -> identityMatrix()
        StickerFilterPreset.VIVID ->
            multiplyColorMatrices(
                contrastBrightnessMatrix(1.12f, 0.04f),
                saturationMatrix(1.42f),
            )
        StickerFilterPreset.BW -> saturationMatrix(0f)
        StickerFilterPreset.WARM ->
            floatArrayOf(
                1.10f,
                0f,
                0f,
                0f,
                10f,
                0f,
                1.02f,
                0f,
                0f,
                2f,
                0f,
                0f,
                0.88f,
                0f,
                -10f,
                0f,
                0f,
                0f,
                1f,
                0f,
            )
        StickerFilterPreset.COOL ->
            floatArrayOf(
                0.90f,
                0f,
                0f,
                0f,
                -8f,
                0f,
                1.02f,
                0f,
                0f,
                2f,
                0f,
                0f,
                1.12f,
                0f,
                12f,
                0f,
                0f,
                0f,
                1f,
                0f,
            )
        StickerFilterPreset.VINTAGE ->
            floatArrayOf(
                0.393f,
                0.769f,
                0.189f,
                0f,
                0f,
                0.349f,
                0.686f,
                0.168f,
                0f,
                0f,
                0.272f,
                0.534f,
                0.131f,
                0f,
                0f,
                0f,
                0f,
                0f,
                1f,
                0f,
            )
        StickerFilterPreset.HIGH_CONTRAST -> contrastBrightnessMatrix(1.38f, 0.02f)
        StickerFilterPreset.PASTEL ->
            multiplyColorMatrices(
                contrastBrightnessMatrix(0.88f, 0.18f),
                saturationMatrix(0.82f),
            )
    }

private fun multiplyColorMatrices(
    a: FloatArray,
    b: FloatArray,
): FloatArray {
    val out = FloatArray(20)
    for (row in 0..3) {
        val rOff = row * 5
        for (col in 0..3) {
            out[rOff + col] =
                a[rOff + 0] * b[0 + col] +
                a[rOff + 1] * b[5 + col] +
                a[rOff + 2] * b[10 + col] +
                a[rOff + 3] * b[15 + col]
        }
        out[rOff + 4] =
            a[rOff + 0] * b[4] +
            a[rOff + 1] * b[9] +
            a[rOff + 2] * b[14] +
            a[rOff + 3] * b[19] +
            a[rOff + 4]
    }
    return out
}
