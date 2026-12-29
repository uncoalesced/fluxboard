// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.emoji

/**
 * Pure offline keyword-to-emoji matcher backed by [EmojiRepository]'s CLDR/Unicode dataset.
 *
 * Designed strictly for non-destructive tappable suggestion chips: callers must never
 * auto-replace a typed word with an emoji on Spacebar.
 */
class EmojiSuggestionEngine(
    groups: List<EmojiGroup>,
) {
    private data class IndexedEntry(
        val glyph: String,
        val versionRank: Double,
        val keywordPosition: Int,
        val isPrimaryName: Boolean,
        val nameLength: Int,
    )

    private val exactIndex: Map<String, List<IndexedEntry>>
    private val prefixKeys: List<String>

    init {
        val map = HashMap<String, MutableList<IndexedEntry>>()
        for (group in groups) {
            for (emoji in group.emoji) {
                val versionRank = emoji.version.toDoubleOrNull() ?: 99.0
                val seenForEmoji = HashSet<String>()

                emoji.name
                    .lowercase()
                    .split(TOKEN_SPLIT_REGEX)
                    .filter { it.length >= 2 && it !in STOP_WORDS }
                    .forEachIndexed { idx, token ->
                        if (seenForEmoji.add(token)) {
                            map.getOrPut(token) { ArrayList(4) }.add(
                                IndexedEntry(
                                    glyph = emoji.glyph,
                                    versionRank = versionRank,
                                    keywordPosition = idx,
                                    isPrimaryName = true,
                                    nameLength = emoji.name.length,
                                ),
                            )
                        }
                    }

                emoji.keywords.forEachIndexed { idx, raw ->
                    val kw = raw.trim().lowercase()
                    if (kw.isEmpty() || kw in STOP_WORDS || kw.contains(' ')) return@forEachIndexed
                    if (seenForEmoji.add(kw)) {
                        map.getOrPut(kw) { ArrayList(4) }.add(
                            IndexedEntry(
                                glyph = emoji.glyph,
                                versionRank = versionRank,
                                keywordPosition = idx,
                                isPrimaryName = false,
                                nameLength = emoji.name.length,
                            ),
                        )
                    }
                }
            }
        }

        val comparator =
            compareBy<IndexedEntry>(
                { it.keywordPosition },
                { if (it.isPrimaryName) 0 else 1 },
                { it.nameLength },
                { it.versionRank },
            )
        exactIndex = map.mapValues { (_, list) -> list.sortedWith(comparator) }
        prefixKeys = exactIndex.keys.sorted()
    }

    /**
     * Returns up to [limit] distinct emoji glyphs matching [word].
     *
     * Queries shorter than 2 characters or containing non-alphanumeric characters (other than
     * apostrophe) return an empty list. Prefix fallback only runs for queries of length >= 4
     * when no exact keyword matches exist.
     */
    fun suggestFor(
        word: String,
        limit: Int = DEFAULT_LIMIT,
    ): List<String> {
        if (limit <= 0) return emptyList()
        val normalized = word.trim().lowercase()
        if (normalized.length < MIN_QUERY_LENGTH) return emptyList()
        if (!normalized.all { it.isLetterOrDigit() || it == '\'' }) return emptyList()

        val result = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)

        exactIndex[normalized]?.forEach { entry ->
            if (result.size >= limit) return result
            if (seen.add(entry.glyph)) {
                result.add(entry.glyph)
            }
        }

        if (result.isEmpty() && normalized.length >= MIN_PREFIX_FALLBACK_LENGTH) {
            val rawIdx = prefixKeys.binarySearch(normalized)
            var idx = if (rawIdx >= 0) rawIdx + 1 else -(rawIdx + 1)
            while (idx < prefixKeys.size) {
                val key = prefixKeys[idx]
                if (!key.startsWith(normalized)) break
                if (key.length > normalized.length) {
                    exactIndex[key]?.forEach { entry ->
                        if (result.size >= limit) return result
                        if (seen.add(entry.glyph)) {
                            result.add(entry.glyph)
                        }
                    }
                }
                idx++
            }
        }

        return result
    }

    companion object {
        const val DEFAULT_LIMIT = 2
        private const val MIN_QUERY_LENGTH = 2
        private const val MIN_PREFIX_FALLBACK_LENGTH = 4
        private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9']+")

        private val STOP_WORDS =
            setOf(
                "face",
                "with",
                "of",
                "the",
                "and",
                "for",
                "from",
                "in",
                "on",
                "at",
                "to",
                "by",
                "or",
                "smileys",
                "emotion",
                "people",
                "body",
                "skin",
                "tone",
                "light",
                "medium",
                "dark",
                "hand",
                "sign",
                "symbol",
                "symbols",
                "objects",
                "activities",
                "animals",
                "nature",
                "travel",
                "places",
                "food",
                "drink",
                "flags",
                "man",
                "woman",
                "person",
            )
    }
}
