// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FastTypingGlideGuardTest {
    @Test
    fun `rolling wpm returns zero below minimum samples or after burst gap`() {
        assertEquals(0f, computeRollingWpm(longArrayOf(100L, 260L), 2, 300L), 0.01f)
        assertEquals(
            0f,
            computeRollingWpm(
                timestampsMs = longArrayOf(100L, 260L, 420L),
                count = 3,
                nowUptimeMs = 420L + FAST_TYPING_BURST_GAP_MS + 1L,
            ),
            0.01f,
        )
    }

    @Test
    fun `rolling wpm accurately tracks 35 60 75 and 90 wpm`() {
        // 5 chars/word: avg interval = 12000 / WPM
        // 35 WPM -> ~343 ms; 60 WPM -> 200 ms; 75 WPM -> 160 ms; 90 WPM -> ~133 ms
        val at35 = longArrayOf(0L, 343L, 686L, 1_029L)
        assertEquals(35f, computeRollingWpm(at35, 4, 1_100L), 1f)

        val at60 = longArrayOf(0L, 200L, 400L, 600L)
        assertEquals(60f, computeRollingWpm(at60, 4, 650L), 0.5f)

        val at75 = longArrayOf(0L, 160L, 320L, 480L)
        assertEquals(75f, computeRollingWpm(at75, 4, 520L), 0.5f)

        val at90 = longArrayOf(0L, 133L, 267L, 400L)
        assertEquals(90f, computeRollingWpm(at90, 4, 440L), 1f)
    }

    @Test
    fun `adaptive glide delay scales from 0ms below 60 wpm to 10-50ms at 60-90 plus wpm`() {
        assertEquals(0L, adaptiveGlideDelayMs(0f))
        assertEquals(0L, adaptiveGlideDelayMs(55f))
        assertEquals(0L, adaptiveGlideDelayMs(59.9f))
        assertEquals(10L, adaptiveGlideDelayMs(60f))
        assertEquals(30L, adaptiveGlideDelayMs(75f))
        assertEquals(50L, adaptiveGlideDelayMs(90f))
        assertEquals(50L, adaptiveGlideDelayMs(120f))
    }

    @Test
    fun `adaptive escape dead zone scales from 10dp to 16dp between 60 and 90 plus wpm`() {
        assertEquals(10f, adaptiveGlideEscapeDp(0f), 0.01f)
        assertEquals(10f, adaptiveGlideEscapeDp(59.9f), 0.01f)
        assertEquals(10f, adaptiveGlideEscapeDp(60f), 0.01f)
        assertEquals(13f, adaptiveGlideEscapeDp(75f), 0.01f)
        assertEquals(16f, adaptiveGlideEscapeDp(90f), 0.01f)
        assertEquals(16f, adaptiveGlideEscapeDp(130f), 0.01f)
    }

    @Test
    fun `lift off sample never promotes to glide`() {
        assertFalse(
            canActivateGlide(
                pressed = false,
                activeTapPointers = 1,
                elapsedSinceDownMs = 120L,
                sinceLastTapUpMs = 200L,
                requiredDelayMs = 0L,
                escaped = true,
            ),
        )
    }

    @Test
    fun `75 wpm two thumb burst blocks false glides during rolled taps`() {
        val tracker = GlideTracker()
        // Warm up rolling cadence at ~75 WPM (160 ms between downs, 40 ms dwell).
        var t = 1_000L
        repeat(6) { i ->
            val pointerId = (i % 2).toLong()
            tracker.onLetterDown(pointerId, t)
            tracker.onLetterTapUp(pointerId, t, t + 40L)
            t += 160L
        }

        // Next rapid tap rolls past edge while dwell is only 25 ms -> blocked.
        val liveWpm = tracker.onLetterDown(0L, t)
        assertTrue("Expected fast cadence >= 70 WPM, got $liveWpm", liveWpm >= 70f)
        val requiredDelay = adaptiveGlideDelayMs(liveWpm)
        assertTrue(requiredDelay in 20L..50L)

        // Overlapping second thumb lands -> multi-pointer guard blocks glide.
        tracker.onLetterDown(1L, t + 10L)
        assertFalse(
            canActivateGlide(
                pressed = true,
                activeTapPointers = tracker.activeTapPointerCount(),
                elapsedSinceDownMs = 45L,
                sinceLastTapUpMs = (t + 45L) - tracker.lastTapUpUptimeMs(),
                requiredDelayMs = requiredDelay,
                escaped = true,
            ),
        )

        // Release second thumb, check early elapsed before delay -> still blocked.
        tracker.onLetterTapUp(1L, t + 10L, t + 35L)
        assertFalse(
            canActivateGlide(
                pressed = true,
                activeTapPointers = tracker.activeTapPointerCount(),
                elapsedSinceDownMs = requiredDelay - 5L,
                sinceLastTapUpMs = (t + 55L) - tracker.lastTapUpUptimeMs(),
                requiredDelayMs = requiredDelay,
                escaped = true,
            ),
        )
        tracker.onLetterTapUp(0L, t, t + 40L)
    }

    @Test
    fun `deliberate single finger glide activates after 80 wpm burst`() {
        val tracker = GlideTracker()
        var t = 2_000L
        repeat(5) { i ->
            val p = (i % 2).toLong()
            tracker.onLetterDown(p, t)
            tracker.onLetterTapUp(p, t, t + 35L)
            t += 150L
        }

        val liveWpm = tracker.onLetterDown(0L, t)
        val requiredDelay = adaptiveGlideDelayMs(liveWpm)
        assertTrue(liveWpm >= 75f)
        assertTrue(
            canActivateGlide(
                pressed = true,
                activeTapPointers = tracker.activeTapPointerCount(),
                elapsedSinceDownMs = 65L,
                sinceLastTapUpMs = (t + 65L) - tracker.lastTapUpUptimeMs(),
                requiredDelayMs = requiredDelay,
                escaped = true,
            ),
        )
        tracker.onLetterGestureEnd(0L)
    }
}
