// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.res.AssetManager
import org.json.JSONObject
import java.io.InputStream
import java.util.Locale

data class TinyAsrVadAsset(
    val id: String,
    val filenameGz: String,
    val filenameRaw: String,
    val url: String,
    val license: String,
    val gzBytes: Long,
    val gzSha256: String,
    val rawBytes: Long,
    val rawSha256: String,
) {
    fun fallbackUrl(): String = "${TinyAsrManifest.ALLOWED_TINYASR_FALLBACK_BASE_URL}$filenameGz"
}

data class TinyAsrPackSpec(
    val id: String,
    val languages: List<String>,
    val hasEou: Boolean,
    val defaultEnabled: Boolean,
    val filenameGz: String,
    val filenameRaw: String,
    val url: String,
    val gzBytes: Long,
    val gzSha256: String,
    val rawBytes: Long,
    val rawSha256: String,
) {
    fun fallbackUrl(): String = "${TinyAsrManifest.ALLOWED_TINYASR_FALLBACK_BASE_URL}$filenameGz"

    fun supportsLanguage(langCode: String): Boolean {
        val normalized = normalizeLang(langCode) ?: return false
        return languages.any { candidate ->
            val cNorm = candidate.trim().lowercase(Locale.ROOT).replace('_', '-')
            cNorm == normalized || cNorm.substringBefore('-') == normalized
        }
    }

    companion object {
        internal fun normalizeLang(langCode: String): String? {
            val trimmed = langCode.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.any { it == ',' || it == ';' || it == ' ' || it == '|' || it == '+' }) {
                return null
            }
            return trimmed.lowercase(Locale.ROOT).replace('_', '-')
        }
    }
}

data class TinyAsrManifest(
    val schemaVersion: Int,
    val engine: String,
    val license: String,
    val releaseTag: String,
    val vad: TinyAsrVadAsset,
    val packs: List<TinyAsrPackSpec>,
) {
    fun findPackById(packId: String): TinyAsrPackSpec? = packs.firstOrNull { it.id == packId }

    fun findPackForLanguage(langCode: String): TinyAsrPackSpec? {
        val normalized = TinyAsrPackSpec.normalizeLang(langCode) ?: return null
        val matches = packs.filter { it.supportsLanguage(normalized) }
        return matches.firstOrNull { it.defaultEnabled } ?: matches.firstOrNull()
    }

    /**
     * Filters parsed packs for user-facing Settings UI. All 12 packs remain parsed and supported
     * in [packs] so enabling more languages later is a UI-only unlock.
     */
    fun uiVisiblePacks(
        supportedUiLanguages: Set<String> = DEFAULT_UI_LANGUAGES,
    ): List<TinyAsrPackSpec> {
        if (supportedUiLanguages.isEmpty()) return emptyList()
        val normalizedAllowed =
            supportedUiLanguages.mapNotNull { TinyAsrPackSpec.normalizeLang(it) }.toSet()
        // For each allowed UI language, pick the preferred pack (avoiding duplicate packs for "en").
        val seenIds = LinkedHashSet<String>()
        val result = ArrayList<TinyAsrPackSpec>()
        for (lang in normalizedAllowed) {
            val pack = findPackForLanguage(lang) ?: continue
            if (seenIds.add(pack.id)) {
                result.add(pack)
            }
        }
        return result
    }

    fun toVoiceModelSpec(pack: TinyAsrPackSpec): VoiceModelSpec {
        val primaryLang = pack.languages.firstOrNull() ?: DEFAULT_LANGUAGE_CODE
        val title =
            if (pack.id == DEFAULT_PACK_ID) {
                "TinyASR English (Streaming + Second-Pass)"
            } else {
                "TinyASR ${pack.languages.joinToString("/").uppercase(Locale.ROOT)} (Streaming)"
            }
        val dialects =
            if (pack.supportsLanguage("en")) {
                setOf(
                    "en-US",
                    "en-GB",
                    "en-CA",
                    "en-AU",
                    "en-IN",
                    "en-NZ",
                    "en-ZA",
                    "en-IE",
                    "en-SG",
                    "en-PH",
                )
            } else {
                pack.languages.toSet()
            }
        return VoiceModelSpec(
            id = pack.id,
            displayName = title,
            tier = ChipClass.CLASS_A,
            architecture = VoiceModelArchitecture.TINYASR,
            languageTag = primaryLang,
            diskBytes = pack.rawBytes + vad.rawBytes,
            estimatedRuntimeRamMb = 95,
            supportsDialects = dialects,
            license = license,
            deviceVerified = true,
            files =
                listOf(
                    ModelFileSpec(
                        localName = pack.filenameRaw,
                        releaseAssetName = pack.filenameGz,
                        sizeBytes = pack.rawBytes,
                        sha256 = pack.rawSha256,
                        compressedSizeBytes = pack.gzBytes,
                        compressedSha256 = pack.gzSha256,
                        downloadUrl = pack.url,
                        fallbackUrl = pack.fallbackUrl(),
                    ),
                ),
            supportedLanguages = pack.languages,
            hasEou = pack.hasEou,
        )
    }

    companion object {
        const val RELEASE_TAG = "models-tinyasr-v1"
        const val ALLOWED_TINYASR_BASE_URL =
            "https://github.com/uncoalesced/fluxboard/releases/download/models-tinyasr-v1/"
        const val ALLOWED_TINYASR_FALLBACK_BASE_URL =
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/"
        const val DEFAULT_PACK_ID = "en-ru-uk"
        const val DEFAULT_LANGUAGE_CODE = "en"
        val DEFAULT_UI_LANGUAGES: Set<String> = setOf("en")

        fun validateSingleLanguage(
            langCode: String,
            pack: TinyAsrPackSpec,
        ): Result<String> {
            val normalized =
                TinyAsrPackSpec.normalizeLang(langCode)
                    ?: return Result.failure(
                        IllegalArgumentException(
                            "Exactly one non-empty language code is required (got '$langCode')",
                        ),
                    )
            if (!pack.supportsLanguage(normalized)) {
                return Result.failure(
                    IllegalArgumentException(
                        "Language '$normalized' is not supported by pack '${pack.id}' " +
                            "(supported: ${pack.languages.joinToString(", ")})",
                    ),
                )
            }
            return Result.success(normalized)
        }
    }
}

