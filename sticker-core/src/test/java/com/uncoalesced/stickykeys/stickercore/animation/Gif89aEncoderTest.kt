// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.animation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class Gif89aEncoderTest {
    private fun gradientFrame(
        width: Int,
        height: Int,
        offset: Int,
    ): IntArray {
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val r = ((x + offset * 3) * 255 / width.coerceAtLeast(1)) and 0xFF
                val g = ((y + offset * 5) * 255 / height.coerceAtLeast(1)) and 0xFF
                val b = ((x + y + offset * 7) * 255 / (width + height).coerceAtLeast(1)) and 0xFF
                pixels[y * width + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return pixels
    }

    @Test
    fun `writer produces valid looping multi-frame gif89a`() {
        val out = ByteArrayOutputStream()
        Gif89aWriter(out, width = 24, height = 16, loopForever = true).use { writer ->
            writer.writeFrame(gradientFrame(24, 16, 0), delayMs = 100)
            writer.writeFrame(gradientFrame(24, 16, 4), delayMs = 100)
            writer.writeFrame(gradientFrame(24, 16, 8), delayMs = 100)
            assertEquals(3, writer.frameCount)
            writer.finish()
        }

        val bytes = out.toByteArray()
        val inspection = Gif89aInspector.inspect(bytes)
        assertTrue(inspection.isGif89a)
        assertEquals(24, inspection.width)
        assertEquals(16, inspection.height)
        assertEquals(3, inspection.frameCount)
        assertTrue(inspection.hasLoopExtension)
        assertTrue(inspection.hasTrailer)
        assertTrue(inspection.isValidAnimatedGif)
    }

    @Test
    fun `writer omits netscape loop extension when loopForever is false`() {
        val out = ByteArrayOutputStream()
        Gif89aWriter(out, width = 16, height = 16, loopForever = false).use { writer ->
            writer.writeFrame(gradientFrame(16, 16, 1), delayMs = 60)
            writer.writeFrame(gradientFrame(16, 16, 6), delayMs = 60)
        }

        val inspection = Gif89aInspector.inspect(out.toByteArray())
        assertTrue(inspection.isValidAnimatedGif)
        assertEquals(2, inspection.frameCount)
        assertFalse(inspection.hasLoopExtension)
    }

    @Test
    fun `inspector rejects single frame and truncated gif`() {
        val singleOut = ByteArrayOutputStream()
        Gif89aWriter(singleOut, width = 4, height = 4, loopForever = true).use { writer ->
            writer.writeFrame(IntArray(16) { 0xFFEF2D56.toInt() }, delayMs = 10)
        }
        val singleBytes = singleOut.toByteArray()
        val singleInspection = Gif89aInspector.inspect(singleBytes)
        assertTrue(singleInspection.isGif89a)
        assertEquals(1, singleInspection.frameCount)
        assertTrue(singleInspection.hasTrailer)
        assertFalse(singleInspection.isValidAnimatedGif)

        val truncated = singleBytes.copyOf(singleBytes.size - 10)
        val truncatedInspection = Gif89aInspector.inspect(truncated)
        assertFalse(truncatedInspection.hasTrailer)
        assertFalse(truncatedInspection.isValidAnimatedGif)
    }

    @Test
    fun `inspector rejects garbage input`() {
        assertFalse(Gif89aInspector.inspect(ByteArray(0)).isValidAnimatedGif)
        assertFalse(Gif89aInspector.inspect(ByteArray(32) { 0x42 }).isValidAnimatedGif)
    }

    @Test
    fun `size estimator returns monotonic positive values`() {
        val small =
            GifSizeEstimator.estimateBytes(
                width = 256,
                height = 256,
                fps = 8,
                durationMs = 2000,
            )
        val large =
            GifSizeEstimator.estimateBytes(
                width = 512,
                height = 512,
                fps = 15,
                durationMs = 4000,
            )
        assertTrue(small > 0L)
        assertTrue(large > small)
        assertEquals(
            0L,
            GifSizeEstimator.estimateBytes(
                width = 0,
                height = 256,
                fps = 10,
                durationMs = 1000,
            ),
        )
    }

    @Test
    fun `computeOutputDimensions handles rotation and enforces even bounds`() {
        val portrait =
            GifSizeEstimator.computeOutputDimensions(
                srcWidth = 1920,
                srcHeight = 1080,
                rotationDegrees = 90,
                maxSidePx = 512,
            )
        assertEquals(288 to 512, portrait)

        val oddSmall =
            GifSizeEstimator.computeOutputDimensions(
                srcWidth = 101,
                srcHeight = 51,
                rotationDegrees = 0,
                maxSidePx = 512,
            )
        assertEquals(100 to 50, oddSmall)

        val tiny =
            GifSizeEstimator.computeOutputDimensions(
                srcWidth = 1,
                srcHeight = 1,
                rotationDegrees = 270,
                maxSidePx = 512,
            )
        assertEquals(2 to 2, tiny)
    }

    @Test
    fun `writer writeFramesBatch produces valid multi-frame gif89a`() {
        val w = 24
        val h = 16
        val batch =
            listOf(
                gradientFrame(w, h, 0) to 100,
                gradientFrame(w, h, 3) to 100,
                gradientFrame(w, h, 6) to 100,
                gradientFrame(w, h, 9) to 100,
            )
        val out = ByteArrayOutputStream()
        Gif89aWriter(out, width = w, height = h, loopForever = true).use { writer ->
            writer.writeFramesBatch(emptyList())
            assertEquals(0, writer.frameCount)
            writer.writeFramesBatch(batch)
            assertEquals(4, writer.frameCount)
            writer.writeFramesBatch(listOf(gradientFrame(w, h, 12) to 80))
            assertEquals(5, writer.frameCount)
            writer.finish()
        }

        val inspection = Gif89aInspector.inspect(out.toByteArray())
        assertTrue(inspection.isValidAnimatedGif)
        assertEquals(w, inspection.width)
        assertEquals(h, inspection.height)
        assertEquals(5, inspection.frameCount)
        assertTrue(inspection.hasLoopExtension)
        assertTrue(inspection.hasTrailer)
    }

    @Test
    fun `writer writeFramesBatch rejects mismatched frame buffer`() {
        val out = ByteArrayOutputStream()
        Gif89aWriter(out, width = 8, height = 8, loopForever = false).use { writer ->
            assertThrows(IllegalArgumentException::class.java) {
                writer.writeFramesBatch(
                    listOf(
                        IntArray(64) to 50,
                        IntArray(32) to 50,
                    ),
                )
            }
        }
    }

    @Test
    fun `kotlin frame coder rejects non-positive and overflowing dimensions`() {
        assertThrows(IllegalArgumentException::class.java) {
            KotlinGifFrameCoder(width = 0, height = 16)
        }
        assertThrows(IllegalArgumentException::class.java) {
            KotlinGifFrameCoder(width = 16, height = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            KotlinGifFrameCoder(width = -4, height = 16)
        }
        assertThrows(IllegalArgumentException::class.java) {
            KotlinGifFrameCoder(width = 65_535, height = 65_535)
        }
    }
}
