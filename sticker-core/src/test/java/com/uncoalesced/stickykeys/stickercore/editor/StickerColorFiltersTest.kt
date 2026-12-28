// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerColorFiltersTest {
    @Test
    fun `identity adjustments report isIdentity and produce identity matrix`() {
        val adj = FilterAdjustments()
        assertTrue(adj.isIdentity)
        val m = buildColorMatrixValues(adj)
        assertEquals(20, m.size)
        assertEquals(1f, m[0], 0.0001f)
        assertEquals(1f, m[6], 0.0001f)
        assertEquals(1f, m[12], 0.0001f)
        assertEquals(1f, m[18], 0.0001f)
        assertEquals(0f, m[4], 0.0001f)
    }

    @Test
    fun `bw preset equalizes RGB row luminance weights`() {
        val adj = FilterAdjustments(preset = StickerFilterPreset.BW)
        assertFalse(adj.isIdentity)
        val m = buildColorMatrixValues(adj)
        // Row 0, 1, 2 must match so output R == G == B for any pixel.
        assertEquals(m[0], m[5], 0.0001f)
        assertEquals(m[1], m[6], 0.0001f)
        assertEquals(m[2], m[7], 0.0001f)
        assertEquals(m[0] + m[1] + m[2], 1f, 0.001f)
    }

    @Test
    fun `all presets produce finite 20-element matrices with alpha preserved`() {
        for (preset in StickerFilterPreset.entries) {
            val m = buildColorMatrixValues(FilterAdjustments(preset = preset))
            assertEquals(20, m.size)
            assertTrue(m.all { it.isFinite() })
            assertEquals(0f, m[15], 0.0001f)
            assertEquals(0f, m[16], 0.0001f)
            assertEquals(0f, m[17], 0.0001f)
            assertEquals(1f, m[18], 0.0001f)
            assertEquals(0f, m[19], 0.0001f)
        }
    }
}
