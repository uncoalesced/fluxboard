// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.input

/**
 * Immutable geometry descriptor for a single key in a [LayoutGeometrySnapshot].
 *
 * Carries no hardcoded alphabet or row assumptions so non-QWERTY and future layouts share the
 * same spatial decoding and hit-testing contract.
 */
data class KeyGeometry(
    val keyId: String,
    val primaryChar: Char?,
    val leftPx: Float,
    val topPx: Float,
    val rightPx: Float,
    val bottomPx: Float,
    val centerNorm: Vec2,
    val aspectRatio: Float,
    val hitScaleMultiplier: Float = 1f,
) {
    val widthPx: Float
        get() = (rightPx - leftPx).coerceAtLeast(0f)

    val heightPx: Float
        get() = (bottomPx - topPx).coerceAtLeast(0f)

    val centerPx: Vec2
        get() = Vec2((leftPx + rightPx) * 0.5f, (topPx + bottomPx) * 0.5f)

    fun containsPx(
        x: Float,
        y: Float,
    ): Boolean = x >= leftPx && x <= rightPx && y >= topPx && y <= bottomPx
}

/**
 * Immutable snapshot of keyboard key geometry bound at the start of a gesture.
 *
 * Completely layout-agnostic: keys are indexed by opaque [KeyGeometry.keyId] and optional
 * lowercase [KeyGeometry.primaryChar] with zero `'a'..'z'` or 3-row assumptions.
 */
data class LayoutGeometrySnapshot(
    val layoutId: LayoutId,
    val keyboardWidthPx: Float,
    val keyboardHeightPx: Float,
    val keyWidthPx: Float,
    val keyHeightPx: Float,
    val keysById: Map<String, KeyGeometry>,
    val keysByLowerChar: Map<Char, KeyGeometry>,
) {
    /** Converts pixel coordinates into key-width normalized coordinates. */
    fun toNormalized(
        rawX: Float,
        rawY: Float,
    ): Vec2 {
        val normScale = keyWidthPx.coerceAtLeast(1f)
        return Vec2(rawX / normScale, rawY / normScale)
    }

    /** Finds the first registered key whose pixel bounds contain `(x, y)`. */
    fun keyAtPx(
        x: Float,
        y: Float,
    ): KeyGeometry? = keysById.values.firstOrNull { it.containsPx(x, y) }

    /** Looks up a key by character (case-insensitive). */
    fun keyForChar(ch: Char): KeyGeometry? = keysByLowerChar[ch.lowercaseChar()]
}
