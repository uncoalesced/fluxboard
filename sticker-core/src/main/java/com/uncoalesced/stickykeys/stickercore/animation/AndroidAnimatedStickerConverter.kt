// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.animation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Implementation of [AnimatedStickerConverter] using a single sequential
 * MediaExtractor + MediaCodec pass (with MediaMetadataRetriever fallback),
 * [Gif89aWriter] streaming to a temp file for GIF encoding, and Android's
 * built-in WebP frame encoder muxed by our pure-Kotlin [AnimatedWebPMuxer].
 */
@Singleton
class AndroidAnimatedStickerConverter
    @Inject
    constructor() : AnimatedStickerConverter {
        override suspend fun convertVideoToAnimatedSticker(
            context: Context,
            videoUri: Uri,
            startMs: Long,
            endMs: Long,
            targetFormat: String,
            quality: ConversionQuality,
            onProgress: (Float) -> Unit,
        ): Result<ByteArray> =
            convertVideoToAnimatedSticker(
                context = context,
                videoUri = videoUri,
                startMs = startMs,
                endMs = endMs,
                targetFormat = targetFormat,
                maxDimensionPx = quality.maxDimensionPx,
                fps = quality.fps,
                loopForever = true,
                onProgress = onProgress,
            )

        override suspend fun convertVideoToAnimatedSticker(
            context: Context,
            videoUri: Uri,
            startMs: Long,
            endMs: Long,
            targetFormat: String,
            maxDimensionPx: Int,
            fps: Int,
            loopForever: Boolean,
            onProgress: (Float) -> Unit,
        ): Result<ByteArray> =
            withContext(Dispatchers.IO) {
                val safeMaxDim = maxDimensionPx.coerceAtLeast(2)
                val safeFps = fps.coerceIn(1, 30)
                val durationMs = (endMs - startMs).coerceAtLeast(100L)
                val baseIntervalMs = 1000L / safeFps
                val intervalMs = minOf(baseIntervalMs, (durationMs / 2L).coerceAtLeast(1L))
                val frameCount = (durationMs / intervalMs).toInt().coerceAtLeast(MIN_FRAMES)

                var reusablePixels: IntArray? = null
                var tempGifFile: File? = null
                var gifOutputStream: BufferedOutputStream? = null
                var gifWriter: Gif89aWriter? = null
                var gifCanvasWidth = 0
                var gifCanvasHeight = 0
                val webpFrames = mutableListOf<ByteArray>()
                var webpCanvasWidth = 0
                var webpCanvasHeight = 0

                fun prepareEncoders() {
                    webpFrames.clear()
                    webpCanvasWidth = 0
                    webpCanvasHeight = 0
                    gifWriter?.runCatching { close() }
                    gifWriter = null
                    gifOutputStream?.runCatching { close() }
                    gifOutputStream = null
                    gifCanvasWidth = 0
                    gifCanvasHeight = 0
                    tempGifFile?.delete()
                    tempGifFile = null
                    if (targetFormat == FORMAT_GIF) {
                        tempGifFile = File.createTempFile("anim_sticker", ".gif", context.cacheDir)
                    }
                }

                fun encodeFrame(
                    frameIndex: Int,
                    scaledBmp: Bitmap,
                ) {
                    val width = scaledBmp.width
                    val height = scaledBmp.height
                    try {
                        if (targetFormat == FORMAT_GIF) {
                            if (gifCanvasWidth == 0 || gifCanvasHeight == 0) {
                                gifCanvasWidth = width
                                gifCanvasHeight = height
                                val file =
                                    checkNotNull(tempGifFile) { "GIF temp file not initialized" }
                                val stream =
                                    BufferedOutputStream(file.outputStream(), IO_BUFFER_SIZE)
                                gifOutputStream = stream
                                gifWriter =
                                    Gif89aWriter(
                                        out = stream,
                                        width = gifCanvasWidth,
                                        height = gifCanvasHeight,
                                        loopForever = loopForever,
                                    )
                            }
                            val frameBmp =
                                if (width == gifCanvasWidth && height == gifCanvasHeight) {
                                    scaledBmp
                                } else {
                                    Bitmap.createScaledBitmap(
                                        scaledBmp,
                                        gifCanvasWidth,
                                        gifCanvasHeight,
                                        true,
                                    )
                                }
                            try {
                                val required = gifCanvasWidth * gifCanvasHeight
                                val pixels =
                                    reusablePixels?.takeIf { it.size == required }
                                        ?: IntArray(required).also { reusablePixels = it }
                                frameBmp.getPixels(
                                    pixels,
                                    0,
                                    gifCanvasWidth,
                                    0,
                                    0,
                                    gifCanvasWidth,
                                    gifCanvasHeight,
                                )
                                gifWriter?.writeFrame(pixels, intervalMs.toInt())
                            } finally {
                                if (frameBmp !== scaledBmp && !frameBmp.isRecycled) {
                                    frameBmp.recycle()
                                }
                            }
                        } else if (targetFormat == FORMAT_WEBP) {
                            if (webpCanvasWidth == 0 || webpCanvasHeight == 0) {
                                webpCanvasWidth = width
                                webpCanvasHeight = height
                            }
                            val frameBmp =
                                if (width == webpCanvasWidth && height == webpCanvasHeight) {
                                    scaledBmp
                                } else {
                                    Bitmap.createScaledBitmap(
                                        scaledBmp,
                                        webpCanvasWidth,
                                        webpCanvasHeight,
                                        true,
                                    )
                                }
                            try {
                                webpFrames.add(encodeWebPFrame(frameBmp, DEFAULT_WEBP_QUALITY))
                            } finally {
                                if (frameBmp !== scaledBmp && !frameBmp.isRecycled) {
                                    frameBmp.recycle()
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw EncoderException(e)
                    }
                    onProgress((frameIndex + 1).toFloat() / frameCount)
                }

                try {
                    prepareEncoders()
                    var extractedFrames =
                        try {
                            decodeSequentially(
                                context = context,
                                videoUri = videoUri,
                                startMs = startMs,
                                endMs = endMs,
                                intervalMs = intervalMs,
                                frameCount = frameCount,
                                maxDim = safeMaxDim,
                                onFrame = { index, bmp -> encodeFrame(index, bmp) },
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: EncoderException) {
                            throw (e.cause as? Exception) ?: e
                        } catch (_: Exception) {
                            0
                        }

                    if (extractedFrames < MIN_FRAMES) {
                        // Clean slate before falling back so partial codec frames never duplicate.
                        prepareEncoders()
                        extractedFrames =
                            decodeWithRetrieverFallback(
                                context = context,
                                videoUri = videoUri,
                                startMs = startMs,
                                endMs = endMs,
                                intervalMs = intervalMs,
                                frameCount = frameCount,
                                maxDim = safeMaxDim,
                                onFrame = { index, bmp -> encodeFrame(index, bmp) },
                            )
                    }

                    if (targetFormat == FORMAT_GIF) {
                        val writer = gifWriter
                        writer?.finish()
                        writer?.close()
                        gifWriter = null
                        gifOutputStream?.runCatching { close() }
                        gifOutputStream = null
                        val gifFile = tempGifFile
                        if (extractedFrames < MIN_FRAMES || gifFile == null || !gifFile.isFile) {
                            Result.failure(
                                IllegalStateException(
                                    "Encoded GIF is not a valid multi-frame GIF89a " +
                                        "(frames=$extractedFrames)",
                                ),
                            )
                        } else {
                            val bytes = gifFile.readBytes()
                            val inspection = Gif89aInspector.inspect(bytes)
                            if (inspection.isValidAnimatedGif) {
                                Result.success(bytes)
                            } else {
                                Result.failure(
                                    IllegalStateException(
                                        "Encoded GIF is not a valid multi-frame GIF89a " +
                                            "(frames=${inspection.frameCount})",
                                    ),
                                )
                            }
                        }
                    } else {
                        if (extractedFrames == 0 || webpFrames.isEmpty()) {
                            return@withContext Result.failure(
                                IllegalStateException(
                                    "No frames could be extracted from the video",
                                ),
                            )
                        }
                        if (webpFrames.size < MIN_FRAMES) {
                            return@withContext Result.failure(
                                IllegalStateException(
                                    "Animated WebP requires at least 2 extracted frames",
                                ),
                            )
                        }
                        val webpBytes =
                            AnimatedWebPMuxer.mux(
                                frames = webpFrames,
                                canvasWidth = webpCanvasWidth,
                                canvasHeight = webpCanvasHeight,
                                frameDurationMs = intervalMs.toInt(),
                                loopCount = 0,
                            )
                        if (isValidAnimatedWebP(webpBytes)) {
                            Result.success(webpBytes)
                        } else {
                            Result.failure(
                                IllegalStateException(
                                    "Encoder output is not a valid animated WebP",
                                ),
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                } finally {
                    gifWriter?.runCatching { close() }
                    gifOutputStream?.runCatching { close() }
                    tempGifFile?.delete()
                    webpFrames.clear()
                }
            }

        private fun decodeSequentially(
            context: Context,
            videoUri: Uri,
            startMs: Long,
            endMs: Long,
            intervalMs: Long,
            frameCount: Int,
            maxDim: Int,
            onFrame: (Int, Bitmap) -> Unit,
        ): Int {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            var reusableYuvPixels: IntArray? = null
            try {
                extractor.setDataSource(context, videoUri, null)
                val trackIndex = findVideoTrack(extractor)
                if (trackIndex < 0) return 0

                val format = extractor.getTrackFormat(trackIndex)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: return 0
                val rotationDegrees =
                    if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                        format.getInteger(MediaFormat.KEY_ROTATION)
                    } else {
                        0
                    }

                extractor.selectTrack(trackIndex)
                val startUs = startMs * 1000L
                val endUs = endMs * 1000L
                val intervalUs = intervalMs * 1000L
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

                format.setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                )
                val decoder =
                    MediaCodec.createDecoderByType(mime).also {
                        codec = it
                        it.configure(format, null, null, 0)
                        it.start()
                    }

                val bufferInfo = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var extractedFrames = 0
                var stallCount = 0

                while (!outputDone && extractedFrames < frameCount) {
                    if (!inputDone) {
                        val inIndex = decoder.dequeueInputBuffer(CODEC_TIMEOUT_US)
                        if (inIndex >= 0) {
                            val inBuffer = decoder.getInputBuffer(inIndex)
                            if (inBuffer != null) {
                                val sampleSize = extractor.readSampleData(inBuffer, 0)
                                if (sampleSize < 0) {
                                    decoder.queueInputBuffer(
                                        inIndex,
                                        0,
                                        0,
                                        0L,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                    )
                                    inputDone = true
                                } else {
                                    val sampleTimeUs = extractor.sampleTime
                                    decoder.queueInputBuffer(
                                        inIndex,
                                        0,
                                        sampleSize,
                                        sampleTimeUs,
                                        0,
                                    )
                                    extractor.advance()
                                }
                            }
                        }
                    }

                    val outIndex = decoder.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                    when {
                        outIndex >= 0 -> {
                            stallCount = 0
                            val ptsUs = bufferInfo.presentationTimeUs
                            val isEos =
                                (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            val targetUs = startUs + extractedFrames * intervalUs
                            if (bufferInfo.size > 0 &&
                                ptsUs >= targetUs &&
                                ptsUs <= endUs + intervalUs
                            ) {
                                val image = decoder.getOutputImage(outIndex)
                                if (image != null) {
                                    try {
                                        val (bmp, buf) =
                                            yuvImageToScaledBitmap(
                                                image = image,
                                                maxDim = maxDim,
                                                rotationDegrees = rotationDegrees,
                                                reusablePixels = reusableYuvPixels,
                                            )
                                        reusableYuvPixels = buf
                                        try {
                                            onFrame(extractedFrames, bmp)
                                            extractedFrames++
                                        } finally {
                                            bmp.recycle()
                                        }
                                    } finally {
                                        image.close()
                                    }
                                }
                            }
                            decoder.releaseOutputBuffer(outIndex, false)
                            if (isEos || ptsUs > endUs + intervalUs) {
                                outputDone = true
                            }
                        }

                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            stallCount++
                            if (stallCount >= MAX_STALL_ITERATIONS) {
                                outputDone = true
                            }
                        }

                        else -> {
                            stallCount = 0
                        }
                    }
                }
                return extractedFrames
            } finally {
                codec?.runCatching { stop() }
                codec?.runCatching { release() }
                extractor.runCatching { release() }
            }
        }

        private fun decodeWithRetrieverFallback(
            context: Context,
            videoUri: Uri,
            startMs: Long,
            endMs: Long,
            intervalMs: Long,
            frameCount: Int,
            maxDim: Int,
            onFrame: (Int, Bitmap) -> Unit,
        ): Int {
            val retriever = MediaMetadataRetriever()
            var extractedFrames = 0
            val maxTimeMs = (endMs - 1L).coerceAtLeast(startMs)
            try {
                retriever.setDataSource(context, videoUri)
                for (i in 0 until frameCount) {
                    val timeMs = minOf(startMs + i * intervalMs, maxTimeMs)
                    val timeUs = timeMs * 1000L
                    val rawBmp =
                        fetchFrameAtTime(
                            retriever = retriever,
                            timeUs = timeUs,
                            option = MediaMetadataRetriever.OPTION_CLOSEST,
                            maxDim = maxDim,
                        )
                            ?: fetchFrameAtTime(
                                retriever = retriever,
                                timeUs = timeUs,
                                option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                maxDim = maxDim,
                            )
                    if (rawBmp != null) {
                        val scaledBmp = scaleToMaxDimension(rawBmp, maxDim)
                        try {
                            onFrame(extractedFrames, scaledBmp)
                            extractedFrames++
                        } finally {
                            if (scaledBmp !== rawBmp) scaledBmp.recycle()
                            rawBmp.recycle()
                        }
                    }
                }
            } finally {
                retriever.runCatching { release() }
            }
            return extractedFrames
        }

        private fun fetchFrameAtTime(
            retriever: MediaMetadataRetriever,
            timeUs: Long,
            option: Int,
            maxDim: Int,
        ): Bitmap? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(timeUs, option, maxDim, maxDim)
            } else {
                retriever.getFrameAtTime(timeUs, option)
            }

        private fun findVideoTrack(extractor: MediaExtractor): Int {
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)
                if (mime?.startsWith("video/") == true) return i
            }
            return -1
        }

        private fun yuvImageToScaledBitmap(
            image: Image,
            maxDim: Int,
            rotationDegrees: Int,
            reusablePixels: IntArray?,
        ): Pair<Bitmap, IntArray> {
            if (image.format != ImageFormat.YUV_420_888) {
                throw IllegalStateException("Unsupported codec image format: ${image.format}")
            }
            val crop = image.cropRect
            val srcW = crop.width().coerceAtLeast(1)
            val srcH = crop.height().coerceAtLeast(1)
            val ratio = minOf(1f, maxDim.toFloat() / maxOf(srcW, srcH))
            val outW = (srcW * ratio).toInt().coerceAtLeast(1)
            val outH = (srcH * ratio).toInt().coerceAtLeast(1)

            val needed = outW * outH
            val pixels =
                reusablePixels?.takeIf { it.size == needed } ?: IntArray(needed)

            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]
            val yBuf = yPlane.buffer
            val uBuf = uPlane.buffer
            val vBuf = vPlane.buffer
            val yRowStride = yPlane.rowStride
            val yPixStride = yPlane.pixelStride
            val uRowStride = uPlane.rowStride
            val uPixStride = uPlane.pixelStride
            val vRowStride = vPlane.rowStride
            val vPixStride = vPlane.pixelStride

            for (oy in 0 until outH) {
                val sy = crop.top + (oy * srcH) / outH
                val uvRow = sy shr 1
                val yRowOffset = sy * yRowStride
                val uRowOffset = uvRow * uRowStride
                val vRowOffset = uvRow * vRowStride
                val outRowOffset = oy * outW
                for (ox in 0 until outW) {
                    val sx = crop.left + (ox * srcW) / outW
                    val uvCol = sx shr 1
                    val y = (yBuf.get(yRowOffset + sx * yPixStride).toInt() and 0xFF) - 16
                    val u = (uBuf.get(uRowOffset + uvCol * uPixStride).toInt() and 0xFF) - 128
                    val v = (vBuf.get(vRowOffset + uvCol * vPixStride).toInt() and 0xFF) - 128
                    val y1192 = 1192 * maxOf(0, y)
                    val r = (y1192 + 1634 * v).shr(10).coerceIn(0, 255)
                    val g = (y1192 - 833 * v - 400 * u).shr(10).coerceIn(0, 255)
                    val b = (y1192 + 2066 * u).shr(10).coerceIn(0, 255)
                    pixels[outRowOffset + ox] =
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            val base = Bitmap.createBitmap(pixels, outW, outH, Bitmap.Config.ARGB_8888)
            val normalizedRot = ((rotationDegrees % 360) + 360) % 360
            if (normalizedRot == 0) {
                return base to pixels
            }
            val matrix = Matrix().apply { postRotate(normalizedRot.toFloat()) }
            val rotated = Bitmap.createBitmap(base, 0, 0, base.width, base.height, matrix, true)
            if (rotated !== base) base.recycle()
            return rotated to pixels
        }

        private fun scaleToMaxDimension(
            bmp: Bitmap,
            maxDim: Int,
        ): Bitmap {
            val width = bmp.width
            val height = bmp.height
            if (width <= maxDim && height <= maxDim) return bmp

            val ratio = minOf(maxDim.toFloat() / width, maxDim.toFloat() / height)
            val targetWidth = (width * ratio).toInt().coerceAtLeast(1)
            val targetHeight = (height * ratio).toInt().coerceAtLeast(1)

            return Bitmap.createScaledBitmap(bmp, targetWidth, targetHeight, true)
        }

        private class EncoderException(
            cause: Throwable,
        ) : RuntimeException(cause)

        companion object {
            private const val FORMAT_GIF = "image/gif"
            private const val FORMAT_WEBP = "image/webp"
            private const val MIN_FRAMES = 2
            private const val IO_BUFFER_SIZE = 65_536
            private const val CODEC_TIMEOUT_US = 10_000L
            private const val MAX_STALL_ITERATIONS = 50
            private const val DEFAULT_WEBP_QUALITY = 80

            private fun encodeWebPFrame(
                bitmap: Bitmap,
                quality: Int,
            ): ByteArray =
                ByteArrayOutputStream()
                    .apply {
                        val ok =
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality, this)
                            } else {
                                @Suppress("DEPRECATION")
                                bitmap.compress(Bitmap.CompressFormat.WEBP, quality, this)
                            }
                        check(ok) { "WebP frame encode failed" }
                    }.toByteArray()

            /**
             * Structural check that [bytes] is a genuinely animated WebP, not a static one:
             * a RIFF/WEBP container whose VP8X chunk has the animation flag (0x02) set and
             * which contains at least two ANMF (animation frame) chunks.
             */
            internal fun isValidAnimatedWebP(bytes: ByteArray): Boolean {
                if (bytes.size < 30) return false
                if (fourCC(bytes, 0) != "RIFF") return false
                if (fourCC(bytes, 8) != "WEBP") return false

                var offset = 12L
                var hasAnimFlag = false
                var anmfCount = 0
                while (offset + 8L <= bytes.size.toLong()) {
                    val off = offset.toInt()
                    val chunkId = fourCC(bytes, off)
                    val chunkSize =
                        AnimatedWebPMuxer.readUInt32Le(bytes, off + 4).toLong() and 0xFFFF_FFFFL
                    if (chunkSize > bytes.size.toLong() - offset - 8L) break

                    when (chunkId) {
                        "VP8X" -> {
                            if (chunkSize >= 1L) {
                                val flags = bytes[off + 8].toInt() and 0xFF
                                if (flags and 0x02 != 0) hasAnimFlag = true
                            }
                        }

                        "ANMF" -> anmfCount++
                    }
                    offset += 8L + chunkSize + (chunkSize and 1L)
                }
                return hasAnimFlag && anmfCount >= 2
            }

            private fun fourCC(
                bytes: ByteArray,
                offset: Int,
            ): String = String(bytes, offset, 4, Charsets.US_ASCII)
        }
    }
