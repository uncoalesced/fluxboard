// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.ml

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max

/**
 * On-device background removal engine using Bria AI's RMBG-1.4 FP16 ONNX model.
 *
 * @param modelPath Path on disk to the RMBG-1.4 ONNX model file.
 */
class RmbgSegmentationEngine(
    private val modelPath: String,
) : SegmentationEngine {

    override val modelName: String = "RMBG-1.4-FP16"
    override val inputDimension: Int = 1024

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
        val session = checkNotNull(ortSession) { "RMBG model session is not initialized" }
        val env = checkNotNull(ortEnv) { "OrtEnvironment is not initialized" }

        val startMemory = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
        val startTime = System.nanoTime()

        // 1. Preprocess: Resize bitmap to 1024x1024
        val scaledBitmap = if (bitmap.width == inputDimension && bitmap.height == inputDimension) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, inputDimension, inputDimension, true)
        }

        // 2. Prepare CHW FloatBuffer (normalized [0.0f, 1.0f])
        val pixelCount = inputDimension * inputDimension
        val buffer = ByteBuffer.allocateDirect(1 * 3 * pixelCount * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()

        val pixels = IntArray(pixelCount)
        scaledBitmap.getPixels(pixels, 0, inputDimension, 0, 0, inputDimension, inputDimension)

        // R plane
        for (i in 0 until pixelCount) {
            buffer.put(((pixels[i] shr 16) and 0xFF) / 255.0f)
        }
        // G plane
        for (i in 0 until pixelCount) {
            buffer.put(((pixels[i] shr 8) and 0xFF) / 255.0f)
        }
        // B plane
        for (i in 0 until pixelCount) {
            buffer.put((pixels[i] and 0xFF) / 255.0f)
        }
        buffer.rewind()

        if (scaledBitmap !== bitmap) {
            scaledBitmap.recycle()
        }

        // 3. Create input tensor [1, 3, 1024, 1024]
        val shape = longArrayOf(1, 3, inputDimension.toLong(), inputDimension.toLong())
        val inputTensor = OnnxTensor.createTensor(env, buffer, shape)

        // 4. Run inference
        val outputs = session.run(mapOf("input" to inputTensor))
        val outputTensor = outputs[0] as OnnxTensor

        // Output shape is [1, 1, 1024, 1024]
        val outputBuffer = outputTensor.floatBuffer
        outputBuffer.rewind()

        // 5. Build alpha mask bitmap [1024x1024]
        val maskPixels = IntArray(pixelCount)
        for (i in 0 until pixelCount) {
            val confidence = outputBuffer.get().coerceIn(0.0f, 1.0f)
            val alpha = (confidence * 255f).toInt()
            // Grayscale ARGB representation
            maskPixels[i] = Color.argb(255, alpha, alpha, alpha)
        }

        val maskBitmap = Bitmap.createBitmap(inputDimension, inputDimension, Bitmap.Config.ARGB_8888)
        maskBitmap.setPixels(maskPixels, 0, inputDimension, 0, 0, inputDimension, inputDimension)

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
