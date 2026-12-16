// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.data.file

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ReplaceAtomicallyTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `a failed write leaves the original sticker whole`() {
        val target = folder.newFile("a.sticker").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        // A directory where the temp file must go makes the write fail, as a full disk would.
        File(folder.root, "a.sticker.tmp").mkdir()

        try {
            replaceAtomically(target, byteArrayOf(9, 9))
            fail("expected the write to fail")
        } catch (expected: Exception) {
        }

        assertArrayEquals(byteArrayOf(1, 2, 3), target.readBytes())
    }

    @Test
    fun `a successful write replaces the file and leaves no temp behind`() {
        val target = folder.newFile("b.sticker").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        replaceAtomically(target, byteArrayOf(7))

        assertArrayEquals(byteArrayOf(7), target.readBytes())
        assertFalse(File(folder.root, "b.sticker.tmp").exists())
    }
}
