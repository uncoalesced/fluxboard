// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StickerCropApplyParityTest {
    private fun createQuadrantBitmap(
        width: Int = 8,
        height: Int = 4,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val color =
                    when {
                        x < width / 2 && y < height / 2 -> Color.RED
                        x >= width / 2 && y < height / 2 -> Color.GREEN
                        x < width / 2 && y >= height / 2 -> Color.BLUE
                        else -> Color.YELLOW
                    }
                bmp.setPixel(x, y, color)
            }
        }
        return bmp
    }

    private fun assertQuadrants(
        bmp: Bitmap,
        topLeft: Int,
        topRight: Int,
        bottomLeft: Int,
        bottomRight: Int,
    ) {
        val w = bmp.width
        val h = bmp.height
        assertEquals("topLeft", topLeft, bmp.getPixel(0, 0))
        assertEquals("topRight", topRight, bmp.getPixel(w - 1, 0))
        assertEquals("bottomLeft", bottomLeft, bmp.getPixel(0, h - 1))
        assertEquals("bottomRight", bottomRight, bmp.getPixel(w - 1, h - 1))
    }

    @Test
    fun `transformedDimensions swaps dimensions only on quarter turns`() {
        assertEquals(8 to 4, transformedDimensions(8, 4, 0))
        assertEquals(4 to 8, transformedDimensions(8, 4, 90))
        assertEquals(4 to 8, transformedDimensions(8, 4, -90))
        assertEquals(8 to 4, transformedDimensions(8, 4, 180))
        assertEquals(4 to 8, transformedDimensions(8, 4, 270))
        assertEquals(8 to 4, transformedDimensions(8, 4, -360))
    }

    @Test
    fun `flip horizontal mirrors left and right`() {
        val source = createQuadrantBitmap()
        val out = applyCropAndTransform(source, flipHorizontal = true)
        try {
            assertEquals(8, out.width)
            assertEquals(4, out.height)
            assertQuadrants(
                out,
                topLeft = Color.GREEN,
                topRight = Color.RED,
                bottomLeft = Color.YELLOW,
                bottomRight = Color.BLUE,
            )
        } finally {
            out.recycle()
            source.recycle()
        }
    }

    @Test
    fun `flip vertical mirrors top and bottom`() {
        val source = createQuadrantBitmap()
        val out = applyCropAndTransform(source, flipVertical = true)
        try {
            assertEquals(8, out.width)
            assertEquals(4, out.height)
            assertQuadrants(
                out,
                topLeft = Color.BLUE,
                topRight = Color.YELLOW,
                bottomLeft = Color.RED,
                bottomRight = Color.GREEN,
            )
        } finally {
            out.recycle()
            source.recycle()
        }
    }

    @Test
    fun `rotate plus 90 and minus 90 orient quadrants consistently`() {
        val source = createQuadrantBitmap()
        val rotPlus90 = applyCropAndTransform(source, rotationDegrees = 90)
        val rotMinus90 = applyCropAndTransform(source, rotationDegrees = -90)
        val rot180 = applyCropAndTransform(source, rotationDegrees = 180)
        val rot270 = applyCropAndTransform(source, rotationDegrees = 270)
        try {
            assertEquals(4, rotPlus90.width)
            assertEquals(8, rotPlus90.height)
            assertQuadrants(
                rotPlus90,
                topLeft = Color.BLUE,
                topRight = Color.RED,
                bottomLeft = Color.YELLOW,
                bottomRight = Color.GREEN,
            )

            assertEquals(4, rotMinus90.width)
            assertEquals(8, rotMinus90.height)
            assertQuadrants(
                rotMinus90,
                topLeft = Color.GREEN,
                topRight = Color.YELLOW,
                bottomLeft = Color.RED,
                bottomRight = Color.BLUE,
            )

            assertEquals(8, rot180.width)
            assertEquals(4, rot180.height)
            assertQuadrants(
                rot180,
                topLeft = Color.YELLOW,
                topRight = Color.BLUE,
                bottomLeft = Color.GREEN,
                bottomRight = Color.RED,
            )

            assertQuadrants(
                rot270,
                topLeft = Color.GREEN,
                topRight = Color.YELLOW,
                bottomLeft = Color.RED,
                bottomRight = Color.BLUE,
            )
        } finally {
            rotPlus90.recycle()
            rotMinus90.recycle()
            rot180.recycle()
            rot270.recycle()
            source.recycle()
        }
    }

    @Test
    fun `combined rotate plus 90 and flip horizontal mirrors in rotated screen space`() {
        val source = createQuadrantBitmap()
        val out =
            applyCropAndTransform(
                source = source,
                rotationDegrees = 90,
                flipHorizontal = true,
            )
        try {
            assertEquals(4, out.width)
            assertEquals(8, out.height)
            assertQuadrants(
                out,
                topLeft = Color.RED,
                topRight = Color.BLUE,
                bottomLeft = Color.GREEN,
                bottomRight = Color.YELLOW,
            )
        } finally {
            out.recycle()
            source.recycle()
        }
    }

    @Test
    fun `combined rotate plus 90 and flip vertical mirrors vertically in rotated screen space`() {
        val source = createQuadrantBitmap()
        val out =
            applyCropAndTransform(
                source = source,
                rotationDegrees = 90,
                flipVertical = true,
            )
        try {
            assertEquals(4, out.width)
            assertEquals(8, out.height)
            assertQuadrants(
                out,
                topLeft = Color.YELLOW,
                topRight = Color.GREEN,
                bottomLeft = Color.BLUE,
                bottomRight = Color.RED,
            )
        } finally {
            out.recycle()
            source.recycle()
        }
    }

    @Test
    fun `combined rotate minus 90 with both flips matches screen-space order`() {
        val source = createQuadrantBitmap()
        val out =
            applyCropAndTransform(
                source = source,
                rotationDegrees = -90,
                flipHorizontal = true,
                flipVertical = true,
            )
        try {
            assertEquals(4, out.width)
            assertEquals(8, out.height)
            assertQuadrants(
                out,
                topLeft = Color.BLUE,
                topRight = Color.RED,
                bottomLeft = Color.YELLOW,
                bottomRight = Color.GREEN,
            )
        } finally {
            out.recycle()
            source.recycle()
        }
    }

    @Test
    fun `partial crop rect applies after rotation and flip`() {
        val source = createQuadrantBitmap()
        val topLeftQuad =
            applyCropAndTransform(
                source = source,
                rect = NormalizedCropRect(0f, 0f, 0.5f, 0.5f),
                rotationDegrees = 90,
                flipHorizontal = true,
            )
        val bottomRightQuad =
            applyCropAndTransform(
                source = source,
                rect = NormalizedCropRect(0.5f, 0.5f, 1f, 1f),
                rotationDegrees = 90,
                flipHorizontal = true,
            )
        try {
            assertEquals(2, topLeftQuad.width)
            assertEquals(4, topLeftQuad.height)
            assertEquals(Color.RED, topLeftQuad.getPixel(0, 0))
            assertEquals(Color.RED, topLeftQuad.getPixel(1, 3))

            assertEquals(2, bottomRightQuad.width)
            assertEquals(4, bottomRightQuad.height)
            assertEquals(Color.YELLOW, bottomRightQuad.getPixel(0, 0))
            assertEquals(Color.YELLOW, bottomRightQuad.getPixel(1, 3))
        } finally {
            topLeftQuad.recycle()
            bottomRightQuad.recycle()
            source.recycle()
        }
    }

    @Test
    fun `circle and rounded square shape masks clear corner alpha`() {
        val source = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.MAGENTA)
        val circle = applyCropAndTransform(source, shapeMask = CropShapeMask.CIRCLE)
        val rounded = applyCropAndTransform(source, shapeMask = CropShapeMask.ROUNDED_SQUARE)
        try {
            assertEquals(0, Color.alpha(circle.getPixel(0, 0)))
            assertEquals(255, Color.alpha(circle.getPixel(12, 12)))

            assertEquals(0, Color.alpha(rounded.getPixel(0, 0)))
            assertEquals(255, Color.alpha(rounded.getPixel(12, 12)))
        } finally {
            circle.recycle()
            rounded.recycle()
            source.recycle()
        }
    }

    @Test
    fun `identity crop transform returns a fresh bitmap without recycling source`() {
        val source = createQuadrantBitmap()
        val out = applyCropAndTransform(source)
        try {
            assertFalse(source.isRecycled)
            assertNotSame(source, out)
            assertEquals(source.width, out.width)
            assertEquals(source.height, out.height)
        } finally {
            out.recycle()
            source.recycle()
        }
    }
}
