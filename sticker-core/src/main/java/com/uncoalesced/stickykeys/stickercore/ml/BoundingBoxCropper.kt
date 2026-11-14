// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.ml

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min

/**
 * Autocropping engine that computes the tight bounding box around salient subject pixels
 * and crops away empty transparent margins.
 */
object BoundingBoxCropper {

    const val DEFAULT_ALPHA_THRESHOLD = 15
    const val DEFAULT_PADDING_PX = 8

    /**
     * Scans [bitmap] to find the tight bounding rectangle enclosing all pixels with alpha
     * greater than [alphaThreshold].
     *
     * @param bitmap Source bitmap with alpha transparency.
     * @param alphaThreshold Minimum alpha [0..255] considered non-empty.
     * @param padding Proportional padding in pixels to preserve around the subject.
     * @return [Rect] with the bounding box, or null if the bitmap contains no content above threshold.
     */
    fun findContentBounds(
        bitmap: Bitmap,
        alphaThreshold: Int = DEFAULT_ALPHA_THRESHOLD,
        padding: Int = DEFAULT_PADDING_PX,
    ): Rect? {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null

        val pixels = IntArray(width)
        var minX = width
        var maxX = -1
        var minY = height
        var maxY = -1

        for (y in 0 until height) {
            bitmap.getPixels(pixels, 0, width, 0, y, width, 1)
            var rowHasContent = false
            for (x in 0 until width) {
                val alpha = (pixels[x] ushr 24) and 0xFF
                if (alpha > alphaThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    rowHasContent = true
                }
            }
            if (rowHasContent) {
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
        }

        if (maxX < minX || maxY < minY) {
            return null
        }

        val left = max(0, minX - padding)
        val top = max(0, minY - padding)
        val right = min(width, maxX + 1 + padding)
        val bottom = min(height, maxY + 1 + padding)

        return Rect(left, top, right, bottom)
    }

    /**
     * Crops [bitmap] to its salient bounding box with [padding].
     *
     * If the bitmap is already tightly cropped or contains no salient pixels, returns [bitmap].
     */
    fun cropToContent(
        bitmap: Bitmap,
        alphaThreshold: Int = DEFAULT_ALPHA_THRESHOLD,
        padding: Int = DEFAULT_PADDING_PX,
    ): Bitmap {
        val bounds = findContentBounds(bitmap, alphaThreshold, padding) ?: return bitmap
        val cropWidth = bounds.width()
        val cropHeight = bounds.height()

        if (cropWidth <= 0 || cropHeight <= 0) return bitmap
        if (bounds.left == 0 && bounds.top == 0 && cropWidth == bitmap.width && cropHeight == bitmap.height) {
            return bitmap
        }

        return Bitmap.createBitmap(
            bitmap,
            bounds.left,
            bounds.top,
            cropWidth,
            cropHeight,
        )
    }
}
