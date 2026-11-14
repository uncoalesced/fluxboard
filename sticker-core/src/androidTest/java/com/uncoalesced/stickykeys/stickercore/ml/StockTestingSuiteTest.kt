// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

private const val TAG = "StockTesting"

@RunWith(AndroidJUnit4::class)
class StockTestingSuiteTest {

    @Test
    fun testAllStockImagesThroughPipeline() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val dataDir = File("/data/local/tmp/stock-testing")
            val sdDir = File("/sdcard/Pictures/stock-testing")
            val stockDir = if (dataDir.exists() && dataDir.listFiles()?.isNotEmpty() == true) {
                dataDir
            } else {
                sdDir
            }
            val outDir = File(context.cacheDir, "stock-testing-results").apply {
                if (!exists()) mkdirs()
            }

            assertTrue("Stock testing directory must exist on device", stockDir.exists())
            val imageFiles =
                stockDir.listFiles { f ->
                    val n = f.name.lowercase()
                    val isImage =
                        n.endsWith(".jpeg") ||
                            n.endsWith(".jpg") ||
                            n.endsWith(".webp") ||
                            n.endsWith(".png")
                    f.isFile && isImage
                }?.sortedBy { it.name } ?: emptyList()

            assertTrue(
                "Must find stock testing images in ${stockDir.absolutePath}",
                imageFiles.isNotEmpty(),
            )

            Log.i(TAG, "=========================================================")
            Log.i(TAG, "  STARTING STOCK TESTING PASS: ${imageFiles.size} IMAGES")
            Log.i(TAG, "=========================================================")

            val pipeline = StickerSegmentationPipeline(context)

            for ((index, file) in imageFiles.withIndex()) {
                Log.i(TAG, "[${index + 1}/${imageFiles.size}] Processing: ${file.name}")
                val srcBitmap = BitmapFactory.decodeFile(file.absolutePath)
                assertNotNull("Failed to decode ${file.name}", srcBitmap)

                val startTime = System.currentTimeMillis()
                val result = pipeline.processImage(srcBitmap)
                val segDuration = System.currentTimeMillis() - startTime

                val cutout = result.cutoutBitmap
                val bounds = result.bounds
                Log.i(
                    TAG,
                    "  -> Cutout in ${segDuration}ms | bounds: $bounds | " +
                        "${cutout.width}x${cutout.height}",
                )

                val dieCutStart = System.currentTimeMillis()
                val dieCut = pipeline.applyDieCut(cutout, enabled = true)
                val dieCutDuration = System.currentTimeMillis() - dieCutStart
                Log.i(
                    TAG,
                    "  -> Die-Cut in ${dieCutDuration}ms | " +
                        "${dieCut.width}x${dieCut.height}",
                )

                val baseName = file.nameWithoutExtension.replace(" ", "_")

                // Save transparent cutout
                val cutoutFile = File(outDir, "${baseName}_cutout.png")
                FileOutputStream(cutoutFile).use { out ->
                    cutout.compress(Bitmap.CompressFormat.PNG, 100, out)
                }

                // Save die-cut sticker
                val dieCutFile = File(outDir, "${baseName}_diecut.png")
                FileOutputStream(dieCutFile).use { out ->
                    dieCut.compress(Bitmap.CompressFormat.PNG, 100, out)
                }

                Log.i(TAG, "  -> Saved: ${cutoutFile.name} & ${dieCutFile.name}")

                srcBitmap.recycle()
                cutout.recycle()
                dieCut.recycle()
            }

            Log.i(TAG, "=========================================================")
            Log.i(TAG, "  ALL ${imageFiles.size} STOCK IMAGES PROCESSED SUCCESSFULLY")
            Log.i(TAG, "  Output Directory: ${outDir.absolutePath}")
            Log.i(TAG, "=========================================================")
        }
    }
}
