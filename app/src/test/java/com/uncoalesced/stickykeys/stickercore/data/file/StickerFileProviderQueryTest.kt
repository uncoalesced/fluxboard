// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.data.file

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StickerFileProviderQueryTest {
    private lateinit var context: Context
    private lateinit var stickersDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        stickersDir = File(context.filesDir, "stickers").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        stickersDir.listFiles()?.forEach { it.delete() }
    }

    private fun writeStickerFile(
        name: String,
        bytes: ByteArray,
    ): File = File(stickersDir, name).apply { writeBytes(bytes) }

    private fun uriFor(file: File): Uri =
        Uri.parse("content://${context.packageName}.fileprovider/stickers/${file.name}")

    private class TestStickerFileProvider(
        private val files: Map<Uri, File>,
    ) : StickerFileProvider() {
        override fun fallbackGetType(uri: Uri): String? = null

        override fun openFileDelegate(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? {
            val file = files[uri] ?: return null
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun queryDelegate(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val file = requireNotNull(files[uri]) { "Unknown test uri: $uri" }
            val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            val cursor = MatrixCursor(cols, 1)
            val row =
                Array<Any?>(cols.size) { index ->
                    when (cols[index]) {
                        OpenableColumns.DISPLAY_NAME -> file.name
                        OpenableColumns.SIZE -> file.length()
                        else -> null
                    }
                }
            cursor.addRow(row)
            return cursor
        }
    }

    private fun webpBytes(): ByteArray =
        byteArrayOf(
            'R'.code.toByte(),
            'I'.code.toByte(),
            'F'.code.toByte(),
            'F'.code.toByte(),
            0x18,
            0x00,
            0x00,
            0x00,
            'W'.code.toByte(),
            'E'.code.toByte(),
            'B'.code.toByte(),
            'P'.code.toByte(),
            'V'.code.toByte(),
            'P'.code.toByte(),
            '8'.code.toByte(),
            ' '.code.toByte(),
        )

    private fun gifBytes(): ByteArray =
        "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000\u0000;"
            .toByteArray()

    @Test
    fun `query rewrites display name extension for webp and gif stickers`() {
        val webpFile = writeStickerFile("sample.sticker", webpBytes())
        val gifFile = writeStickerFile("animated.sticker", gifBytes())
        val webpUri = uriFor(webpFile)
        val gifUri = uriFor(gifFile)
        val provider =
            TestStickerFileProvider(
                mapOf(
                    webpUri to webpFile,
                    gifUri to gifFile,
                ),
            )

        provider.query(webpUri, null, null, null, null).use { cursor ->
            assertNotNull(cursor)
            assertTrue(cursor.moveToFirst())
            val nameIdx = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)
            assertEquals("sample.webp", cursor.getString(nameIdx))
            assertEquals(webpFile.length(), cursor.getLong(sizeIdx))
        }

        provider.query(gifUri, null, null, null, null).use { cursor ->
            assertNotNull(cursor)
            assertTrue(cursor.moveToFirst())
            val nameIdx = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)
            assertEquals("animated.gif", cursor.getString(nameIdx))
            assertEquals(gifFile.length(), cursor.getLong(sizeIdx))
        }
    }

    @Test
    fun `query leaves unknown extension untouched and handles projection without display name`() {
        val unknownFile = writeStickerFile("unknown.sticker", ByteArray(16) { 0x2A })
        val webpFile = writeStickerFile("size_only.sticker", webpBytes())
        val unknownUri = uriFor(unknownFile)
        val webpUri = uriFor(webpFile)
        val provider =
            TestStickerFileProvider(
                mapOf(
                    unknownUri to unknownFile,
                    webpUri to webpFile,
                ),
            )

        provider.query(unknownUri, null, null, null, null).use { cursor ->
            assertNotNull(cursor)
            assertTrue(cursor.moveToFirst())
            val nameIdx = cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)
            assertEquals("unknown.sticker", cursor.getString(nameIdx))
        }

        provider
            .query(webpUri, arrayOf(OpenableColumns.SIZE), null, null, null)
            .use { cursor ->
                assertNotNull(cursor)
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.columnCount)
                assertEquals(webpFile.length(), cursor.getLong(0))
            }
    }

    @Test
    fun `getStreamTypes filters based on sniffed mime type`() {
        val webpFile = writeStickerFile("stream_webp.sticker", webpBytes())
        val gifFile = writeStickerFile("stream_gif.sticker", gifBytes())
        val webpUri = uriFor(webpFile)
        val gifUri = uriFor(gifFile)
        val provider =
            TestStickerFileProvider(
                mapOf(
                    webpUri to webpFile,
                    gifUri to gifFile,
                ),
            )

        assertEquals("image/webp", provider.getType(webpUri))
        assertEquals("image/gif", provider.getType(gifUri))

        assertArrayEquals(
            arrayOf("image/webp"),
            provider.getStreamTypes(webpUri, "image/*"),
        )
        assertArrayEquals(
            arrayOf("image/webp"),
            provider.getStreamTypes(webpUri, "image/webp"),
        )
        assertArrayEquals(
            arrayOf("image/webp"),
            provider.getStreamTypes(webpUri, "*/*"),
        )
        assertNull(provider.getStreamTypes(webpUri, "image/gif"))

        assertArrayEquals(
            arrayOf("image/gif"),
            provider.getStreamTypes(gifUri, "image/gif"),
        )
        assertArrayEquals(
            arrayOf("image/gif"),
            provider.getStreamTypes(gifUri, "image/*"),
        )
        assertNull(provider.getStreamTypes(gifUri, "image/webp"))
    }
}
