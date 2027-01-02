// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.animation

import android.content.Context
import android.net.Uri

interface AnimatedStickerConverter {
    /**
     * Extracts frames over [startMs, endMs] with explicit output dimension cap, frame rate, and
     * loop flag.
     */
    suspend fun convertVideoToAnimatedSticker(
        context: Context,
        videoUri: Uri,
        startMs: Long,
        endMs: Long,
        targetFormat: String,
        maxDimensionPx: Int,
        fps: Int,
        loopForever: Boolean = true,
        onProgress: (Float) -> Unit,
    ): Result<ByteArray>

    companion object {
        const val FORMAT_GIF = "image/gif"
        const val FORMAT_WEBP = "image/webp"
    }
}
