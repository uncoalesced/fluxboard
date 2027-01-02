// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private const val THUMBNAIL_SIDE_PX = 256
private const val THUMBNAIL_QUALITY = 80
internal const val MAX_STICKER_SIDE_PX = 512
internal const val MAX_STICKER_BYTES = 100 * 1024
private val LOSSY_QUALITY_STEPS = intArrayOf(92, 85, 78, 70, 60, 50)

/**
 * Runs sticker work that can fail for reasons outside this app, such as a full disk, an unreadable
 * file or too large a bitmap, and returns the failure instead of throwing it. An exception that
 * escapes a coroutine takes down the whole process, and the keyboard runs in that process.
 * Cancellation is not a failure and still propagates.
 */
internal inline fun <T> attempt(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("StickerEncoding", "Sticker operation failed", e)
        Result.failure(e)
    } catch (e: OutOfMemoryError) {
        Log.w("StickerEncoding", "Sticker operation ran out of memory", e)
        Result.failure(e)
    }

/**
 * Encodes a static sticker capped at [MAX_STICKER_SIDE_PX] (preserving aspect ratio).
 * Prefers lossless WebP and falls back to lossy WebP quality steps if the lossless
 * output exceeds [MAX_STICKER_BYTES] (100 KB WhatsApp static-sticker limit).
 */
internal fun encodeStickerImage(bitmap: Bitmap): ByteArray {
    val target = scaleBitmapToMaxSide(bitmap, MAX_STICKER_SIDE_PX)
    try {
        val lossless = compressWebP(target, lossless = true, quality = 100)
        if (lossless.size <= MAX_STICKER_BYTES) return lossless
        var best = lossless
        for (q in LOSSY_QUALITY_STEPS) {
            val candidate = compressWebP(target, lossless = false, quality = q)
            if (candidate.size < best.size) best = candidate
            if (candidate.size <= MAX_STICKER_BYTES) return candidate
        }
        return best
    } finally {
        if (target !== bitmap && !target.isRecycled) target.recycle()
    }
}

private fun scaleBitmapToMaxSide(
    bitmap: Bitmap,
    maxSide: Int,
): Bitmap {
    val (targetW, targetH) = scaledSizeFor(bitmap.width, bitmap.height, maxSide)
    if (targetW == bitmap.width && targetH == bitmap.height) return bitmap
    return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
}

private fun compressWebP(
    bitmap: Bitmap,
    lossless: Boolean,
    quality: Int,
): ByteArray =
    ByteArrayOutputStream()
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val fmt =
                    if (lossless) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    }
                check(bitmap.compress(fmt, quality, this)) { "WebP encode failed" }
            } else {
                @Suppress("DEPRECATION")
                check(bitmap.compress(Bitmap.CompressFormat.WEBP, quality, this)) {
                    "WebP encode failed"
                }
            }
        }.toByteArray()

/**
 * A square thumbnail with the image fitted and centred on transparency. Scaling straight to a
 * square stretches anything that is not already one, and a crop can legitimately not be.
 */
internal fun encodeStickerThumbnail(bitmap: Bitmap): ByteArray {
    val thumbnail = renderStickerThumbnail(bitmap)
    return ByteArrayOutputStream()
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                check(
                    thumbnail.compress(Bitmap.CompressFormat.WEBP_LOSSY, THUMBNAIL_QUALITY, this),
                ) { "WebP thumbnail encode failed" }
            } else {
                @Suppress("DEPRECATION")
                check(thumbnail.compress(Bitmap.CompressFormat.WEBP, THUMBNAIL_QUALITY, this)) {
                    "WebP thumbnail encode failed"
                }
            }
        }.toByteArray()
        .also { thumbnail.recycle() }
}

internal fun renderStickerThumbnail(bitmap: Bitmap): Bitmap {
    val side = THUMBNAIL_SIDE_PX.toFloat()
    val fit = ImageFit.of(side, side, bitmap.width, bitmap.height)
    val thumbnail =
        Bitmap.createBitmap(THUMBNAIL_SIDE_PX, THUMBNAIL_SIDE_PX, Bitmap.Config.ARGB_8888)
    val matrix =
        Matrix().apply {
            postScale(fit.scale, fit.scale)
            postTranslate(fit.left, fit.top)
        }
    Canvas(thumbnail).drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
    return thumbnail
}

/** Writes [bitmap] to the cache as a PNG, which keeps transparency, and returns its URI. */
internal fun writeBitmapToCache(
    cacheDir: File,
    prefix: String,
    bitmap: Bitmap,
): String {
    val file = File(cacheDir, "$EDIT_CACHE_PREFIX${prefix}_${UUID.randomUUID()}.png")
    FileOutputStream(file).use { out ->
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "PNG encode failed" }
    }
    return Uri.fromFile(file).toString()
}

/** Marks every PNG the create and edit flows leave in the cache, so one sweep finds them all. */
internal const val EDIT_CACHE_PREFIX = "edit_"

/**
 * Deletes the intermediate PNGs earlier create and edit flows wrote (up to 2048 px each).
 * Call only on a fresh launch: a back stack restored after process death still points at them.
 */
internal fun purgeEditCache(cacheDir: File) {
    cacheDir.listFiles { file -> file.name.startsWith(EDIT_CACHE_PREFIX) }?.forEach { it.delete() }
}
