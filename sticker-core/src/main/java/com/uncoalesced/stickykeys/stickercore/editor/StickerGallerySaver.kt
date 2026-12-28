// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream

/**
 * Exports encoded sticker bytes to the device Gallery under `Pictures/FluxBoard`.
 *
 * Adapted from ImageToolbox's `SavingFolder` MediaStore save pattern (Apache License 2.0,
 * T8RIN): uses `RELATIVE_PATH` + `IS_PENDING` on API 29+ (no storage permission required)
 * and falls back to `Environment.DIRECTORY_PICTURES/FluxBoard` + `MediaScannerConnection`
 * on API 26-28.
 */
object StickerGallerySaver {
    const val GALLERY_SUBFOLDER = "FluxBoard"

    fun saveToGallery(
        context: Context,
        bytes: ByteArray,
        mimeType: String = "image/webp",
        extension: String = "webp",
        timestampMs: Long = System.currentTimeMillis(),
    ): Result<Uri> =
        runCatching {
            val fileName = "fluxboard_sticker_$timestampMs.$extension"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values =
                    ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                        put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                        put(
                            MediaStore.Images.Media.RELATIVE_PATH,
                            "${Environment.DIRECTORY_PICTURES}/$GALLERY_SUBFOLDER",
                        )
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                val uri =
                    checkNotNull(
                        resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values),
                    ) { "MediaStore insert returned null" }
                try {
                    checkNotNull(resolver.openOutputStream(uri)) {
                        "Unable to open gallery output stream"
                    }.use { out ->
                        out.write(bytes)
                        out.flush()
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    uri
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            } else {
                @Suppress("DEPRECATION")
                val picturesDir =
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                val targetDir = File(picturesDir, GALLERY_SUBFOLDER)
                if (!targetDir.exists()) targetDir.mkdirs()
                val file = File(targetDir, fileName)
                FileOutputStream(file).use { out ->
                    out.write(bytes)
                    out.flush()
                }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(file.absolutePath),
                    arrayOf(mimeType),
                    null,
                )
                Uri.fromFile(file)
            }
        }
}
