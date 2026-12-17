// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class MigrationPackagerTest {
    private lateinit var context: Context
    private lateinit var packager: MigrationPackager
    private lateinit var dbPath: File

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        packager = MigrationPackager(context) { true }

        // Setup a dummy keyboard_database
        dbPath = context.getDatabasePath("keyboard_database")
        dbPath.parentFile?.mkdirs()

        val db = SQLiteDatabase.openOrCreateDatabase(dbPath, null)
        db.execSQL("CREATE TABLE clipboard_entries (id INTEGER PRIMARY KEY, content TEXT)")
        db.execSQL("INSERT INTO clipboard_entries (content) VALUES ('secret password')")
        db.close()
    }

    @After
    fun teardown() {
        context.deleteDatabase("keyboard_database")
        File(context.cacheDir, "migration_payload.zip").delete()
        File(context.filesDir, "stickers").deleteRecursively()
        File(context.filesDir, StagedRestore.STAGING_DIR).deleteRecursively()
        File(context.filesDir, StagedRestore.MARKER).delete()
        File(context.getDatabasePath("dummy").parentFile, "evil.db").delete()
    }

    @Test
    fun `packager includes clipboard when includeClipboard is true`() {
        runBlocking {
            val zipFile = packager.packageDataToTempFile(includeClipboard = true)

            assertTrue(zipFile.exists())

            val zf = ZipFile(zipFile)
            val entry = zf.getEntry("databases/keyboard_database")
            assertNotNull("keyboard_database should be in ZIP", entry)

            // We can extract and read it
            val extractedDb = File(context.cacheDir, "extracted_db")
            zf.getInputStream(entry).use { input ->
                extractedDb.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            zf.close()

            val db =
                SQLiteDatabase.openDatabase(
                    extractedDb.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY,
                )
            val cursor = db.rawQuery("SELECT COUNT(*) FROM clipboard_entries", null)
            cursor.moveToFirst()
            assertEquals("Clipboard entries should remain intact", 1, cursor.getInt(0))
            cursor.close()
            db.close()
            extractedDb.delete()
        }
    }

    @Test
    fun `packager sanitizes clipboard when includeClipboard is false`() {
        runBlocking {
            val zipFile = packager.packageDataToTempFile(includeClipboard = false)

            assertTrue(zipFile.exists())

            val zf = ZipFile(zipFile)
            val entry = zf.getEntry("databases/keyboard_database")
            assertNotNull("keyboard_database should be in ZIP", entry)

            val extractedDb = File(context.cacheDir, "extracted_db_sanitized")
            zf.getInputStream(entry).use { input ->
                extractedDb.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            zf.close()

            val db =
                SQLiteDatabase.openDatabase(
                    extractedDb.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY,
                )
            val cursor = db.rawQuery("SELECT COUNT(*) FROM clipboard_entries", null)
            cursor.moveToFirst()
            assertEquals("Clipboard entries should be sanitized (0)", 0, cursor.getInt(0))
            cursor.close()
            db.close()
            extractedDb.delete()
        }
    }

    @Test
    fun `resolveWithinBase rejects path traversal`() {
        val base = File(context.filesDir, "stickers")
        // Legitimate entries resolve to a file inside the base directory.
        assertNotNull(packager.resolveWithinBase(base, "good.webp"))
        assertNotNull(packager.resolveWithinBase(base, "a/../b.webp"))
        // Traversal entries that would escape the base are rejected (null).
        assertNull(packager.resolveWithinBase(base, "../../databases/evil.db"))
        assertNull(packager.resolveWithinBase(base, "../sibling.txt"))
    }

    @Test
    fun `extractDataFromStream stages allowed entries and drops everything else`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            fun put(
                name: String,
                bytes: ByteArray,
            ) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
            put("files/stickers/good.webp", byteArrayOf(1, 2, 3))
            // Crafted entries: a traversal, and a prefs file the transfer never sends.
            put("files/stickers/../../databases/evil.db", byteArrayOf(9))
            put("shared_prefs/other_app.xml", byteArrayOf(9))
        }

        runBlocking {
            packager.extractDataFromStream(ByteArrayInputStream(baos.toByteArray()))
        }

        val staging = File(context.filesDir, StagedRestore.STAGING_DIR)
        assertTrue(File(staging, "files/stickers/good.webp").exists())
        // Nothing live is touched before the next start.
        assertFalse(File(File(context.filesDir, "stickers"), "good.webp").exists())
        val escaped = File(context.getDatabasePath("dummy").parentFile, "evil.db")
        assertFalse("zip-slip entry must not escape", escaped.exists())
        assertEquals(listOf("files"), staging.list()!!.toList())
        // Staging alone never schedules a restore; the client marks it once complete.
        assertFalse(File(context.filesDir, StagedRestore.MARKER).exists())
    }

    @Test
    fun `a database that cannot be checkpointed fails the package`() {
        val busy = MigrationPackager(context) { false }

        val result = runCatching { runBlocking { busy.packageDataToTempFile(true) } }

        assertTrue(result.isFailure)
    }

    @Test
    fun `extractDataFromStream rejects archives exceeding max entry cap and deletes staging`() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for (i in 0..MigrationPackager.MAX_ZIP_ENTRIES) {
                zos.putNextEntry(ZipEntry("files/stickers/s$i.webp"))
                zos.write(byteArrayOf(1))
                zos.closeEntry()
            }
        }
        val result =
            runCatching {
                runBlocking {
                    packager.extractDataFromStream(ByteArrayInputStream(baos.toByteArray()))
                }
            }
        assertTrue(result.isFailure)
        val staging = File(context.filesDir, StagedRestore.STAGING_DIR)
        assertFalse("Staging must be deleted when zip cap is exceeded", staging.exists())
    }
}
