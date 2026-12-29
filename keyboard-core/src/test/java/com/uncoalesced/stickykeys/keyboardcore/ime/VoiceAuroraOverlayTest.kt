// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceAuroraOverlayTest {
    @Test
    fun `all color uniforms declare layout color modifier`() {
        for (index in 0..3) {
            assertTrue(
                "Expected layout(color) uniform half4 uColor$index in AURORA_AGSL",
                AURORA_AGSL.contains("layout(color) uniform half4 uColor$index;"),
            )
        }
    }

    @Test
    fun `float uniforms remain declared for animation and rms modulation`() {
        assertTrue(AURORA_AGSL.contains("uniform float2 uResolution;"))
        assertTrue(AURORA_AGSL.contains("uniform float uTime;"))
        assertTrue(AURORA_AGSL.contains("uniform float uRms;"))
        assertTrue(AURORA_AGSL.contains("uniform float uAlpha;"))
    }

    @Test
    fun `runShaderSafely catches shader errors and triggers fallback`() {
        var fallbackTriggered = false
        val succeeded =
            runShaderSafely(onFailure = { fallbackTriggered = true }) {
                throw IllegalArgumentException("simulated shader failure")
            }

        assertFalse(succeeded)
        assertTrue(fallbackTriggered)
    }

    @Test
    fun `runShaderSafely returns true without triggering fallback when block succeeds`() {
        var fallbackTriggered = false
        val succeeded =
            runShaderSafely(onFailure = { fallbackTriggered = true }) {
                // Successful draw path
            }

        assertTrue(succeeded)
        assertFalse(fallbackTriggered)
    }

    @Test
    fun `toArgbInt packs brand palette colors accurately`() {
        assertEquals(0xFFEF2D56.toInt(), VoiceAuroraPalette.BrandDefault.primary.toArgbInt())
        assertEquals(0xFFFF6B6B.toInt(), VoiceAuroraPalette.BrandDefault.coral.toArgbInt())
        assertEquals(0xFFB5179E.toInt(), VoiceAuroraPalette.BrandDefault.plum.toArgbInt())
        assertEquals(0xFF7B2CBF.toInt(), VoiceAuroraPalette.BrandDefault.deepViolet.toArgbInt())
        assertEquals(
            0x800000FF.toInt(),
            Color(red = 0f, green = 0f, blue = 1f, alpha = 128f / 255f).toArgbInt(),
        )
    }
}
