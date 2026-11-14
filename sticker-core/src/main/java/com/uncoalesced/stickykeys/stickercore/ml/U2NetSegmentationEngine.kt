// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.ml

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Half
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * On-device background removal engine using U²-Net Full FP16 ONNX model.
 *
 * @param modelPath Path on disk to the U²-Net ONNX model file.
 */
class U2NetSegmentationEngine(
    private val modelPath: String,
) : SegmentationEngine {

    override val modelName: String = "U2Net-FP16"
    override val inputDimension: Int = 320

    private var ortEnv: OrtEnvironment? = null
    private var ortSession: OrtSession? = null

    override suspend fun initialize() = withContext(Dispatchers.IO) {
        if (ortSession != null) return@withContext

        val env = OrtEnvironment.getEnvironment()
        ortEnv = env

        val sessionOptions = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(4)
            try {
                addNnapi()
            } catch (_: Exception) {
                // Fall back to CPU/XNNPACK if NNAPI is unavailable
            }
        }

        ortSession = env.createSession(modelPath, sessionOptions)
    }

    override suspend fun segment(bitmap: Bitmap): SegmentationResult = withContext(Dispatchers.Default) {
        val session = checkNotNull(ortSession) { "U2Net model session is not initialized" }
        val env = checkNotNull(ortEnv) { "OrtEnvironment is not initialized" }

        val startMemory = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
        val startTime = System.nanoTime()

        val srcW = bitmap.width
        val srcH = bitmap.height

        // 1. Preprocess: Aspect-ratio preserving letterbox into 320x320 with ImageNet mean padding
        val scale = min(inputDimension.toFloat() / srcW, inputDimension.toFloat() / srcH)
        val scaledW = (srcW * scale).toInt().coerceIn(1, inputDimension)
        val scaledH = (srcH * scale).toInt().coerceIn(1, inputDimension)
        val padX = (inputDimension - scaledW) / 2
        val padY = (inputDimension - scaledH) / 2

        val letterboxBitmap = Bitmap.createBitmap(inputDimension, inputDimension, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(letterboxBitmap)
        // ImageNet mean: (124, 116, 104) corresponding to (0.485, 0.456, 0.406) * 255
        canvas.drawColor(Color.rgb(124, 116, 104))

        val scaledSubject = if (srcW == scaledW && srcH == scaledH) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, scaledW, scaledH, true)
        }
        canvas.drawBitmap(scaledSubject, padX.toFloat(), padY.toFloat(), null)
        if (scaledSubject !== bitmap) {
            scaledSubject.recycle()
        }

        // 2. Prepare CHW ShortBuffer (FP16 using ImageNet mean/std)
        val pixelCount = inputDimension * inputDimension
        val byteBuffer = ByteBuffer.allocateDirect(1 * 3 * pixelCount * 2)
            .order(ByteOrder.nativeOrder())
        val buffer = byteBuffer.asShortBuffer()

        val pixels = IntArray(pixelCount)
        letterboxBitmap.getPixels(pixels, 0, inputDimension, 0, 0, inputDimension, inputDimension)
        letterboxBitmap.recycle()

        // R plane: (val / 255.0 - 0.485) / 0.229
        for (i in 0 until pixelCount) {
            val r = ((pixels[i] shr 16) and 0xFF) / 255.0f
            val normR = (r - 0.485f) / 0.229f
            buffer.put(Half.toHalf(normR))
        }
        // G plane: (val / 255.0 - 0.456) / 0.224
        for (i in 0 until pixelCount) {
            val g = ((pixels[i] shr 8) and 0xFF) / 255.0f
            val normG = (g - 0.456f) / 0.224f
            buffer.put(Half.toHalf(normG))
        }
        // B plane: (val / 255.0 - 0.406) / 0.225
        for (i in 0 until pixelCount) {
            val b = (pixels[i] and 0xFF) / 255.0f
            val normB = (b - 0.406f) / 0.225f
            buffer.put(Half.toHalf(normB))
        }
        byteBuffer.rewind()

        // 3. Create input tensor [1, 3, 320, 320] as FLOAT16
        val shape = longArrayOf(1, 3, inputDimension.toLong(), inputDimension.toLong())
        val inputTensor = OnnxTensor.createTensor(env, byteBuffer, shape, OnnxJavaType.FLOAT16)

        // 4. Run inference
        val outputs = session.run(mapOf("input.1" to inputTensor))
        val outputTensor = outputs[0] as OnnxTensor

        // Output shape is [1, 1, 320, 320] FLOAT16
        val outputShortBuffer = outputTensor.byteBuffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        outputShortBuffer.rewind()

        val fullGrid = FloatArray(pixelCount)
        for (i in 0 until pixelCount) {
            fullGrid[i] = Half.toFloat(outputShortBuffer.get())
        }

        // Min and max calculated across the valid subject region to preserve dynamic range
        var minVal = Float.MAX_VALUE
        var maxVal = Float.MIN_VALUE
        for (y in padY until (padY + scaledH)) {
            val rowOffset = y * inputDimension
            for (x in padX until (padX + scaledW)) {
                val f = fullGrid[rowOffset + x]
                if (f < minVal) minVal = f
                if (f > maxVal) maxVal = f
            }
        }

        val range = if (maxVal - minVal > 1e-6f) maxVal - minVal else 1f

        // 5. Build unpadded alpha mask bitmap [scaledW x scaledH]
        val subjectPixelCount = scaledW * scaledH
        val maskPixels = IntArray(subjectPixelCount)
        var maskIdx = 0
        for (y in padY until (padY + scaledH)) {
            val rowOffset = y * inputDimension
            for (x in padX until (padX + scaledW)) {
                val f = fullGrid[rowOffset + x]
                val normalized = ((f - minVal) / range).coerceIn(0.0f, 1.0f)
                val alpha = (normalized * 255f).toInt()
                maskPixels[maskIdx++] = Color.argb(255, alpha, alpha, alpha)
            }
        }

        val maskBitmap = Bitmap.createBitmap(scaledW, scaledH, Bitmap.Config.ARGB_8888)
        maskBitmap.setPixels(maskPixels, 0, scaledW, 0, 0, scaledW, scaledH)

        inputTensor.close()
        outputs.close()

        val latencyMs = (System.nanoTime() - startTime) / 1_000_000L
        val endMemory = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
        val memoryDeltaMb = max(0f, (endMemory - startMemory).toFloat() / (1024f * 1024f))

        SegmentationResult(
            mask = maskBitmap,
            latencyMs = latencyMs,
            memoryDeltaMb = memoryDeltaMb,
        )
    }

    override fun close() {
        ortSession?.close()
        ortSession = null
        ortEnv?.close()
        ortEnv = null
    }
}
