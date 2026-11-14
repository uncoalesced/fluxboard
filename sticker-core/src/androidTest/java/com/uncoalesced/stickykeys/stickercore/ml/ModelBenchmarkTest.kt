// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

private const val TAG = "ModelBenchmark"

@RunWith(AndroidJUnit4::class)
class ModelBenchmarkTest {

    private fun resolveModelPath(filename: String): String {
        val tmpPath = "/data/local/tmp/fluxboard_benchmark/$filename"
        if (File(tmpPath).exists()) return tmpPath
        return "/sdcard/fluxboard_benchmark/$filename"
    }

    @Test
    fun benchmark_both_models_on_device() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val rmbgPath = resolveModelPath("rmbg14_fp16.onnx")
        val u2netPath = resolveModelPath("u2net_fp16.onnx")

        val rmbgFile = File(rmbgPath)
        val u2netFile = File(u2netPath)

        assertTrue("RMBG model must exist on device at $rmbgPath", rmbgFile.exists())
        assertTrue("U2Net model must exist on device at $u2netPath", u2netFile.exists())

        // Create a 1024x1024 synthetic benchmark image with realistic high-contrast foreground
        val testBitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(testBitmap)
        // Background: colorful gradient/noise
        val bgPaint = Paint().apply { color = Color.rgb(200, 220, 240) }
        canvas.drawRect(0f, 0f, 1024f, 1024f, bgPaint)
        // Foreground subject: distinct circle with complex interior details
        val fgPaint = Paint().apply { color = Color.rgb(220, 40, 60); isAntiAlias = true }
        canvas.drawCircle(512f, 512f, 300f, fgPaint)
        val detailPaint = Paint().apply { color = Color.YELLOW; isAntiAlias = true }
        canvas.drawCircle(512f, 400f, 80f, detailPaint)
        canvas.drawCircle(400f, 600f, 70f, detailPaint)
        canvas.drawCircle(624f, 600f, 70f, detailPaint)

        Log.i(TAG, "=========================================================")
        Log.i(TAG, "  STARTING FLUXBOARD ON-DEVICE FP16 BENCHMARK RIG")
        Log.i(TAG, "  Device: LineageOS (Redmi Note 11) - Test Bitmap: 1024x1024")
        Log.i(TAG, "=========================================================")

        // --- Benchmark Candidate A: RMBG-1.4 FP16 ---
        Log.i(TAG, "--- Benchmarking RMBG-1.4 FP16 ---")
        val rmbgEngine = RmbgSegmentationEngine(rmbgPath)
        val rmbgInitStart = System.currentTimeMillis()
        rmbgEngine.initialize()
        val rmbgInitDuration = System.currentTimeMillis() - rmbgInitStart
        Log.i(TAG, "RMBG-1.4 Initialization Latency: ${rmbgInitDuration}ms")

        // Cold run
        val rmbgCold = rmbgEngine.segment(testBitmap)
        Log.i(TAG, "RMBG-1.4 Cold Run Latency: ${rmbgCold.latencyMs}ms | Memory: ${rmbgCold.memoryDeltaMb}MB")

        // Warm runs (3 iterations)
        val rmbgWarmLatencies = mutableListOf<Long>()
        var rmbgLastResult = rmbgCold
        for (i in 1..3) {
            val res = rmbgEngine.segment(testBitmap)
            rmbgWarmLatencies.add(res.latencyMs)
            rmbgLastResult = res
            Log.i(TAG, "RMBG-1.4 Warm Run #$i Latency: ${res.latencyMs}ms | Memory: ${res.memoryDeltaMb}MB")
        }
        val rmbgAvgWarm = rmbgWarmLatencies.average()
        Log.i(TAG, "RMBG-1.4 Average Warm Latency: ${"%.1f".format(rmbgAvgWarm)}ms")

        // Save RMBG output mask
        saveBitmap(context, rmbgLastResult.mask, "output_rmbg.png")
        rmbgEngine.close()

        // --- Benchmark Candidate B: U2Net FP16 ---
        Log.i(TAG, "--- Benchmarking U²-Net FP16 ---")
        val u2netEngine = U2NetSegmentationEngine(u2netPath)
        val u2netInitStart = System.currentTimeMillis()
        u2netEngine.initialize()
        val u2netInitDuration = System.currentTimeMillis() - u2netInitStart
        Log.i(TAG, "U²-Net Initialization Latency: ${u2netInitDuration}ms")

        // Cold run
        val u2netCold = u2netEngine.segment(testBitmap)
        Log.i(TAG, "U²-Net Cold Run Latency: ${u2netCold.latencyMs}ms | Memory: ${u2netCold.memoryDeltaMb}MB")

        // Warm runs (3 iterations)
        val u2netWarmLatencies = mutableListOf<Long>()
        var u2netLastResult = u2netCold
        for (i in 1..3) {
            val res = u2netEngine.segment(testBitmap)
            u2netWarmLatencies.add(res.latencyMs)
            u2netLastResult = res
            Log.i(TAG, "U²-Net Warm Run #$i Latency: ${res.latencyMs}ms | Memory: ${res.memoryDeltaMb}MB")
        }
        val u2netAvgWarm = u2netWarmLatencies.average()
        Log.i(TAG, "U²-Net Average Warm Latency: ${"%.1f".format(u2netAvgWarm)}ms")

        // Save U2Net output mask
        saveBitmap(context, u2netLastResult.mask, "output_u2net.png")
        u2netEngine.close()

        testBitmap.recycle()

        Log.i(TAG, "=========================================================")
        Log.i(TAG, "  FINAL COMPARATIVE BENCHMARK SUMMARY")
        Log.i(TAG, "  RMBG-1.4 (FP16): Init=${rmbgInitDuration}ms | Cold=${rmbgCold.latencyMs}ms | WarmAvg=${"%.1f".format(rmbgAvgWarm)}ms")
        Log.i(TAG, "  U²-Net   (FP16): Init=${u2netInitDuration}ms | Cold=${u2netCold.latencyMs}ms | WarmAvg=${"%.1f".format(u2netAvgWarm)}ms")
        Log.i(TAG, "=========================================================")

        assertNotNull(rmbgLastResult.mask)
        assertNotNull(u2netLastResult.mask)
    }

    private fun saveBitmap(context: Context, bitmap: Bitmap, filename: String) {
        try {
            val file = File(context.cacheDir, filename)
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            Log.i(TAG, "Saved benchmark mask output to: " + file.absolutePath)
            // Also attempt to copy to /data/local/tmp/fluxboard_benchmark/
            try {
                val dest = File("/data/local/tmp/fluxboard_benchmark/$filename")
                file.copyTo(dest, overwrite = true)
            } catch (_: Exception) {}
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save mask output", e)
        }
    }
}
