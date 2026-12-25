// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePresetsAndStudioTest {
    private fun resolveThemesDir(): File {
        val direct = File("src/main/assets/themes")
        if (direct.isDirectory) return direct
        return File("keyboard-core/src/main/assets/themes")
    }

    @Test
    fun `all 26 asset theme presets parse cleanly with unique ids names and safe contrast`() {
        val files =
            resolveThemesDir()
                .listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.sortedBy { it.name }
                .orEmpty()
        assertEquals("Expected 26 theme presets in assets/themes", 26, files.size)

        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        val referenceInspiredIds =
            setOf(
                "preset_cyan_neon",
                "preset_synthwave_night",
                "preset_atari_retro",
                "preset_wanda_lavanda",
                "preset_pastel_cloud",
                "preset_matrix_emerald",
            )

        for (file in files) {
            val parsed = KeyboardTheme.fromJson(file.readText())
            assertTrue("Duplicate theme id ${parsed.id}", ids.add(parsed.id))
            assertTrue("Duplicate theme name ${parsed.name}", names.add(parsed.name))
            assertTrue("Blank category in ${parsed.id}", parsed.category.isNotBlank())
            val sanitized = parsed.sanitized()
            assertEquals(
                "Theme ${parsed.id} failed readability sanitization",
                parsed,
                sanitized,
            )
        }

        assertTrue(
            "Expected all 6 reference-inspired presets",
            ids.containsAll(referenceInspiredIds),
        )
    }

    @Test
    fun `extended key style gradient and role colors round trip cleanly through JSON`() {
        val original =
            KeyboardTheme(
                id = "custom_test_studio",
                name = "Studio Test",
                isLight = false,
                colors = darkStickyKeysColors(),
                typeScale = TypeScale.LARGE,
                category = "Custom",
                backgroundGradientColors =
                    listOf(
                        Color(0xFF101828),
                        Color(0xFF28104E),
                    ),
                backgroundGradientAngle = 90f,
                roleColors =
                    KeyRoleColors(
                        shiftBg = Color(0xFF344054),
                        backspaceBg = Color(0xFF475467),
                        enterBg = Color(0xFFEF2D56),
                        enterFg = Color(0xFF000000),
                        spacebarBg = Color(0xFF1D2939),
                        spacebarGradientEnd = Color(0xFFEF2D56),
                        modifierBg = Color(0xFF333333),
                        toolbarSurface = Color(0xFF111111),
                        toolbarAccent = Color(0xFFEF2D56),
                    ),
                keyStyle =
                    KeyStyle(
                        capStyle = KeyCapStyle.BEVEL_3D,
                        cornerRadiusDp = 11f,
                        bevelDepthDp = 4.2f,
                        neonGlowRadiusDp = 5f,
                        borderEnabled = true,
                    ),
            )

        val reparsed = KeyboardTheme.fromJson(original.toJson().toString())
        assertEquals(original.id, reparsed.id)
        assertEquals(original.category, reparsed.category)
        assertEquals(original.backgroundGradientColors, reparsed.backgroundGradientColors)
        assertEquals(original.backgroundGradientAngle, reparsed.backgroundGradientAngle, 0.01f)
        assertEquals(original.roleColors, reparsed.roleColors)
        assertEquals(KeyCapStyle.BEVEL_3D, reparsed.keyStyle.capStyle)
        assertEquals(11f, reparsed.keyStyle.cornerRadiusDp, 0.01f)
        assertEquals(4.2f, reparsed.keyStyle.bevelDepthDp, 0.01f)
        assertEquals(5f, reparsed.keyStyle.neonGlowRadiusDp, 0.01f)
    }
}
