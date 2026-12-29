// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.animation

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import java.io.ByteArrayOutputStream

class AndroidAnimatedStickerConverterTest {
    @Test
    fun `converter handles missing file gracefully`() =
        runBlocking {
            val converter = AndroidAnimatedStickerConverter()
            val context = mock(Context::class.java)
            val uri = mock(Uri::class.java)

            val result =
                converter.convertVideoToAnimatedSticker(
                    context = context,
                    videoUri = uri,
                    startMs = 0,
                    endMs = 1000,
                    targetFormat = "image/gif",
                    quality = ConversionQuality.HIGH,
                    onProgress = {},
                )

            assertTrue(result.isFailure)
        }

    @Test
    fun `explicit gif overload handles missing file gracefully`() =
        runBlocking {
            val converter = AndroidAnimatedStickerConverter()
            val context = mock(Context::class.java)
            val uri = mock(Uri::class.java)

            val result =
                converter.convertVideoToAnimatedSticker(
                    context = context,
                    videoUri = uri,
                    startMs = 0,
                    endMs = 1000,
                    targetFormat = "image/gif",
                    maxDimensionPx = 384,
                    fps = 12,
                    loopForever = true,
                    onProgress = {},
                )

            assertTrue(result.isFailure)
        }

    // --- Animated WebP structural validation ---

