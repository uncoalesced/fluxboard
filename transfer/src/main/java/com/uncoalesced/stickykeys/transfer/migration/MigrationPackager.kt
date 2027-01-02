// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MigrationPackager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val checkpoint: DatabaseCheckpoint,
    ) {
        /**
         * Creates a migration scratch file in cacheDir, private to this app. Every file this
         * returns holds the personal dictionary, clipboard history and stickers in the clear, so
         * it must not be readable by another app and must not outlive the transfer that made it.
         */
        fun createScratchFile(name: String): File =
            File(context.cacheDir, SCRATCH_PREFIX + name).apply {
                delete()
                createNewFile()
                setReadable(false, false)
                setReadable(true, true)
                setWritable(false, false)
                setWritable(true, true)
            }

        /**
         * Deletes any scratch file a previous transfer left behind. A transfer killed mid-flight
         * (crash, force-stop, OOM kill) never reaches its own cleanup, so the decrypted payload
         * would otherwise sit in cacheDir indefinitely. Call this at the start of a transfer, not
         * from [createScratchFile] -- packaging nests a second scratch file inside the first, and
         * sweeping there would unlink the payload zip while it is still being written.
         */
        fun purgeScratchFiles() {
            context.cacheDir
                .listFiles { file -> file.name.startsWith(SCRATCH_PREFIX) }
                ?.forEach { it.delete() }
        }

        /**
         * Packages everything in [TransferPaths] into a temporary ZIP file, as paths relative to
         * the data directory, which is exactly where the receiver puts them back.
         * @param includeClipboard Whether to send clipboard history; if false it is deleted from
         *   the copy that is sent.
         * @param includeLearnedDictionary Whether to send learned personal words, bigrams, and
         *   Bloom profile `.bin` files; if false they are omitted from the transfer bundle.
         */
        suspend fun packageDataToTempFile(
            includeClipboard: Boolean,
            includeLearnedDictionary: Boolean = true,
        ): File =
            withContext(Dispatchers.IO) {
                val tempZip = createScratchFile("payload.zip")
                try {
                    ZipOutputStream(tempZip.outputStream()).use { zos ->
                        packDatabase(zos, "stickykeys_db")
                        if (includeClipboard && includeLearnedDictionary) {
                            packDatabase(zos, "keyboard_database")
                        } else {
                            packSanitizedKeyboardDatabase(
                                zos = zos,
                                includeClipboard = includeClipboard,
                                includeLearnedDictionary = includeLearnedDictionary,
                            )
                        }
                        val prefsDir = File(context.dataDir, "shared_prefs")
                        TransferPaths.PREFS.forEach { name ->
                            packIfPresent(zos, File(prefsDir, name), "shared_prefs/$name")
                        }
                        if (includeLearnedDictionary) {
                            TransferPaths.FILES.forEach { name ->
                                packIfPresent(zos, File(context.filesDir, name), "files/$name")
                            }
                        }
                        TransferPaths.FILE_DIRS.forEach { dir ->
                            File(context.filesDir, dir).listFiles()?.forEach { file ->
                                if (file.isFile && TransferPaths.isPlainName(file.name)) {
                                    writeFileToZip(zos, file, "files/$dir/${file.name}")
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    tempZip.delete()
                    throw e
                }
                tempZip
            }

        /**
         * The main database file only. After a full checkpoint it holds everything; sending the
         * -wal and -shm as well gave the receiver a log that described a different file.
         */
        private fun packDatabase(
            zos: ZipOutputStream,
            dbName: String,
        ) {
            val dbFile = context.getDatabasePath(dbName)
            if (!dbFile.exists()) return
            checkpointOrFail(dbName)
            writeFileToZip(zos, dbFile, "databases/$dbName")
        }

        private fun checkpointOrFail(dbName: String) {
            if (!checkpoint.checkpoint(dbName)) {
                throw IllegalStateException("$dbName is busy. Close the keyboard and try again.")
            }
        }

        private fun packSanitizedKeyboardDatabase(
            zos: ZipOutputStream,
            includeClipboard: Boolean,
            includeLearnedDictionary: Boolean,
        ) {
            val originalDb = context.getDatabasePath("keyboard_database")
            if (!originalDb.exists()) return
            checkpointOrFail("keyboard_database")

            val tempDb = createScratchFile("keyboard_db")
            try {
                originalDb.copyTo(tempDb, overwrite = true)
                val sanitizedDb =
                    SQLiteDatabase.openDatabase(
                        tempDb.absolutePath,
                        null,
                        SQLiteDatabase.OPEN_READWRITE,
                    )
                try {
                    if (!includeClipboard) {
                        clearTableIfExists(sanitizedDb, "clipboard_entries")
                    }
                    if (!includeLearnedDictionary) {
                        clearTableIfExists(sanitizedDb, "personal_words")
                        clearTableIfExists(sanitizedDb, "personal_bigrams")
                    }
                    sanitizedDb.execSQL("VACUUM")
                } finally {
                    sanitizedDb.close()
                }
                writeFileToZip(zos, tempDb, "databases/keyboard_database")
            } finally {
                tempDb.delete()
                File(tempDb.path + "-wal").delete()
                File(tempDb.path + "-shm").delete()
            }
        }

        private fun clearTableIfExists(
            db: SQLiteDatabase,
            tableName: String,
        ) {
            val exists =
                db
                    .rawQuery(
                        "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                        arrayOf(tableName),
                    ).use { it.moveToFirst() }
            if (exists) {
                db.execSQL("DELETE FROM $tableName")
            }
        }

        private fun packIfPresent(
            zos: ZipOutputStream,
            file: File,
            entry: String,
        ) {
            if (file.isFile) writeFileToZip(zos, file, entry)
        }

        private fun writeFileToZip(
            zos: ZipOutputStream,
            file: File,
            zipEntryName: String,
        ) {
            zos.putNextEntry(ZipEntry(zipEntryName))
            file.inputStream().use { input ->
                input.copyTo(zos)
            }
            zos.closeEntry()
        }

        /**
         * Unpacks a received payload into the staging folder; [markRestorePending] then hands it
         * to [StagedRestore] for the next start. Nothing live is touched here.
         *
         * Only [TransferPaths] entries are kept, and each is resolved under the staging folder and
         * rejected unless its canonical path stays inside it (the zip-slip guard).
         */
        suspend fun extractDataFromStream(input: InputStream) =
            withContext(Dispatchers.IO) {
                // A previous receive's marker must not apply this half-written staging folder.
                File(context.filesDir, StagedRestore.MARKER).delete()
                val staging = File(context.filesDir, StagedRestore.STAGING_DIR)
                staging.deleteRecursively()
                try {
                    val zis = ZipInputStream(input)
                    var entryCount = 0
                    var totalBytes = 0L
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    var entry = zis.nextEntry
                    while (entry != null) {
                        entryCount++
                        if (entryCount > MAX_ZIP_ENTRIES) {
                            throw IllegalStateException("Archive exceeds max entry limit")
                        }
                        val name = entry.name
                        val target =
                            if (!entry.isDirectory && TransferPaths.isAllowed(name)) {
                                resolveWithinBase(staging, name)
                            } else {
                                null
                            }
                        target?.let { file ->
                            file.parentFile?.mkdirs()
                            file.outputStream().use { out ->
                                while (true) {
                                    val read = zis.read(buffer)
                                    if (read <= 0) break
                                    totalBytes += read
                                    if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                                        throw IllegalStateException(
                                            "Archive exceeds maximum uncompressed size limit",
                                        )
                                    }
                                    out.write(buffer, 0, read)
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                } catch (t: Throwable) {
                    staging.deleteRecursively()
                    throw t
                }
            }

        /** Written last, once the staging folder is complete: from here the restore will run. */
        fun markRestorePending() {
            File(context.filesDir, StagedRestore.MARKER).createNewFile()
        }

        /**
         * Resolves [relativePath] under [baseDir], returning the target file only if
         * its canonical path is strictly inside [baseDir]. Returns null (entry skipped)
         * for anything that would escape -- the zip-slip guard.
         */
        internal fun resolveWithinBase(
            baseDir: File?,
            relativePath: String,
        ): File? {
            if (baseDir == null) return null
            baseDir.mkdirs()
            val baseCanonical = baseDir.canonicalFile
            val candidate = File(baseCanonical, relativePath).canonicalFile
            val basePrefix = baseCanonical.path + File.separator
            return if (candidate.path.startsWith(basePrefix)) candidate else null
        }

        companion object {
            /** Marks every cacheDir file a migration creates, so a sweep can find them all. */
            const val SCRATCH_PREFIX = "migration_"
            internal const val MAX_UNCOMPRESSED_BYTES = 512L * 1024 * 1024
            internal const val MAX_ZIP_ENTRIES = 5_000
            private const val COPY_BUFFER_BYTES = 8 * 1024
        }
    }
