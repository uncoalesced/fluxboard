// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StagedRestoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dataDir by lazy { folder.root }
    private val filesDir by lazy { File(dataDir, "files").apply { mkdirs() } }
    private val staging by lazy { File(filesDir, StagedRestore.STAGING_DIR) }
    private val marker by lazy { File(filesDir, StagedRestore.MARKER) }

    private fun stage(
        relative: String,
        content: String,
    ) = File(staging, relative).apply {
        parentFile?.mkdirs()
        writeText(content)
    }

    private fun live(relative: String) = File(dataDir, relative)

    private fun restore() = StagedRestore.apply(dataDir, filesDir)

    @Test
    fun `a marked restore moves every staged file into place and clears up`() {
        stage("databases/stickykeys_db", "new db")
        stage("shared_prefs/app_preferences.xml", "<map/>")
        stage("files/stickers/a.sticker", "a")
        stage("files/bloom_profile.bin", "p")
        marker.createNewFile()

        restore()

        assertEquals("new db", live("databases/stickykeys_db").readText())
        assertEquals("<map/>", live("shared_prefs/app_preferences.xml").readText())
        assertEquals("a", live("files/stickers/a.sticker").readText())
        assertEquals("p", live("files/bloom_profile.bin").readText())
        assertFalse(staging.exists())
        assertFalse(marker.exists())
    }

    @Test
    fun `the old write-ahead log does not survive the received database`() {
        live("databases").mkdirs()
        listOf("", "-wal", "-shm").forEach {
            live("databases/keyboard_database$it").writeText("old")
        }
        stage("databases/keyboard_database", "new")
        marker.createNewFile()

        restore()

        assertEquals("new", live("databases/keyboard_database").readText())
        assertFalse(live("databases/keyboard_database-wal").exists())
        assertFalse(live("databases/keyboard_database-shm").exists())
    }

    @Test
    fun `a prefs backup cannot undo the restored prefs`() {
        live("shared_prefs").mkdirs()
        live("shared_prefs/keyboard_preferences.xml.bak").writeText("old")
        stage("shared_prefs/keyboard_preferences.xml", "new")
        marker.createNewFile()

        restore()

        assertFalse(live("shared_prefs/keyboard_preferences.xml.bak").exists())
    }

    @Test
    fun `a swap interrupted partway finishes on the next start`() {
        // The first start moved stickykeys_db and was killed: it is gone from staging, the
        // rest is still there and so is the marker.
        live("databases").mkdirs()
        live("databases/stickykeys_db").writeText("moved")
        stage("files/stickers/b.sticker", "b")
        marker.createNewFile()

        restore()

        assertEquals("moved", live("databases/stickykeys_db").readText())
        assertEquals("b", live("files/stickers/b.sticker").readText())
        assertFalse(marker.exists())
    }

    @Test
    fun `a marker with nothing staged is a no-op that clears the marker`() {
        marker.createNewFile()

        restore()

        assertFalse(marker.exists())
    }

    @Test
    fun `an unmarked staging folder is an unfinished receive and is discarded`() {
        stage("databases/stickykeys_db", "half")

        restore()

        assertFalse(staging.exists())
        assertFalse(live("databases/stickykeys_db").exists())
    }

    @Test
    fun `files outside the allowlist and temp files are dropped, not moved`() {
        stage("shared_prefs/someone_else.xml", "x")
        stage("files/stickers/c.sticker.tmp", "x")
        stage("files/stickers/c.sticker", "c")
        marker.createNewFile()

        restore()

        assertFalse(live("shared_prefs/someone_else.xml").exists())
        assertFalse(live("files/stickers/c.sticker.tmp").exists())
        assertArrayEquals("c".toByteArray(), live("files/stickers/c.sticker").readBytes())
        assertTrue(!staging.exists())
    }

    @Test
    fun `restore clears marker and staging once max retry attempts are reached`() {
        stage("files/stickers/d.sticker", "d")
        marker.createNewFile()
        File(filesDir, StagedRestore.RETRY_COUNT_FILE).writeText(
            StagedRestore.MAX_RETRY_ATTEMPTS.toString(),
        )

        restore()

        assertFalse(live("files/stickers/d.sticker").exists())
        assertFalse(staging.exists())
        assertFalse(marker.exists())
        assertFalse(File(filesDir, StagedRestore.RETRY_COUNT_FILE).exists())
    }
}
