// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * L1 memory for user-preferred surface casing, brand spellings (e.g., `FluxBoard`, `iPhone`),
 * and expressive elongations (`okay` -> `okayyy`).
 *
 * Uses a two-strike threshold before overriding standard lowercase/dictionary forms so one-off
 * Shift slips never stick.
 */
class BloomSurfaceFormCache(
    private val maxEntries: Int = MAX_SURFACE_FORMS,
) {
    data class SurfaceEntry(
        val form: String,
        val count: Int,
        val lastUsedMs: Long,
    )

    // Keyed by lowercase canonical word -> preferred surface form + count
    private val surfaceForms = ConcurrentHashMap<String, SurfaceEntry>()

    // Keyed by collapsed elongation stem (e.g., "okay" for "okayyy") -> preferred elongated form
    private val elongationForms = ConcurrentHashMap<String, SurfaceEntry>()

    fun recordSurfaceForm(
        rawWord: String,
        atSentenceStart: Boolean = false,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        val trimmed = rawWord.trim()
        if (trimmed.length < 2 || trimmed.any { it.isWhitespace() || it.isDigit() }) return
        val lower = trimmed.lowercase(Locale.ROOT)

        // Ignore simple Sentence-start TitleCase ("Hello" -> "hello") so normal auto-caps does
        // not falsely mark everyday words as proper nouns. Mixed internal caps ("FluxBoard",
        // "iPhone"), ALL-CAPS ("LMAO"), and mid-sentence capitals ("Joel") DO qualify.
        val hasDistinctCasing =
            trimmed != lower &&
                (!atSentenceStart || !isSimpleTitleCase(trimmed, lower))

        if (hasDistinctCasing) {
            recordInto(surfaceForms, lower, trimmed, timestampMs)
        }

        val stem = collapseElongations(lower)
        if (stem != lower && stem.length >= 2) {
            recordInto(elongationForms, stem, trimmed, timestampMs)
        }
    }

    fun decrementOrRemove(rawWord: String) {
        val trimmed = rawWord.trim()
        if (trimmed.isEmpty()) return
        val lower = trimmed.lowercase(Locale.ROOT)
        decrementIn(surfaceForms, lower)
        val stem = collapseElongations(lower)
        if (stem != lower) {
            decrementIn(elongationForms, stem)
        }
    }

    /**
     * Returns the user's preferred casing/brand form if it has reached the two-strike shield,
     * or null when standard casing should be used.
     */
    fun preferredFormOf(word: String): String? {
        val lower = word.lowercase(Locale.ROOT).trim()
        val entry = surfaceForms[lower] ?: return null
        return if (entry.count >= SHIELD_THRESHOLD) entry.form else null
    }

    /**
     * Returns a learned expressive elongation (e.g., `"okay"` -> `"okayyy"`) if reinforced
     * at least [SHIELD_THRESHOLD] times.
     */
    fun preferredElongationFor(word: String): String? {
        val stem = collapseElongations(word.lowercase(Locale.ROOT).trim())
        val entry = elongationForms[stem] ?: return null
        return if (entry.count >= SHIELD_THRESHOLD) entry.form else null
    }

    fun snapshotSurface(): Map<String, SurfaceEntry> = HashMap(surfaceForms)

    fun snapshotElongations(): Map<String, SurfaceEntry> = HashMap(elongationForms)

    fun restore(
        surfaces: Map<String, SurfaceEntry>,
        elongations: Map<String, SurfaceEntry>,
    ) {
        surfaceForms.clear()
        surfaceForms.putAll(surfaces)
        elongationForms.clear()
        elongationForms.putAll(elongations)
    }

    fun clear() {
        surfaceForms.clear()
        elongationForms.clear()
    }

    private fun recordInto(
        map: ConcurrentHashMap<String, SurfaceEntry>,
        key: String,
        form: String,
        timestampMs: Long,
    ) {
        if (map.size >= maxEntries && !map.containsKey(key)) {
            val dropCount = maxOf(1, maxEntries / 20)
            val comparator =
                compareBy<Map.Entry<String, SurfaceEntry>> { it.value.count }
                    .thenBy { it.value.lastUsedMs }
            map.entries
                .sortedWith(comparator)
                .take(dropCount)
                .forEach { map.remove(it.key) }
        }
        map.compute(key) { _, existing ->
            if (existing == null || existing.form == form) {
                SurfaceEntry(
                    form = form,
                    count = minOf(255, (existing?.count ?: 0) + 1),
                    lastUsedMs = timestampMs,
                )
            } else if (existing.count <= 1) {
                SurfaceEntry(form = form, count = 1, lastUsedMs = timestampMs)
            } else {
                // Keep stronger existing form, decay gently on disagreement
                existing.copy(count = existing.count - 1)
            }
        }
    }

    private fun decrementIn(
        map: ConcurrentHashMap<String, SurfaceEntry>,
        key: String,
    ) {
        map.computeIfPresent(key) { _, existing ->
            if (existing.count <= 1) null else existing.copy(count = existing.count - 1)
        }
    }

    private fun isSimpleTitleCase(
        raw: String,
        lower: String,
    ): Boolean =
        raw.length >= 2 &&
            raw[0].isUpperCase() &&
            raw.substring(1) == lower.substring(1)

    companion object {
        const val MAX_SURFACE_FORMS = 3_000
        const val SHIELD_THRESHOLD = 2

        /** Collapses runs of 3+ identical characters down to 2 (e.g., "okayyy" -> "okayy", "noooo" -> "noo"). */
        internal fun collapseElongations(lower: String): String {
            if (lower.length < 3) return lower
            val sb = StringBuilder(lower.length)
            var run = 0
            var prev = '\u0000'
            for (ch in lower) {
                if (ch == prev) {
                    run++
                    if (run <= 1) sb.append(ch)
                } else {
                    prev = ch
                    run = 1
                    sb.append(ch)
                }
            }
            return sb.toString()
        }
    }
}
