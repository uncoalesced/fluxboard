// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.segmentation

import kotlinx.coroutines.flow.StateFlow

enum class SegmentationTier(
    val displayLabel: String,
    val qualityBadge: String,
) {
    FAST("Fast", "Quick CPU"),
    BALANCED("Balanced", "Crisp edges"),
    STUDIO("Studio", "Pro detail"),
    ;

    companion object {
        fun fromStored(value: String?): SegmentationTier =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: FAST
    }
}

enum class SegmentationArchitecture {
    U2NETP,
    ISNET,
    BIREFNET_LITE,
}

data class SegmentationFileSpec(
    val localName: String,
    val releaseAssetName: String,
    val sizeBytes: Long,
    val sha256: String,
)

data class SegmentationTensorSpec(
    val inputName: String,
    val inputShape: List<Int>,
    val inputWidth: Int,
    val inputHeight: Int,
    val inputLayout: String,
    val inputDtype: String,
    val colorOrder: String,
    val rescaleFactor: Float,
    val mean: FloatArray,
    val std: FloatArray,
    val outputName: String,
    val outputShape: List<Int>,
    val outputDtype: String,
    val applySigmoid: Boolean,
    val minMaxNormalize: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SegmentationTensorSpec) return false
        return inputName == other.inputName &&
            inputShape == other.inputShape &&
            inputWidth == other.inputWidth &&
            inputHeight == other.inputHeight &&
            inputLayout == other.inputLayout &&
            inputDtype == other.inputDtype &&
            colorOrder == other.colorOrder &&
            rescaleFactor == other.rescaleFactor &&
            mean.contentEquals(other.mean) &&
            std.contentEquals(other.std) &&
            outputName == other.outputName &&
            outputShape == other.outputShape &&
            outputDtype == other.outputDtype &&
            applySigmoid == other.applySigmoid &&
            minMaxNormalize == other.minMaxNormalize
    }

    override fun hashCode(): Int {
        var result = inputName.hashCode()
        result = 31 * result + inputShape.hashCode()
        result = 31 * result + inputWidth
        result = 31 * result + inputHeight
        result = 31 * result + inputLayout.hashCode()
        result = 31 * result + inputDtype.hashCode()
        result = 31 * result + colorOrder.hashCode()
        result = 31 * result + rescaleFactor.hashCode()
        result = 31 * result + mean.contentHashCode()
        result = 31 * result + std.contentHashCode()
        result = 31 * result + outputName.hashCode()
        result = 31 * result + outputShape.hashCode()
        result = 31 * result + outputDtype.hashCode()
        result = 31 * result + applySigmoid.hashCode()
        result = 31 * result + minMaxNormalize.hashCode()
        return result
    }
}

data class SegmentationModelSpec(
    val id: String,
    val displayName: String,
    val tier: SegmentationTier,
    val chipClass: String,
    val architecture: SegmentationArchitecture,
    val diskBytes: Long,
    val estimatedRuntimeRamMb: Int,
    val license: String,
    val copyrightNotice: String,
    val sourceUrl: String,
    val deviceVerified: Boolean,
    val tensor: SegmentationTensorSpec,
    val files: List<SegmentationFileSpec>,
)

data class SegmentationManifest(
    val schemaVersion: Int,
    val baseUrl: String,
    val models: List<SegmentationModelSpec>,
) {
    fun findModel(id: String): SegmentationModelSpec? = models.firstOrNull { it.id == id }

    fun findByTier(tier: SegmentationTier): SegmentationModelSpec? =
        models.firstOrNull { it.tier == tier }

    fun assetUrlFor(file: SegmentationFileSpec): String {
        val base = if (baseUrl.endsWith('/')) baseUrl else "$baseUrl/"
        require(base == ALLOWED_MODELS_BASE_URL) {
            "Disallowed segmentation download base URL: $base"
        }
        require(!file.releaseAssetName.contains('/') && !file.releaseAssetName.contains("..")) {
            "Invalid asset filename: ${file.releaseAssetName}"
        }
        return "$base${file.releaseAssetName}"
    }

    companion object {
        const val ALLOWED_MODELS_BASE_URL =
            "https://github.com/uncoalesced/fluxboard/releases/download/sticker-models-v1/"
    }
}

data class InstalledSegmentationRecord(
    val modelId: String,
    val installedAtEpochMs: Long,
    val totalBytes: Long,
    val fileSizes: Map<String, Long>,
    val fileMtimes: Map<String, Long>,
)

data class SegmentationDownloadProgress(
    val modelId: String,
    val isRunning: Boolean,
    val progressPercent: Int,
    val errorMessage: String? = null,
)

interface SegmentationDownloadBridge {
    fun enqueueDownload(
        modelId: String,
        allowMetered: Boolean = false,
    )

    fun cancelDownload(modelId: String)

    fun observeDownload(modelId: String): StateFlow<SegmentationDownloadProgress>
}

fun formatModelSizeMb(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb < 10.0) {
        "%.1f MB".format(mb)
    } else {
        "%.0f MB".format(mb)
    }
}
