// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.res.AssetManager

enum class ChipClass {
    CLASS_A,
    CLASS_B,
    CLASS_C,
    CLASS_D,
}

enum class VoiceModelArchitecture {
    TINYASR,
}

enum class VoiceQualityPreference(
    val prefValue: String,
    val label: String,
) {
    AUTO("auto", "Auto (Recommended for this device)"),
    TINYASR("tinyasr", "TinyASR (Streaming + Second-Pass)"),
    ;

    companion object {
        fun fromPref(value: String?): VoiceQualityPreference =
            entries.firstOrNull { it.prefValue == value } ?: AUTO
    }
}

data class ModelFileSpec(
    val localName: String,
    val releaseAssetName: String,
    val sizeBytes: Long,
    val sha256: String,
    val compressedSizeBytes: Long? = null,
    val compressedSha256: String? = null,
    val downloadUrl: String? = null,
    val fallbackUrl: String? = null,
)

data class VoiceModelSpec(
    val id: String,
    val displayName: String,
    val tier: ChipClass,
    val architecture: VoiceModelArchitecture,
    val languageTag: String,
    val diskBytes: Long,
    val estimatedRuntimeRamMb: Int,
    val supportsDialects: Set<String>,
    val license: String,
    val deviceVerified: Boolean,
    val files: List<ModelFileSpec>,
    val supportedLanguages: List<String> = listOf(languageTag),
    val hasEou: Boolean = false,
)

data class VoiceModelManifest(
    val schemaVersion: Int,
    val baseUrl: String,
    val models: List<VoiceModelSpec>,
    val tinyAsrManifest: TinyAsrManifest? = null,
) {
    fun findModel(id: String): VoiceModelSpec? =
        models.firstOrNull { it.id == id }
            ?: tinyAsrManifest?.findPackById(id)?.let { tinyAsrManifest.toVoiceModelSpec(it) }

    fun assetUrlFor(file: ModelFileSpec): String {
        val explicit = file.downloadUrl
        if (!explicit.isNullOrBlank()) {
            val allowed =
                explicit.startsWith(TinyAsrManifest.ALLOWED_TINYASR_BASE_URL) ||
                    explicit.startsWith(TinyAsrManifest.ALLOWED_TINYASR_FALLBACK_BASE_URL)
            val isSafeUrl =
                allowed &&
                    !explicit.contains("..") &&
                    !explicit.contains('?') &&
                    !explicit.contains('#')
            require(isSafeUrl) {
                "Disallowed model download URL: $explicit"
            }
            return explicit
        }
        val base = if (baseUrl.endsWith('/')) baseUrl else "$baseUrl/"
        require(
            base == TinyAsrManifest.ALLOWED_TINYASR_BASE_URL ||
                base == TinyAsrManifest.ALLOWED_TINYASR_FALLBACK_BASE_URL,
        ) {
            "Disallowed model download base URL: $base"
        }
        require(!file.releaseAssetName.contains('/') && !file.releaseAssetName.contains("..")) {
            "Invalid asset filename: ${file.releaseAssetName}"
        }
        return "$base${file.releaseAssetName}"
    }

    companion object {
        const val MODEL_ID_TINYASR_EN = TinyAsrManifest.DEFAULT_PACK_ID

        val TIER_DESCENDING_ORDER =
            listOf(
                MODEL_ID_TINYASR_EN,
            )
    }
}

data class InstalledModelRecord(
    val modelId: String,
    val installedAtEpochMs: Long,
    val totalBytes: Long,
    val fileSizes: Map<String, Long>,
    val fileMtimes: Map<String, Long>,
)

data class HardwareVoiceAssessment(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val ramBracketLabel: String,
    val cpuCores: Int,
    val maxCoreClockKhz: Int,
    val hasArmv82DotProd: Boolean,
    val hasI8mm: Boolean,
    val socModel: String,
    val abi: String,
    val initialClass: ChipClass,
    val recommendedModelId: String,
    val notes: String,
)

sealed interface VoiceSessionState {
    data object Idle : VoiceSessionState

    data object PermissionRequired : VoiceSessionState

    data class ModelMissing(
        val recommendedModelId: String,
    ) : VoiceSessionState

    data class DownloadingRequired(
        val modelId: String,
        val progressPercent: Int,
    ) : VoiceSessionState

    data class Listening(
        val rmsLevel: Float,
        val partialText: String,
        val activeModelId: String,
    ) : VoiceSessionState

    data class Processing(
        val activeModelId: String,
    ) : VoiceSessionState

    data class Error(
        val message: String,
    ) : VoiceSessionState
}

object VoiceManifestLoader {
    fun loadFromAssets(
        assets: AssetManager,
        supportedUiLanguages: Set<String> = TinyAsrManifest.DEFAULT_UI_LANGUAGES,
    ): VoiceModelManifest {
        val tinyAsr = TinyAsrManifestLoader.loadFromAssets(assets)
        val tinyAsrModels =
            tinyAsr.uiVisiblePacks(supportedUiLanguages).map { tinyAsr.toVoiceModelSpec(it) }
        return VoiceModelManifest(
            schemaVersion = tinyAsr.schemaVersion,
            baseUrl = TinyAsrManifest.ALLOWED_TINYASR_BASE_URL,
            models = tinyAsrModels,
            tinyAsrManifest = tinyAsr,
        )
    }
}
