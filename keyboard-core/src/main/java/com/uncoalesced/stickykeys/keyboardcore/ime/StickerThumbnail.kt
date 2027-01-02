// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.stickercore.data.file.StickerFileManager
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val THUMBNAIL_CACHE_MAX_BYTES = 12 * 1024 * 1024 // 12 MB
private const val PICKER_ANIMATED_MAX_PX = 160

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
 * Memory-safe animated sticker renderer with static thumbnail fallback.
 *
 * On API 28+, animated stickers are decoded off-main-thread via [ImageDecoder] scaled down
 * so the longest side is at most [maxTargetPx], and playback stops immediately on disposal.
 * On API 26-27 or when animated decoding fails, falls back to [StickerThumbnailCache].
 */
@Composable
fun AnimatedStickerImage(
    stickerFile: File,
    thumbnailFile: File,
    cacheKey: String,
    isAnimated: Boolean,
    contentDescription: String,
    modifier: Modifier = Modifier,
    maxTargetPx: Int = PICKER_ANIMATED_MAX_PX,
) {
    val canPlayAnimated = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && isAnimated

    val animatedDrawable by
        produceState<Drawable?>(
            initialValue = null,
            key1 = cacheKey,
            key2 = canPlayAnimated,
            key3 = maxTargetPx,
        ) {
            value =
                if (canPlayAnimated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    withContext(Dispatchers.IO) {
                        if (stickerFile.exists()) {
                            decodeAnimatedDrawableSafely(stickerFile, maxTargetPx)
                        } else {
                            null
                        }
                    }
                } else {
                    null
                }
        }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && animatedDrawable != null) {
        DisposableEffect(animatedDrawable) {
            startAnimatedDrawable(animatedDrawable)
            onDispose {
                stopAnimatedDrawable(animatedDrawable)
            }
        }
    }

    val cached = remember(cacheKey) { StickerThumbnailCache.get(cacheKey) }
    val staticBitmap =
        if (animatedDrawable != null) {
            null
        } else if (cached != null) {
            cached
        } else {
            val loaded by produceState<ImageBitmap?>(initialValue = null, key1 = cacheKey) {
                value =
                    withContext(Dispatchers.IO) {
                        if (!thumbnailFile.exists()) return@withContext null
                        BitmapFactory
                            .decodeFile(thumbnailFile.absolutePath)
                            ?.asImageBitmap()
                            ?.also { StickerThumbnailCache.put(cacheKey, it) }
                    }
            }
            loaded
        }

    Box(modifier = modifier) {
        val currentAnimated = animatedDrawable
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && currentAnimated != null) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .semantics { this.contentDescription = contentDescription },
            ) {
                AnimatedDrawableView(
                    drawable = currentAnimated,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else if (staticBitmap != null) {
            Image(
                bitmap = staticBitmap,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (isAnimated) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(2.dp)
                        .background(Color(0xCC000000), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "GIF",
                    color = Color.White,
                    fontFamily = FluxMono,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 10.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.P)
private fun decodeAnimatedDrawableSafely(
    stickerFile: File,
    maxTargetPx: Int,
): AnimatedImageDrawable? =
    try {
        val source = ImageDecoder.createSource(stickerFile)
        val drawable =
            ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > maxTargetPx && longest > 0) {
                    val scale = maxTargetPx.toFloat() / longest.toFloat()
                    val targetW = (info.size.width * scale).toInt().coerceAtLeast(1)
                    val targetH = (info.size.height * scale).toInt().coerceAtLeast(1)
                    decoder.setTargetSize(targetW, targetH)
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        drawable as? AnimatedImageDrawable
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    }

@RequiresApi(Build.VERSION_CODES.P)
private fun startAnimatedDrawable(drawable: Drawable?) {
    (drawable as? AnimatedImageDrawable)?.start()
}

@RequiresApi(Build.VERSION_CODES.P)
private fun stopAnimatedDrawable(drawable: Drawable?) {
    (drawable as? AnimatedImageDrawable)?.stop()
}

@RequiresApi(Build.VERSION_CODES.P)
@Composable
private fun AnimatedDrawableView(
    drawable: Drawable,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { ctx ->
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        },
        update = { view ->
            if (view.drawable !== drawable) {
                (view.drawable as? AnimatedImageDrawable)?.stop()
                view.setImageDrawable(drawable)
                (drawable as? AnimatedImageDrawable)?.start()
            }
        },
        onRelease = { view ->
            (view.drawable as? AnimatedImageDrawable)?.stop()
            view.setImageDrawable(null)
        },
        modifier = modifier,
    )
}

/**
 * One sticker thumbnail, hitting [StickerThumbnailCache] synchronously on frame 0 for still
 * stickers and playing memory-bounded animated drawables for GIFs on API 28+.
 */
@Composable
fun StickerThumbnail(
    sticker: Sticker,
    fileManager: StickerFileManager,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val stickerFile = remember(sticker.id) { fileManager.getStickerFile(sticker.id) }
    val thumbnailFile = remember(sticker.id) { fileManager.getThumbnailFile(sticker.id) }
    val cacheKey = remember(sticker.id, sticker.createdAt) { "${sticker.id}:${sticker.createdAt}" }
    val isGifMime = sticker.mimeType == "image/gif"
    val isAnimated by
        produceState(
            initialValue = isGifMime,
            key1 = sticker.id,
            key2 = sticker.mimeType,
            key3 = sticker.createdAt,
        ) {
            value =
                if (isGifMime) {
                    true
                } else {
                    withContext(Dispatchers.IO) { isAnimatedImage(stickerFile) }
                }
        }

    AnimatedStickerImage(
        stickerFile = stickerFile,
        thumbnailFile = thumbnailFile,
        cacheKey = cacheKey,
        isAnimated = isAnimated,
        contentDescription = contentDescription,
        modifier =
            Modifier
                .size(80.dp)
                .padding(4.dp)
                .clickable(onClick = onClick, role = Role.Button),
        maxTargetPx = PICKER_ANIMATED_MAX_PX,
    )
}
