// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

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
    const val STAGING_DIR = "transfer_staging"
    const val MARKER = "restore_pending"

    /**
     * Applies a staged restore if one is marked complete, and discards an unmarked one.
     *
     * Never throws: this runs before the app exists, and a failure leaves the marker so the next
     * start carries on. Files move one at a time and leave staging as they go, so a swap a kill
     * interrupted resumes where it stopped.
     *
     * shortcut: stickers the receiving phone already had stay on disk with no database row,
     * since the sticker index is replaced whole. Upgrade to a wholesale folder swap if receiving
     * onto a phone that already has a library becomes common.
     */
    fun apply(
        dataDir: File,
        filesDir: File,
    ) {
        try {
            val staging = File(filesDir, STAGING_DIR)
            val marker = File(filesDir, MARKER)
            if (!marker.exists()) {
                // An unmarked folder is a receive that never finished.
                if (staging.exists()) staging.deleteRecursively()
                return
            }
            val root = dataDir.canonicalFile
            staging
                .walkTopDown()
                .filter { it.isFile }
                .toList()
                .forEach { moveIntoPlace(it, it.relativeTo(staging).invariantSeparatorsPath, root) }
            staging.deleteRecursively()
            marker.delete()
        } catch (e: Exception) {
            // The marker stays, so the next start retries.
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
        Files.move(file.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
    }
}
