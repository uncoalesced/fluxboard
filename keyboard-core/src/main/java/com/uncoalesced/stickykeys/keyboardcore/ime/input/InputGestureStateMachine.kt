// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.input

import kotlin.math.abs
import kotlin.math.hypot

/** High-level gesture states produced by [InputGestureStateMachine]. */
sealed interface GestureState {
    data object Idle : GestureState

    data class Tapping(
        val pointerId: Int,
        val downUptimeMs: Long,
        val originKeyId: String,
    ) : GestureState

    data class Gliding(
        val pointerId: Int,
        val layoutId: LayoutId,
        val startUptimeMs: Long,
    ) : GestureState

    data class Holding(
        val pointerId: Int,
        val downUptimeMs: Long,
        val originKeyId: String,
    ) : GestureState

    data class Scrubbing(
        val pointerId: Int,
        val startUptimeMs: Long,
    ) : GestureState
}

/** Tuning parameters for [InputGestureStateMachine] (calibrated on replay traces). */
data class GestureStateMachineConfig(
    val postTapCooldownMs: Long = 45L,
    val longPressMs: Long = 200L,
    val glideWatchMs: Long = 350L,
    val glideEscapePx: Float = 10f,
    val glideStirPx: Float = 10f,
    val scrubActivationPx: Float = 18f,
)

/**
 * Deterministic gesture state machine with post-tap glide cooldown and per-pointer isolation.
 *
 * Prevents fast two-thumb overlapping taps from misfiring as glides while preserving short
 * adjacent glides (e.g. `"ok"`) once the finger escapes its origin key bounds past cooldown.
 */