object TinyAsrManifestLoader {
    const val MANIFEST_ASSET_PATH = "voice/tinyasr-manifest.json"

    fun loadFromAssets(assets: AssetManager): TinyAsrManifest =
        assets.open(MANIFEST_ASSET_PATH).use(::parse)

    fun parse(input: InputStream): TinyAsrManifest =
        parse(input.bufferedReader(Charsets.UTF_8).readText())

    fun parse(jsonText: String): TinyAsrManifest {
        val root = JSONObject(jsonText)
        val schemaVersion = root.getInt("schema_version")
        val engine = root.getString("engine")
        require(engine == "tinyasr") { "Unsupported TinyASR manifest engine: $engine" }
        val license = root.getString("license")
        val releaseTag = root.getString("release_tag")

        val vadObj = root.getJSONObject("vad")
        val vad =
            TinyAsrVadAsset(
                id = vadObj.getString("id"),
                filenameGz = vadObj.getString("filename_gz"),
                filenameRaw = vadObj.getString("filename_raw"),
                url = vadObj.getString("url"),
                license = vadObj.getString("license"),
                gzBytes = vadObj.getLong("gz_bytes"),
                gzSha256 = vadObj.getString("gz_sha256"),
                rawBytes = vadObj.getLong("raw_bytes"),
                rawSha256 = vadObj.getString("raw_sha256"),
            )
        validateTinyAsrUrl(vad.url)

        val packsArr = root.getJSONArray("packs")
        val packs =
            buildList(packsArr.length()) {
                for (i in 0 until packsArr.length()) {
                    val obj = packsArr.getJSONObject(i)
                    val langsArr = obj.getJSONArray("languages")
                    val langs =
                        buildList(langsArr.length()) {
                            for (j in 0 until langsArr.length()) {
                                add(langsArr.getString(j))
                            }
                        }
                    val url = obj.getString("url")
                    validateTinyAsrUrl(url)
                    add(
                        TinyAsrPackSpec(
                            id = obj.getString("id"),
                            languages = langs,
                            hasEou = obj.getBoolean("has_eou"),
                            defaultEnabled = obj.optBoolean("default_enabled", false),
                            filenameGz = obj.getString("filename_gz"),
                            filenameRaw = obj.getString("filename_raw"),
                            url = url,
                            gzBytes = obj.getLong("gz_bytes"),
                            gzSha256 = obj.getString("gz_sha256"),
                            rawBytes = obj.getLong("raw_bytes"),
                            rawSha256 = obj.getString("raw_sha256"),
                        ),
                    )
                }
            }

        return TinyAsrManifest(
            schemaVersion = schemaVersion,
            engine = engine,
            license = license,
            releaseTag = releaseTag,
            vad = vad,
            packs = packs,
        )
    }

    private fun validateTinyAsrUrl(url: String) {
        val allowedPrefix =
            url.startsWith(TinyAsrManifest.ALLOWED_TINYASR_BASE_URL) ||
                url.startsWith(TinyAsrManifest.ALLOWED_TINYASR_FALLBACK_BASE_URL)
        val ok =
            allowedPrefix &&
                !url.contains("..") &&
                !url.contains('?') &&
                !url.contains('#')
        require(ok) { "Disallowed TinyASR asset URL: $url" }
    }
}
