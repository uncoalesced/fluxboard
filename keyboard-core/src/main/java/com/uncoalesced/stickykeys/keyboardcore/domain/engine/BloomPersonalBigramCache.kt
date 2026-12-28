// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.pow

/**
 * In-memory L1 cache for dynamic user bigram transitions.
 * Provides 0ms lookups during active typing and scales contextual boosting
 * according to the formula:
 * personalBoost = min(255, 180 + count * 15) / 255.0f
 */
class BloomPersonalBigramCache(
    private val maxCapacity: Int = MAX_BIGRAMS,
) {
    // previousWord -> Map<nextWord, count>
    private val transitions = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()
    private val lastUsedTimestamps = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()
    private val writeLock = Any()

    /**
     * Pairs held, kept as a running count. Summing every inner map on each insert made loading
     * 10,000 bigrams at start roughly quadratic.
     */
    private val pairCount = AtomicInteger(0)

    /**
     * Records a transition from [prev] to [next].
     * Increments the transition count and returns the updated count.
     */
    fun recordTransition(
        prev: String,
        next: String,
        increment: Int = 1,
    ): Int = recordTransitionAt(prev, next, increment, System.currentTimeMillis())

    /**
     * Records a transition from [prev] to [next] with an explicit [timestampMs] for recency decay.
     */
    internal fun recordTransitionAt(
        prev: String,
        next: String,
        increment: Int = 1,
        timestampMs: Long = System.currentTimeMillis(),
    ): Int {
        val p = prev.lowercase().trim()
        val n = next.lowercase().trim()
        if (p.isEmpty() || n.isEmpty()) return 0

        return synchronized(writeLock) {
            // Only a new pair needs room. Bumping a pair already held used to prune 500 others
            // once the cache was full.
            if (transitions[p]?.containsKey(n) != true && pairCount.get() >= maxCapacity) {
                prune(maxCapacity - maxOf(1, maxCapacity / 20)) // prune lowest 5%
            }

            lastUsedTimestamps.computeIfAbsent(p) { ConcurrentHashMap() }[n] = timestampMs
            val nextMap = transitions.computeIfAbsent(p) { ConcurrentHashMap() }
            var added = false
            var result = increment
            nextMap.compute(n) { _, count ->
                if (count == null) added = true
                val nextCount = minOf(255, (count ?: 0) + increment)
                result = nextCount
                nextCount
            }
            if (added) pairCount.incrementAndGet()
            result
        }
    }

    /**
     * Rolls back a learned transition (e.g. after backspace or undo).
     * Returns remaining count (0 if removed).
     */
    fun rollbackTransition(
        prev: String,
        next: String,
    ): Int {
        val p = prev.lowercase().trim()
        val n = next.lowercase().trim()
        if (p.isEmpty() || n.isEmpty()) return 0

        return synchronized(writeLock) {
            val nextMap = transitions[p] ?: return@synchronized 0
            var remaining = 0
            nextMap.compute(n) { _, count ->
                val updated = (count ?: 1) - 1
                if (updated <= 0) {
                    remaining = 0
                    lastUsedTimestamps[p]?.remove(n)
                    if (count != null) pairCount.decrementAndGet()
                    null
                } else {
                    remaining = updated
                    updated
                }
            }
            transitions.computeIfPresent(p) { _, map -> if (map.isEmpty()) null else map }
            lastUsedTimestamps.computeIfPresent(p) { _, map -> if (map.isEmpty()) null else map }
            remaining
        }
    }

    /** Returns the count of times [next] was seen following [prev]. */
    fun countFor(
        prev: String,
        next: String,
    ): Int = transitions[prev.lowercase().trim()]?.get(next.lowercase().trim()) ?: 0

    /**
     * Returns a normalized boost in [0.0, 1.0] for candidate [next] following [prev].
     * Scaled personal bigram weight formula:
     * boost = min(255, 180 + count * 15) / 255.0f
     */
    fun boostFor(
        prev: String,
        next: String,
    ): Float {
        val count = countFor(prev, next)
        if (count <= 0) return 0f
        val scaled = minOf(255, 180 + (count * 15))
        return scaled / 255.0f
    }

    /**
     * Returns the recency-decayed effective boost for [next] following [prev] using a 14-day
     * half-life floored at 10% of [boostFor].
     */
    fun effectiveBoostFor(
        prev: String,
        next: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Float {
        val base = boostFor(prev, next)
        if (base <= 0f) return 0f
        val p = prev.lowercase().trim()
        val n = next.lowercase().trim()
        val lastTs = lastUsedTimestamps[p]?.get(n) ?: nowMs
        val ageDays = (nowMs - lastTs).coerceAtLeast(0L).toDouble() / MS_PER_DAY
        val decay = 2.0.pow(-ageDays / HALF_LIFE_DAYS).coerceIn(MIN_DECAY_FACTOR, 1.0)
        return (base * decay).toFloat()
    }

    /**
     * Returns the recorded followers of [prev] with count >= [minCount], sorted descending.
     */
    fun followersOf(
        prev: String,
        limit: Int = 8,
        minCount: Int = 1,
    ): List<Pair<String, Int>> {
        val nextMap = transitions[prev.lowercase().trim()] ?: return emptyList()
        if (limit <= 0) return emptyList()

        return nextMap.entries
            .asSequence()
            .filter { it.value >= minCount }
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key to it.value }
            .toList()
    }

    /**
     * Returns the recorded followers of [prev] with count >= [minCount], sorted descending by
     * recency-decayed score (14-day half-life, floored at 10%).
     */
    fun effectiveFollowersOf(
        prev: String,
        limit: Int = 8,
        minCount: Int = 1,
        nowMs: Long = System.currentTimeMillis(),
    ): List<Pair<String, Float>> {
        val p = prev.lowercase().trim()
        val nextMap = transitions[p] ?: return emptyList()
        if (limit <= 0) return emptyList()
        val tsMap = lastUsedTimestamps[p]

        return nextMap.entries
            .asSequence()
            .filter { it.value >= minCount }
            .map { entry ->
                val lastTs = tsMap?.get(entry.key) ?: nowMs
                val ageDays = (nowMs - lastTs).coerceAtLeast(0L).toDouble() / MS_PER_DAY
                val decay = 2.0.pow(-ageDays / HALF_LIFE_DAYS).coerceIn(MIN_DECAY_FACTOR, 1.0)
                val base = minOf(255, 180 + entry.value * 15) / 255.0f
                entry.key to (base * decay).toFloat()
            }.sortedByDescending { it.second }
            .take(limit)
            .toList()
    }

    /** Total count of individual bigram transition pairs across all previous words. */
    fun totalTransitionsCount(): Int = pairCount.get()

    /**
     * Prunes lowest-frequency transitions if total count exceeds [maxEntries].
     */
    fun prune(maxEntries: Int = maxCapacity) {
        synchronized(writeLock) {
            val currentTotal = totalTransitionsCount()
            if (currentTotal <= maxEntries) return
            val excess = currentTotal - maxEntries

            // Find the lowest transitions
            val allEntries = mutableListOf<Triple<String, String, Int>>()
            for ((prev, nextMap) in transitions) {
                for ((next, count) in nextMap) {
                    allEntries.add(Triple(prev, next, count))
                }
            }
            allEntries.sortBy { it.third }
            for (i in 0 until minOf(excess, allEntries.size)) {
                val (prev, next, _) = allEntries[i]
                val nextMap = transitions[prev]
                if (nextMap != null) {
                    if (nextMap.remove(next) != null) pairCount.decrementAndGet()
                    lastUsedTimestamps[prev]?.remove(next)
                    transitions.computeIfPresent(prev) { _, map ->
                        if (map.isEmpty()) null else map
                    }
                    lastUsedTimestamps.computeIfPresent(prev) { _, map ->
                        if (map.isEmpty()) null else map
                    }
                }
            }
        }
    }

    /** Drops all cached bigrams. */
    fun clear() {
        synchronized(writeLock) {
            transitions.clear()
            lastUsedTimestamps.clear()
            pairCount.set(0)
        }
    }

    /** Returns an immutable snapshot copy of current transitions. */
    fun snapshot(): Map<String, Map<String, Int>> = transitions.mapValues { HashMap(it.value) }

    companion object {
        const val MAX_BIGRAMS = 10000
        private const val HALF_LIFE_DAYS = 14.0
        private const val MS_PER_DAY = 86_400_000.0
        private const val MIN_DECAY_FACTOR = 0.1
    }
}
