// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

/**
 * Bounded, thread-safe, persistent cache of autocorrection pairs explicitly rejected by the user
 * (via backspace revert, undo chip, or verbatim-chip override).
 *
 * Unlike [BloomRevertHistory] (a 5-word volatile ring buffer), entries here survive process
 * restarts via [BloomMemoryVault] and scope suppression strictly to `(typedLower, wrongLower)`
 * so rejecting `"bhai" -> "bye"` never penalizes `"bye"` in `"okay bye"`.
 *
 * Enforces a [HALF_LIFE_DAYS]-day exponential decay and a hard cap of [MAX_ENTRIES] pairs,
 * evicting the lowest-weight / least-recently-used entry when full.
 */
class BloomRejectionCache(
    private val maxEntries: Int = MAX_ENTRIES,
) {
    /** Immutable persisted snapshot entry for a rejected `(typed, rejectedCorrection)` pair. */
    data class Entry(
        val typed: String,
        val rejected: String,
        val count: Int,
        val lastUsedMs: Long,
    )

    private data class Record(
        val count: Int,
        val lastUsedMs: Long,
    )

    private val entries = ConcurrentHashMap<Pair<String, String>, Record>()
    private val writeLock = Any()

    /**
     * Records that the user rejected autocorrecting [typed] to [wrong].
     * Returns the updated integer rejection count, or 0 if ignored.
     */
    fun recordRejection(
        typed: String,
        wrong: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        val t = typed.trim().lowercase()
        val w = wrong.trim().lowercase()
        if (t.isEmpty() || w.isEmpty() || t == w) return 0

        val key = t to w
        return synchronized(writeLock) {
            val existing = entries[key]
            if (existing == null && entries.size >= maxEntries) {
                evictOneLocked(nowMs)
            }
            val nextCount = minOf(MAX_COUNT, (existing?.count ?: 0) + 1)
            entries[key] = Record(count = nextCount, lastUsedMs = nowMs)
            nextCount
        }
    }

    /**
     * Clears any rejection recorded for `(typed, accepted)` when the user explicitly chooses
     * [accepted] for [typed].
     */
    fun clearRejection(
        typed: String,
        accepted: String,
    ) {
        val t = typed.trim().lowercase()
        val a = accepted.trim().lowercase()
        if (t.isEmpty() || a.isEmpty()) return
        synchronized(writeLock) {
            entries.remove(t to a)
        }
    }

    /**
     * Returns the raw integer rejection count for `(typed, candidate)`, or 0 if absent.
     */
    fun countFor(
        typed: String,
        candidate: String,
    ): Int {
        val t = typed.trim().lowercase()
        val c = candidate.trim().lowercase()
        if (t.isEmpty() || c.isEmpty()) return 0
        return entries[t to c]?.count ?: 0
    }

    /**
     * Returns the 14-day half-life decayed effective rejection count at [nowMs].
     */
    fun effectiveCount(
        typed: String,
        candidate: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Float {
        val t = typed.trim().lowercase()
        val c = candidate.trim().lowercase()
        if (t.isEmpty() || c.isEmpty()) return 0f
        val rec = entries[t to c] ?: return 0f
        return decayedCount(rec, nowMs)
    }

    /**
     * Returns true when `(typed, candidate)` is actively rejected at [nowMs]
     * (decayed count >= [ACTIVE_THRESHOLD]).
     */
    fun isRejected(
        typed: String,
        candidate: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = effectiveCount(typed, candidate, nowMs) >= ACTIVE_THRESHOLD

    /**
     * Returns true when any active correction for [typed] was rejected.
     */
    fun hasAnyRejectionFor(
        typed: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val t = typed.trim().lowercase()
        if (t.isEmpty()) return false
        return entries.entries.any { (key, rec) ->
            key.first == t && decayedCount(rec, nowMs) >= ACTIVE_THRESHOLD
        }
    }

    /**
     * Tap-scoring penalty to subtract from normalized candidate score when rejected.
     * Returns 0f when the pair is not actively rejected.
     */
    fun tapScorePenalty(
        typed: String,
        candidate: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Float = if (isRejected(typed, candidate, nowMs)) TAP_SCORE_PENALTY else 0f

    /**
     * Glide-decoding cost penalty to add when `(typed, candidate)` is actively rejected.
     * Returns 0f when the pair is not actively rejected.
     */
    fun glideCostPenalty(
        typed: String,
        candidate: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Float = if (isRejected(typed, candidate, nowMs)) GLIDE_COST_PENALTY else 0f

    /**
     * Returns a point-in-time snapshot suitable for serialization in [BloomMemoryVault].
     */
    fun snapshot(): List<Entry> =
        synchronized(writeLock) {
            entries.entries.map { (key, rec) ->
                Entry(
                    typed = key.first,
                    rejected = key.second,
                    count = rec.count,
                    lastUsedMs = rec.lastUsedMs,
                )
            }
        }

    /**
     * Restores persisted [items], merging conservatively so newer/stronger live entries win,
     * skipping already-expired records, and respecting [maxEntries].
     */
    fun restore(
        items: List<Entry>,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        if (items.isEmpty()) return
        synchronized(writeLock) {
            for (item in items) {
                val t = item.typed.trim().lowercase()
                val w = item.rejected.trim().lowercase()
                if (t.isEmpty() || w.isEmpty() || t == w || item.count <= 0) continue
                val incoming =
                    Record(count = minOf(MAX_COUNT, item.count), lastUsedMs = item.lastUsedMs)
                if (decayedCount(incoming, nowMs) < ACTIVE_THRESHOLD) continue

                val key = t to w
                val existing = entries[key]
                if (existing == null) {
                    if (entries.size >= maxEntries) {
                        evictOneLocked(nowMs)
                    }
                    entries[key] = incoming
                } else {
                    val mergedCount = maxOf(existing.count, incoming.count)
                    val mergedTs = maxOf(existing.lastUsedMs, incoming.lastUsedMs)
                    entries[key] = Record(count = mergedCount, lastUsedMs = mergedTs)
                }
            }
        }
    }

    /** Drops all cached rejections. */
    fun clear() {
        synchronized(writeLock) {
            entries.clear()
        }
    }

    /** Number of currently stored rejection pairs. */
    val size: Int get() = entries.size

    private fun decayedCount(
        record: Record,
        nowMs: Long,
    ): Float {
        val ageDays = (nowMs - record.lastUsedMs).coerceAtLeast(0L).toDouble() / MS_PER_DAY
        val decay = 2.0.pow(-ageDays / HALF_LIFE_DAYS)
        return (record.count * decay).toFloat()
    }

    private fun evictOneLocked(nowMs: Long) {
        var victimKey: Pair<String, String>? = null
        var victimEffective = Float.MAX_VALUE
        var victimTs = Long.MAX_VALUE
        for ((key, rec) in entries) {
            val eff = decayedCount(rec, nowMs)
            if (eff < victimEffective || (eff == victimEffective && rec.lastUsedMs < victimTs)) {
                victimEffective = eff
                victimTs = rec.lastUsedMs
                victimKey = key
            }
        }
        if (victimKey != null) {
            entries.remove(victimKey)
        }
    }

    companion object {
        const val MAX_ENTRIES = 2_000
        const val HALF_LIFE_DAYS = 14.0
        const val ACTIVE_THRESHOLD = 0.5f
        const val TAP_SCORE_PENALTY = 0.25f
        const val GLIDE_COST_PENALTY = 12.0f
        private const val MAX_COUNT = 255
        private const val MS_PER_DAY = 86_400_000.0
    }
}
