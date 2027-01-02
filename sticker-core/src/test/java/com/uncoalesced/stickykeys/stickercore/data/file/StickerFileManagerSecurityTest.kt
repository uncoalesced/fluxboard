// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.data.file

import android.content.Context
import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.io.File

class StickerFileManagerSecurityTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun fileManager(): StickerFileManager {
        val base = mock(Context::class.java)
        val filesDir = File(tempFolder.root, "files").apply { mkdirs() }
        `when`(base.filesDir).thenReturn(filesDir)
        val ctx =
            object : ContextWrapper(base) {
                override fun getFilesDir(): File = filesDir
            }
        return StickerFileManager(ctx)
    }

    @Test
    fun `path traversal sticker ids are rejected`() {
        val manager = fileManager()
        val badIds =
            listOf(
                "",
                ".",
                "..",
                "../databases/keyboard_database",
                "a/b",
                "a\\b",
                "id.png",
            )
        badIds.forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) {
                manager.getStickerFile(bad)
            }
            assertThrows(IllegalArgumentException::class.java) {
                manager.getThumbnailFile(bad)
            }
        }
    }

    @Test
    fun `valid uuid sticker id resolves inside stickers directory`() {
        val manager = fileManager()
        val id = "550e8400-e29b-41d4-a716-446655440000"
        val file = manager.getStickerFile(id)
        assertEquals("$id.sticker", file.name)
        assertEquals("stickers", file.parentFile?.name)
    }
}
