// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.data.file

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StickerFileManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private val stickersDir: File by lazy {
            File(context.filesDir, "stickers").apply {
                if (!exists()) mkdirs()
            }
        }

        private val thumbnailsDir: File by lazy {
            File(context.filesDir, "stickers_thumbnails").apply {
                if (!exists()) mkdirs()
            }
        }

        private fun validateId(id: String): String {
            require(
                id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' || it == '_' },
            ) {
                "Invalid sticker id"
            }
            return id
        }

        fun getStickerFile(id: String): File = File(stickersDir, "${validateId(id)}.sticker")

        fun getThumbnailFile(id: String): File = File(thumbnailsDir, "${validateId(id)}.thumb")

        fun saveSticker(
            id: String,
            bytes: ByteArray,
        ) {
            replaceAtomically(getStickerFile(id), bytes)
        }

        fun saveThumbnail(
            id: String,
            bytes: ByteArray,
        ) {
            replaceAtomically(getThumbnailFile(id), bytes)
        }

        fun deleteFiles(id: String) {
            getStickerFile(id).delete()
            getThumbnailFile(id).delete()
        }
    }

/**
 * Writes [bytes] to a sibling temp file and renames it over [target], so a full disk or a kill
 * mid-write leaves the old file whole. Edit > Overwrite reaches this with the only copy of a
 * sticker; writing in place truncated it first. An atomic move replaces the target in one step.
 */
internal fun replaceAtomically(
    target: File,
    bytes: ByteArray,
) {
    val tmp = File(target.parentFile, target.name + ".tmp")
    try {
        tmp.writeBytes(bytes)
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } catch (e: Exception) {
        tmp.delete()
        throw e
    }
}
