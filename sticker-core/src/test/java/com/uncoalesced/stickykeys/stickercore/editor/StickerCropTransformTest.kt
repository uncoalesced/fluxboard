// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerCropTransformTest {
    @Test
    fun `clamped keeps crop rect within normalized bounds and min fraction`() {
        val clamped = NormalizedCropRect(-0.5f, -0.2f, 0.01f, 2f).clamped()
        assertEquals(0f, clamped.left, 0.0001f)
        assertEquals(0f, clamped.top, 0.0001f)
        assertTrue(clamped.right - clamped.left >= NormalizedCropRect.MIN_CROP_FRACTION - 0.0001f)
        assertEquals(1f, clamped.bottom, 0.0001f)
    }

    @Test
    fun `square aspect fit produces equal pixel width and height`() {
        val fitted =
            NormalizedCropRect.FULL.fittedToAspect(
                aspectPreset = CropAspectPreset.SQUARE_1_1,
                imageWidth = 1000,
                imageHeight = 500,
            )
        val bounds = computePixelCropBounds(1000, 500, fitted)
        assertEquals(500, bounds.width)
        assertEquals(500, bounds.height)
        assertEquals(250, bounds.left)
        assertEquals(0, bounds.top)
    }

    @Test
    fun `quarter rotation normalizes negative and overflow angles`() {
        assertEquals(0, normalizeQuarterRotation(0))
        assertEquals(90, normalizeQuarterRotation(90))
        assertEquals(270, normalizeQuarterRotation(-90))
        assertEquals(180, normalizeQuarterRotation(540))
        assertEquals(0, normalizeQuarterRotation(-360))
    }

    @Test
    fun `pixel crop bounds always yield at least 1x1`() {
        val bounds = computePixelCropBounds(10, 10, NormalizedCropRect(0.99f, 0.99f, 0.99f, 0.99f))
        assertTrue(bounds.width >= 1)
        assertTrue(bounds.height >= 1)
        assertTrue(bounds.left + bounds.width <= 10)
        assertTrue(bounds.top + bounds.height <= 10)
    }
}
