// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.res.AssetManager
import org.json.JSONObject
import java.io.InputStream

enum class ChipClass {
    CLASS_A,
    CLASS_B,
    CLASS_C,
    CLASS_D,
}

enum class VoiceModelArchitecture {
    TINYASR,
    MOONSHINE_V2,
    TRANSDUCER,
}

enum class VoiceQualityPreference(
    val prefValue: String,
    val label: String,
) {
    AUTO("auto", "Auto (Recommended for this device)"),
    TINYASR("tinyasr", "TinyASR (Streaming + Second-Pass)"),
    TINY("tiny", "Fastest (Moonshine Tiny EN)"),
    BASE("base", "Balanced (Moonshine Base EN)"),
    PARAKEET_110M("parakeet_110m", "Mid-Tier + Hotwords (Parakeet TDT 110M)"),
    PARAKEET_REDUX("parakeet_redux", "High Accuracy (Parakeet TDT 0.6B Redux)"),
    PARAKEET("parakeet", "Best Accuracy (Parakeet TDT 0.6B v2)"),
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

data class VoiceVadSpec(
    val id: String,
    val assetPath: String,
    val sizeBytes: Long,
    val sha256: String,
    val license: String,
)

data class VoiceModelManifest(
    val schemaVersion: Int,
    val baseUrl: String,
    val vad: VoiceVadSpec,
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
                explicit.startsWith(ALLOWED_MODELS_BASE_URL) ||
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
        require(base == ALLOWED_MODELS_BASE_URL) {
            "Disallowed model download base URL: $base"
        }
        require(!file.releaseAssetName.contains('/') && !file.releaseAssetName.contains("..")) {
            "Invalid asset filename: ${file.releaseAssetName}"
        }
        return "$base${file.releaseAssetName}"
    }

    companion object {
        const val ALLOWED_MODELS_BASE_URL =
            "https://github.com/uncoalesced/fluxboard/releases/download/models-v1/"

        const val MODEL_ID_TINYASR_EN = TinyAsrManifest.DEFAULT_PACK_ID
        const val MODEL_ID_TINY = "moonshine-tiny-en"
        const val MODEL_ID_BASE = "moonshine-base-en"
        const val MODEL_ID_PARAKEET_110M = "parakeet-tdt-110m-en-int8"
        const val MODEL_ID_PARAKEET_REDUX = "parakeet-tdt-0.6b-redux-int8"
        const val MODEL_ID_PARAKEET = "parakeet-tdt-0.6b-v2-int8"

        val TIER_DESCENDING_ORDER =
            listOf(
                MODEL_ID_PARAKEET,
                MODEL_ID_PARAKEET_REDUX,
                MODEL_ID_PARAKEET_110M,
                MODEL_ID_BASE,
                MODEL_ID_TINY,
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
    val parakeetEligible: Boolean,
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
    private const val MANIFEST_ASSET_PATH = "voice/model_manifest.json"

    fun loadFromAssets(
        assets: AssetManager,
        supportedUiLanguages: Set<String> = TinyAsrManifest.DEFAULT_UI_LANGUAGES,
    ): VoiceModelManifest {
        val legacy = assets.open(MANIFEST_ASSET_PATH).use(::parse)
        val tinyAsr =
            runCatching { TinyAsrManifestLoader.loadFromAssets(assets) }.getOrNull()
                ?: return legacy
        val tinyAsrModels =
            tinyAsr.uiVisiblePacks(supportedUiLanguages).map { tinyAsr.toVoiceModelSpec(it) }
        return legacy.copy(
            models = tinyAsrModels + legacy.models,
            tinyAsrManifest = tinyAsr,
        )
    }

    fun parse(input: InputStream): VoiceModelManifest {
        val text = input.bufferedReader(Charsets.UTF_8).readText()
        return parse(text)
    }

    fun parse(jsonText: String): VoiceModelManifest {
        val root = JSONObject(jsonText)
        val schemaVersion = root.getInt("schemaVersion")
        val baseUrl = root.getString("baseUrl")
        require(baseUrl == VoiceModelManifest.ALLOWED_MODELS_BASE_URL) {
            "Manifest baseUrl must match pinned models-v1 URL: $baseUrl"
        }

        val vadObj = root.getJSONObject("vad")
        val vad =
            VoiceVadSpec(
                id = vadObj.getString("id"),
                assetPath = vadObj.getString("assetPath"),
                sizeBytes = vadObj.getLong("sizeBytes"),
                sha256 = vadObj.getString("sha256"),
                license = vadObj.getString("license"),
            )

        val modelsArr = root.getJSONArray("models")
        val models =
            buildList(modelsArr.length()) {
                for (i in 0 until modelsArr.length()) {
                    val obj = modelsArr.getJSONObject(i)
                    val dialectsArr = obj.getJSONArray("supportsDialects")
                    val dialects =
                        buildSet {
                            for (j in 0 until dialectsArr.length()) {
                                add(dialectsArr.getString(j))
                            }
                        }
                    val filesArr = obj.getJSONArray("files")
                    val files =
                        buildList(filesArr.length()) {
                            for (k in 0 until filesArr.length()) {
                                val f = filesArr.getJSONObject(k)
                                add(
                                    ModelFileSpec(
                                        localName = f.getString("localName"),
                                        releaseAssetName = f.getString("releaseAssetName"),
                                        sizeBytes = f.getLong("sizeBytes"),
                                        sha256 = f.getString("sha256"),
                                    ),
                                )
                            }
                        }
                    add(
                        VoiceModelSpec(
                            id = obj.getString("id"),
                            displayName = obj.getString("displayName"),
                            tier = ChipClass.valueOf(obj.getString("tier")),
                            architecture =
                                VoiceModelArchitecture.valueOf(
                                    obj.getString("architecture"),
                                ),
                            languageTag = obj.getString("languageTag"),
                            diskBytes = obj.getLong("diskBytes"),
                            estimatedRuntimeRamMb = obj.getInt("estimatedRuntimeRamMb"),
                            supportsDialects = dialects,
                            license = obj.getString("license"),
                            deviceVerified = obj.optBoolean("deviceVerified", false),
                            files = files,
                        ),
                    )
                }
            }

        return VoiceModelManifest(
            schemaVersion = schemaVersion,
            baseUrl = baseUrl,
            vad = vad,
            models = models,
        )
    }
}
