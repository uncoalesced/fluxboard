// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

import android.util.Log
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Moves a received migration into place on the next cold start.
 *
 * The receiver cannot write over its own databases while Room and the keyboard (which shares
 * the process) hold them open, nor over SharedPreferences whose live objects would write their
 * old values back. So the payload is staged under filesDir, a marker is written last, and the
 * swap runs from `Application.attachBaseContext`, before anything has opened either.
 */
object StagedRestore {
    private const val TAG = "StagedRestore"
    const val STAGING_DIR = "transfer_staging"
    const val MARKER = "restore_pending"
    internal const val RETRY_COUNT_FILE = "restore_attempts"
    internal const val MAX_RETRY_ATTEMPTS = 3

    /**
     * Applies a staged restore if one is marked complete, and discards an unmarked one.
     *
     * Never throws: this runs before the app exists, and a failure leaves the marker so the next
     * start carries on up to [MAX_RETRY_ATTEMPTS] times before clearing it. Files move one at a
     * time and leave staging as they go, so a swap a kill interrupted resumes where it stopped.
     *
     * shortcut: stickers the receiving phone already had stay on disk with no database row,
     * since the sticker index is replaced whole. Upgrade to a wholesale folder swap if receiving
     * onto a phone that already has a library becomes common.
     */
    fun apply(
        dataDir: File,
        filesDir: File,
    ) {
        val staging = File(filesDir, STAGING_DIR)
        val marker = File(filesDir, MARKER)
        val retryFile = File(filesDir, RETRY_COUNT_FILE)
        var attempt = 0
        try {
            if (!marker.exists()) {
                // An unmarked folder is a receive that never finished.
                if (staging.exists()) staging.deleteRecursively()
                if (retryFile.exists()) retryFile.delete()
                return
            }
            val priorAttempts =
                runCatching {
                    retryFile
                        .takeIf { it.isFile }
                        ?.readText()
                        ?.trim()
                        ?.toInt()
                }.getOrNull() ?: 0
            if (priorAttempts >= MAX_RETRY_ATTEMPTS) {
                logWarning(
                    "Clearing pending restore after $priorAttempts failed attempts",
                )
                staging.deleteRecursively()
                marker.delete()
                retryFile.delete()
                return
            }
            attempt = priorAttempts + 1
            retryFile.writeText(attempt.toString())

            val root = dataDir.canonicalFile
            staging
                .walkTopDown()
                .filter { it.isFile }
                .toList()
                .forEach { moveIntoPlace(it, it.relativeTo(staging).invariantSeparatorsPath, root) }
            staging.deleteRecursively()
            marker.delete()
            retryFile.delete()
        } catch (e: Exception) {
            logWarning("Staged restore attempt $attempt failed", e)
            if (attempt >= MAX_RETRY_ATTEMPTS) {
                logWarning(
                    "Clearing pending restore after reaching $MAX_RETRY_ATTEMPTS attempts",
                )
                runCatching { staging.deleteRecursively() }
                runCatching { marker.delete() }
                runCatching { retryFile.delete() }
            }
        }
    }

    private fun moveIntoPlace(
        file: File,
        relative: String,
        root: File,
    ) {
        val target = File(root, relative).canonicalFile
        val inside = target.path.startsWith(root.path + File.separator)
        if (!TransferPaths.isAllowed(relative) || !inside) {
            file.delete()
            return
        }
        target.parentFile?.mkdirs()
        when (relative.substringBefore('/')) {
            // SQLite pairs a database with whatever -wal sits beside it, so the old phone-local
            // log would be replayed onto the received file.
            "databases" ->
                listOf("-wal", "-shm", "-journal").forEach { File(target.path + it).delete() }
            // Android restores a .bak over the .xml on load, which would silently undo this.
            "shared_prefs" -> File(target.path + ".bak").delete()
        }
        try {
            Files.move(
                file.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (e: Exception) {
            logWarning("Atomic move failed for $relative, falling back to REPLACE_EXISTING", e)
            try {
                Files.move(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (replaceError: Exception) {
                logWarning(
                    "Replace move failed for $relative, falling back to copy+delete",
                    replaceError,
                )
                file.copyTo(target, overwrite = true)
                file.delete()
            }
        }
    }

    private fun logWarning(
        message: String,
        error: Throwable? = null,
    ) {
        runCatching {
            if (error != null) Log.w(TAG, message, error) else Log.w(TAG, message)
        }
    }
}