class InputGestureStateMachine(
    private val config: GestureStateMachineConfig = GestureStateMachineConfig(),
) {
    var state: GestureState = GestureState.Idle
        private set

    private var lastTapUpMs: Long = Long.MIN_VALUE / 2
    private val overlappingTapPointers = HashMap<Int, Long>()
    private var activeDownPos: Vec2 = Vec2(0f, 0f)
    private var activeTravelPx: Float = 0f
    private var activeKeyBounds: KeyGeometry? = null
    private var activeIsScrubKey: Boolean = false
    private var activeIsGlideEligible: Boolean = false

    /** Handles pointer down; returns the new [GestureState]. */
    fun onDown(
        sample: TouchSample,
        originKey: KeyGeometry,
        isComposingAllowed: Boolean,
        isSensitive: Boolean,
        isScrubKey: Boolean = false,
        isGlideEligible: Boolean = originKey.primaryChar?.isLetter() == true,
    ): GestureState {
        if (!InputAdmissionGate.canAdmit(isComposingAllowed, isSensitive, sample.pointerId)) {
            return state
        }
        // Two-thumb overlap: preserve active gesture ownership while still tracking overlapping
        // tap releases so post-tap cooldown cannot be bypassed.
        val current = state
        if (current !is GestureState.Idle) {
            if (current is GestureState.Tapping || current is GestureState.Holding) {
                overlappingTapPointers[sample.pointerId] = sample.uptimeMs
            }
            return current
        }
        activeDownPos = sample.rawPx
        activeTravelPx = 0f
        activeKeyBounds = originKey
        activeIsScrubKey = isScrubKey
        activeIsGlideEligible = isGlideEligible
        state =
            GestureState.Tapping(
                pointerId = sample.pointerId,
                downUptimeMs = sample.uptimeMs,
                originKeyId = originKey.keyId,
            )
        return state
    }

    /** Handles a historical or current pointer move for [sample]. */
    fun onMove(
        sample: TouchSample,
        layout: LayoutGeometrySnapshot,
    ): GestureState {
        val current = state
        when (current) {
            GestureState.Idle,
            is GestureState.Holding,
            -> return current
            is GestureState.Gliding,
            is GestureState.Scrubbing,
            -> return current
            is GestureState.Tapping -> {
                if (sample.pointerId != current.pointerId) return current
                val dx = sample.rawPx.x - activeDownPos.x
                val dy = sample.rawPx.y - activeDownPos.y
                val dist = hypot(dx, dy)
                if (dist > activeTravelPx) activeTravelPx = dist

                if (activeIsScrubKey) {
                    if (abs(dx) >= config.scrubActivationPx && abs(dx) > abs(dy)) {
                        state =
                            GestureState.Scrubbing(
                                pointerId = sample.pointerId,
                                startUptimeMs = sample.uptimeMs,
                            )
                    }
                    return state
                }

                val elapsed = (sample.uptimeMs - current.downUptimeMs).coerceAtLeast(0L)
                val cooldownPassed = (sample.uptimeMs - lastTapUpMs) >= config.postTapCooldownMs
                val bounds = activeKeyBounds
                if (activeIsGlideEligible &&
                    cooldownPassed &&
                    bounds != null &&
                    escapedBounds(bounds, sample.rawPx, config.glideEscapePx)
                ) {
                    state =
                        GestureState.Gliding(
                            pointerId = sample.pointerId,
                            layoutId = layout.layoutId,
                            startUptimeMs = sample.uptimeMs,
                        )
                    return state
                }

                val holdDeadline =
                    if (activeTravelPx >= config.glideStirPx) {
                        config.glideWatchMs
                    } else {
                        config.longPressMs
                    }
                if (elapsed >= holdDeadline) {
                    state =
                        GestureState.Holding(
                            pointerId = sample.pointerId,
                            downUptimeMs = current.downUptimeMs,
                            originKeyId = current.originKeyId,
                        )
                }
                return state
            }
        }
    }

    /** Checks timer progression when no move event arrives while a finger is resting. */
    fun onTick(uptimeMs: Long): GestureState {
        val current = state as? GestureState.Tapping ?: return state
        if (activeIsScrubKey) return state
        val elapsed = (uptimeMs - current.downUptimeMs).coerceAtLeast(0L)
        val deadline =
            if (activeTravelPx >= config.glideStirPx) config.glideWatchMs else config.longPressMs
        if (elapsed >= deadline) {
            state =
                GestureState.Holding(
                    pointerId = current.pointerId,
                    downUptimeMs = current.downUptimeMs,
                    originKeyId = current.originKeyId,
                )
        }
        return state
    }

    /** Handles pointer up for [pointerId], recording tap cooldown when finishing a tap. */
    fun onUp(
        pointerId: Int,
        uptimeMs: Long,
    ): GestureState {
        val current = state
        if (overlappingTapPointers.remove(pointerId) != null) {
            if (uptimeMs > lastTapUpMs) {
                lastTapUpMs = uptimeMs
            }
            return current
        }
        val matchesOwner =
            when (current) {
                GestureState.Idle -> false
                is GestureState.Tapping -> current.pointerId == pointerId
                is GestureState.Gliding -> current.pointerId == pointerId
                is GestureState.Holding -> current.pointerId == pointerId
                is GestureState.Scrubbing -> current.pointerId == pointerId
            }
        if (!matchesOwner) return current
        if (current is GestureState.Tapping && uptimeMs > lastTapUpMs) {
            lastTapUpMs = uptimeMs
        }
        resetState()
        return GestureState.Idle
    }

    /** Resets the machine back to [GestureState.Idle] immediately. */
    fun cancel() {
        overlappingTapPointers.clear()
        resetState()
    }

    private fun resetState() {
        state = GestureState.Idle
        activeTravelPx = 0f
        activeKeyBounds = null
        activeIsScrubKey = false
        activeIsGlideEligible = false
    }

    private fun escapedBounds(
        bounds: KeyGeometry,
        point: Vec2,
        escapePx: Float,
    ): Boolean {
        if (bounds.containsPx(point.x, point.y)) return false
        val dx = maxOf(bounds.leftPx - point.x, point.x - bounds.rightPx, 0f)
        val dy = maxOf(bounds.topPx - point.y, point.y - bounds.bottomPx, 0f)
        return hypot(dx, dy) >= escapePx
    }
}
