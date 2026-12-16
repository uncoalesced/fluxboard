// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.res.AssetManager
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomPersonalLexicon
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import java.io.InputStream
import java.util.Locale

/**
 * Applies fast (< 1 ms) local post-processing to speech-to-text transcripts:
 * 1. VarCon spelling conversion matching the active [EnglishVariant] (e.g. color -> colour).
 * 2. Read-only personal lexicon shield from [BloomPersonalLexicon] when not incognito/sensitive,
 *    preserving words the user has taught the keyboard.
 */
class VoicePersonalizer(
    private val varconMap: Map<String, VarconEntry>,
    private val lexicon: BloomPersonalLexicon? = null,
) {
    data class VarconEntry(
        val gb: String,
        val ca: String,
        val au: String,
    )

    fun personalize(
        rawTranscript: String,
        variant: EnglishVariant,
        isIncognitoOrSensitive: Boolean,
    ): VoicePersonalizationDecision {
        if (rawTranscript.isBlank()) {
            return VoicePersonalizationDecision(rawTranscript, emptyList())
        }
        val activeLexicon = if (isIncognitoOrSensitive) null else lexicon
        val applied = mutableListOf<String>()

        val result =
            WORD_REGEX.replace(rawTranscript) { match ->
                val token = match.value
                val lower = token.lowercase(Locale.ROOT)
                // Respect words the user explicitly typed into personal memory.
                if (activeLexicon != null && activeLexicon.hasWord(lower)) {
                    return@replace token
                }
                val entry = varconMap[lower] ?: return@replace token
                val targetLower =
                    when (variant) {
                        EnglishVariant.US -> lower
                        EnglishVariant.CA -> entry.ca
                        EnglishVariant.AU, EnglishVariant.NZ -> entry.au
                        EnglishVariant.GB,
                        EnglishVariant.IN,
                        EnglishVariant.ZA,
                        EnglishVariant.IE,
                        EnglishVariant.SG,
                        EnglishVariant.PH,
                        -> entry.gb
                    }
                if (targetLower == lower) return@replace token
                val rewritten = transferCasing(token, targetLower)
                applied.add("$token->$rewritten")
                rewritten
            }

        return VoicePersonalizationDecision(finalText = result, appliedChanges = applied)
    }

    private fun transferCasing(
        original: String,
        targetLower: String,
    ): String {
        if (original.all { it.isUpperCase() }) {
            return targetLower.uppercase(Locale.ROOT)
        }
        if (original.firstOrNull()?.isUpperCase() == true) {
            return targetLower.replaceFirstChar { it.uppercase(Locale.ROOT) }
        }
        return targetLower
    }

    companion object {
        private const val VARCON_ASSET_PATH = "voice/varcon_variants.txt"
        private val WORD_REGEX = Regex("[A-Za-z]+")

        fun fromAssets(
            assets: AssetManager,
            lexicon: BloomPersonalLexicon?,
        ): VoicePersonalizer {
            val map =
                runCatching {
                    assets.open(VARCON_ASSET_PATH).use(::parseVarconStream)
                }.getOrDefault(emptyMap())
            return VoicePersonalizer(map, lexicon)
        }

        fun parseVarconStream(input: InputStream): Map<String, VarconEntry> {
            val map = HashMap<String, VarconEntry>(16_384)
            input.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { raw ->
                    if (raw.isEmpty() || raw.startsWith('#')) return@forEach
                    val parts = raw.split('\t')
                    if (parts.size == 4) {
                        map[parts[0]] = VarconEntry(gb = parts[1], ca = parts[2], au = parts[3])
                    }
                }
            }
            return map
        }
    }
}