    private fun chunk(
        id: String,
        payload: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.US_ASCII))
        val size = payload.size
        out.write(size and 0xFF)
        out.write((size shr 8) and 0xFF)
        out.write((size shr 16) and 0xFF)
        out.write((size shr 24) and 0xFF)
        out.write(payload)
        if (size % 2 == 1) out.write(0) // RIFF even-size padding
        return out.toByteArray()
    }

    private fun riffWebP(vararg chunks: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        body.write("WEBP".toByteArray(Charsets.US_ASCII))
        chunks.forEach { body.write(it) }
        val bodyBytes = body.toByteArray()

        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        val size = bodyBytes.size
        out.write(size and 0xFF)
        out.write((size shr 8) and 0xFF)
        out.write((size shr 16) and 0xFF)
        out.write((size shr 24) and 0xFF)
        out.write(bodyBytes)
        return out.toByteArray()
    }

    /** VP8X payload: 1 flags byte + 3 reserved + 3-byte width-1 + 3-byte height-1. */
    private fun vp8xPayload(animationFlag: Boolean): ByteArray {
        val flags = if (animationFlag) 0x02 else 0x00
        return byteArrayOf(flags.toByte(), 0, 0, 0, 15, 0, 0, 15, 0, 0)
    }

    @Test
    fun `animated webp with anim flag and two frames validates`() {
        val bytes =
            riffWebP(
                chunk("VP8X", vp8xPayload(animationFlag = true)),
                chunk("ANIM", ByteArray(6)),
                chunk("ANMF", ByteArray(24)),
                chunk("ANMF", ByteArray(24)),
            )
        assertTrue(AndroidAnimatedStickerConverter.isValidAnimatedWebP(bytes))
    }

    @Test
    fun `static webp fails validation`() {
        // A static lossy WebP has a single VP8 chunk and no VP8X animation flag.
        val bytes = riffWebP(chunk("VP8 ", ByteArray(32)))
        assertFalse(AndroidAnimatedStickerConverter.isValidAnimatedWebP(bytes))
    }

    @Test
    fun `single frame with anim flag fails validation`() {
        val bytes =
            riffWebP(
                chunk("VP8X", vp8xPayload(animationFlag = true)),
                chunk("ANIM", ByteArray(6)),
                chunk("ANMF", ByteArray(24)),
            )
        assertFalse(AndroidAnimatedStickerConverter.isValidAnimatedWebP(bytes))
    }

    @Test
    fun `frames without anim flag fail validation`() {
        val bytes =
            riffWebP(
                chunk("VP8X", vp8xPayload(animationFlag = false)),
                chunk("ANMF", ByteArray(24)),
                chunk("ANMF", ByteArray(24)),
            )
        assertFalse(AndroidAnimatedStickerConverter.isValidAnimatedWebP(bytes))
    }

    @Test
    fun `garbage bytes fail validation`() {
        assertFalse(AndroidAnimatedStickerConverter.isValidAnimatedWebP(ByteArray(0)))
        assertFalse(AndroidAnimatedStickerConverter.isValidAnimatedWebP(ByteArray(64) { 0x41 }))
    }

    @Test
    fun `oversized chunk length does not overflow signed int`() {
        val badChunk =
            byteArrayOf(
                'V'.code.toByte(),
                'P'.code.toByte(),
                '8'.code.toByte(),
                'X'.code.toByte(),
                0xFF.toByte(),
                0xFF.toByte(),
                0xFF.toByte(),
                0x7F.toByte(),
                0x02,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
            )
        val bytes = riffWebP(badChunk)
        assertFalse(AndroidAnimatedStickerConverter.isValidAnimatedWebP(bytes))
    }

    // --- Pure ARGB scaling and rotation math ---

    @Test
    fun `copyScaledRotatedArgb handles 0 90 180 270 rotations`() {
        // 2x3 image:
        //   1 2
        //   3 4
        //   5 6
        val src = intArrayOf(1, 2, 3, 4, 5, 6)

        val (r0, w0, h0) =
            AndroidAnimatedStickerConverter.copyScaledRotatedArgb(src, 2, 3, 10, 0)
        assertEquals(2, w0)
        assertEquals(3, h0)
        assertArrayEquals(intArrayOf(1, 2, 3, 4, 5, 6), r0)

        // 90 deg clockwise -> 3x2:
        //   5 3 1
        //   6 4 2
        val (r90, w90, h90) =
            AndroidAnimatedStickerConverter.copyScaledRotatedArgb(src, 2, 3, 10, 90)
        assertEquals(3, w90)
        assertEquals(2, h90)
        assertArrayEquals(intArrayOf(5, 3, 1, 6, 4, 2), r90)

        // 180 deg -> 2x3:
        //   6 5
        //   4 3
        //   2 1
        val (r180, w180, h180) =
            AndroidAnimatedStickerConverter.copyScaledRotatedArgb(src, 2, 3, 10, 180)
        assertEquals(2, w180)
        assertEquals(3, h180)
        assertArrayEquals(intArrayOf(6, 5, 4, 3, 2, 1), r180)

        // 270 deg clockwise (-90) -> 3x2:
        //   2 4 6
        //   1 3 5
        val (r270, w270, h270) =
            AndroidAnimatedStickerConverter.copyScaledRotatedArgb(src, 2, 3, 10, 270)
        assertEquals(3, w270)
        assertEquals(2, h270)
        assertArrayEquals(intArrayOf(2, 4, 6, 1, 3, 5), r270)

        val (rNeg90, wNeg90, hNeg90) =
            AndroidAnimatedStickerConverter.copyScaledRotatedArgb(src, 2, 3, 10, -90)
        assertEquals(w270, wNeg90)
        assertEquals(h270, hNeg90)
        assertArrayEquals(r270, rNeg90)
    }

    @Test
    fun `copyScaledRotatedArgb downscales and reuses matching targetBuffer`() {
        val src = IntArray(4 * 4) { it }
        val reusable = IntArray(4)
        val (out, outW, outH) =
            AndroidAnimatedStickerConverter.copyScaledRotatedArgb(
                srcArgb = src,
                srcWidth = 4,
                srcHeight = 4,
                maxDim = 2,
                rotationDegrees = 90,
                targetBuffer = reusable,
            )
        assertSame(reusable, out)
        assertEquals(2, outW)
        assertEquals(2, outH)
        // Downsampled (0,0)=0, (2,0)=2, (0,2)=8, (2,2)=10 -> rotated 90 CW: 8,0,10,2
        assertArrayEquals(intArrayOf(8, 0, 10, 2), out)

        assertThrows(IllegalArgumentException::class.java) {
            AndroidAnimatedStickerConverter.copyScaledRotatedArgb(IntArray(3), 2, 2, 4, 0)
        }
    }
}
