// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.content.res.AssetManager
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomPersonalBigramCache
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomPersonalLexicon
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomPersonalTrigramCache
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomStyleProfile
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomSurfaceFormCache
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlin.math.abs

/**
 * Applies fast (< 5 ms) local Bloom v2 + dialect post-processing to speech-to-text transcripts:
 * 1. Learned surface forms, brand casing (`FluxBoard`), and expressive elongations (`okayyy`).
 * 2. Read-only personal lexicon shield from [BloomPersonalLexicon] when not incognito/sensitive.
 * 3. Bounded Damerau-Levenshtein-1 fuzzy snap & bigram/trigram context tie-breaking for personal words.
 * 4. VarCon spelling conversion matching the active [EnglishVariant] (e.g. color -> colour).
 */
class VoicePersonalizer(
    private val varconMap: Map<String, VarconEntry>,
    private val lexicon: BloomPersonalLexicon? = null,
    private val bigramCache: BloomPersonalBigramCache? = null,
    private val trigramCache: BloomPersonalTrigramCache? = null,
    private val surfaceForms: BloomSurfaceFormCache? = null,
    private val styleProfile: BloomStyleProfile? = null,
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
    ): String {
        if (rawTranscript.isBlank()) return rawTranscript
        val activeLexicon = if (isIncognitoOrSensitive) null else lexicon
        val activeSurfaces = if (isIncognitoOrSensitive) null else surfaceForms
        val activeBigrams = if (isIncognitoOrSensitive) null else bigramCache
        val activeTrigrams = if (isIncognitoOrSensitive) null else trigramCache

        var twoBack: String? = null
        var prevWord: String? = null

        return WORD_REGEX.replace(rawTranscript) { match ->
            val token = match.value
            val lower = token.lowercase(Locale.ROOT)
            val resolved =
                resolveToken(
                    token = token,
                    lower = lower,
                    variant = variant,
                    twoBack = twoBack,
                    prevWord = prevWord,
                    activeLexicon = activeLexicon,
                    activeSurfaces = activeSurfaces,
                    activeBigrams = activeBigrams,
                    activeTrigrams = activeTrigrams,
                )
            twoBack = prevWord
            prevWord = resolved.lowercase(Locale.ROOT)
            resolved
        }
    }

    private fun resolveToken(
        token: String,
        lower: String,
        variant: EnglishVariant,
        twoBack: String?,
        prevWord: String?,
        activeLexicon: BloomPersonalLexicon?,
        activeSurfaces: BloomSurfaceFormCache?,
        activeBigrams: BloomPersonalBigramCache?,
        activeTrigrams: BloomPersonalTrigramCache?,
    ): String {
        if (activeSurfaces != null) {
            val preferredSurface = activeSurfaces.preferredFormOf(lower)
            if (preferredSurface != null) {
                return preserveSentenceCap(token, preferredSurface)
            }
            val preferredElongation = activeSurfaces.preferredElongationFor(lower)
            if (preferredElongation != null) {
                return preserveSentenceCap(token, preferredElongation)
            }
        }

        // Respect two-strike shielded personal words rather than single-tap typos.
        if (activeLexicon != null && activeLexicon.isShielded(lower)) {
            return token
        }

        if (activeLexicon != null && lower.length >= 4 && lower !in varconMap) {
            val fuzzyMatch =
                findContextualPersonalMatch(
                    lower = lower,
                    twoBack = twoBack,
                    prevWord = prevWord,
                    lexicon = activeLexicon,
                    surfaces = activeSurfaces,
                    bigrams = activeBigrams,
                    trigrams = activeTrigrams,
                )
            if (fuzzyMatch != null) {
                val form = activeSurfaces?.preferredFormOf(fuzzyMatch) ?: fuzzyMatch
                return if (form != fuzzyMatch) {
                    preserveSentenceCap(token, form)
                } else {
                    transferCasing(token, form)
                }
            }
        }

        val entry = varconMap[lower] ?: return token
        val targetLower =
            when (variant) {
                EnglishVariant.US, EnglishVariant.PH -> lower
                EnglishVariant.CA -> entry.ca
                EnglishVariant.AU, EnglishVariant.NZ -> entry.au
                EnglishVariant.GB,
                EnglishVariant.IN,
                EnglishVariant.ZA,
                EnglishVariant.IE,
                EnglishVariant.SG,
                -> entry.gb
            }
        if (targetLower == lower) return token
        return transferCasing(token, targetLower)
    }

    private fun findContextualPersonalMatch(
        lower: String,
        twoBack: String?,
        prevWord: String?,
        lexicon: BloomPersonalLexicon,
        surfaces: BloomSurfaceFormCache?,
        bigrams: BloomPersonalBigramCache?,
        trigrams: BloomPersonalTrigramCache?,
    ): String? {
        var bestWord: String? = null
        var bestScore = 0f
        for ((candidate, count) in lexicon.snapshot()) {
            if (count < FUZZY_MIN_STRIKES || candidate.length < 4) continue
            if (abs(candidate.length - lower.length) > 1) continue
            if (candidate == lower) return candidate
            if (!isDamerauEditOne(lower, candidate)) continue

            val trigramBoost =
                if (!twoBack.isNullOrBlank() && !prevWord.isNullOrBlank() && trigrams != null) {
                    trigrams.boostFor(twoBack, prevWord, candidate)
                } else {
                    0f
                }
            val bigramBoost =
                if (!prevWord.isNullOrBlank() && bigrams != null) {
                    bigrams.boostFor(prevWord, candidate)
                } else {
                    0f
                }
            val hasCustomCasing = surfaces?.preferredFormOf(candidate) != null
            if (trigramBoost <= 0f && bigramBoost <= 0f && !hasCustomCasing) continue

            val score =
                count.toFloat() +
                    bigramBoost * 20f +
                    trigramBoost * 40f +
                    if (hasCustomCasing) 10f else 0f
            if (score > bestScore) {
                bestScore = score
                bestWord = candidate
            }
        }
        return bestWord
    }

    /**
     * Emits top shielded personal lexicon words to [targetFile] for transducer hotword boosting.
     * Returns null when there are no eligible personal words.
     */
    fun writeHotwordsFile(
        targetFile: File,
        maxWords: Int = 100,
    ): File? {
        val activeLexicon = lexicon ?: return null
        val words =
            activeLexicon
                .snapshot()
                .entries
                .asSequence()
                .filter {
                    it.value >= BloomPersonalLexicon.SHIELD_STRIKE_THRESHOLD &&
                        it.key.length >= 3
                }.sortedByDescending { it.value }
                .take(maxWords)
                .map { entry -> surfaceForms?.preferredFormOf(entry.key) ?: entry.key }
                .toList()
        if (words.isEmpty()) {
            runCatching { targetFile.delete() }
            return null
        }
        return runCatching {
            targetFile.parentFile?.mkdirs()
            targetFile.writeText(words.joinToString("\n") + "\n", Charsets.UTF_8)
            targetFile
        }.getOrNull()
    }

    private fun preserveSentenceCap(
        originalToken: String,
        preferredForm: String,
    ): String {
        if (originalToken.firstOrNull()?.isUpperCase() == true &&
            preferredForm.firstOrNull()?.isLowerCase() == true
        ) {
            return preferredForm.replaceFirstChar { it.uppercase(Locale.ROOT) }
        }
        return preferredForm
    }

    private fun isDamerauEditOne(
        a: String,
        b: String,
    ): Boolean {
        val la = a.length
        val lb = b.length
        if (abs(la - lb) > 1) return false
        if (la == lb) {
            var diffs = 0
            var firstDiff = -1
            var secondDiff = -1
            for (i in 0 until la) {
                if (a[i] != b[i]) {
                    diffs++
                    if (diffs == 1) {
                        firstDiff = i
                    } else if (diffs == 2) {
                        secondDiff = i
                    } else {
                        return false
                    }
                }
            }
            if (diffs == 1) return true
            return diffs == 2 &&
                secondDiff == firstDiff + 1 &&
                a[firstDiff] == b[secondDiff] &&
                a[secondDiff] == b[firstDiff]
        }
        val shorter = if (la < lb) a else b
        val longer = if (la < lb) b else a
        var i = 0
        var j = 0
        var skipped = false
        while (i < shorter.length && j < longer.length) {
            if (shorter[i] == longer[j]) {
                i++
                j++
            } else {
                if (skipped) return false
                skipped = true
                j++
            }
        }
        return true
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
        private const val FUZZY_MIN_STRIKES = 3
        private val WORD_REGEX = Regex("[A-Za-z]+")

        fun fromAssets(
            assets: AssetManager,
            lexicon: BloomPersonalLexicon?,
            bigramCache: BloomPersonalBigramCache? = null,
            trigramCache: BloomPersonalTrigramCache? = null,
            surfaceForms: BloomSurfaceFormCache? = null,
            styleProfile: BloomStyleProfile? = null,
        ): VoicePersonalizer {
            val map =
                runCatching {
                    assets.open(VARCON_ASSET_PATH).use(::parseVarconStream)
                }.getOrDefault(emptyMap())
            return VoicePersonalizer(
                varconMap = map,
                lexicon = lexicon,
                bigramCache = bigramCache,
                trigramCache = trigramCache,
                surfaceForms = surfaceForms,
                styleProfile = styleProfile,
            )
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
