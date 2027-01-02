// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.data.local.AppPreferences
import com.uncoalesced.stickykeys.di.IoDispatcher
import com.uncoalesced.stickykeys.stickercore.animation.AnimatedStickerConverter
import com.uncoalesced.stickykeys.stickercore.animation.GifSizeEstimator
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import com.uncoalesced.stickykeys.ui.components.encodeStickerThumbnail
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlin.math.abs

data class GifMakerUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val totalDurationMs: Long = 0L,
    val sourceWidth: Int = 0,
    val sourceHeight: Int = 0,
    val rotationDegrees: Int = 0,
    val startMs: Long = 0L,
    val endMs: Long = 0L,
    val selectedSizePx: Int = GifMakerViewModel.DEFAULT_SIZE_PX,
    val selectedFps: Int = GifMakerViewModel.DEFAULT_FPS,
    val loopForever: Boolean = true,
    val targetFormat: String = AnimatedStickerConverter.FORMAT_GIF,
    val keyframes: List<Bitmap> = emptyList(),
    val fallbackPreviewFrame: Bitmap? = null,
    val isEncoding: Boolean = false,
    val encodingProgress: Float = 0f,
    val encodingError: String? = null,
    val isSaved: Boolean = false,
) {
    val selectedDurationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    val outputDimensions: Pair<Int, Int>
        get() =
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                0 to 0
            } else {
                GifSizeEstimator.computeOutputDimensions(
                    srcWidth = sourceWidth,
                    srcHeight = sourceHeight,
                    rotationDegrees = rotationDegrees,
                    maxSidePx = selectedSizePx,
                )
            }

    val estimatedFrameCount: Int
        get() =
            if (selectedDurationMs <= 0L || selectedFps <= 0) {
                0
            } else {
                ((selectedDurationMs * selectedFps) / 1000L).toInt().coerceAtLeast(1)
            }

    val estimatedBytes: Long
        get() {
            val (outW, outH) = outputDimensions
            if (outW <= 0 || outH <= 0 || selectedDurationMs <= 0L) return 0L
            return GifSizeEstimator.estimateBytes(
                width = outW,
                height = outH,
                fps = selectedFps,
                durationMs = selectedDurationMs,
            )
        }
}

/**
 * Pure range clamp enforcing [minDurationMs]..[maxDurationMs] within `0..totalDurationMs`.
 */
internal fun clampTrimRange(
    currentStartMs: Long,
    currentEndMs: Long,
    requestedStartMs: Long,
    requestedEndMs: Long,
    totalDurationMs: Long,
    minDurationMs: Long = GifMakerViewModel.MIN_TRIM_DURATION_MS,
    maxDurationMs: Long = GifMakerViewModel.MAX_TRIM_DURATION_MS,
): Pair<Long, Long> {
    if (totalDurationMs <= 0L) return 0L to 0L
    if (totalDurationMs <= minDurationMs) return 0L to totalDurationMs

    var start = requestedStartMs.coerceIn(0L, totalDurationMs)
    var end = requestedEndMs.coerceIn(0L, totalDurationMs)
    if (start > end) {
        val mid = start
        start = end
        end = mid
    }

    val startDelta = abs(requestedStartMs - currentStartMs)
    val endDelta = abs(requestedEndMs - currentEndMs)
    val adjustFromStart = startDelta >= endDelta

    if (end - start > maxDurationMs) {
        if (adjustFromStart) {
            end = (start + maxDurationMs).coerceAtMost(totalDurationMs)
            start = (end - maxDurationMs).coerceAtLeast(0L)
        } else {
            start = (end - maxDurationMs).coerceAtLeast(0L)
            end = (start + maxDurationMs).coerceAtMost(totalDurationMs)
        }
    }

    if (end - start < minDurationMs) {
        if (adjustFromStart) {
            end = start + minDurationMs
            if (end > totalDurationMs) {
                end = totalDurationMs
                start = (end - minDurationMs).coerceAtLeast(0L)
            }
        } else {
            start = end - minDurationMs
            if (start < 0L) {
                start = 0L
                end = (start + minDurationMs).coerceAtMost(totalDurationMs)
            }
        }
    }

    return start to end
}

