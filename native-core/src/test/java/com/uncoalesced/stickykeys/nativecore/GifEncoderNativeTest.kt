// Engineered by uncoalesced
package com.uncoalesced.stickykeys.nativecore

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class GifEncoderNativeTest {
    private fun packChunks(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (chunk in chunks) {
            val len = chunk.size
            out.write(len and 0xFF)
            out.write((len ushr 8) and 0xFF)
            out.write((len ushr 16) and 0xFF)
            out.write((len ushr 24) and 0xFF)
            out.write(chunk)
        }
        return out.toByteArray()
    }

    @Test
    fun parseBatchChunksReadsValidMultiChunkAndEmptyChunkFraming() {
        val c1 = byteArrayOf(0x21, 0xF9.toByte(), 0x04)
        val c2 = ByteArray(0)
        val c3 = byteArrayOf(0x2C, 0x00, 0x01, 0x02, 0x3B)

        val parsed = GifEncoderNative.parseBatchChunks(packChunks(c1, c2, c3), expectedCount = 3)
        assertNotNull(parsed)
        assertEquals(3, parsed!!.size)
        assertArrayEquals(c1, parsed[0])
        assertTrue(parsed[1].isEmpty())
        assertArrayEquals(c3, parsed[2])
    }

    @Test
    fun parseBatchChunksRejectsMalformedLengthsAndBoundaries() {
        val valid = packChunks(byteArrayOf(1, 2, 3))

        // Invalid expectedCount
        assertNull(GifEncoderNative.parseBatchChunks(valid, expectedCount = 0))
        assertNull(GifEncoderNative.parseBatchChunks(valid, expectedCount = -1))

        // Truncated 4-byte length header
        assertNull(GifEncoderNative.parseBatchChunks(byteArrayOf(1, 0, 0), expectedCount = 1))

        // Truncated payload
        assertNull(
            GifEncoderNative.parseBatchChunks(
                byteArrayOf(4, 0, 0, 0, 1, 2, 3),
                expectedCount = 1,
            ),
        )

        // Negative chunk length (0x80000000 little-endian)
        assertNull(
            GifEncoderNative.parseBatchChunks(
                byteArrayOf(0x00, 0x00, 0x00, 0x80.toByte()),
                expectedCount = 1,
            ),
        )

        // Trailing extra bytes after expectedCount chunks
        val withTrailing = valid + byteArrayOf(0x00)
        assertNull(GifEncoderNative.parseBatchChunks(withTrailing, expectedCount = 1))
    }
}
