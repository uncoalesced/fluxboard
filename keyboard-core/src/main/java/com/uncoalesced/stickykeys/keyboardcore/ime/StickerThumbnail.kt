// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.stickercore.data.file.StickerFileManager
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val THUMBNAIL_CACHE_MAX_BYTES = 12 * 1024 * 1024 // 12 MB

/** Shared in-memory thumbnail cache used by both the IME sticker picker and app library. */
object StickerThumbnailCache {
    private val cache =
        object : LruCache<String, ImageBitmap>(THUMBNAIL_CACHE_MAX_BYTES) {
            override fun sizeOf(
                key: String,
                value: ImageBitmap,
            ): Int = value.width * value.height * 4
        }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(
        key: String,
        bitmap: ImageBitmap,
    ) {
        cache.put(key, bitmap)
    }

    fun evictAll() {
        cache.evictAll()
    }
}

/**
 * One sticker thumbnail, hitting [StickerThumbnailCache] synchronously on frame 0 and
 * decoding from disk off the main thread only on a cache miss.
 */
@Composable
fun StickerThumbnail(
    sticker: Sticker,
    fileManager: StickerFileManager,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val cacheKey = remember(sticker.id, sticker.createdAt) { "${sticker.id}:${sticker.createdAt}" }
    val cached = remember(cacheKey) { StickerThumbnailCache.get(cacheKey) }
    val imageBitmap =
        if (cached != null) {
            cached
        } else {
            val loaded by produceState<ImageBitmap?>(initialValue = null, key1 = cacheKey) {
                value =
                    withContext(Dispatchers.IO) {
                        val file = fileManager.getThumbnailFile(sticker.id)
                        if (!file.exists()) return@withContext null
                        BitmapFactory
                            .decodeFile(file.absolutePath)
                            ?.asImageBitmap()
                            ?.also { StickerThumbnailCache.put(cacheKey, it) }
                    }
            }
            loaded
        }

    if (imageBitmap != null) {
        Image(
            bitmap = imageBitmap,
            contentDescription = contentDescription,
            modifier =
                Modifier
                    .size(80.dp)
                    .padding(4.dp)
                    .clickable(onClick = onClick, role = Role.Button),
        )
    }
}
