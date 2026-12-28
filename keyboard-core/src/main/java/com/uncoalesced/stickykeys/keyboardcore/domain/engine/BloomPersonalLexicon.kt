// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe, allocation-free in-memory user vocabulary cache.
 * Pre-warmed from Room DB on IME launch; provides 0ms lookups during typing.
 *
 * Enforces the Two-Strike Activation Rule:
 * Strike 1 (count = 1): Word is staged, eligible for suggestions, but not shielded.
 * Strike 2 (count >= 2): Word joins the Inviolable Lexicon Shield (isShielded = true).
 */
class BloomPersonalLexicon(
    private val maxCapacity: Int = MAX_UNIGRAMS,
) {
    private val wordCounts = ConcurrentHashMap<String, Int>()
    private val indexLock = Any()
    private val oneCharBuckets = HashMap<Char, HashSet<String>>()
    private val twoCharBuckets = HashMap<String, HashSet<String>>()

    private fun indexAdd(word: String) {
        val first = word[0]
        oneCharBuckets.getOrPut(first) { HashSet() }.add(word)
        if (word.length >= 2) {
            val prefix2 = word.substring(0, 2)
            twoCharBuckets.getOrPut(prefix2) { HashSet() }.add(word)
        }
    }

    private fun indexRemove(word: String) {
        val first = word[0]
        oneCharBuckets[first]?.let { bucket ->
            bucket.remove(word)
            if (bucket.isEmpty()) oneCharBuckets.remove(first)
        }
        if (word.length >= 2) {
            val prefix2 = word.substring(0, 2)
            twoCharBuckets[prefix2]?.let { bucket ->
                bucket.remove(word)
                if (bucket.isEmpty()) twoCharBuckets.remove(prefix2)
            }
        }
    }

    /**
     * Records occurrence of a word.
     * Enforces the unigram storage capacity limit.
     */
    fun recordOccurrence(
        word: String,
        increment: Int = 1,
    ): Int {
        val lower = word.lowercase().trim()
        if (lower.isEmpty()) return 0

        if (wordCounts.size >= maxCapacity && !wordCounts.containsKey(lower)) {
            prune(maxCapacity - maxOf(1, maxCapacity / 20)) // prune lowest 5%
        }

        val updated =
            wordCounts.compute(lower) { _, current ->
                minOf(255, (current ?: 0) + increment)
            } ?: increment
        synchronized(indexLock) {
            indexAdd(lower)
        }
        return updated
    }

    /**
     * Decrements the occurrence count of a word, or removes it if count reaches 0.
     * Returns the remaining count (0 if removed).
     */
    fun decrementOrRemove(word: String): Int {
        val lower = word.lowercase().trim()
        if (lower.isEmpty()) return 0

        var remaining = 0
        wordCounts.compute(lower) { _, current ->
            val updated = (current ?: 1) - 1
            if (updated <= 0) {
                remaining = 0
                null
            } else {
                remaining = updated
                updated
            }
        }
        if (remaining == 0) {
            synchronized(indexLock) {
                indexRemove(lower)
            }
        }
        return remaining
    }

    /** Returns the frequency count of [word], or 0 if unknown. */
    fun countOf(word: String): Int = wordCounts[word.lowercase().trim()] ?: 0

    /**
     * Two-strike unigram activation rule:
     * Words typed at least twice (or explicitly kept after an undo) are shielded
     * against being autocorrected away.
     */
    fun isShielded(word: String): Boolean = countOf(word) >= SHIELD_STRIKE_THRESHOLD

    /** True if the personal lexicon contains this word (count >= 1). */
    fun hasWord(word: String): Boolean = wordCounts.containsKey(word.lowercase().trim())

    /**
     * Returns personal words matching [prefix], sorted by frequency descending.
     */
    fun wordsMatchingPrefix(
        prefix: String,
        limit: Int = 10,
    ): List<Pair<String, Int>> {
        val p = prefix.lowercase().trim()
        if (p.isEmpty() || limit <= 0) return emptyList()

        val candidates =
            synchronized(indexLock) {
                val bucket =
                    if (p.length == 1) {
                        oneCharBuckets[p[0]]
                    } else {
                        twoCharBuckets[p.substring(0, 2)]
                    }
                if (bucket == null || bucket.isEmpty()) return emptyList()
                val matches = ArrayList<Pair<String, Int>>()
                for (word in bucket) {
                    if (p.length <= 2 || word.startsWith(p)) {
                        val count = wordCounts[word] ?: continue
                        matches.add(word to count)
                    }
                }
                matches
            }
        candidates.sortByDescending { it.second }
        return if (candidates.size > limit) candidates.subList(0, limit) else candidates
    }

    /**
     * Allocation-free lookup for the highest frequency among personal words matching [prefix]
     * with count >= [minCount], or 0 when none qualify.
     */
    fun maxCountMatchingPrefix(
        prefix: String,
        minCount: Int = 1,
    ): Int {
        val p = prefix.lowercase().trim()
        if (p.isEmpty()) return 0
        var best = 0
        synchronized(indexLock) {
            val bucket =
                if (p.length == 1) {
                    oneCharBuckets[p[0]]
                } else {
                    twoCharBuckets[p.substring(0, 2)]
                } ?: return 0
            val checkFullPrefix = p.length > 2
            for (word in bucket) {
                if (checkFullPrefix && !word.startsWith(p)) continue
                val count = wordCounts[word] ?: continue
                if (count >= minCount && count > best) {
                    best = count
                }
            }
        }
        return best
    }

    /**
     * Allocation-free lookup for the highest frequency among personal words matching
     * `prefix + nextChar` with count >= [minCount], or 0 when none qualify.
     */
    internal fun maxCountMatchingPrefixAndChar(
        prefix: String,
        nextChar: Char,
        minCount: Int = 1,
    ): Int {
        val pLen = prefix.length
        if (pLen == 0) return 0
        val firstChar = prefix[0].lowercaseChar()
        val nextLower = nextChar.lowercaseChar()
        val secondChar = if (pLen >= 2) prefix[1].lowercaseChar() else nextLower
        var best = 0
        synchronized(indexLock) {
            val key = String(charArrayOf(firstChar, secondChar))
            val bucket = twoCharBuckets[key] ?: return 0
            for (word in bucket) {
                if (word.length < pLen + 1) continue
                if (word[pLen] != nextLower) continue
                var matches = true
                for (i in 2 until pLen) {
                    if (word[i] != prefix[i].lowercaseChar()) {
                        matches = false
                        break
                    }
                }
                if (!matches) continue
                val count = wordCounts[word] ?: continue
                if (count >= minCount && count > best) {
                    best = count
                }
            }
        }
        return best
    }

    /**
     * Prunes the lowest frequency entries if current size exceeds [maxEntries].
     */
    fun prune(maxEntries: Int = maxCapacity) {
        if (wordCounts.size <= maxEntries) return
        val excess = wordCounts.size - maxEntries
        val lowest =
            wordCounts.entries
                .sortedBy { it.value }
                .take(excess)
        synchronized(indexLock) {
            for (entry in lowest) {
                if (wordCounts.remove(entry.key) != null) {
                    indexRemove(entry.key)
                }
            }
        }
    }

    /** Drops all entries. */
    fun clear() {
        synchronized(indexLock) {
            wordCounts.clear()
            oneCharBuckets.clear()
            twoCharBuckets.clear()
        }
    }

    /** Returns an immutable copy of the active lexicon. */
    fun snapshot(): Map<String, Int> = HashMap(wordCounts)

    /** Number of unique personal words currently cached. */
    val size: Int get() = wordCounts.size

    companion object {
        const val MAX_UNIGRAMS = 5000
        const val SHIELD_STRIKE_THRESHOLD = 2
    }
}
