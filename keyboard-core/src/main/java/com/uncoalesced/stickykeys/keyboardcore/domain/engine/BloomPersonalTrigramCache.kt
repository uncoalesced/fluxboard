// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.pow

/**
 * Thread-safe L1 personal trigram cache `(w1, w2) -> (w3 -> count)` for phrase-level prediction.
 *
 * Uses [writeLock] on mutations while keeping lock-free reads, matching [BloomPersonalBigramCache].
 */
class BloomPersonalTrigramCache(
    private val maxCapacity: Int = MAX_TRIGRAMS,
) {
    data class TrigramEntry(
        val w1: String,
        val w2: String,
        val w3: String,
        val count: Int,
        val lastUsedMs: Long,
    )

    private val transitions = ConcurrentHashMap<String, ConcurrentHashMap<String, Int>>()
    private val lastUsed = ConcurrentHashMap<String, Long>()
    private val totalCount = AtomicInteger(0)
    private val writeLock = Any()

    fun recordTransition(
        w1: String,
        w2: String,
        w3: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): Int {
        val a = w1.lowercase(Locale.ROOT).trim()
        val b = w2.lowercase(Locale.ROOT).trim()
        val c = w3.lowercase(Locale.ROOT).trim()
        if (a.isEmpty() || b.isEmpty() || c.isEmpty()) return 0
        val ctxKey = contextKey(a, b)

        synchronized(writeLock) {
            if (totalCount.get() >= maxCapacity && transitions[ctxKey]?.containsKey(c) != true) {
                pruneLocked(maxCapacity - maxOf(1, maxCapacity / 20))
            }
            val inner = transitions.computeIfAbsent(ctxKey) { ConcurrentHashMap() }
            var added = false
            val updated =
                inner.compute(c) { _, existing ->
                    if (existing == null) added = true
                    minOf(255, (existing ?: 0) + 1)
                } ?: 1
            if (added) totalCount.incrementAndGet()
            lastUsed["$ctxKey|$c"] = timestampMs
            return updated
        }
    }

    fun rollbackTransition(
        w1: String,
        w2: String,
        w3: String,
    ): Int {
        val ctxKey = contextKey(w1.lowercase(Locale.ROOT).trim(), w2.lowercase(Locale.ROOT).trim())
        val c = w3.lowercase(Locale.ROOT).trim()
        if (ctxKey.length < 3 || c.isEmpty()) return 0

        synchronized(writeLock) {
            val inner = transitions[ctxKey] ?: return 0
            var removed = false
            var remaining = 0
            inner.computeIfPresent(c) { _, cur ->
                val next = cur - 1
                if (next <= 0) {
                    removed = true
                    remaining = 0
                    null
                } else {
                    remaining = next
                    next
                }
            }
            if (removed) {
                totalCount.updateAndGet { cur -> maxOf(0, cur - 1) }
                lastUsed.remove("$ctxKey|$c")
                if (inner.isEmpty()) transitions.remove(ctxKey, inner)
            }
            return remaining
        }
    }

    fun boostFor(
        w1: String,
        w2: String,
        candidate: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Float {
        val ctxKey = contextKey(w1.lowercase(Locale.ROOT).trim(), w2.lowercase(Locale.ROOT).trim())
        val c = candidate.lowercase(Locale.ROOT).trim()
        val count = transitions[ctxKey]?.get(c) ?: return 0f
        if (count <= 0) return 0f
        val ts = lastUsed["$ctxKey|$c"] ?: nowMs
        val ageDays = ((nowMs - ts).coerceAtLeast(0L)).toDouble() / MS_PER_DAY
        val decay = maxOf(0.10f, 0.5f.pow((ageDays / HALF_LIFE_DAYS).toFloat()))
        val raw = minOf(255, 195 + count * 15) / 255f
        return raw * decay
    }

    fun followersOf(
        w1: String,
        w2: String,
        limit: Int = 5,
        minCount: Int = 1,
        nowMs: Long = System.currentTimeMillis(),
    ): List<String> {
        if (limit <= 0) return emptyList()
        val ctxKey = contextKey(w1.lowercase(Locale.ROOT).trim(), w2.lowercase(Locale.ROOT).trim())
        val inner = transitions[ctxKey] ?: return emptyList()
        return inner.entries
            .asSequence()
            .filter { it.value >= minCount }
            .map { entry ->
                val ts = lastUsed["$ctxKey|${entry.key}"] ?: nowMs
                val ageDays = ((nowMs - ts).coerceAtLeast(0L)).toDouble() / MS_PER_DAY
                val decay = maxOf(0.10f, 0.5f.pow((ageDays / HALF_LIFE_DAYS).toFloat()))
                entry.key to (entry.value * decay)
            }.sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
            .toList()
    }

    fun snapshot(): List<TrigramEntry> {
        val out = ArrayList<TrigramEntry>()
        for ((ctxKey, inner) in transitions) {
            val sep = ctxKey.indexOf('\u0001')
            if (sep <= 0) continue
            val w1 = ctxKey.substring(0, sep)
            val w2 = ctxKey.substring(sep + 1)
            for ((w3, count) in inner) {
                val ts = lastUsed["$ctxKey|$w3"] ?: System.currentTimeMillis()
                out.add(TrigramEntry(w1, w2, w3, count, ts))
            }
        }
        return out
    }

    fun restore(entries: List<TrigramEntry>) {
        synchronized(writeLock) {
            transitions.clear()
            lastUsed.clear()
            totalCount.set(0)
            for (e in entries.take(maxCapacity)) {
                val ctxKey = contextKey(e.w1, e.w2)
                val inner = transitions.computeIfAbsent(ctxKey) { ConcurrentHashMap() }
                if (inner.put(e.w3, e.count.coerceIn(1, 255)) == null) {
                    totalCount.incrementAndGet()
                }
                lastUsed["$ctxKey|${e.w3}"] = e.lastUsedMs
            }
        }
    }

    fun clear() {
        synchronized(writeLock) {
            transitions.clear()
            lastUsed.clear()
            totalCount.set(0)
        }
    }

    private fun pruneLocked(targetSize: Int) {
        val excess = totalCount.get() - targetSize
        if (excess <= 0) return
        val flat = ArrayList<Triple<String, String, Long>>()
        for ((ctxKey, inner) in transitions) {
            for ((w3, count) in inner) {
                val ts = lastUsed["$ctxKey|$w3"] ?: 0L
                val score = count.toLong() * 1_000_000L + (ts / 86_400_000L)
                flat.add(Triple(ctxKey, w3, score))
            }
        }
        flat.sortBy { it.third }
        for ((ctxKey, w3, _) in flat.take(excess)) {
            val inner = transitions[ctxKey] ?: continue
            if (inner.remove(w3) != null) {
                totalCount.updateAndGet { cur -> maxOf(0, cur - 1) }
                lastUsed.remove("$ctxKey|$w3")
                if (inner.isEmpty()) transitions.remove(ctxKey, inner)
            }
        }
    }

    private fun contextKey(
        w1: String,
        w2: String,
    ): String = "$w1\u0001$w2"

    companion object {
        const val MAX_TRIGRAMS = 10_000
        private const val HALF_LIFE_DAYS = 14.0
        private const val MS_PER_DAY = 86_400_000.0
    }
}