@HiltViewModel
class GifMakerViewModel
    @Inject
    constructor(
        private val repository: StickerRepository,
        private val converter: AnimatedStickerConverter,
        private val appPreferences: AppPreferences,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                GifMakerUiState(
                    targetFormat = normalizeTargetFormat(appPreferences.defaultExportFormat.value),
                ),
            )
        val uiState: StateFlow<GifMakerUiState> = _uiState.asStateFlow()

        private var loadedUriString: String? = null

        fun loadVideo(
            context: Context,
            videoUriString: String,
        ) {
            if (loadedUriString == videoUriString && _uiState.value.loadError == null) {
                return
            }
            loadedUriString = videoUriString
            val appContext = context.applicationContext
            val videoUri = Uri.parse(videoUriString)

            _uiState.update { it.copy(isLoading = true, loadError = null) }
            viewModelScope.launch {
                val result =
                    withContext(ioDispatcher) {
                        extractVideoAssets(appContext, videoUri)
                    }
                result.fold(
                    onSuccess = { loaded ->
                        val initialEnd = minOf(loaded.durationMs, MAX_TRIM_DURATION_MS)
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                loadError = null,
                                totalDurationMs = loaded.durationMs,
                                sourceWidth = loaded.width,
                                sourceHeight = loaded.height,
                                rotationDegrees = loaded.rotationDegrees,
                                startMs = 0L,
                                endMs = initialEnd,
                                keyframes = loaded.keyframes,
                                fallbackPreviewFrame = loaded.previewFrame,
                            )
                        }
                    },
                    onFailure = { error ->
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                loadError = error.message ?: "Failed to load video",
                            )
                        }
                    },
                )
            }
        }

        fun updateRange(
            newStartMs: Long,
            newEndMs: Long,
        ) {
            _uiState.update { state ->
                if (state.totalDurationMs <= 0L) return@update state
                val (start, end) =
                    clampTrimRange(
                        currentStartMs = state.startMs,
                        currentEndMs = state.endMs,
                        requestedStartMs = newStartMs,
                        requestedEndMs = newEndMs,
                        totalDurationMs = state.totalDurationMs,
                    )
                state.copy(startMs = start, endMs = end)
            }
        }

        fun selectSize(sizePx: Int) {
            if (sizePx !in SIZE_OPTIONS) return
            _uiState.update { it.copy(selectedSizePx = sizePx) }
        }

        fun selectFps(fps: Int) {
            if (fps !in FPS_OPTIONS) return
            _uiState.update { it.copy(selectedFps = fps) }
        }

        fun setLoopForever(loop: Boolean) {
            _uiState.update { it.copy(loopForever = loop) }
        }

        fun clearEncodingError() {
            _uiState.update { it.copy(encodingError = null) }
        }

        fun saveGif(
            context: Context,
            videoUriString: String,
        ) {
            val snapshot = _uiState.value
            if (snapshot.isEncoding || snapshot.isSaved || snapshot.totalDurationMs <= 0L) {
                return
            }
            val appContext = context.applicationContext
            val videoUri = Uri.parse(videoUriString)

            _uiState.update {
                it.copy(isEncoding = true, encodingProgress = 0f, encodingError = null)
            }
            viewModelScope.launch {
                val formatLabel =
                    if (snapshot.targetFormat == AnimatedStickerConverter.FORMAT_WEBP) {
                        "WebP"
                    } else {
                        "GIF"
                    }
                try {
                    val encodedBytes =
                        converter
                            .convertVideoToAnimatedSticker(
                                context = appContext,
                                videoUri = videoUri,
                                startMs = snapshot.startMs,
                                endMs = snapshot.endMs,
                                targetFormat = snapshot.targetFormat,
                                maxDimensionPx = snapshot.selectedSizePx,
                                fps = snapshot.selectedFps,
                                loopForever = snapshot.loopForever,
                                onProgress = { progress ->
                                    _uiState.update {
                                        it.copy(encodingProgress = progress.coerceIn(0f, 1f))
                                    }
                                },
                            ).getOrThrow()

                    val thumbBytes =
                        withContext(ioDispatcher) {
                            val thumbStartNs = System.nanoTime()
                            var thumbSource = "encoded"
                            val encodedThumb = buildThumbnailFromEncodedBytes(encodedBytes)
                            val resolved =
                                when {
                                    encodedThumb.isNotEmpty() -> encodedThumb
                                    snapshot.startMs == 0L &&
                                        snapshot.fallbackPreviewFrame != null &&
                                        !snapshot.fallbackPreviewFrame.isRecycled -> {
                                        thumbSource = "preview"
                                        runCatching {
                                            encodeStickerThumbnail(snapshot.fallbackPreviewFrame)
                                        }.getOrNull()?.takeIf { it.isNotEmpty() }
                                            ?: run {
                                                thumbSource = "retriever"
                                                buildThumbnail(
                                                    appContext,
                                                    videoUri,
                                                    snapshot.startMs,
                                                ) ?: encodedThumb
                                            }
                                    }

                                    else -> {
                                        thumbSource = "retriever"
                                        buildThumbnail(appContext, videoUri, snapshot.startMs)
                                            ?: encodedThumb
                                    }
                                }
                            val thumbMs = (System.nanoTime() - thumbStartNs) / 1_000_000L
                            runCatching {
                                Log.i(
                                    "FluxBoardGif",
                                    "thumbnail source=$thumbSource ms=$thumbMs " +
                                        "bytes=${resolved.size}",
                                )
                            }
                            resolved
                        }

                    val sticker =
                        Sticker(
                            id = UUID.randomUUID().toString(),
                            packId = null,
                            categoryId = null,
                            isFavourite = false,
                            createdAt = System.currentTimeMillis(),
                            mimeType = snapshot.targetFormat,
                            file = File(""),
                            thumbnailFile = File(""),
                        )
                    repository.saveSticker(sticker, encodedBytes, thumbBytes)
                    _uiState.update {
                        it.copy(isEncoding = false, encodingProgress = 1f, isSaved = true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OutOfMemoryError) {
                    Log.w("GifMakerViewModel", "Out of memory encoding $formatLabel", e)
                    _uiState.update {
                        it.copy(
                            isEncoding = false,
                            encodingError =
                                "Not enough memory to create this $formatLabel. " +
                                    "Try a shorter clip or smaller size.",
                        )
                    }
                } catch (e: Exception) {
                    Log.w("GifMakerViewModel", "Failed to encode $formatLabel", e)
                    _uiState.update {
                        it.copy(
                            isEncoding = false,
                            encodingError = e.message ?: "Failed to create $formatLabel",
                        )
                    }
                }
            }
        }

        @VisibleForTesting
        internal fun seedLoadedVideoForTest(
            durationMs: Long,
            width: Int,
            height: Int,
            rotationDegrees: Int = 0,
        ) {
            _uiState.update {
                it.copy(
                    isLoading = false,
                    loadError = null,
                    totalDurationMs = durationMs,
                    sourceWidth = width,
                    sourceHeight = height,
                    rotationDegrees = rotationDegrees,
                    startMs = 0L,
                    endMs = minOf(durationMs, MAX_TRIM_DURATION_MS),
                )
            }
        }

        override fun onCleared() {
            _uiState.update { it.copy(keyframes = emptyList(), fallbackPreviewFrame = null) }
            super.onCleared()
        }

        private fun extractVideoAssets(
            appContext: Context,
            videoUri: Uri,
        ): Result<LoadedVideoAssets> {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(appContext, videoUri)
                val durationMs =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                if (durationMs <= 0L) {
                    return Result.failure(IllegalStateException("Video duration could not be read"))
                }
                val width =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: 0
                val height =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: 0
                val rotationDegrees =
                    retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        ?.toIntOrNull() ?: 0

                val keyframes = mutableListOf<Bitmap>()
                val stepUs =
                    if (KEYFRAME_COUNT > 1) {
                        (durationMs * 1000L) / KEYFRAME_COUNT
                    } else {
                        0L
                    }
                for (i in 0 until KEYFRAME_COUNT) {
                    val timeUs = i * stepUs
                    val raw = retriever.scaledFrameAt(timeUs, KEYFRAME_MAX_DIM_PX)
                    if (raw != null) {
                        keyframes.add(scaleDownIfNeeded(raw, KEYFRAME_MAX_DIM_PX))
                    }
                }
                val previewFrame =
                    retriever
                        .scaledFrameAt(0L, PREVIEW_MAX_DIM_PX)
                        ?.let { scaleDownIfNeeded(it, PREVIEW_MAX_DIM_PX) }

                Result.success(
                    LoadedVideoAssets(
                        durationMs = durationMs,
                        width = width,
                        height = height,
                        rotationDegrees = rotationDegrees,
                        keyframes = keyframes,
                        previewFrame = previewFrame,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                Log.w("GifMakerViewModel", "Out of memory extracting video assets", e)
                Result.failure(IllegalStateException("Not enough memory to load this video"))
            } catch (e: Exception) {
                Log.w("GifMakerViewModel", "Failed to extract video assets", e)
                Result.failure(e)
            } finally {
                runCatching { retriever.release() }
            }
        }

        private fun buildThumbnail(
            appContext: Context,
            videoUri: Uri,
            startMs: Long,
        ): ByteArray? {
            val retriever = MediaMetadataRetriever()
            val frame =
                try {
                    retriever.setDataSource(appContext, videoUri)
                    retriever.scaledFrameAt(startMs * 1000L, THUMBNAIL_MAX_DIM_PX)
                } catch (e: Exception) {
                    null
                } catch (e: OutOfMemoryError) {
                    null
                } finally {
                    runCatching { retriever.release() }
                } ?: return null

            return try {
                encodeStickerThumbnail(frame)
            } catch (e: Exception) {
                null
            } finally {
                frame.recycle()
            }
        }

        private fun MediaMetadataRetriever.scaledFrameAt(
            timeUs: Long,
            maxDimPx: Int,
        ): Bitmap? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxDimPx,
                    maxDimPx,
                )
            } else {
                getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }

        private fun scaleDownIfNeeded(
            bitmap: Bitmap,
            maxDimPx: Int,
        ): Bitmap {
            val longest = maxOf(bitmap.width, bitmap.height)
            if (longest <= maxDimPx || longest <= 0) return bitmap
            val scale = maxDimPx.toFloat() / longest.toFloat()
            val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
            return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true).also { scaled ->
                if (scaled !== bitmap) bitmap.recycle()
            }
        }

        private fun buildThumbnailFromEncodedBytes(encodedBytes: ByteArray): ByteArray {
            if (encodedBytes.isEmpty()) return ByteArray(0)
            val decoded =
                try {
                    BitmapFactory.decodeByteArray(encodedBytes, 0, encodedBytes.size)
                } catch (_: Exception) {
                    null
                } catch (_: OutOfMemoryError) {
                    null
                } ?: return ByteArray(0)
            return try {
                encodeStickerThumbnail(decoded)
            } catch (_: Exception) {
                ByteArray(0)
            } finally {
                if (!decoded.isRecycled) decoded.recycle()
            }
        }

        private data class LoadedVideoAssets(
            val durationMs: Long,
            val width: Int,
            val height: Int,
            val rotationDegrees: Int,
            val keyframes: List<Bitmap>,
            val previewFrame: Bitmap?,
        )

        companion object {
            const val MAX_TRIM_DURATION_MS = 10_000L
            const val MIN_TRIM_DURATION_MS = 300L
            const val DEFAULT_SIZE_PX = 360
            const val DEFAULT_FPS = 12
            val SIZE_OPTIONS = listOf(256, 360, 480)
            val FPS_OPTIONS = listOf(10, 12, 15)
            private const val KEYFRAME_COUNT = 8
            private const val KEYFRAME_MAX_DIM_PX = 120
            private const val PREVIEW_MAX_DIM_PX = 720
            private const val THUMBNAIL_MAX_DIM_PX = 256

            private fun normalizeTargetFormat(format: String): String =
                if (format == AnimatedStickerConverter.FORMAT_WEBP) {
                    AnimatedStickerConverter.FORMAT_WEBP
                } else {
                    AnimatedStickerConverter.FORMAT_GIF
                }
        }
    }
