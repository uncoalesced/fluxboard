// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * Result data holder representing the stages of salient sticker extraction.
 */
data class StickerProcessingResult(
    val originalBitmap: Bitmap,
    val cutoutBitmap: Bitmap,
    val bounds: Rect,
)

/**
 * High-performance, on-device salient object segmentation and autocropping pipeline.
 *
 * Runs fully offline with zero telemetry, managing model asset lifecycle, soft alpha masking,
 * bounding box autocropping, and optional vinyl die-cut styling.
 */
@Singleton
class StickerSegmentationPipeline @Inject constructor(
    @ApplicationContext private val context: Context,
) {

        private val initMutex = Mutex()
        private var engine: U2NetSegmentationEngine? = null

        /**
         * Resolves the on-disk location of the U²-Net FP16 model file, extracting from assets
         * if needed.
         */
        suspend fun ensureModelReady(): String = withContext(Dispatchers.IO) {
            initMutex.withLock {
                val modelsDir = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }
                val targetFile = File(modelsDir, "u2net_fp16.onnx")

                if (targetFile.exists() && targetFile.length() > 0) {
                    return@withLock targetFile.absolutePath
                }

                // Fallback to local adb benchmark path if present
                val benchmarkTmp = File("/data/local/tmp/fluxboard_benchmark/u2net_fp16.onnx")
                if (benchmarkTmp.exists() && benchmarkTmp.canRead()) {
                    return@withLock benchmarkTmp.absolutePath
                }

                // Extract bundled model from APK assets
                try {
                    context.assets.open("models/u2net_fp16.onnx").use { input ->
                        FileOutputStream(targetFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                } catch (e: Exception) {
                    // Check sdcard benchmark as second fallback
                    val sdcardTmp = File("/sdcard/fluxboard_benchmark/u2net_fp16.onnx")
                    if (sdcardTmp.exists() && sdcardTmp.canRead()) {
                        return@withLock sdcardTmp.absolutePath
                    }
                    throw IllegalStateException("Failed to load U2Net model from assets or storage", e)
                }

                targetFile.absolutePath
            }
        }

        private suspend fun getOrInitEngine(): U2NetSegmentationEngine {
            engine?.let { return it }
            val modelPath = ensureModelReady()
            val newEngine = U2NetSegmentationEngine(modelPath)
            newEngine.initialize()
            engine = newEngine
            return newEngine
        }

        /**
         * Segments the salient foreground subject from [sourceBitmap], generates a soft alpha
         * cutout, and autocrops it to the subject's tight bounding box.
         */
        suspend fun processImage(sourceBitmap: Bitmap): StickerProcessingResult = withContext(Dispatchers.Default) {
            val activeEngine = getOrInitEngine()

            // 1. Constrain max input dimension to 2048px to prevent OOM on high-res camera captures
            val maxDimension = 2048
            val workingBitmap = if (sourceBitmap.width > maxDimension || sourceBitmap.height > maxDimension) {
                val scale = maxDimension.toFloat() / max(sourceBitmap.width, sourceBitmap.height)
                val targetW = (sourceBitmap.width * scale).toInt()
                val targetH = (sourceBitmap.height * scale).toInt()
                Bitmap.createScaledBitmap(sourceBitmap, targetW, targetH, true)
            } else {
                sourceBitmap
            }

            // 2. Perform on-device inference
            val result = activeEngine.segment(workingBitmap)
            val rawMask = result.mask

            // 3. Upscale mask to working bitmap dimensions with bilinear filtering
            val scaledMask = Bitmap.createScaledBitmap(rawMask, workingBitmap.width, workingBitmap.height, true)
            if (rawMask !== scaledMask) {
                rawMask.recycle()
            }

            // 4. Alpha blend workingBitmap RGB with scaledMask luminance
            val width = workingBitmap.width
            val height = workingBitmap.height
            val pixelCount = width * height

            val srcPixels = IntArray(pixelCount)
            val maskPixels = IntArray(pixelCount)
            val outPixels = IntArray(pixelCount)

            workingBitmap.getPixels(srcPixels, 0, width, 0, 0, width, height)
            scaledMask.getPixels(maskPixels, 0, width, 0, 0, width, height)

            for (i in 0 until pixelCount) {
                val maskVal = maskPixels[i] and 0xFF // Luminance value [0..255]
                val alpha = when {
                    maskVal < 15 -> 0
                    maskVal > 240 -> 255
                    else -> {
                        // Smoothstep curve for soft natural edges
                        val t = (maskVal - 15f) / (240f - 15f)
                        (t * t * (3f - 2f * t) * 255f).toInt().coerceIn(0, 255)
                    }
                }

                if (alpha == 0) {
                    outPixels[i] = 0
                } else {
                    val r = (srcPixels[i] shr 16) and 0xFF
                    val g = (srcPixels[i] shr 8) and 0xFF
                    val b = srcPixels[i] and 0xFF
                    outPixels[i] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
                }
            }

            val cutout = Bitmap.createBitmap(outPixels, width, height, Bitmap.Config.ARGB_8888)
            scaledMask.recycle()

            // 5. Autocrop tight bounding box around the subject
            val bounds = BoundingBoxCropper.findContentBounds(cutout, padding = 8) ?: Rect(0, 0, width, height)
            val croppedCutout = BoundingBoxCropper.cropToContent(cutout, padding = 8)

            if (croppedCutout !== cutout) {
                cutout.recycle()
            }
            if (workingBitmap !== sourceBitmap) {
                workingBitmap.recycle()
            }

            StickerProcessingResult(
                originalBitmap = sourceBitmap,
                cutoutBitmap = croppedCutout,
                bounds = bounds,
            )
        }

        /**
         * Applies or removes a vinyl die-cut white border around [cutoutBitmap].
         */
        fun applyDieCut(cutoutBitmap: Bitmap, enabled: Boolean): Bitmap {
            return if (enabled) {
                StickerDieCutStroker.applyDieCut(cutoutBitmap)
            } else {
                cutoutBitmap
            }
        }
    }
