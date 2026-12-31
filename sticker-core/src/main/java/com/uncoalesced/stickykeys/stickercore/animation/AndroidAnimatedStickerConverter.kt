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
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Implementation of [AnimatedStickerConverter] using a single sequential
 * MediaExtractor + MediaCodec pass (with MediaMetadataRetriever fallback),
 * [Gif89aWriter] batched streaming to a temp file for GIF encoding, and
 * Android's built-in WebP frame encoder muxed by our pure-Kotlin [AnimatedWebPMuxer].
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
                val totalStartNs = System.nanoTime()
                val safeMaxDim = maxDimensionPx.coerceAtLeast(2)
                val safeFps = fps.coerceIn(1, 30)
                val durationMs = (endMs - startMs).coerceAtLeast(100L)
                val baseIntervalMs = 1000L / safeFps
                val intervalMs = minOf(baseIntervalMs, (durationMs / 2L).coerceAtLeast(1L))
                val frameCount =
                    (durationMs / intervalMs).toInt().coerceIn(MIN_FRAMES, MAX_FRAMES)

                var tempGifFile: File? = null
                var gifOutputStream: BufferedOutputStream? = null
                var gifWriter: Gif89aWriter? = null
                var gifCanvasWidth = 0
                var gifCanvasHeight = 0
                val gifBatch = ArrayList<Pair<IntArray, Int>>(GIF_BATCH_SIZE)
                val gifPool = ArrayDeque<IntArray>(GIF_BATCH_SIZE)
                val webpFrames = mutableListOf<ByteArray>()
                var webpCanvasWidth = 0
                var webpCanvasHeight = 0

                var decodePath = "codec"
                var encodeNs = 0L
                var extractNs = 0L
                var writeNs = 0L

                fun acquireGifBuffer(size: Int): IntArray {
                    val reused = gifPool.removeFirstOrNull()
                    return if (reused != null && reused.size == size) reused else IntArray(size)
                }

                fun recycleGifBatchBuffers() {
                    for ((buf, _) in gifBatch) {
                        if (gifPool.size < GIF_BATCH_SIZE) {
                            gifPool.addLast(buf)
                        }
                    }
                    gifBatch.clear()
                }

                fun prepareEncoders() {
                    webpFrames.clear()
                    webpCanvasWidth = 0
                    webpCanvasHeight = 0
                    gifBatch.clear()
                    gifPool.clear()
                    gifWriter?.runCatching { close() }
                    gifWriter = null
                    gifOutputStream?.runCatching { close() }
                    gifOutputStream = null
                    gifCanvasWidth = 0
                    gifCanvasHeight = 0
                    tempGifFile?.delete()
                    tempGifFile = null
                    encodeNs = 0L
                    if (targetFormat == FORMAT_GIF) {
                        tempGifFile = File.createTempFile("anim_sticker", ".gif", context.cacheDir)
                    }
                }

                fun ensureGifWriter(
                    width: Int,
                    height: Int,
                ) {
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
                }

                fun flushGifBatch() {
                    if (gifBatch.isEmpty()) return
                    val t0 = System.nanoTime()
                    try {
                        gifWriter?.writeFramesBatch(gifBatch)
                    } finally {
                        encodeNs += System.nanoTime() - t0
                        recycleGifBatchBuffers()
                    }
                }

                fun queueGifPixels(
                    frameIndex: Int,
                    pixels: IntArray,
                    width: Int,
                    height: Int,
                ) {
                    try {
                        ensureGifWriter(width, height)
                        val framePixels =
                            if (width == gifCanvasWidth && height == gifCanvasHeight) {
                                pixels
                            } else {
                                val target = acquireGifBuffer(gifCanvasWidth * gifCanvasHeight)
                                scaleArgbNearest(
                                    src = pixels,
                                    srcWidth = width,
                                    srcHeight = height,
                                    dst = target,
                                    dstWidth = gifCanvasWidth,
                                    dstHeight = gifCanvasHeight,
                                )
                                target
                            }
                        gifBatch.add(framePixels to intervalMs.toInt())
                        if (framePixels !== pixels && gifPool.size < GIF_BATCH_SIZE) {
                            gifPool.addLast(pixels)
                        }
                        if (gifBatch.size >= GIF_BATCH_SIZE) {
                            flushGifBatch()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw EncoderException(e)
                    }
                    onProgress((frameIndex + 1).toFloat() / frameCount)
                }

                fun encodeWebPBitmapFrame(
                    frameIndex: Int,
                    scaledBmp: Bitmap,
                ) {
                    val width = scaledBmp.width
                    val height = scaledBmp.height
                    try {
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
                            val t0 = System.nanoTime()
                            webpFrames.add(encodeWebPFrame(frameBmp, DEFAULT_WEBP_QUALITY))
                            encodeNs += System.nanoTime() - t0
                        } finally {
                            if (frameBmp !== scaledBmp && !frameBmp.isRecycled) {
                                frameBmp.recycle()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw EncoderException(e)
                    }
                    onProgress((frameIndex + 1).toFloat() / frameCount)
                }

                fun encodeGifBitmapFrame(
                    frameIndex: Int,
                    scaledBmp: Bitmap,
                ) {
                    val width = scaledBmp.width
                    val height = scaledBmp.height
                    try {
                        ensureGifWriter(width, height)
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
                            val pixels = acquireGifBuffer(gifCanvasWidth * gifCanvasHeight)
                            frameBmp.getPixels(
                                pixels,
                                0,
                                gifCanvasWidth,
                                0,
                                0,
                                gifCanvasWidth,
                                gifCanvasHeight,
                            )
                            queueGifPixels(frameIndex, pixels, gifCanvasWidth, gifCanvasHeight)
                        } finally {
                            if (frameBmp !== scaledBmp && !frameBmp.isRecycled) {
                                frameBmp.recycle()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: EncoderException) {
                        throw e
                    } catch (e: Exception) {
                        throw EncoderException(e)
                    }
                }

                try {
                    prepareEncoders()
                    val decodeStartNs = System.nanoTime()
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
                                isGif = targetFormat == FORMAT_GIF,
                                acquireGifBuffer = ::acquireGifBuffer,
                                onGifFrame = ::queueGifPixels,
                                onWebPFrame = ::encodeWebPBitmapFrame,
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
                        decodePath = "retriever"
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
                                onFrame = { index, bmp ->
                                    if (targetFormat == FORMAT_GIF) {
                                        encodeGifBitmapFrame(index, bmp)
                                    } else {
                                        encodeWebPBitmapFrame(index, bmp)
                                    }
                                },
                            )
                    }
                    if (targetFormat == FORMAT_GIF) {
                        flushGifBatch()
                    }
                    val decodeElapsedNs = System.nanoTime() - decodeStartNs
                    extractNs = (decodeElapsedNs - encodeNs).coerceAtLeast(0L)

                    val writeStartNs = System.nanoTime()
                    val result =
                        if (targetFormat == FORMAT_GIF) {
                            val writer = gifWriter
                            writer?.finish()
                            writer?.close()
                            gifWriter = null
                            gifOutputStream?.runCatching { close() }
                            gifOutputStream = null
                            val gifFile = tempGifFile
                            if (extractedFrames < MIN_FRAMES ||
                                gifFile == null ||
                                !gifFile.isFile
                            ) {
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
                                Result.failure(
                                    IllegalStateException(
                                        "No frames could be extracted from the video",
                                    ),
                                )
                            } else if (webpFrames.size < MIN_FRAMES) {
                                Result.failure(
                                    IllegalStateException(
                                        "Animated WebP requires at least 2 extracted frames",
                                    ),
                                )
                            } else {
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
                        }
                    writeNs = System.nanoTime() - writeStartNs
                    val totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L
                    val extractMs = extractNs / 1_000_000L
                    val encodeMs = encodeNs / 1_000_000L
                    val writeMs = writeNs / 1_000_000L
                    val msPerFrame =
                        if (extractedFrames > 0) {
                            totalMs.toDouble() / extractedFrames.toDouble()
                        } else {
                            0.0
                        }
                    val outBytes = result.getOrNull()?.size ?: 0
                    runCatching {
                        Log.i(
                            LOG_TAG,
                            String.format(
                                Locale.US,
                                "convert fmt=%s path=%s frames=%d extractMs=%d encodeMs=%d " +
                                    "writeMs=%d totalMs=%d msPerFrame=%.2f bytes=%d",
                                targetFormat,
                                decodePath,
                                extractedFrames,
                                extractMs,
                                encodeMs,
                                writeMs,
                                totalMs,
                                msPerFrame,
                                outBytes,
                            ),
                        )
                    }
                    result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                } finally {
                    gifBatch.clear()
                    gifPool.clear()
                    gifWriter?.runCatching { close() }
                    gifOutputStream?.runCatching { close() }
                    tempGifFile?.delete()
                    webpFrames.clear()
                }
            }

        private suspend fun decodeSequentially(
            context: Context,
            videoUri: Uri,
            startMs: Long,
            endMs: Long,
            intervalMs: Long,
            frameCount: Int,
            maxDim: Int,
            isGif: Boolean,
            acquireGifBuffer: (Int) -> IntArray,
            onGifFrame: (Int, IntArray, Int, Int) -> Unit,
            onWebPFrame: (Int, Bitmap) -> Unit,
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
                    currentCoroutineContext().ensureActive()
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
                                        if (isGif) {
                                            val crop = image.cropRect
                                            val (outW, outH) =
                                                computeRotatedOutputDims(
                                                    srcW = crop.width().coerceAtLeast(1),
                                                    srcH = crop.height().coerceAtLeast(1),
                                                    maxDim = maxDim,
                                                    rotationDegrees = rotationDegrees,
                                                )
                                            val targetBuf = acquireGifBuffer(outW * outH)
                                            val (pixels, w, h) =
                                                yuvImageToScaledArgbPixels(
                                                    image = image,
                                                    maxDim = maxDim,
                                                    rotationDegrees = rotationDegrees,
                                                    targetBuffer = targetBuf,
                                                )
                                            onGifFrame(extractedFrames, pixels, w, h)
                                            extractedFrames++
                                        } else {
                                            val (bmp, buf) =
                                                yuvImageToScaledBitmap(
                                                    image = image,
                                                    maxDim = maxDim,
                                                    rotationDegrees = rotationDegrees,
                                                    reusablePixels = reusableYuvPixels,
                                                )
                                            reusableYuvPixels = buf
                                            try {
                                                onWebPFrame(extractedFrames, bmp)
                                                extractedFrames++
                                            } finally {
                                                bmp.recycle()
                                            }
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

        private suspend fun decodeWithRetrieverFallback(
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
                    currentCoroutineContext().ensureActive()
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

        /**
         * Converts, scales, and rotates a `YUV_420_888` [Image] directly into a packed
         * ARGB `IntArray` with zero intermediate `Bitmap` allocations.
         */
        internal fun yuvImageToScaledArgbPixels(
            image: Image,
            maxDim: Int,
            rotationDegrees: Int,
            targetBuffer: IntArray?,
        ): Triple<IntArray, Int, Int> {
            if (image.format != ImageFormat.YUV_420_888) {
                throw IllegalStateException("Unsupported codec image format: ${image.format}")
            }
            val crop = image.cropRect
            val srcW = crop.width().coerceAtLeast(1)
            val srcH = crop.height().coerceAtLeast(1)
            val ratio = minOf(1f, maxDim.toFloat() / maxOf(srcW, srcH))
            val scaledW = (srcW * ratio).toInt().coerceAtLeast(1)
            val scaledH = (srcH * ratio).toInt().coerceAtLeast(1)
            val rot = normalizeRotation(rotationDegrees)
            val outW = if (rot == 90 || rot == 270) scaledH else scaledW
            val outH = if (rot == 90 || rot == 270) scaledW else scaledH

            val needed = outW * outH
            val pixels = targetBuffer?.takeIf { it.size == needed } ?: IntArray(needed)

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
                val outRowOffset = oy * outW
                for (ox in 0 until outW) {
                    val ux =
                        when (rot) {
                            90 -> oy
                            180 -> scaledW - 1 - ox
                            270 -> scaledW - 1 - oy
                            else -> ox
                        }
                    val uy =
                        when (rot) {
                            90 -> scaledH - 1 - ox
                            180 -> scaledH - 1 - oy
                            270 -> ox
                            else -> oy
                        }
                    val sy = crop.top + (uy * srcH) / scaledH
                    val sx = crop.left + (ux * srcW) / scaledW
                    val uvRow = sy shr 1
                    val uvCol = sx shr 1
                    val y = (yBuf.get(sy * yRowStride + sx * yPixStride).toInt() and 0xFF) - 16
                    val u =
                        (uBuf.get(uvRow * uRowStride + uvCol * uPixStride).toInt() and 0xFF) - 128
                    val v =
                        (vBuf.get(uvRow * vRowStride + uvCol * vPixStride).toInt() and 0xFF) - 128
                    val y1192 = 1192 * maxOf(0, y)
                    val r = (y1192 + 1634 * v).shr(10).coerceIn(0, 255)
                    val g = (y1192 - 833 * v - 400 * u).shr(10).coerceIn(0, 255)
                    val b = (y1192 + 2066 * u).shr(10).coerceIn(0, 255)
                    pixels[outRowOffset + ox] =
                        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            return Triple(pixels, outW, outH)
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
            val normalizedRot = normalizeRotation(rotationDegrees)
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
            private const val LOG_TAG = "FluxBoardGif"
            private const val FORMAT_GIF = "image/gif"
            private const val FORMAT_WEBP = "image/webp"
            private const val MIN_FRAMES = 2
            private const val MAX_FRAMES = 150
            private const val GIF_BATCH_SIZE = 8
            private const val IO_BUFFER_SIZE = 65_536
            private const val CODEC_TIMEOUT_US = 5_000L
            private const val MAX_STALL_ITERATIONS = 150
            private const val DEFAULT_WEBP_QUALITY = 80

            internal fun normalizeRotation(rotationDegrees: Int): Int {
                val mod = ((rotationDegrees % 360) + 360) % 360
                return when (mod) {
                    90, 180, 270 -> mod
                    else -> 0
                }
            }

            internal fun computeRotatedOutputDims(
                srcW: Int,
                srcH: Int,
                maxDim: Int,
                rotationDegrees: Int,
            ): Pair<Int, Int> {
                val safeW = srcW.coerceAtLeast(1)
                val safeH = srcH.coerceAtLeast(1)
                val safeMax = maxDim.coerceAtLeast(1)
                val ratio = minOf(1f, safeMax.toFloat() / maxOf(safeW, safeH))
                val scaledW = (safeW * ratio).toInt().coerceAtLeast(1)
                val scaledH = (safeH * ratio).toInt().coerceAtLeast(1)
                val rot = normalizeRotation(rotationDegrees)
                return if (rot == 90 || rot == 270) scaledH to scaledW else scaledW to scaledH
            }

            /**
             * Pure-JVM helper for scaling and rotating (`0`/`90`/`180`/`270` clockwise) a
             * packed ARGB frame into [targetBuffer] when its size matches the output canvas.
             */
            internal fun copyScaledRotatedArgb(
                srcArgb: IntArray,
                srcWidth: Int,
                srcHeight: Int,
                maxDim: Int,
                rotationDegrees: Int,
                targetBuffer: IntArray? = null,
            ): Triple<IntArray, Int, Int> {
                require(srcWidth > 0 && srcHeight > 0) {
                    "Source dimensions must be positive: ${srcWidth}x$srcHeight"
                }
                require(srcArgb.size.toLong() == srcWidth.toLong() * srcHeight.toLong()) {
                    "srcArgb length ${srcArgb.size} != ${srcWidth}x$srcHeight"
                }
                val safeMax = maxDim.coerceAtLeast(1)
                val ratio = minOf(1f, safeMax.toFloat() / maxOf(srcWidth, srcHeight))
                val scaledW = (srcWidth * ratio).toInt().coerceAtLeast(1)
                val scaledH = (srcHeight * ratio).toInt().coerceAtLeast(1)
                val rot = normalizeRotation(rotationDegrees)
                val outW = if (rot == 90 || rot == 270) scaledH else scaledW
                val outH = if (rot == 90 || rot == 270) scaledW else scaledH

                val needed = outW * outH
                val out = targetBuffer?.takeIf { it.size == needed } ?: IntArray(needed)

                for (oy in 0 until outH) {
                    val outRow = oy * outW
                    for (ox in 0 until outW) {
                        val ux =
                            when (rot) {
                                90 -> oy
                                180 -> scaledW - 1 - ox
                                270 -> scaledW - 1 - oy
                                else -> ox
                            }
                        val uy =
                            when (rot) {
                                90 -> scaledH - 1 - ox
                                180 -> scaledH - 1 - oy
                                270 -> ox
                                else -> oy
                            }
                        val sy = (uy * srcHeight) / scaledH
                        val sx = (ux * srcWidth) / scaledW
                        out[outRow + ox] = srcArgb[sy * srcWidth + sx]
                    }
                }
                return Triple(out, outW, outH)
            }

            private fun scaleArgbNearest(
                src: IntArray,
                srcWidth: Int,
                srcHeight: Int,
                dst: IntArray,
                dstWidth: Int,
                dstHeight: Int,
            ) {
                for (oy in 0 until dstHeight) {
                    val sy = (oy * srcHeight) / dstHeight
                    val srcRow = sy * srcWidth
                    val dstRow = oy * dstWidth
                    for (ox in 0 until dstWidth) {
                        val sx = (ox * srcWidth) / dstWidth
                        dst[dstRow + ox] = src[srcRow + sx]
                    }
                }
            }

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
