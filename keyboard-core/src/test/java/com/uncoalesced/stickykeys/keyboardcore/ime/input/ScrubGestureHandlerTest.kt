// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrubGestureHandlerTest {
    private fun sample(
        x: Float,
        y: Float,
        uptimeMs: Long,
        pointerId: Int = 0,
    ) = TouchSample(
        pointerId = pointerId,
        rawPx = Vec2(x, y),
        layoutNorm = Vec2(x / 100f, y / 100f),
        uptimeMs = uptimeMs,
    )

    @Test
    fun `X-axis step threshold fires scrub start, steps, and ignores Y jitter`() {
        var started = 0
        var ended = 0
        val steps = mutableListOf<Int>()
        val handler =
            ScrubGestureHandler(
                activationPx = 20f,
                stepPxForHeldMs = { 10f },
                onScrubStart = { started++ },
                onScrubStep = { dir, _ -> steps += dir },
                onScrubEnd = { ended++ },
            )

        handler.begin(sample(100f, 50f, 0L))
        // Pure vertical movement does not activate scrub.
        assertFalse(handler.processSample(sample(105f, 180f, 20L)))
        assertEquals(0, started)

        // Crossing +20px on X activates and emits initial +1 step.
        assertTrue(handler.processSample(sample(122f, 200f, 40L)))
        assertEquals(1, started)
        assertEquals(listOf(1), steps)

        // Further horizontal travel with wild Y jitter emits exact X steps only.
        assertTrue(handler.processSample(sample(145f, 20f, 80L)))
        assertEquals(listOf(1, 1, 1), steps)

        assertTrue(handler.finish())
        assertEquals(1, ended)
    }

    @Test
    fun `rectangular exclusion dead-zone suppresses activation inside rect`() {
        var started = 0
        val handler =
            ScrubGestureHandler(
                activationPx = 18f,
                stepPxForHeldMs = { 10f },
                exclusionRect =
                    ScrubExclusionRect(
                        leftPx = 80f,
                        topPx = 0f,
                        rightPx = 140f,
                        bottomPx = 100f,
                    ),
                onScrubStart = { started++ },
            )

        handler.begin(sample(100f, 50f, 0L))
        // Inside exclusion rect even though dx = +30px > activationPx.
        assertFalse(handler.processSample(sample(130f, 50f, 20L)))
        assertEquals(0, started)
        assertFalse(handler.isScrubbing)

        // Leaving exclusion rect allows activation on subsequent move.
        assertTrue(handler.processSample(sample(160f, 50f, 40L)))
        assertEquals(1, started)
        assertTrue(handler.isScrubbing)
    }

    @Test
    fun `historical samples are drained in chronological order for scrub delete`() {
        var started = 0
        var deletedWords = 0
        val handler =
            ScrubGestureHandler(
                activationPx = 30f,
                stepPxForHeldMs = { 20f },
                onScrubStart = { started++ },
                onScrubDelete = { count -> deletedWords += count },
            )

        handler.begin(sample(200f, 50f, 0L), deleteScrubMode = true)
        val consumed =
            handler.processBatch(
                historicalSamples =
                    listOf(
                        sample(180f, 50f, 10L),
                        sample(165f, 50f, 20L),
                    ),
                currentSample = sample(140f, 50f, 30L),
            )

        assertTrue(consumed)
        assertEquals(1, started)
        // Activation at 165 (-35px -> 1 delete), then -25px more -> 1 step delete = 2 total.
        assertEquals(2, deletedWords)
    }
}
