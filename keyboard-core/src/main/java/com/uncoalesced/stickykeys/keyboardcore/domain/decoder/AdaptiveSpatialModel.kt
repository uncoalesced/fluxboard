// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import com.uncoalesced.stickykeys.keyboardcore.ime.input.LayoutId
import com.uncoalesced.stickykeys.keyboardcore.ime.input.Vec2

/** Adaptive spatial parameters learned per `(LayoutId, keyId / codePoint)`. */
data class KeySpatialStats(
    val tapOffsetNorm: Vec2 = Vec2(0f, 0f),
    val tapVarianceNorm: Vec2 = Vec2(DEFAULT_VARIANCE, DEFAULT_VARIANCE),
    val glideOffsetNorm: Vec2 = Vec2(0f, 0f),
    val sampleCount: Int = 0,
) {
    companion object {
        const val DEFAULT_VARIANCE = 0.08f
    }
}

/**
 * Layout-agnostic spatial adaptation model unifying tap hitbox centroids/variances and glide
 * trajectory offsets under `(LayoutId, keyId / codePoint)`.
 */
interface AdaptiveSpatialModel {
    /** Returns learned spatial stats for [keyId] on [layoutId], or default stats if unseen. */
    fun statsForKey(
        layoutId: LayoutId,
        keyId: String,
    ): KeySpatialStats

    /** Returns learned spatial stats for Unicode [codePoint] on [layoutId]. */
    fun statsForCodePoint(
        layoutId: LayoutId,
        codePoint: Int,
    ): KeySpatialStats

    /** Records an accepted tap observation (skipped when [isSensitive] is true). */
    fun recordTap(
        layoutId: LayoutId,
        keyId: String,
        codePoint: Int,
        offsetNorm: Vec2,
        isSensitive: Boolean,
    )

    /** Records an accepted glide observation (skipped when [isSensitive] is true). */
    fun recordGlide(
        layoutId: LayoutId,
        keyId: String,
        codePoint: Int,
        offsetNorm: Vec2,
        isSensitive: Boolean,
    )

    /**
     * Restores persisted spatial statistics including sample counts so restoration takes effect.
     */
    fun restore(
        layoutId: LayoutId,
        entries: Map<String, KeySpatialStats>,
    )

    /** Rolls back the most recent adaptation batch, returning `true` when restored. */
    fun rollbackLast(): Boolean

    /** Clears all learned offsets for [layoutId], or all layouts when [layoutId] is `null`. */
    fun reset(layoutId: LayoutId? = null)
}
