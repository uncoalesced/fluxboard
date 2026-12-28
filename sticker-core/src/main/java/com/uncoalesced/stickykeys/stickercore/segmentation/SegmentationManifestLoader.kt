// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.segmentation

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

object SegmentationManifestLoader {
    const val MANIFEST_ASSET_PATH = "segmentation_manifest.json"

    fun loadFromAssets(assets: AssetManager): SegmentationManifest =
        assets.open(MANIFEST_ASSET_PATH).use(::parse)

    fun parse(input: InputStream): SegmentationManifest =
        parse(input.bufferedReader(Charsets.UTF_8).readText())

    fun parse(jsonText: String): SegmentationManifest {
        val root = JSONObject(jsonText)
        val schemaVersion = root.getInt("schemaVersion")
        val baseUrl = root.getString("baseUrl")
        require(baseUrl == SegmentationManifest.ALLOWED_MODELS_BASE_URL) {
            "Manifest baseUrl must match pinned sticker-models-v1 URL: $baseUrl"
        }

        val modelsArr = root.getJSONArray("models")
        val models =
            buildList(modelsArr.length()) {
                for (i in 0 until modelsArr.length()) {
                    add(parseModel(modelsArr.getJSONObject(i)))
                }
            }

        return SegmentationManifest(
            schemaVersion = schemaVersion,
            baseUrl = baseUrl,
            models = models,
        )
    }

    private fun parseModel(obj: JSONObject): SegmentationModelSpec {
        val filesArr = obj.getJSONArray("files")
        val files =
            buildList(filesArr.length()) {
                for (i in 0 until filesArr.length()) {
                    val f = filesArr.getJSONObject(i)
                    add(
                        SegmentationFileSpec(
                            localName = f.getString("localName"),
                            releaseAssetName = f.getString("releaseAssetName"),
                            sizeBytes = f.getLong("sizeBytes"),
                            sha256 = f.getString("sha256"),
                        ),
                    )
                }
            }

        return SegmentationModelSpec(
            id = obj.getString("id"),
            displayName = obj.getString("displayName"),
            tier = SegmentationTier.valueOf(obj.getString("tier")),
            chipClass = obj.optString("chipClass", "CLASS_A"),
            architecture = SegmentationArchitecture.valueOf(obj.getString("architecture")),
            diskBytes = obj.getLong("diskBytes"),
            estimatedRuntimeRamMb = obj.getInt("estimatedRuntimeRamMb"),
            license = obj.getString("license"),
            copyrightNotice = obj.optString("copyrightNotice", ""),
            sourceUrl = obj.optString("sourceUrl", ""),
            deviceVerified = obj.optBoolean("deviceVerified", false),
            tensor = parseTensor(obj.getJSONObject("tensor")),
            files = files,
        )
    }

    private fun parseTensor(obj: JSONObject): SegmentationTensorSpec {
        val mean = parseFloatArray(obj.getJSONArray("mean"))
        val std = parseFloatArray(obj.getJSONArray("std"))
        require(mean.size == 3 && std.size == 3) {
            "Tensor mean and std must each have 3 channel values"
        }
        require(std.all { it != 0f }) {
            "Tensor std values must be non-zero"
        }
        return SegmentationTensorSpec(
            inputName = obj.getString("inputName"),
            inputShape = parseIntList(obj.getJSONArray("inputShape")),
            inputWidth = obj.getInt("inputWidth"),
            inputHeight = obj.getInt("inputHeight"),
            inputLayout = obj.optString("inputLayout", "NCHW"),
            inputDtype = obj.optString("inputDtype", "float32"),
            colorOrder = obj.optString("colorOrder", "RGB"),
            rescaleFactor = obj.getDouble("rescaleFactor").toFloat(),
            mean = mean,
            std = std,
            outputName = obj.getString("outputName"),
            outputShape = parseIntList(obj.getJSONArray("outputShape")),
            outputDtype = obj.optString("outputDtype", "float32"),
            applySigmoid = obj.getBoolean("applySigmoid"),
            minMaxNormalize = obj.optBoolean("minMaxNormalize"),
        )
    }

    private fun parseIntList(arr: JSONArray): List<Int> =
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                add(arr.getInt(i))
            }
        }

    private fun parseFloatArray(arr: JSONArray): FloatArray =
        FloatArray(arr.length()) { i -> arr.getDouble(i).toFloat() }
}
