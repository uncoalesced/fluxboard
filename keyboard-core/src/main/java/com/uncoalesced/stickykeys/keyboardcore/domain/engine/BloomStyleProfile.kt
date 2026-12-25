// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Captures the user's personal writing style habits in L1 memory:
 * - Contraction preference (apostrophe vs bare casual forms like `don't` vs `dont`).
 * - Word-to-emoji affinity (`word -> emoji` pairs learned from emoji picks right after typing).
 * - Punctuation/capitalization tendencies.
 */
class BloomStyleProfile {
    data class StyleSnapshot(
        val contractionPreferences: Map<String, Pair<Int, Int>>,
        val wordEmojiCounts: Map<String, Map<String, Int>>,
        val sentenceLowerCount: Int,
        val sentenceUpperCount: Int,
    )

    // canonical bare key (e.g. "dont") -> Pair(apostropheCount, bareCount)
    private val contractionCounts = ConcurrentHashMap<String, Pair<Int, Int>>()

    // lowercase word -> (emoji glyph -> count)
    private val wordEmojiCounts = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()

    private val sentenceLowerCount = AtomicInteger(0)
    private val sentenceUpperCount = AtomicInteger(0)

    fun recordContractionChoice(
        bareLower: String,
        usedApostrophe: Boolean,
    ) {
        val key = bareLower.lowercase(Locale.ROOT).trim()
        if (key.isEmpty()) return
        contractionCounts.compute(key) { _, prev ->
            val a = prev?.first ?: 0
            val b = prev?.second ?: 0
            if (usedApostrophe) (minOf(255, a + 1) to b) else (a to minOf(255, b + 1))
        }
    }

    /** Returns true if the user strongly prefers the bare casual form over the apostrophe form. */
    fun prefersBareContraction(bareLower: String): Boolean {
        val counts = contractionCounts[bareLower.lowercase(Locale.ROOT).trim()] ?: return false
        return counts.second >= 3 && counts.second > counts.first * 2
    }

    fun recordSentenceStartCase(wasUppercase: Boolean) {
        if (wasUppercase) {
            sentenceUpperCount.incrementAndGet()
        } else {
            sentenceLowerCount.incrementAndGet()
        }
    }

    fun recordWordEmojiAffinity(
        word: String,
        emojiGlyph: String,
    ) {
        val w = word.lowercase(Locale.ROOT).trim()
        if (w.length < 2 || emojiGlyph.isBlank()) return
        if (wordEmojiCounts.size >= MAX_EMOJI_WORDS && !wordEmojiCounts.containsKey(w)) {
            wordEmojiCounts.keys
                .take(20)
                .forEach { wordEmojiCounts.remove(it) }
        }
        val inner = wordEmojiCounts.computeIfAbsent(w) { ConcurrentHashMap() }
        inner.compute(emojiGlyph) { _, cur -> minOf(255, (cur ?: 0) + 1) }
    }

    fun topEmojiForWord(
        word: String,
        minCount: Int = 2,
    ): String? {
        val inner = wordEmojiCounts[word.lowercase(Locale.ROOT).trim()] ?: return null
        return inner.entries
            .filter { it.value >= minCount }
            .maxByOrNull { it.value }
            ?.key
    }

    fun snapshot(): StyleSnapshot =
        StyleSnapshot(
            contractionPreferences = HashMap(contractionCounts),
            wordEmojiCounts = wordEmojiCounts.mapValues { HashMap(it.value) },
            sentenceLowerCount = sentenceLowerCount.get(),
            sentenceUpperCount = sentenceUpperCount.get(),
        )

    fun restore(snapshot: StyleSnapshot) {
        contractionCounts.clear()
        contractionCounts.putAll(snapshot.contractionPreferences)
        wordEmojiCounts.clear()
        snapshot.wordEmojiCounts.forEach { (w, map) ->
            wordEmojiCounts[w] = ConcurrentHashMap(map)
        }
        sentenceLowerCount.set(snapshot.sentenceLowerCount)
        sentenceUpperCount.set(snapshot.sentenceUpperCount)
    }

    fun clear() {
        contractionCounts.clear()
        wordEmojiCounts.clear()
        sentenceLowerCount.set(0)
        sentenceUpperCount.set(0)
    }

    companion object {
        private const val MAX_EMOJI_WORDS = 500
    }
}
