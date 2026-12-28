// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.input

/** Stable identifier for a keyboard layout configuration (independent of row count or locale). */
@JvmInline
value class LayoutId(
    val value: String,
)

/** Lightweight 2D coordinate vector avoiding Compose runtime allocation in input loops. */
data class Vec2(
    val x: Float,
    val y: Float,
)

/**
 * Immutable touch sample captured from a historical or current motion event.
 *
 * [layoutNorm] expresses coordinates in the active [LayoutGeometrySnapshot]'s normalized space
 * while [rawPx] retains original root/local pixels for exact hit-testing and scrub tracking.
 */
data class TouchSample(
    val pointerId: Int,
    val rawPx: Vec2,
    val layoutNorm: Vec2,
    val uptimeMs: Long,
    val pressure: Float = 1f,
)
