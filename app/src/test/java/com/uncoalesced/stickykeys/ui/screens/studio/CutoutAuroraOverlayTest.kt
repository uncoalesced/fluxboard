// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CutoutAuroraOverlayTest {
    @Test
    fun `formatCutoutDuration truncates milliseconds to tenths of a second`() {
        assertEquals("19.9s to remove background", formatCutoutDuration(19_987L))
        assertEquals("1.2s to remove background", formatCutoutDuration(1_250L))
        assertEquals("0.0s to remove background", formatCutoutDuration(0L))
        assertEquals("0.0s to remove background", formatCutoutDuration(-50L))
    }

    @Test
    fun `agsl shader declares layout color on all four color uniforms`() {
        for (i in 0..3) {
            assertTrue(
                "Missing layout(color) on uColor$i",
                CUTOUT_AURORA_AGSL.contains("layout(color) uniform half4 uColor$i;"),
            )
        }
    }

    @Test
    fun `light and dark cutout aurora palettes are distinct`() {
        val light = CutoutAuroraPalette.forTheme(isLight = true)
        val dark = CutoutAuroraPalette.forTheme(isLight = false)
        assertNotEquals(light.veilColor, dark.veilColor)
        assertNotEquals(light.pillBackground, dark.pillBackground)
        assertNotEquals(light.pillContent, dark.pillContent)
        assertNotEquals(light.color0, dark.color0)
    }
}
