// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.segmentation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.uncoalesced.stickykeys.nativecore.StickerFxNative
import com.uncoalesced.stickykeys.nativecore.StickerFxParams
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Result of an on-device cutout inference pass. */
data class SegmentationResult(
    val cutout: Bitmap,
    val modelSpec: SegmentationModelSpec,
    val inferenceMs: Long,
)

/**
 * Play-Services-free on-device subject segmenter backed by ONNX Runtime.
 *
 * Reads tensor shapes, normalization (`rescaleFactor`, `mean`, `std`), color order,
 * layout, `outputName`, `applySigmoid`, and `minMaxNormalize` directly from
 * `segmentation_manifest.json` so all tiers (U2NetP, ISNet, BiRefNet-Lite) execute
 * generically without hardcoded per-model logic.
 */
@Singleton
class OnnxSubjectSegmenter
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val store: SegmentationModelStore,
    ) : Closeable {
        private val sessionMutex = Mutex()
        private val sessionLock = Any()

        @Volatile
        private var cachedKey: SessionKey? = null

        @Volatile
        private var cachedSession: OrtSession? = null

        @Volatile
        private var releaseAfterInference: Boolean = false

        private var ortEnv: OrtEnvironment? = null

        init {
            activeInstance = this
            store.registerSessionReleaseHook { modelId ->
                releaseModelIfIdle(modelId)
            }
        }

        fun loadManifest(): SegmentationManifest =
            SegmentationManifestLoader.loadFromAssets(context.assets)

        /**
         * Segments the foreground subject in [source] using [preferredTier] (or the best
         * installed model). Returns `null` gracefully if no model is installed.
         *
         * Callers own recycling [SegmentationResult.cutout] when no longer displayed.
         */
        suspend fun segment(
            source: Bitmap,
            preferredTier: SegmentationTier = store.getSelectedTier(),
            featherRadiusPx: Int = DEFAULT_FEATHER_RADIUS_PX,
            onPhaseChange: ((String) -> Unit)? = null,
        ): SegmentationResult? =
            withContext(Dispatchers.Default) {
                val manifest = runCatching { loadManifest() }.getOrNull() ?: return@withContext null
                val spec =
                    store.resolveInstalledModel(manifest, preferredTier) ?: return@withContext null
                segmentWithModel(
                    source = source,
                    spec = spec,
                    featherRadiusPx = featherRadiusPx,
                    onPhaseChange = onPhaseChange,
                )
            }

        suspend fun segmentWithModel(
            source: Bitmap,
            spec: SegmentationModelSpec,
            featherRadiusPx: Int = DEFAULT_FEATHER_RADIUS_PX,
            onPhaseChange: ((String) -> Unit)? = null,
        ): SegmentationResult? =
            withContext(Dispatchers.Default) {
                val modelPath = store.modelFile(spec)
                if (!modelPath.isFile) return@withContext null

                val startMs = System.currentTimeMillis()
                val tensorSpec = spec.tensor
                val letterbox =
                    computeLetterbox(
                        srcWidth = source.width,
                        srcHeight = source.height,
                        dstWidth = tensorSpec.inputWidth,
                        dstHeight = tensorSpec.inputHeight,
                    )

                onPhaseChange?.invoke("Isolating subject…")

                val rawMatte =
                    sessionMutex.withLock {
                        synchronized(sessionLock) {
                            store.activeModelId = spec.id
                        }
                        try {
                            val session =
                                synchronized(sessionLock) {
                                    getOrCreateSession(
                                        modelId = spec.id,
                                        modelPath = modelPath.absolutePath,
                                        mtime = modelPath.lastModified(),
                                    )
                                }
                            val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
                            val inputBuffer = bitmapToInputBuffer(source, letterbox, tensorSpec)
                            val inputShape =
                                if (tensorSpec.inputLayout.equals("NHWC", ignoreCase = true)) {
                                    longArrayOf(
                                        1L,
                                        tensorSpec.inputHeight.toLong(),
                                        tensorSpec.inputWidth.toLong(),
                                        3L,
                                    )
                                } else {
                                    longArrayOf(
                                        1L,
                                        3L,
                                        tensorSpec.inputHeight.toLong(),
                                        tensorSpec.inputWidth.toLong(),
                                    )
                                }
                            val inputTensor =
                                OnnxTensor.createTensor(env, inputBuffer, inputShape)
                            try {
                                // Request only the declared output tensor (U2NetP and ISNet
                                // expose 6 auxiliary outputs that we deliberately skip).
                                val inputs = mapOf(tensorSpec.inputName to inputTensor)
                                val outputs = setOf(tensorSpec.outputName)
                                val results = session.run(inputs, outputs)
                                try {
                                    val output =
                                        results
                                            .get(tensorSpec.outputName)
                                            .orElse(null)
                                            ?: error(
                                                "Missing output tensor ${tensorSpec.outputName}",
                                            )
                                    extractMattePlane(
                                        output = output,
                                        fallbackWidth = tensorSpec.inputWidth,
                                        fallbackHeight = tensorSpec.inputHeight,
                                    )
                                } finally {
                                    results.close()
                                }
                            } finally {
                                inputTensor.close()
                            }
                        } finally {
                            synchronized(sessionLock) {
                                store.activeModelId = null
                                if (releaseAfterInference) {
                                    cachedSession?.close()
                                    cachedSession = null
                                    cachedKey = null
                                    releaseAfterInference = false
                                }
                            }
                        }
                    }

                onPhaseChange?.invoke("Refining edges…")

                val cutout =
                    tryNativeStickerFx(
                        source = source,
                        rawMatte = rawMatte,
                        letterbox = letterbox,
                        tensorSpec = tensorSpec,
                        featherRadiusPx = featherRadiusPx,
                    ) ?: try {
                        kotlinPostProcessCutout(
                            source = source,
                            rawMatte = rawMatte,
                            letterbox = letterbox,
                            tensorSpec = tensorSpec,
                            featherRadiusPx = featherRadiusPx,
                        )
                    } catch (_: OutOfMemoryError) {
                        return@withContext null
                    }
                val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
                SegmentationResult(
                    cutout = cutout,
                    modelSpec = spec,
                    inferenceMs = elapsed,
                )
            }

        private fun getOrCreateSession(
            modelId: String,
            modelPath: String,
            mtime: Long,
        ): OrtSession {
            val key = SessionKey(modelId, modelPath, mtime)
            val existing = cachedSession
            if (existing != null && cachedKey == key) {
                return existing
            }
            existing?.close()
            cachedSession = null
            cachedKey = null

            val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
            val opts =
                OrtSession.SessionOptions().apply {
                    val cores = Runtime.getRuntime().availableProcessors()
                    setIntraOpNumThreads(cores.coerceIn(2, 4))
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
            val session =
                try {
                    env.createSession(modelPath, opts)
                } finally {
                    opts.close()
                }
            cachedKey = key
            cachedSession = session
            return session
        }

        private fun releaseModelIfIdle(modelId: String) {
            synchronized(sessionLock) {
                if (cachedKey?.modelId == modelId && store.activeModelId != modelId) {
                    cachedSession?.close()
                    cachedSession = null
                    cachedKey = null
                }
            }
        }

        /**
         * Releases the cached ONNX session immediately if no inference is running, or defers
         * release until the active inference finishes.
         */
        fun releaseIfIdle() {
            synchronized(sessionLock) {
                if (store.activeModelId == null) {
                    cachedSession?.close()
                    cachedSession = null
                    cachedKey = null
                    releaseAfterInference = false
                } else {
                    releaseAfterInference = true
                }
            }
        }

        override fun close() {
            synchronized(sessionLock) {
                releaseAfterInference = false
                cachedSession?.close()
                cachedSession = null
                cachedKey = null
            }
        }

        private fun bitmapToInputBuffer(
            source: Bitmap,
            letterbox: LetterboxTransform,
            spec: SegmentationTensorSpec,
        ): FloatBuffer {
            val targetW = spec.inputWidth
            val targetH = spec.inputHeight
            val letterboxed = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(targetW * targetH)
            try {
                val canvas = Canvas(letterboxed)
                canvas.drawColor(Color.BLACK)
                val matrix =
                    Matrix().apply {
                        postScale(letterbox.scale, letterbox.scale)
                        postTranslate(letterbox.padX.toFloat(), letterbox.padY.toFloat())
                    }
                val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
                canvas.drawBitmap(source, matrix, paint)
                letterboxed.getPixels(pixels, 0, targetW, 0, 0, targetW, targetH)
            } finally {
                letterboxed.recycle()
            }

            val channelSize = targetW * targetH
            val floatArray = FloatArray(channelSize * 3)
            val rescale = spec.rescaleFactor
            val mean0 = spec.mean[0]
            val mean1 = spec.mean[1]
            val mean2 = spec.mean[2]
            val invStd0 = 1f / spec.std[0]
            val invStd1 = 1f / spec.std[1]
            val invStd2 = 1f / spec.std[2]
            val isBgr = spec.colorOrder.equals("BGR", ignoreCase = true)
            val isNhwc = spec.inputLayout.equals("NHWC", ignoreCase = true)

            for (i in 0 until channelSize) {
                val color = pixels[i]
                val r = ((color ushr 16) and 0xFF).toFloat()
                val g = ((color ushr 8) and 0xFF).toFloat()
                val b = (color and 0xFF).toFloat()
                val c0 = if (isBgr) b else r
                val c1 = g
                val c2 = if (isBgr) r else b

                val n0 = (c0 * rescale - mean0) * invStd0
                val n1 = (c1 * rescale - mean1) * invStd1
                val n2 = (c2 * rescale - mean2) * invStd2

                if (isNhwc) {
                    val base = i * 3
                    floatArray[base] = n0
                    floatArray[base + 1] = n1
                    floatArray[base + 2] = n2
                } else {
                    floatArray[i] = n0
                    floatArray[channelSize + i] = n1
                    floatArray[channelSize * 2 + i] = n2
                }
            }

            return FloatBuffer.wrap(floatArray)
        }

        private data class SessionKey(
            val modelId: String,
            val modelPath: String,
            val mtime: Long,
        )

        private data class MattePlane(
            val data: FloatArray,
            val width: Int,
            val height: Int,
        )

        @Suppress("UNCHECKED_CAST")
        private fun extractMattePlane(
            output: ai.onnxruntime.OnnxValue,
            fallbackWidth: Int,
            fallbackHeight: Int,
        ): MattePlane {
            if (output is OnnxTensor) {
                val buf = output.floatBuffer
                if (buf != null) {
                    val shape = output.info.shape
                    val h =
                        if (shape.size >= 2) {
                            shape[shape.size - 2].toInt().coerceAtLeast(1)
                        } else {
                            fallbackHeight
                        }
                    val w =
                        if (shape.isNotEmpty()) {
                            shape[shape.size - 1].toInt().coerceAtLeast(1)
                        } else {
                            fallbackWidth
                        }
                    val dup = buf.duplicate()
                    dup.rewind()
                    val flat = FloatArray(dup.remaining())
                    dup.get(flat)
                    return MattePlane(flat, w, h)
                }
            }
            val value = output.value
            return when (value) {
                is Array<*> -> {
                    val first = value.firstOrNull()
                    when (first) {
                        is Array<*> -> {
                            val second = first.firstOrNull()
                            when (second) {
                                is FloatArray -> {
                                    // [1, H, W]
                                    val rows = first as Array<FloatArray>
                                    val h = rows.size
                                    val w = rows.firstOrNull()?.size ?: 0
                                    val flat = FloatArray(w * h)
                                    for (y in 0 until h) {
                                        System.arraycopy(rows[y], 0, flat, y * w, w)
                                    }
                                    MattePlane(flat, w, h)
                                }
                                is Array<*> -> {
                                    // [1, 1, H, W]
                                    val rows = second as Array<FloatArray>
                                    val h = rows.size
                                    val w = rows.firstOrNull()?.size ?: 0
                                    val flat = FloatArray(w * h)
                                    for (y in 0 until h) {
                                        System.arraycopy(rows[y], 0, flat, y * w, w)
                                    }
                                    MattePlane(flat, w, h)
                                }
                                else -> error("Unsupported ONNX output array nesting")
                            }
                        }
                        else -> error("Unsupported ONNX output array rank")
                    }
                }
                is FloatBuffer -> {
                    val dup = value.duplicate()
                    dup.rewind()
                    val flat = FloatArray(dup.remaining())
                    dup.get(flat)
                    MattePlane(flat, fallbackWidth, fallbackHeight)
                }
                else -> error("Unsupported ONNX output value type: ${value?.javaClass?.name}")
            }
        }

        private fun tryNativeStickerFx(
            source: Bitmap,
            rawMatte: MattePlane,
            letterbox: LetterboxTransform,
            tensorSpec: SegmentationTensorSpec,
            featherRadiusPx: Int,
        ): Bitmap? {
            val workBitmap = downscaleIfNeeded(source, StickerFxParams.DEFAULT_MAX_SIDE_PX)
            val w = workBitmap.width
            val h = workBitmap.height
            val total = w.toLong() * h.toLong()
            if (total <= 0L || total > Int.MAX_VALUE.toLong()) {
                if (workBitmap !== source && !workBitmap.isRecycled) workBitmap.recycle()
                return null
            }
            return try {
                val pixels = IntArray(total.toInt())
                workBitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                val params =
                    StickerFxParams(
                        letterboxPadX = letterbox.padX,
                        letterboxPadY = letterbox.padY,
                        letterboxContentWidth = letterbox.contentWidth,
                        letterboxContentHeight = letterbox.contentHeight,
                        letterboxTargetWidth = letterbox.targetWidth,
                        letterboxTargetHeight = letterbox.targetHeight,
                        applySigmoid = tensorSpec.applySigmoid,
                        minMaxNormalize = tensorSpec.minMaxNormalize,
                        featherRadiusPx = featherRadiusPx.coerceIn(0, 2),
                        minSpeckleAreaPx = DEFAULT_MIN_SPECKLE_AREA_PX,
                        maxHoleAreaPx = DEFAULT_MAX_HOLE_AREA_PX,
                        defringeEnabled = true,
                        autoCropEnabled = false,
                        maxSidePx = StickerFxParams.DEFAULT_MAX_SIDE_PX,
                    )
                val result =
                    StickerFxNative.processCutout(
                        sourceRgba = pixels,
                        srcWidth = w,
                        srcHeight = h,
                        rawMatte = rawMatte.data,
                        matteWidth = rawMatte.width,
                        matteHeight = rawMatte.height,
                        params = params,
                    ) ?: return null
                Bitmap.createBitmap(
                    result.argbPixels,
                    result.width,
                    result.height,
                    Bitmap.Config.ARGB_8888,
                )
            } catch (_: OutOfMemoryError) {
                null
            } finally {
                if (workBitmap !== source && !workBitmap.isRecycled) {
                    workBitmap.recycle()
                }
            }
        }

        private fun kotlinPostProcessCutout(
            source: Bitmap,
            rawMatte: MattePlane,
            letterbox: LetterboxTransform,
            tensorSpec: SegmentationTensorSpec,
            featherRadiusPx: Int,
        ): Bitmap {
            val workBitmap = downscaleIfNeeded(source, StickerFxParams.DEFAULT_MAX_SIDE_PX)
            try {
                val matteTensor =
                    postProcessMatte(
                        raw = rawMatte.data,
                        applySigmoid = tensorSpec.applySigmoid,
                        minMaxNormalize = tensorSpec.minMaxNormalize,
                    )
                val resizedAlpha =
                    unletterboxAndResizeAlpha(
                        matte = matteTensor,
                        matteWidth = rawMatte.width,
                        matteHeight = rawMatte.height,
                        letterbox = letterbox,
                        outWidth = workBitmap.width,
                        outHeight = workBitmap.height,
                    )
                val finalAlpha =
                    if (featherRadiusPx > 0) {
                        boxBlurAlpha(
                            alpha = resizedAlpha,
                            width = workBitmap.width,
                            height = workBitmap.height,
                            radius = featherRadiusPx.coerceIn(1, 2),
                        )
                    } else {
                        resizedAlpha
                    }
                return applyAlphaMatte(workBitmap, finalAlpha)
            } finally {
                if (workBitmap !== source && !workBitmap.isRecycled) {
                    workBitmap.recycle()
                }
            }
        }

        private fun applyAlphaMatte(
            source: Bitmap,
            alphaBytes: ByteArray,
        ): Bitmap {
            val w = source.width
            val h = source.height
            val pixels = IntArray(w * h)
            source.getPixels(pixels, 0, w, 0, 0, w, h)
            for (i in pixels.indices) {
                val px = pixels[i]
                val srcA = (px ushr 24) and 0xFF
                val matteA = alphaBytes[i].toInt() and 0xFF
                val outA = (srcA * matteA + 127) / 255
                pixels[i] = (outA shl 24) or (px and 0x00FFFFFF)
            }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(pixels, 0, w, 0, 0, w, h)
            return out
        }

        internal data class LetterboxTransform(
            val scale: Float,
            val padX: Int,
            val padY: Int,
            val contentWidth: Int,
            val contentHeight: Int,
            val targetWidth: Int,
            val targetHeight: Int,
        )

        companion object {
            private const val DEFAULT_FEATHER_RADIUS_PX = 1
            private const val DEFAULT_MIN_SPECKLE_AREA_PX = 16
            private const val DEFAULT_MAX_HOLE_AREA_PX = 32

            internal fun computeDownscaledDimensions(
                width: Int,
                height: Int,
                maxSidePx: Int = StickerFxParams.DEFAULT_MAX_SIDE_PX,
            ): Pair<Int, Int> {
                val maxSide = max(width, height)
                if (maxSide <= maxSidePx || maxSide <= 0 || maxSidePx <= 0) {
                    return width to height
                }
                val scale = maxSidePx.toFloat() / maxSide.toFloat()
                val dstW = (width * scale).roundToInt().coerceAtLeast(1)
                val dstH = (height * scale).roundToInt().coerceAtLeast(1)
                return dstW to dstH
            }

            internal fun downscaleIfNeeded(
                source: Bitmap,
                maxSidePx: Int = StickerFxParams.DEFAULT_MAX_SIDE_PX,
            ): Bitmap {
                val (dstW, dstH) =
                    computeDownscaledDimensions(
                        source.width,
                        source.height,
                        maxSidePx,
                    )
                if (dstW == source.width && dstH == source.height) {
                    return source
                }
                return Bitmap.createScaledBitmap(source, dstW, dstH, true)
            }

            internal fun computeLetterbox(
                srcWidth: Int,
                srcHeight: Int,
                dstWidth: Int,
                dstHeight: Int,
            ): LetterboxTransform {
                val scale =
                    min(
                        dstWidth.toFloat() / srcWidth.coerceAtLeast(1),
                        dstHeight.toFloat() / srcHeight.coerceAtLeast(1),
                    )
                val contentW = (srcWidth * scale).roundToInt().coerceIn(1, dstWidth)
                val contentH = (srcHeight * scale).roundToInt().coerceIn(1, dstHeight)
                val padX = (dstWidth - contentW) / 2
                val padY = (dstHeight - contentH) / 2
                return LetterboxTransform(
                    scale = scale,
                    padX = padX,
                    padY = padY,
                    contentWidth = contentW,
                    contentHeight = contentH,
                    targetWidth = dstWidth,
                    targetHeight = dstHeight,
                )
            }

            internal fun postProcessMatte(
                raw: FloatArray,
                applySigmoid: Boolean,
                minMaxNormalize: Boolean,
            ): FloatArray {
                val out = FloatArray(raw.size)
                var minV = Float.POSITIVE_INFINITY
                var maxV = Float.NEGATIVE_INFINITY

                for (i in raw.indices) {
                    val sample = raw[i]
                    if (!sample.isFinite()) {
                        out[i] = if (sample == Float.POSITIVE_INFINITY) 1f else 0f
                        continue
                    }
                    val v =
                        if (applySigmoid) {
                            val clamped = sample.coerceIn(-88f, 88f)
                            (1.0 / (1.0 + exp(-clamped.toDouble()))).toFloat()
                        } else {
                            sample
                        }
                    out[i] = v
                    if (v < minV) minV = v
                    if (v > maxV) maxV = v
                }

                if (minMaxNormalize) {
                    val range = maxV - minV
                    val hasValidRange = minV.isFinite() && maxV.isFinite() && range > 1e-6f
                    if (hasValidRange) {
                        val invRange = 1f / range
                        for (i in out.indices) {
                            if (!raw[i].isFinite()) continue
                            out[i] = ((out[i] - minV) * invRange).coerceIn(0f, 1f)
                        }
                    } else {
                        for (i in out.indices) {
                            if (raw[i].isFinite()) out[i] = 0f
                        }
                    }
                } else {
                    for (i in out.indices) {
                        out[i] = out[i].coerceIn(0f, 1f)
                    }
                }
                return out
            }

            internal fun unletterboxAndResizeAlpha(
                matte: FloatArray,
                matteWidth: Int,
                matteHeight: Int,
                letterbox: LetterboxTransform,
                outWidth: Int,
                outHeight: Int,
            ): ByteArray {
                val alpha = ByteArray(outWidth * outHeight)
                val sx = matteWidth.toFloat() / letterbox.targetWidth.coerceAtLeast(1)
                val sy = matteHeight.toFloat() / letterbox.targetHeight.coerceAtLeast(1)
                val contentX0 = letterbox.padX * sx
                val contentY0 = letterbox.padY * sy
                val contentW = letterbox.contentWidth * sx
                val contentH = letterbox.contentHeight * sy
                val maxX = (matteWidth - 1).coerceAtLeast(0)
                val maxY = (matteHeight - 1).coerceAtLeast(0)

                val xRatio =
                    if (outWidth > 1) (contentW - 1f).coerceAtLeast(0f) / (outWidth - 1) else 0f
                val yRatio =
                    if (outHeight > 1) (contentH - 1f).coerceAtLeast(0f) / (outHeight - 1) else 0f

                for (y in 0 until outHeight) {
                    val srcY = (contentY0 + y * yRatio).coerceIn(0f, maxY.toFloat())
                    val y0 = floor(srcY).toInt().coerceIn(0, maxY)
                    val y1 = min(y0 + 1, maxY)
                    val fy = srcY - y0
                    val row0 = y0 * matteWidth
                    val row1 = y1 * matteWidth
                    val outRow = y * outWidth

                    for (x in 0 until outWidth) {
                        val srcX = (contentX0 + x * xRatio).coerceIn(0f, maxX.toFloat())
                        val x0 = floor(srcX).toInt().coerceIn(0, maxX)
                        val x1 = min(x0 + 1, maxX)
                        val fx = srcX - x0

                        val v00 = matte[row0 + x0]
                        val v10 = matte[row0 + x1]
                        val v01 = matte[row1 + x0]
                        val v11 = matte[row1 + x1]

                        val top = v00 + (v10 - v00) * fx
                        val bottom = v01 + (v11 - v01) * fx
                        val interp = (top + (bottom - top) * fy).coerceIn(0f, 1f)
                        alpha[outRow + x] = (interp * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
                    }
                }
                return alpha
            }

            internal fun boxBlurAlpha(
                alpha: ByteArray,
                width: Int,
                height: Int,
                radius: Int,
            ): ByteArray {
                if (width <= 0 || height <= 0 || radius <= 0) return alpha
                val temp = ByteArray(alpha.size)
                val out = ByteArray(alpha.size)

                // Horizontal pass
                for (y in 0 until height) {
                    val row = y * width
                    for (x in 0 until width) {
                        val x0 = max(0, x - radius)
                        val x1 = min(width - 1, x + radius)
                        var sum = 0
                        var count = 0
                        for (ix in x0..x1) {
                            sum += alpha[row + ix].toInt() and 0xFF
                            count++
                        }
                        temp[row + x] = (sum / count).toByte()
                    }
                }

                // Vertical pass
                for (y in 0 until height) {
                    val y0 = max(0, y - radius)
                    val y1 = min(height - 1, y + radius)
                    val outRow = y * width
                    for (x in 0 until width) {
                        var sum = 0
                        var count = 0
                        for (iy in y0..y1) {
                            sum += temp[iy * width + x].toInt() and 0xFF
                            count++
                        }
                        out[outRow + x] = (sum / count).toByte()
                    }
                }
                return out
            }

            @Volatile
            private var activeInstance: OnnxSubjectSegmenter? = null

            /** Releases the live singleton's ONNX session if it has been constructed and is idle. */
            fun releaseActiveIfIdle() {
                activeInstance?.releaseIfIdle()
            }
        }
    }
