// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputGestureStateMachineTest {
    private val layoutId = LayoutId("test-qwerty")
    private val keyO =
        KeyGeometry(
            keyId = "o",
            primaryChar = 'o',
            leftPx = 800f,
            topPx = 0f,
            rightPx = 900f,
            bottomPx = 100f,
            centerNorm = Vec2(8.5f, 0.5f),
            aspectRatio = 1f,
        )
    private val keyK =
        KeyGeometry(
            keyId = "k",
            primaryChar = 'k',
            leftPx = 750f,
            topPx = 100f,
            rightPx = 850f,
            bottomPx = 200f,
            centerNorm = Vec2(8.0f, 1.5f),
            aspectRatio = 1f,
        )
    private val layout =
        LayoutGeometrySnapshot(
            layoutId = layoutId,
            keyboardWidthPx = 1000f,
            keyboardHeightPx = 400f,
            keyWidthPx = 100f,
            keyHeightPx = 100f,
            keysById = mapOf("o" to keyO, "k" to keyK),
            keysByLowerChar = mapOf('o' to keyO, 'k' to keyK),
        )

    private fun sample(
        pointerId: Int,
        x: Float,
        y: Float,
        uptimeMs: Long,
    ) = TouchSample(
        pointerId = pointerId,
        rawPx = Vec2(x, y),
        layoutNorm = layout.toNormalized(x, y),
        uptimeMs = uptimeMs,
    )

    @Test
    fun `short adjacent glide ok activates gliding past origin bounds`() {
        val sm = InputGestureStateMachine()
        assertTrue(
            sm.onDown(
                sample = sample(0, 850f, 50f, 100L),
                originKey = keyO,
                isComposingAllowed = true,
                isSensitive = false,
            ) is GestureState.Tapping,
        )

        // Small stir keeps waiting instead of becoming a hold at 200ms.
        val stirring = sm.onMove(sample(0, 845f, 70f, 210L), layout)
        assertTrue(stirring is GestureState.Tapping)

        // Crossing past keyO's bottom edge by >= 10px toward keyK activates Gliding.
        val gliding = sm.onMove(sample(0, 820f, 118f, 240L), layout)
        assertTrue(gliding is GestureState.Gliding)
        assertEquals(layoutId, (gliding as GestureState.Gliding).layoutId)
    }

    @Test
    fun `post-tap cooldown blocks immediate glide misfire`() {
        val sm =
            InputGestureStateMachine(
                GestureStateMachineConfig(postTapCooldownMs = 60L, glideEscapePx = 10f),
            )
        sm.onDown(sample(0, 850f, 50f, 100L), keyO, isComposingAllowed = true, isSensitive = false)
        assertEquals(GestureState.Idle, sm.onUp(0, 140L))

        // Immediate next press escaping bounds within cooldown stays Tapping.
        sm.onDown(sample(1, 850f, 50f, 150L), keyO, isComposingAllowed = true, isSensitive = false)
        assertTrue(sm.onMove(sample(1, 820f, 120f, 180L), layout) is GestureState.Tapping)

        // Once cooldown passes, escape activates Gliding.
        assertTrue(sm.onMove(sample(1, 815f, 125f, 210L), layout) is GestureState.Gliding)
    }

    @Test
    fun `stationary hold transitions to Holding on tick`() {
        val sm = InputGestureStateMachine()
        sm.onDown(sample(0, 850f, 50f, 100L), keyO, isComposingAllowed = true, isSensitive = false)
        assertTrue(sm.onTick(250L) is GestureState.Tapping)
        assertTrue(sm.onTick(310L) is GestureState.Holding)
    }

    @Test
    fun `two-thumb overlapping pointer does not hijack active glide`() {
        val sm = InputGestureStateMachine()
        sm.onDown(sample(0, 850f, 50f, 100L), keyO, isComposingAllowed = true, isSensitive = false)
        assertTrue(sm.onMove(sample(0, 820f, 125f, 150L), layout) is GestureState.Gliding)

        // Second thumb down/up while pointer 0 glides leaves pointer 0 owning the glide.
        val during =
            sm.onDown(
                sample(1, 780f, 150f, 160L),
                keyK,
                isComposingAllowed = true,
                isSensitive = false,
            )
        assertTrue(during is GestureState.Gliding)
        assertEquals(0, (during as GestureState.Gliding).pointerId)
        assertTrue(sm.onUp(1, 180L) is GestureState.Gliding)
        assertEquals(GestureState.Idle, sm.onUp(0, 220L))
    }

    @Test
    fun `admission gate rejects sensitive, non-composing, and negative pointerId`() {
        assertFalse(InputAdmissionGate.canAdmit(false, isSensitive = false, pointerId = 0))
        assertFalse(InputAdmissionGate.canAdmit(true, isSensitive = true, pointerId = 0))
        assertFalse(InputAdmissionGate.canAdmit(true, isSensitive = false, pointerId = -1))
        assertTrue(InputAdmissionGate.canAdmit(true, isSensitive = false, pointerId = 0))

        val sm = InputGestureStateMachine()
        assertEquals(
            GestureState.Idle,
            sm.onDown(
                sample(0, 850f, 50f, 100L),
                keyO,
                isComposingAllowed = true,
                isSensitive = true,
            ),
        )
    }

    @Test
    fun `InputHistory ring buffer enforces 256 cap, thinning, and cumulative path length`() {
        val history =
            InputHistory(
                maxSamples = 256,
                minIntervalMs = 12L,
                minDistanceSqPx = 9f,
            )
        history.beginGesture(layoutId, sample(0, 0f, 0f, 0L))

        // Tiny move inside both time and squared-distance thresholds is thinned out.
        assertFalse(history.append(sample(0, 1f, 1f, 5L)))
        assertEquals(1, history.size)

        // Move meeting squared-distance threshold (dx = 4 -> 16 >= 9) is admitted.
        assertTrue(history.append(sample(0, 4f, 0f, 6L)))
        assertEquals(4f, history.cumulativePathLengthPx, 0.01f)

        // Feed 300 more samples; ring caps at 256 and tracks evictions.
        for (i in 1..300) {
            history.append(
                pointerId = 0,
                rawPxX = i * 5f,
                rawPxY = 0f,
                layoutNormX = i * 0.05f,
                layoutNormY = 0f,
                uptimeMs = i * 20L,
            )
        }
        assertEquals(256, history.size)
        assertTrue(history.evictedCount > 0)
        // Start anchor (index 0) and end anchor (last index) both survive overflow.
        assertEquals(0f, history.getRawX(0), 0.01f)
        assertEquals(0L, history.getTimestampMs(0))
        assertEquals(6_000L, history.getTimestampMs(history.size - 1))

        // Forced terminal lift-off sample is admitted even inside interval/distance thresholds.
        assertTrue(
            history.append(
                pointerId = 0,
                rawPxX = 1_500.5f,
                rawPxY = 0f,
                layoutNormX = 15.005f,
                layoutNormY = 0f,
                uptimeMs = 6_002L,
                force = true,
            ),
        )
        assertEquals(256, history.size)
        assertEquals(0f, history.getRawX(0), 0.01f)
        assertEquals(1_500.5f, history.getRawX(history.size - 1), 0.01f)
        assertEquals(6_002L, history.getTimestampMs(history.size - 1))
    }

    @Test
    fun `two-thumb overlapping taps preserve primary ownership and postTapCooldownMs`() {
        val sm =
            InputGestureStateMachine(
                GestureStateMachineConfig(postTapCooldownMs = 60L, glideEscapePx = 10f),
            )
        assertTrue(
            sm.onDown(
                sample(0, 850f, 50f, 100L),
                keyO,
                isComposingAllowed = true,
                isSensitive = false,
            ) is GestureState.Tapping,
        )
        // Second thumb lands while pointer 0 is still tapping: primary ownership stays pointer 0.
        val overlap =
            sm.onDown(
                sample(1, 780f, 150f, 120L),
                keyK,
                isComposingAllowed = true,
                isSensitive = false,
            )
        assertTrue(overlap is GestureState.Tapping)
        assertEquals(0, (overlap as GestureState.Tapping).pointerId)

        // Pointer 0 lifts at 130ms, then overlapping pointer 1 lifts later at 170ms.
        assertEquals(GestureState.Idle, sm.onUp(0, 130L))
        assertEquals(GestureState.Idle, sm.onUp(1, 170L))

        // Next gesture at 200ms is within 60ms of pointer 1's lift (170ms), so glide is blocked.
        sm.onDown(sample(2, 850f, 50f, 200L), keyO, isComposingAllowed = true, isSensitive = false)
        assertTrue(sm.onMove(sample(2, 815f, 125f, 215L), layout) is GestureState.Tapping)

        // Past 170 + 60 = 230ms, glide activates normally.
        assertTrue(sm.onMove(sample(2, 815f, 125f, 235L), layout) is GestureState.Gliding)
    }
}
