// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Aspect presets supported in the unified mini sticker editor. */
enum class CropAspectPreset(
    val label: String,
    val ratio: Float?,
) {
    FREEFORM("Free", null),
    SQUARE_1_1("1:1", 1f),
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_16_9("16:9", 16f / 9f),
}

/** Optional alpha mask applied to the cropped sticker bounds. */
enum class CropShapeMask(
    val label: String,
) {
    RECT("Rect"),
    ROUNDED_SQUARE("Rounded"),
    CIRCLE("Circle"),
}

/** Normalized crop rectangle with coordinates in `[0f, 1f]`. */
data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun clamped(minFraction: Float = MIN_CROP_FRACTION): NormalizedCropRect {
        val safeMin = minFraction.coerceIn(0.05f, 1f)
        val l = left.coerceIn(0f, 1f - safeMin)
        val t = top.coerceIn(0f, 1f - safeMin)
        val r = right.coerceIn(l + safeMin, 1f)
        val b = bottom.coerceIn(t + safeMin, 1f)
        return NormalizedCropRect(l, t, r, b)
    }

    /** Adjusts the rectangle centered on its midpoint to fit [aspectPreset] within `[0, 1]`. */
    fun fittedToAspect(
        aspectPreset: CropAspectPreset,
        imageWidth: Int,
        imageHeight: Int,
    ): NormalizedCropRect {
        val targetRatio = aspectPreset.ratio ?: return clamped()
        if (imageWidth <= 0 || imageHeight <= 0) return clamped()
        val imgW = imageWidth.toFloat()
        val imgH = imageHeight.toFloat()
        val cx = (left + right) * 0.5f * imgW
        val cy = (top + bottom) * 0.5f * imgH
        var wPx = (right - left) * imgW
        var hPx = (bottom - top) * imgH
        val currentRatio = if (hPx > 0f) wPx / hPx else targetRatio
        if (currentRatio > targetRatio) {
            wPx = hPx * targetRatio
        } else {
            hPx = wPx / targetRatio
        }
        val halfW = min(wPx * 0.5f, min(cx, imgW - cx)).coerceAtLeast(1f)
        val halfH = min(hPx * 0.5f, min(cy, imgH - cy)).coerceAtLeast(1f)
        val fitScale =
            min(
                halfW / (wPx * 0.5f).coerceAtLeast(1f),
                halfH / (hPx * 0.5f).coerceAtLeast(1f),
            )
        val finalHalfW = (wPx * 0.5f * fitScale).coerceAtLeast(1f)
        val finalHalfH = (hPx * 0.5f * fitScale).coerceAtLeast(1f)
        return NormalizedCropRect(
            left = ((cx - finalHalfW) / imgW).coerceIn(0f, 1f),
            top = ((cy - finalHalfH) / imgH).coerceIn(0f, 1f),
            right = ((cx + finalHalfW) / imgW).coerceIn(0f, 1f),
            bottom = ((cy + finalHalfH) / imgH).coerceIn(0f, 1f),
        ).clamped()
    }

    companion object {
        const val MIN_CROP_FRACTION = 0.1f
        val FULL = NormalizedCropRect(0f, 0f, 1f, 1f)
    }
}

/** Normalizes any signed rotation into `0`, `90`, `180`, or `270`. */
fun normalizeQuarterRotation(degrees: Int): Int {
    val mod = ((degrees % 360) + 360) % 360
    return ((mod / 90) * 90) % 360
}

/**
 * Returns the pixel dimensions `(width, height)` after applying a quarter-turn [rotationDegrees]
 * (followed by any horizontal/vertical flip, which preserves dimensions).
 */
fun transformedDimensions(
    width: Int,
    height: Int,
    rotationDegrees: Int,
): Pair<Int, Int> {
    val quarterTurn = normalizeQuarterRotation(rotationDegrees) % 180 != 0
    return if (quarterTurn) height to width else width to height
}

