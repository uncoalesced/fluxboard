// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.input

import kotlin.math.sqrt

/**
 * Pre-allocated primitive-array ring buffer capturing a single gesture trajectory with zero
 * heap allocation on continuation appends.
 *
 * Strictly separates first-sample initialization ([beginGesture]) from continuation appends
 * ([append]). Applies lightweight deadline-or-squared-distance thinning while accumulating
 * total path length using segment `sqrt`.
 */
class InputHistory(
    val maxSamples: Int = DEFAULT_MAX_SAMPLES,
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val minDistanceSqPx: Float = DEFAULT_MIN_DISTANCE_SQ_PX,
) {
    init {
        require(maxSamples >= 2) { "maxSamples must be >= 2" }
    }

    private val rawX = FloatArray(maxSamples)
    private val rawY = FloatArray(maxSamples)
    private val normX = FloatArray(maxSamples)
    private val normY = FloatArray(maxSamples)
    private val timestampsMs = LongArray(maxSamples)
    private val pressures = FloatArray(maxSamples)

    private val interiorCap = maxSamples - 1
    private var interiorHead: Int = 0
    private var count: Int = 0
    private var activePointerId: Int = NO_POINTER
    private var lastRawX: Float = 0f
    private var lastRawY: Float = 0f
    private var lastTimestampMs: Long = 0L

    /** Active [LayoutId] bound when [beginGesture] initialized this buffer. */
    var layoutId: LayoutId? = null
        private set

    /** Total accumulated path length (in raw pixels) across accepted segments. */
    var cumulativePathLengthPx: Float = 0f
        private set

    /** Total accepted sample count currently retained in the ring (bounded by [maxSamples]). */
    val size: Int
        get() = count

    /** Total samples evicted because the ring exceeded [maxSamples]. */
    var evictedCount: Int = 0
        private set

    /**
     * Initializes a fresh gesture bound to [layoutId] and writes the mandatory first [sample].
     * Always clears previous ring state and resets [cumulativePathLengthPx] to zero.
     */
    fun beginGesture(
        layoutId: LayoutId,
        sample: TouchSample,
    ) {
        this.layoutId = layoutId
        activePointerId = sample.pointerId
        interiorHead = 0
        count = 0
        evictedCount = 0
        cumulativePathLengthPx = 0f
        writeSlot(
            rawPxX = sample.rawPx.x,
            rawPxY = sample.rawPx.y,
            layoutNormX = sample.layoutNorm.x,
            layoutNormY = sample.layoutNorm.y,
            uptimeMs = sample.uptimeMs,
            pressure = sample.pressure,
        )
        lastRawX = sample.rawPx.x
        lastRawY = sample.rawPx.y
        lastTimestampMs = sample.uptimeMs
    }

    /**
     * Zero-allocation continuation append using primitive arguments.
     *
     * Admits the sample when either elapsed time meets [minIntervalMs] OR squared displacement
     * meets [minDistanceSqPx], or when [force] is true (e.g. final lift-off sample).
     * Returns `true` when the sample was admitted into the ring.
     */
    fun append(
        pointerId: Int,
        rawPxX: Float,
        rawPxY: Float,
        layoutNormX: Float,
        layoutNormY: Float,
        uptimeMs: Long,
        pressure: Float = 1f,
        force: Boolean = false,
    ): Boolean {
        if (count == 0 || pointerId != activePointerId) return false
        val dx = rawPxX - lastRawX
        val dy = rawPxY - lastRawY
        val distSq = dx * dx + dy * dy
        val elapsedMs = (uptimeMs - lastTimestampMs).coerceAtLeast(0L)
        if (!force && elapsedMs < minIntervalMs && distSq < minDistanceSqPx) {
            return false
        }
        cumulativePathLengthPx += sqrt(distSq)
        writeSlot(rawPxX, rawPxY, layoutNormX, layoutNormY, uptimeMs, pressure)
        lastRawX = rawPxX
        lastRawY = rawPxY
        lastTimestampMs = uptimeMs
        return true
    }

    /** Convenience overload forwarding a [TouchSample] to the zero-alloc primitive [append]. */
    fun append(
        sample: TouchSample,
        force: Boolean = false,
    ): Boolean =
        append(
            pointerId = sample.pointerId,
            rawPxX = sample.rawPx.x,
            rawPxY = sample.rawPx.y,
            layoutNormX = sample.layoutNorm.x,
            layoutNormY = sample.layoutNorm.y,
            uptimeMs = sample.uptimeMs,
            pressure = sample.pressure,
            force = force,
        )

    /** Reads raw X at logical index [index] (`0` = oldest retained sample). */
    fun getRawX(index: Int): Float = rawX[physicalIndex(index)]

    /** Reads raw Y at logical index [index] (`0` = oldest retained sample). */
    fun getRawY(index: Int): Float = rawY[physicalIndex(index)]

    /** Reads normalized X at logical index [index] (`0` = oldest retained sample). */
    fun getNormX(index: Int): Float = normX[physicalIndex(index)]

    /** Reads normalized Y at logical index [index] (`0` = oldest retained sample). */
    fun getNormY(index: Int): Float = normY[physicalIndex(index)]

    /** Reads monotonic uptime timestamp at logical index [index]. */
    fun getTimestampMs(index: Int): Long = timestampsMs[physicalIndex(index)]

    /** Reads pressure at logical index [index]. */
    fun getPressure(index: Int): Float = pressures[physicalIndex(index)]

    /** Copies logical normalized X values in oldest-to-newest order into a tight array. */
    fun copyNormX(): FloatArray = FloatArray(count) { i -> getNormX(i) }

    /** Copies logical normalized Y values in oldest-to-newest order into a tight array. */
    fun copyNormY(): FloatArray = FloatArray(count) { i -> getNormY(i) }

    /** Copies logical timestamps in oldest-to-newest order into a tight array. */
    fun copyTimestampsMs(): LongArray = LongArray(count) { i -> getTimestampMs(i) }

    /** Clears all buffered samples and unbinds the active gesture. */
    fun clear() {
        interiorHead = 0
        count = 0
        evictedCount = 0
        activePointerId = NO_POINTER
        layoutId = null
        cumulativePathLengthPx = 0f
    }

    private fun writeSlot(
        rawPxX: Float,
        rawPxY: Float,
        layoutNormX: Float,
        layoutNormY: Float,
        uptimeMs: Long,
        pressure: Float,
    ) {
        val slot =
            when {
                // Slot 0 is permanently pinned to the gesture start anchor.
                count == 0 -> {
                    count = 1
                    0
                }
                count < maxSamples -> {
                    val idx = 1 + ((interiorHead + (count - 1)) % interiorCap)
                    count++
                    idx
                }
                else -> {
                    // Ring full: overwrite the oldest interior sample, keeping start (slot 0)
                    // and the newest lift-off sample intact.
                    val idx = 1 + interiorHead
                    interiorHead = (interiorHead + 1) % interiorCap
                    evictedCount++
                    idx
                }
            }
        rawX[slot] = rawPxX
        rawY[slot] = rawPxY
        normX[slot] = layoutNormX
        normY[slot] = layoutNormY
        timestampsMs[slot] = uptimeMs
        pressures[slot] = pressure
    }

    private fun physicalIndex(logicalIndex: Int): Int {
        if (logicalIndex < 0 || logicalIndex >= count) {
            throw IndexOutOfBoundsException("Index $logicalIndex out of bounds for size $count")
        }
        return if (logicalIndex == 0) {
            0
        } else {
            1 + ((interiorHead + (logicalIndex - 1)) % interiorCap)
        }
    }

    companion object {
        const val DEFAULT_MAX_SAMPLES = 256
        const val DEFAULT_MIN_INTERVAL_MS = 12L
        const val DEFAULT_MIN_DISTANCE_SQ_PX = 9f
        private const val NO_POINTER = -1
    }
}
