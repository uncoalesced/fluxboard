// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class StickerWeightScalerTest {
    @Test
    fun `aspect fit scales 1000x500 down to 512x256`() {
        val dims = computeTargetDimensions(1000, 500, 512, ResizeMode.ASPECT_FIT)
        assertEquals(512, dims.canvasWidth)
        assertEquals(256, dims.canvasHeight)
        assertEquals(0f, dims.drawLeft, 0.001f)
        assertEquals(0f, dims.drawTop, 0.001f)
    }

    @Test
    fun `aspect fit scales down to 100px preset cleanly`() {
        val dims = computeTargetDimensions(1000, 1000, 100, ResizeMode.ASPECT_FIT)
        assertEquals(100, dims.canvasWidth)
        assertEquals(100, dims.canvasHeight)
    }

    @Test
    fun `pad to square centers non-square artwork`() {
        val dims = computeTargetDimensions(1000, 500, 512, ResizeMode.PAD_TO_SQUARE)
        assertEquals(512, dims.canvasWidth)
        assertEquals(512, dims.canvasHeight)
        assertEquals(512f, dims.drawWidth, 0.01f)
        assertEquals(256f, dims.drawHeight, 0.01f)
        assertEquals(0f, dims.drawLeft, 0.01f)
        assertEquals(128f, dims.drawTop, 0.01f)
    }

    @Test
    fun `never upscales small artwork past original side in aspect fit`() {
        val dims = computeTargetDimensions(120, 80, 512, ResizeMode.ASPECT_FIT)
        assertEquals(120, dims.canvasWidth)
        assertEquals(80, dims.canvasHeight)
    }
}