/**
 * Pure pixel-space crop rectangle computed from a [NormalizedCropRect].
 * Always guarantees width >= 1 and height >= 1 within the image bounds.
 */
data class PixelCropBounds(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

fun computePixelCropBounds(
    imageWidth: Int,
    imageHeight: Int,
    rect: NormalizedCropRect,
): PixelCropBounds {
    val w = max(1, imageWidth)
    val h = max(1, imageHeight)
    val c = rect.clamped()
    val left = (c.left * w).roundToInt().coerceIn(0, w - 1)
    val top = (c.top * h).roundToInt().coerceIn(0, h - 1)
    val right = (c.right * w).roundToInt().coerceIn(left + 1, w)
    val bottom = (c.bottom * h).roundToInt().coerceIn(top + 1, h)
    return PixelCropBounds(left, top, right - left, bottom - top)
}

/**
 * Applies quarter-turn rotation, horizontal/vertical flip, crop, and optional shape mask.
 * Rotation is applied first, followed by flips in the rotated screen space, then cropping.
 * Returns a fresh mutable ARGB_8888 bitmap with alpha preserved.
 */
fun applyCropAndTransform(
    source: Bitmap,
    rect: NormalizedCropRect = NormalizedCropRect.FULL,
    shapeMask: CropShapeMask = CropShapeMask.RECT,
    rotationDegrees: Int = 0,
    flipHorizontal: Boolean = false,
    flipVertical: Boolean = false,
): Bitmap {
    val rot = normalizeQuarterRotation(rotationDegrees)
    val needsMatrix = rot != 0 || flipHorizontal || flipVertical
    val transformed =
        if (needsMatrix) {
            val matrix = Matrix()
            val sx = if (flipHorizontal) -1f else 1f
            val sy = if (flipVertical) -1f else 1f
            matrix.postRotate(rot.toFloat())
            matrix.postScale(sx, sy)
            Bitmap.createBitmap(
                source,
                0,
                0,
                source.width,
                source.height,
                matrix,
                true,
            )
        } else {
            source
        }

    val bounds = computePixelCropBounds(transformed.width, transformed.height, rect)
    val cropped =
        Bitmap.createBitmap(
            transformed,
            bounds.left,
            bounds.top,
            bounds.width,
            bounds.height,
        )
    if (transformed !== source && transformed !== cropped && !transformed.isRecycled) {
        transformed.recycle()
    }

    val argb =
        if (cropped !== source &&
            cropped.config == Bitmap.Config.ARGB_8888 &&
            cropped.isMutable &&
            shapeMask == CropShapeMask.RECT
        ) {
            cropped.setHasAlpha(true)
            return cropped
        } else {
            val copy =
                checkNotNull(cropped.copy(Bitmap.Config.ARGB_8888, true)) {
                    "Failed to copy bitmap for crop transform"
                }
            copy.setHasAlpha(true)
            if (cropped !== source && !cropped.isRecycled) cropped.recycle()
            copy
        }

    if (shapeMask == CropShapeMask.RECT) return argb

    val masked = Bitmap.createBitmap(argb.width, argb.height, Bitmap.Config.ARGB_8888)
    masked.setHasAlpha(true)
    val canvas = Canvas(masked)
    val rectF = RectF(0f, 0f, argb.width.toFloat(), argb.height.toFloat())
    val path =
        Path().apply {
            when (shapeMask) {
                CropShapeMask.ROUNDED_SQUARE -> {
                    val radius = min(argb.width, argb.height) * 0.2f
                    addRoundRect(rectF, radius, radius, Path.Direction.CW)
                }
                CropShapeMask.CIRCLE -> {
                    addOval(rectF, Path.Direction.CW)
                }
                CropShapeMask.RECT -> addRect(rectF, Path.Direction.CW)
            }
        }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.drawPath(path, paint)
    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    canvas.drawBitmap(argb, 0f, 0f, paint)
    argb.recycle()
    return masked
}
