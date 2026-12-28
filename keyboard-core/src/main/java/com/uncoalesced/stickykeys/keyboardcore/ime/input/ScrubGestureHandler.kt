// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.input

import kotlin.math.abs

/** Rectangular dead-zone exclusion region suppressing unintended scrub activation or jitter. */
data class ScrubExclusionRect(
    val leftPx: Float,
    val topPx: Float,
    val rightPx: Float,
    val bottomPx: Float,
) {
    fun contains(
        x: Float,
        y: Float,
    ): Boolean = x >= leftPx && x <= rightPx && y >= topPx && y <= bottomPx
}

/**
 * X-axis directional scrub handler supporting historical + current touch samples.
 *
 * Uses a rectangular dead-zone exclusion region and pure horizontal step thresholds (ignoring
 * vertical thumb jitter once scrubbing is active). Emits explicit [onScrubStart] so callers can
 * flush active composing text, plus [onScrubStep] / [onScrubDelete] / [onScrubEnd] events.
 */
class ScrubGestureHandler(
    private val activationPx: Float,
    private val stepPxForHeldMs: (Long) -> Float,
    private val exclusionRect: ScrubExclusionRect? = null,
    private val hapticMinIntervalMs: Long = DEFAULT_HAPTIC_MIN_INTERVAL_MS,
    private val onScrubStart: () -> Unit = {},
    private val onScrubStep: (direction: Int, hapticDue: Boolean) -> Unit = { _, _ -> },
    private val onScrubDelete: (wordSteps: Int) -> Unit = {},
    private val onScrubEnd: () -> Unit = {},
) {
    private var activePointerId: Int = NO_POINTER
    private var lastX: Float = 0f
    private var travelX: Float = 0f
    private var accumulatorX: Float = 0f
    private var scrubbing: Boolean = false
    private var scrubStartMs: Long = 0L
    private var lastHapticMs: Long = 0L
    private var deleteMode: Boolean = false

    val isScrubbing: Boolean
        get() = scrubbing

    /** Initializes tracking on pointer down. */
    fun begin(
        sample: TouchSample,
        deleteScrubMode: Boolean = false,
    ) {
        activePointerId = sample.pointerId
        lastX = sample.rawPx.x
        travelX = 0f
        accumulatorX = 0f
        scrubbing = false
        scrubStartMs = 0L
        lastHapticMs = 0L
        deleteMode = deleteScrubMode
    }

    /**
     * Drains [historicalSamples] followed by [currentSample] in chronological order.
     *
     * Returns `true` if any event was consumed by an active or newly activated scrub gesture.
     */
    fun processBatch(
        historicalSamples: List<TouchSample>,
        currentSample: TouchSample,
    ): Boolean {
        var consumed = false
        for (sample in historicalSamples) {
            if (processSample(sample)) consumed = true
        }
        if (processSample(currentSample)) consumed = true
        return consumed
    }

    /** Processes a single historical or current sample along the X axis only. */
    fun processSample(sample: TouchSample): Boolean {
        if (sample.pointerId != activePointerId) return false
        val x = sample.rawPx.x
        val y = sample.rawPx.y
        val dx = x - lastX
        lastX = x

        if (!scrubbing) {
            if (exclusionRect != null && exclusionRect.contains(x, y)) {
                return false
            }
            // Y jitter is intentionally ignored for directional step accumulation.
            travelX += dx
            val meetsDirection =
                if (deleteMode) {
                    -travelX >= activationPx
                } else {
                    abs(travelX) >= activationPx
                }
            if (meetsDirection) {
                scrubbing = true
                scrubStartMs = sample.uptimeMs
                val direction = if (travelX > 0f) 1 else -1
                val excess = travelX - direction * activationPx
                accumulatorX = if (deleteMode && excess > 0f) 0f else excess
                onScrubStart()
                if (deleteMode) {
                    onScrubDelete(1)
                } else {
                    onScrubStep(direction, true)
                }
                lastHapticMs = sample.uptimeMs
                return true
            }
            return false
        }

        accumulatorX += dx
        val heldMs = (sample.uptimeMs - scrubStartMs).coerceAtLeast(0L)
        val stepPx = stepPxForHeldMs(heldMs)
        if (stepPx <= 0f) return true

        while (abs(accumulatorX) >= stepPx) {
            val direction = if (accumulatorX > 0f) 1 else -1
            val hapticDue = (sample.uptimeMs - lastHapticMs) >= hapticMinIntervalMs
            if (deleteMode) {
                if (direction < 0) {
                    onScrubDelete(1)
                }
            } else {
                onScrubStep(direction, hapticDue)
            }
            if (hapticDue) lastHapticMs = sample.uptimeMs
            accumulatorX -= direction * stepPx
        }
        return true
    }

    /** Ends tracking; returns `true` when the gesture completed as a scrub (not a tap). */
    fun finish(): Boolean {
        val wasScrubbing = scrubbing
        reset()
        if (wasScrubbing) {
            onScrubEnd()
        }
        return wasScrubbing
    }

    fun reset() {
        activePointerId = NO_POINTER
        lastX = 0f
        travelX = 0f
        accumulatorX = 0f
        scrubbing = false
        scrubStartMs = 0L
        lastHapticMs = 0L
        deleteMode = false
    }

    companion object {
        const val DEFAULT_HAPTIC_MIN_INTERVAL_MS = 28L
        private const val NO_POINTER = -1
    }
}
