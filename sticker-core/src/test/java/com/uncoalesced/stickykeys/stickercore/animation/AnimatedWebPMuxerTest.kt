// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.animation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class AnimatedWebPMuxerTest {
    private fun chunk(
        id: String,
        payload: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.US_ASCII))
        val size = payload.size
        out.write(size and 0xFF)
        out.write((size ushr 8) and 0xFF)
        out.write((size ushr 16) and 0xFF)
        out.write((size ushr 24) and 0xFF)
        out.write(payload)
        if ((size and 1) == 1) out.write(0)
        return out.toByteArray()
    }

    private fun staticWebP(vararg innerChunks: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        body.write("WEBP".toByteArray(Charsets.US_ASCII))
        innerChunks.forEach { body.write(it) }
        val bodyBytes = body.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        val size = bodyBytes.size
        out.write(size and 0xFF)
        out.write((size ushr 8) and 0xFF)
        out.write((size ushr 16) and 0xFF)
        out.write((size ushr 24) and 0xFF)
        out.write(bodyBytes)
        return out.toByteArray()
    }

    private fun readUInt32Le(
        bytes: ByteArray,
        offset: Int,
    ): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readUInt24Le(
        bytes: ByteArray,
        offset: Int,
    ): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16)

    @Test
    fun `muxes opaque VP8 frames with valid RIFF VP8X ANIM and ANMF structure`() {
        // Include odd-sized VP8 payload and wrapper metadata chunk to verify padding & stripping.
        val vp8Odd = ByteArray(11) { it.toByte() }
        val frame1 = staticWebP(chunk("VP8X", ByteArray(10)), chunk("VP8 ", vp8Odd))
        val frame2 = staticWebP(chunk("EXIF", ByteArray(5)), chunk("VP8 ", ByteArray(12)))

        val muxed =
            AnimatedWebPMuxer.mux(
                frames = listOf(frame1, frame2),
                canvasWidth = 320,
                canvasHeight = 240,
                frameDurationsMs = listOf(100, 150),
                loopCount = 0,
            )

        assertEquals("RIFF", String(muxed, 0, 4, Charsets.US_ASCII))
        assertEquals(muxed.size - 8, readUInt32Le(muxed, 4))
        assertEquals("WEBP", String(muxed, 8, 4, Charsets.US_ASCII))
        assertTrue(AndroidAnimatedStickerConverter.isValidAnimatedWebP(muxed))

        var offset = 12
        var vp8xFlags = -1
        var canvasW = -1
        var canvasH = -1
        var animFound = false
        val durations = mutableListOf<Int>()
        val anmfFlags = mutableListOf<Int>()
        while (offset + 8 <= muxed.size) {
            val id = String(muxed, offset, 4, Charsets.US_ASCII)
            val size = readUInt32Le(muxed, offset + 4)
            val payload = offset + 8
            assertEquals("Chunk $id should be even-aligned", 0, offset and 1)
            when (id) {
                "VP8X" -> {
                    assertEquals(10, size)
                    vp8xFlags = muxed[payload].toInt() and 0xFF
                    canvasW = readUInt24Le(muxed, payload + 4) + 1
                    canvasH = readUInt24Le(muxed, payload + 7) + 1
                }
                "ANIM" -> {
                    assertEquals(6, size)
                    animFound = true
                }
                "ANMF" -> {
                    assertEquals(320, readUInt24Le(muxed, payload + 6) + 1)
                    assertEquals(240, readUInt24Le(muxed, payload + 9) + 1)
                    durations.add(readUInt24Le(muxed, payload + 12))
                    anmfFlags.add(muxed[payload + 15].toInt() and 0xFF)
                }
            }
            offset = payload + size + (size and 1)
        }
        assertEquals(muxed.size, offset)
        assertEquals(0x02, vp8xFlags)
        assertFalse((vp8xFlags and 0x10) != 0)
        assertEquals(320, canvasW)
        assertEquals(240, canvasH)
        assertTrue(animFound)
        assertEquals(listOf(100, 150), durations)
        assertEquals(listOf(0x03, 0x03), anmfFlags)
    }

    @Test
    fun `detects alpha flag from ALPH chunk and VP8L header bit`() {
        val alphFrame = staticWebP(chunk("ALPH", ByteArray(7)), chunk("VP8 ", ByteArray(8)))
        val opaqueFrame = staticWebP(chunk("VP8 ", ByteArray(8)))
        val muxedAlph = AnimatedWebPMuxer.mux(listOf(alphFrame, opaqueFrame), 64, 64, 80)
        val flagsAlph = muxedAlph[20].toInt() and 0xFF
        assertEquals(0x12, flagsAlph)
        assertTrue(AndroidAnimatedStickerConverter.isValidAnimatedWebP(muxedAlph))

        // VP8L with signature 0x2F and bit 28 (byte 4 bit 0x10) alpha_is_used set.
        val vp8lWithAlpha = byteArrayOf(0x2F, 0x0F, 0x00, 0x00, 0x10, 0x00)
        val vp8lFrame = staticWebP(chunk("VP8L", vp8lWithAlpha))
        val muxedVp8l = AnimatedWebPMuxer.mux(listOf(vp8lFrame, opaqueFrame), 64, 64, 80)
        val flagsVp8l = muxedVp8l[20].toInt() and 0xFF
        assertEquals(0x12, flagsVp8l)
        assertTrue(AndroidAnimatedStickerConverter.isValidAnimatedWebP(muxedVp8l))
    }

    @Test
    fun `opaque VP8L with stray ALPH chunk clears alpha flag and drops ALPH`() {
        // VP8L with signature 0x2F and alpha_is_used bit (byte 4 bit 0x10) unset.
        val vp8lOpaque = byteArrayOf(0x2F, 0x0F, 0x00, 0x00, 0x00, 0x00)
        val decoyAlphFrame = staticWebP(chunk("ALPH", ByteArray(4)), chunk("VP8L", vp8lOpaque))
        val opaqueVp8Frame = staticWebP(chunk("VP8 ", ByteArray(8)))

        val muxed = AnimatedWebPMuxer.mux(listOf(decoyAlphFrame, opaqueVp8Frame), 32, 32, 80)
        assertEquals(0x02, muxed[20].toInt() and 0xFF)
        assertTrue(AndroidAnimatedStickerConverter.isValidAnimatedWebP(muxed))

        val innerFourCcs = mutableListOf<String>()
        var offset = 12
        while (offset + 8 <= muxed.size) {
            val id = String(muxed, offset, 4, Charsets.US_ASCII)
            val size = readUInt32Le(muxed, offset + 4)
            val payload = offset + 8
            if (id == "ANMF") {
                var subOffset = payload + 16
                val anmfEnd = payload + size
                while (subOffset + 8 <= anmfEnd) {
                    val subId = String(muxed, subOffset, 4, Charsets.US_ASCII)
                    val subSize = readUInt32Le(muxed, subOffset + 4)
                    innerFourCcs.add(subId)
                    subOffset += 8 + subSize + (subSize and 1)
                }
            }
            offset = payload + size + (size and 1)
        }
        assertEquals(listOf("VP8L", "VP8 "), innerFourCcs)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects single frame`() {
        val frame = staticWebP(chunk("VP8 ", ByteArray(8)))
        AnimatedWebPMuxer.mux(listOf(frame), 64, 64, 100)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects non-WebP input`() {
        val bad = "NOT_A_WEBP_FILE!".toByteArray(Charsets.US_ASCII)
        AnimatedWebPMuxer.mux(listOf(bad, bad), 64, 64, 100)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects truncated chunk length`() {
        val truncated =
            byteArrayOf(
                'R'.code.toByte(),
                'I'.code.toByte(),
                'F'.code.toByte(),
                'F'.code.toByte(),
                20,
                0,
                0,
                0,
                'W'.code.toByte(),
                'E'.code.toByte(),
                'B'.code.toByte(),
                'P'.code.toByte(),
                'V'.code.toByte(),
                'P'.code.toByte(),
                '8'.code.toByte(),
                ' '.code.toByte(),
                0x7F,
                0x00,
                0x00,
                0x00,
                0x01,
            )
        AnimatedWebPMuxer.mux(listOf(truncated, truncated), 64, 64, 100)
    }
}
