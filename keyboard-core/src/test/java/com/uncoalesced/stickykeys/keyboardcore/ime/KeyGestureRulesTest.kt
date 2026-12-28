// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for slow short glides (e.g. `o -> k` over 260-450 ms) versus stationary
 * long-presses that should open alternate glyphs.
 */
class KeyGestureRulesTest {
    @Test
    fun `stationary hold past threshold triggers long press`() {
        assertEquals(
            PreGlideAction.LONG_PRESS,
            resolvePreGlideAction(glided = false, lifted = false, stirred = false),
        )
    }

    @Test
    fun `slow short glide displacement past stir cancels long press`() {
        assertEquals(
            PreGlideAction.COMMIT_TAP,
            resolvePreGlideAction(glided = false, lifted = false, stirred = true),
        )
    }

    @Test
    fun `escaped glide always wins even after slow movement`() {
        assertEquals(
            PreGlideAction.GLIDE,
            resolvePreGlideAction(glided = true, lifted = false, stirred = true),
        )
        assertEquals(
            PreGlideAction.GLIDE,
            resolvePreGlideAction(glided = true, lifted = true, stirred = true),
        )
    }

    @Test
    fun `lifted press without glide commits tap`() {
        assertEquals(
            PreGlideAction.COMMIT_TAP,
            resolvePreGlideAction(glided = false, lifted = true, stirred = false),
        )
    }

    @Test
    fun `remaining glide watch window shrinks from gesture start timestamp`() {
        assertEquals(500L, remainingGlideWatchMs(startUptimeMs = 1_000L, nowUptimeMs = 1_000L))
        assertEquals(320L, remainingGlideWatchMs(startUptimeMs = 1_000L, nowUptimeMs = 1_180L))
        assertEquals(50L, remainingGlideWatchMs(startUptimeMs = 1_000L, nowUptimeMs = 1_450L))
        assertEquals(0L, remainingGlideWatchMs(startUptimeMs = 1_000L, nowUptimeMs = 1_650L))
    }

    @Test
    fun `glide escape requires clearing key bounds plus escape dead zone`() {
        val oKey = Rect(left = 800f, top = 100f, right = 900f, bottom = 220f)
        // Still inside o key or within 10px edge tolerance -> not escaped.
        assertFalse(glideEscaped(oKey, Offset(850f, 160f), escapePx = 24f))
        assertFalse(glideEscaped(oKey, Offset(850f, 238f), escapePx = 24f))
        // Moved toward k key beyond edge + dead zone -> escaped into glide.
        assertTrue(glideEscaped(oKey, Offset(850f, 245f), escapePx = 24f))
    }
}
