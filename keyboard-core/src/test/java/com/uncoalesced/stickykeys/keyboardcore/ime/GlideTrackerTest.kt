// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlideTrackerTest {
    @Test
    fun `registers keys and reports normalized centroids`() {
        val tracker = GlideTracker()
        tracker.register('h', Rect(100f, 100f, 200f, 200f))
        tracker.register('e', Rect(200f, 100f, 300f, 200f))

        tracker.begin(Offset(150f, 150f), uptimeMs = 100L)
        tracker.move(Offset(250f, 150f), uptimeMs = 120L)
        val handle = tracker.finishDeferred()!!
        val centroids = handle.keyCentroids
        val centroidH = centroids['h']
        val centroidE = centroids['e']

        assertNotNull(centroidH)
        assertNotNull(centroidE)

        // Width is 100px, center of H is (150, 150) -> normalized (1.5, 1.5)
        assertEquals(1.5f, centroidH!!.first, 0.01f)
        assertEquals(1.5f, centroidH.second, 0.01f)

        // Center of E is (250, 150) -> normalized (2.5, 1.5)
        assertEquals(2.5f, centroidE!!.first, 0.01f)
        assertEquals(1.5f, centroidE.second, 0.01f)
        assertEquals(2, tracker.inputHistory.size)
        assertEquals(100L, tracker.inputHistory.getTimestampMs(0))
        assertEquals(120L, tracker.inputHistory.getTimestampMs(1))
        PendingGlideStore.takeRaw(handle)
    }

    @Test
    fun `finishDeferred produces raw capture with usable BloomTrajectory and key centroids`() {
        val tracker = GlideTracker()
        tracker.register('h', Rect(0f, 0f, 100f, 100f))
        tracker.register('e', Rect(100f, 0f, 200f, 100f))
        tracker.register('l', Rect(200f, 0f, 300f, 100f))
        tracker.register('o', Rect(300f, 0f, 400f, 100f))

        tracker.begin(Offset(50f, 50f), uptimeMs = 10L)
        tracker.move(Offset(150f, 50f), uptimeMs = 30L)
        tracker.move(Offset(250f, 50f), uptimeMs = 50L)
        tracker.move(Offset(350f, 50f), uptimeMs = 70L)

        val handle = tracker.finishDeferred()
        assertNotNull(handle)
        val raw = PendingGlideStore.takeRaw(handle!!)
        assertNotNull(raw)
        val trajectory = raw!!.buildTrajectory()
        assertTrue(trajectory.isUsable)
        assertEquals(48, trajectory.count)
        assertTrue(handle.keyCentroids.containsKey('h'))
        assertTrue(handle.keyCentroids.containsKey('o'))
    }

    @Test
    fun `corner cutting across key gaps produces usable BloomTrajectory`() {
        val tracker = GlideTracker()
        // Register two keys spaced apart
        tracker.register('a', Rect(0f, 0f, 100f, 100f))
        tracker.register('z', Rect(200f, 200f, 300f, 300f))

        // Sweep diagonally across the gap
        tracker.begin(Offset(50f, 50f), uptimeMs = 10L)
        tracker.move(Offset(120f, 120f), uptimeMs = 25L) // in gap
        tracker.move(Offset(180f, 180f), uptimeMs = 40L) // in gap
        tracker.move(Offset(250f, 250f), uptimeMs = 55L) // in z

        val handle = tracker.finishDeferred()
        assertNotNull(handle)
        val raw = PendingGlideStore.takeRaw(handle!!)
        assertNotNull(raw)
        val trajectory = raw!!.buildTrajectory()
        assertTrue("Deferred trajectory must be usable", trajectory.isUsable)
        val legacy = raw.buildLegacyStroke()
        assertEquals('a', legacy.keys.first())
        assertEquals('z', legacy.keys.last())
    }

    @Test
    fun `forced terminal UP point within 6px is preserved`() {
        val tracker = GlideTracker()
        tracker.register('h', Rect(0f, 0f, 100f, 100f))
        tracker.register('i', Rect(100f, 0f, 200f, 100f))

        tracker.begin(Offset(50f, 50f), uptimeMs = 10L)
        tracker.move(Offset(150f, 50f), uptimeMs = 30L)
        // Within MIN_SAMPLE_DISTANCE_PX (2px away), dropped unless force = true.
        tracker.move(Offset(152f, 50f), uptimeMs = 35L, force = false)
        assertEquals(2, tracker.inputHistory.size)

        tracker.move(Offset(152f, 50f), uptimeMs = 40L, force = true)
        assertEquals(3, tracker.inputHistory.size)
        assertEquals(152f, tracker.inputHistory.getRawX(2), 0.01f)
        assertEquals(40L, tracker.inputHistory.getTimestampMs(2))

        val handle = tracker.finishDeferred()
        assertNotNull(handle)
        val raw = PendingGlideStore.takeRaw(handle!!)
        assertNotNull(raw)
        assertEquals(3, raw!!.count)
    }

    @Test
    fun `peekOrBuildTrajectory caches usable trajectory without consuming raw capture`() {
        val tracker = GlideTracker()
        tracker.register('h', Rect(0f, 0f, 100f, 100f))
        tracker.register('e', Rect(100f, 0f, 200f, 100f))
        tracker.register('l', Rect(200f, 0f, 300f, 100f))
        tracker.register('o', Rect(300f, 0f, 400f, 100f))

        tracker.begin(Offset(50f, 50f), uptimeMs = 10L)
        tracker.move(Offset(150f, 50f), uptimeMs = 30L)
        tracker.move(Offset(250f, 50f), uptimeMs = 50L)
        tracker.move(Offset(350f, 50f), uptimeMs = 70L)

        val handle = tracker.finishDeferred()!!
        val built = PendingGlideStore.peekOrBuildTrajectory(handle)
        assertNotNull(built)
        assertTrue(built!!.isUsable)
        assertTrue(PendingGlideStore.trajectoryFor(handle) === built)

        val cached = PendingGlideStore.peekOrBuildTrajectory(handle)
        assertTrue(cached === built)

        val raw = PendingGlideStore.takeRaw(handle)
        assertNotNull("Raw capture must stay intact for legacy fallback", raw)
    }
}
