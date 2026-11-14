// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.ml

import android.graphics.Bitmap

/**
 * Result of on-device image segmentation.
 *
 * @property mask 8-bit grayscale alpha confidence mask matching input dimensions.
 * @property latencyMs Time taken for neural network inference in milliseconds.
 * @property memoryDeltaMb Estimated memory change during inference.
 */
data class SegmentationResult(
    val mask: Bitmap,
    val latencyMs: Long,
    val memoryDeltaMb: Float,
)

/**
 * Common contract for on-device salient object segmentation engines.
 */
interface SegmentationEngine : AutoCloseable {
    val modelName: String
    val inputDimension: Int

    /** Loads and prepares the model session. */
    suspend fun initialize()

    /**
     * Executes salient object segmentation on [bitmap].
     * Returns a [SegmentationResult] containing the alpha mask and benchmark telemetry.
     */
    suspend fun segment(bitmap: Bitmap): SegmentationResult
}
