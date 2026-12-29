// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.hypot

// The space-bar scrub and hold-first 2D trackpad.

/**
 * How far the finger must travel sideways before a space-bar press becomes a 1D horizontal scrub.
 */
internal const val SCRUB_ACTIVATION_DP = 18f

/** Hold duration on the spacebar before unlocking full 2D (Left/Right/Up/Down) trackpad mode. */
internal const val TRACKPAD_HOLD_MS = 220L

/** Maximum drift allowed during the hold window before 2D trackpad hold-entry is cancelled. */
internal const val TRACKPAD_HOLD_SLOP_DP = 10f

/** Vertical finger travel per visual line step while 2D trackpad mode is active. */
internal const val TRACKPAD_VERTICAL_STEP_DP = 24f

/** Finger travel per caret step at the start of a scrub. */
private const val SCRUB_STEP_START_DP = 14f

/** Finger travel per caret step once the drag has been sustained. */
private const val SCRUB_STEP_MIN_DP = 4f

/** Sustained dragging only starts winding up after this long, so short corrections stay 1:1. */
private const val SCRUB_ACCEL_DELAY_MS = 250L

/** How long the ramp from the start step to the minimum step takes. */
private const val SCRUB_ACCEL_RAMP_MS = 1200f

/** Floor between scrub haptics, so the accelerated end does not become a continuous buzz. */
private const val SCRUB_HAPTIC_MIN_INTERVAL_MS = 28L

/**
 * Finger travel required for one caret step, given how long the scrub has been running.
 */
internal fun scrubStepDp(heldMillis: Long): Float {
    val past = (heldMillis - SCRUB_ACCEL_DELAY_MS).coerceAtLeast(0L)
    val progress = (past / SCRUB_ACCEL_RAMP_MS).coerceIn(0f, 1f)
    return SCRUB_STEP_START_DP + (SCRUB_STEP_MIN_DP - SCRUB_STEP_START_DP) * progress
}

/**
 * Pure state machine backing [runScrub] so 1D sideways scrub and hold-first 2D trackpad logic
 * can be unit-tested without a touch screen.
 */
internal class SpacebarScrubTracker(
    private val activationPx: Float,
    private val verticalStepPx: Float,
    private val holdSlopPx: Float,
    private val stepPxFor: (Long) -> Float,
    private val onScrub: (CursorMove?, Boolean) -> Unit,
    private val onTrackpadActiveChange: (Boolean) -> Unit = {},
    private val onTrackpadEntered: () -> Unit = {},
) {
    var scrubbing: Boolean = false
        private set
    var is2DTrackpad: Boolean = false
        private set
    var holdCancelled: Boolean = false
        private set

    private var travelX: Float = 0f
    private var travelY: Float = 0f
    private var maxDrift: Float = 0f
    private var accumulatorX: Float = 0f
    private var accumulatorY: Float = 0f
    private var scrubStartedAt: Long = 0L
    private var lastHapticAt: Long = 0L

    /** Processes one pointer delta. Returns `true` when the gesture consumed movement. */
    fun onMove(
        dx: Float,
        dy: Float,
        uptimeMs: Long,
    ): Boolean {
        travelX += dx
        travelY += dy
        val drift = hypot(travelX, travelY)
        if (drift > maxDrift) maxDrift = drift

        if (!scrubbing) {
            // Immediate sideways drag activates 1D Left/Right scrub without entering 2D dim mode.
            if (abs(travelX) >= activationPx && abs(travelX) > abs(travelY)) {
                scrubbing = true
                is2DTrackpad = false
                scrubStartedAt = uptimeMs
                accumulatorX = 0f
                accumulatorY = 0f
                onScrub(if (travelX > 0f) CursorMove.RIGHT else CursorMove.LEFT, true)
                lastHapticAt = uptimeMs
                return true
            }
            if (maxDrift > holdSlopPx) {
                holdCancelled = true
            }
            return false
        }

        accumulatorX += dx
        val held = (uptimeMs - scrubStartedAt).coerceAtLeast(0L)
        val stepX = stepPxFor(held)
        while (abs(accumulatorX) >= stepX && stepX > 0f) {
            val dir = if (accumulatorX > 0f) CursorMove.RIGHT else CursorMove.LEFT
            val hapticDue = uptimeMs - lastHapticAt >= SCRUB_HAPTIC_MIN_INTERVAL_MS
            onScrub(dir, hapticDue)
            if (hapticDue) lastHapticAt = uptimeMs
            accumulatorX -= (if (accumulatorX > 0f) 1f else -1f) * stepX
        }

        if (is2DTrackpad && verticalStepPx > 0f) {
            accumulatorY += dy
            while (abs(accumulatorY) >= verticalStepPx) {
                val dir = if (accumulatorY > 0f) CursorMove.DOWN else CursorMove.UP
                val hapticDue = uptimeMs - lastHapticAt >= SCRUB_HAPTIC_MIN_INTERVAL_MS
                onScrub(dir, hapticDue)
                if (hapticDue) lastHapticAt = uptimeMs
                accumulatorY -= (if (accumulatorY > 0f) 1f else -1f) * verticalStepPx
            }
        }
        return true
    }

    /** Called when the stationary [TRACKPAD_HOLD_MS] timer expires while finger is still down. */
    fun onHoldTimeout(uptimeMs: Long): Boolean {
        if (scrubbing || holdCancelled) return false
        scrubbing = true
        is2DTrackpad = true
        scrubStartedAt = uptimeMs
        accumulatorX = 0f
        accumulatorY = 0f
        lastHapticAt = uptimeMs
        onTrackpadActiveChange(true)
        onTrackpadEntered()
        return true
    }

    /** Cleans up any active 2D visual cue; safe to invoke inside `finally`. */
    fun releaseVisualState() {
        if (is2DTrackpad) {
            is2DTrackpad = false
            onTrackpadActiveChange(false)
        }
    }
}

