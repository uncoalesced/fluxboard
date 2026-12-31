// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StickerGallerySaverTest {
    private fun contextWithResolver(resolver: ContentResolver): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        return object : ContextWrapper(base) {
            override fun getContentResolver(): ContentResolver = resolver
        }
    }

    @Test
    fun `saveToGallery writes bytes and clears IS_PENDING on API 29 plus`() {
        val resolver = mockk<ContentResolver>()
        val fakeUri = Uri.parse("content://media/external/images/media/42")
        var insertSnapshot: ContentValues? = null
        var updateSnapshot: ContentValues? = null
        val out = ByteArrayOutputStream()
        val payload = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x01, 0x02)

        every {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, any())
        } answers {
            insertSnapshot = ContentValues(secondArg<ContentValues>())
            fakeUri
        }
        every { resolver.openOutputStream(fakeUri) } returns out
        every { resolver.update(fakeUri, any(), null, null) } answers {
            updateSnapshot = ContentValues(secondArg<ContentValues>())
            1
        }

        val result =
            StickerGallerySaver.saveToGallery(
                context = contextWithResolver(resolver),
                bytes = payload,
                mimeType = "image/webp",
                extension = "webp",
                timestampMs = 12345L,
            )

        assertTrue(result.isSuccess)
        assertEquals(fakeUri, result.getOrNull())
        assertEquals(1, insertSnapshot?.getAsInteger(MediaStore.Images.Media.IS_PENDING))
        assertEquals(
            "fluxboard_sticker_12345.webp",
            insertSnapshot?.getAsString(MediaStore.Images.Media.DISPLAY_NAME),
        )
        assertArrayEquals(payload, out.toByteArray())
        assertEquals(0, updateSnapshot?.getAsInteger(MediaStore.Images.Media.IS_PENDING))
        verify(exactly = 0) { resolver.delete(any(), any(), any()) }
    }

    @Test
    fun `saveToGallery deletes pending row when openOutputStream fails`() {
        val resolver = mockk<ContentResolver>()
        val fakeUri = Uri.parse("content://media/external/images/media/99")

        every {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, any())
        } returns fakeUri
        every { resolver.openOutputStream(fakeUri) } throws IOException("disk full")
        every { resolver.delete(fakeUri, null, null) } returns 1

        val result =
            StickerGallerySaver.saveToGallery(
                context = contextWithResolver(resolver),
                bytes = byteArrayOf(1, 2, 3),
                timestampMs = 999L,
            )

        assertTrue(result.isFailure)
        verify(exactly = 1) { resolver.delete(fakeUri, null, null) }
        verify(exactly = 0) { resolver.update(any(), any(), any(), any()) }
    }
}