/**
 * Space-bar gesture detector supporting:
 * - quick tap -> [onTap] (commits space)
 * - immediate sideways drag past [activationPx] -> 1D horizontal scrub (`LEFT` / `RIGHT`)
 * - stationary hold for [TRACKPAD_HOLD_MS] -> 2D trackpad (`LEFT`/`RIGHT`/`UP`/`DOWN`) with visual
 *   dim callback [onTrackpadActiveChange] and haptic confirmation [onTrackpadEntered].
 */
internal suspend fun AwaitPointerEventScope.runScrub(
    activationPx: Float,
    verticalStepPx: Float,
    holdSlopPx: Float,
    stepPxFor: (Long) -> Float,
    onScrub: (CursorMove?, Boolean) -> Unit,
    onTrackpadActiveChange: (Boolean) -> Unit = {},
    onTrackpadEntered: () -> Unit = {},
    onTap: () -> Unit,
) {
    val tracker =
        SpacebarScrubTracker(
            activationPx = activationPx,
            verticalStepPx = verticalStepPx,
            holdSlopPx = holdSlopPx,
            stepPxFor = stepPxFor,
            onScrub = onScrub,
            onTrackpadActiveChange = onTrackpadActiveChange,
            onTrackpadEntered = onTrackpadEntered,
        )
    var releasedCleanly = false
    var lastEventUptimeMs = 0L

    try {
        val holdWindowResult =
            withTimeoutOrNull(TRACKPAD_HOLD_MS) {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: return@withTimeoutOrNull false
                    lastEventUptimeMs = change.uptimeMillis
                    val delta = change.positionChange()
                    if (tracker.onMove(delta.x, delta.y, change.uptimeMillis)) {
                        change.consume()
                    }
                    if (!change.pressed) {
                        releasedCleanly = true
                        return@withTimeoutOrNull true
                    }
                    if (tracker.scrubbing || tracker.holdCancelled) {
                        return@withTimeoutOrNull false
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                false
            }

        if (holdWindowResult == null) {
            tracker.onHoldTimeout(lastEventUptimeMs)
        }

        if (!releasedCleanly) {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull() ?: break
                lastEventUptimeMs = change.uptimeMillis
                val delta = change.positionChange()
                if (tracker.onMove(delta.x, delta.y, change.uptimeMillis)) {
                    change.consume()
                }
                if (!change.pressed) {
                    releasedCleanly = true
                    break
                }
            }
        }
    } finally {
        tracker.releaseVisualState()
    }

    if (tracker.scrubbing) {
        onScrub(null, false)
    } else if (releasedCleanly) {
        onTap()
    }
}
