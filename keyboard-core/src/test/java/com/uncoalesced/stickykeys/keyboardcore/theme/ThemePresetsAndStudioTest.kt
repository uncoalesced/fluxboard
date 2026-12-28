// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    private fun contrastRatio(
        a: Color,
        b: Color,
    ): Float {
        fun channel(v: Float): Float =
            if (v <= 0.03928f) {
                v / 12.92f
            } else {
                Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
            }

        fun luminance(c: Color): Float =
            0.2126f * channel(c.red) + 0.7152f * channel(c.green) + 0.0722f * channel(c.blue)
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    @Test
    fun `all 32 asset theme presets parse cleanly with unique ids names and safe contrast`() {
        val files =
            resolveThemesDir()
                .listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.sortedBy { it.name }
                .orEmpty()
        assertEquals("Expected 32 theme presets in assets/themes", 32, files.size)

        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        val parsedById = mutableMapOf<String, KeyboardTheme>()
        val referenceInspiredIds =
            setOf(
                "preset_cyan_neon",
                "preset_synthwave_night",
                "preset_atari_retro",
                "preset_wanda_lavanda",
                "preset_pastel_cloud",
                "preset_matrix_emerald",
                "preset_zap_cannon_yt",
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
            parsedById[parsed.id] = parsed
        }

        assertTrue(
            "Expected all 7 reference-inspired presets",
            ids.containsAll(referenceInspiredIds),
        )

        val zapTheme = parsedById["preset_zap_cannon_yt"]
        assertNotNull("Expected preset_zap_cannon_yt preset", zapTheme)
        zapTheme!!
        assertEquals("ZapCannonYT", zapTheme.name)
        assertFalse(zapTheme.isLight)
        assertEquals("Inspired", zapTheme.category)
        assertEquals("zap_cannon", zapTheme.decorationId)
        assertTrue(
            "ZapCannonYT onSurface/surface contrast should be high",
            contrastRatio(zapTheme.colors.onSurface, zapTheme.colors.surface) >= 4.5f,
        )
        assertTrue(
            "ZapCannonYT enterFg/enterBg contrast should be high",
            contrastRatio(
                zapTheme.roleColors.enterFg!!,
                zapTheme.roleColors.enterBg!!,
            ) >= 4.5f,
        )
    }

    @Test
    fun `new decorated presets load with expected metadata and safe contrast`() {
        data class Expected(
            val id: String,
            val name: String,
            val isLight: Boolean,
            val category: String,
            val decorationId: String,
            val capStyle: KeyCapStyle,
        )

        val expected =
            listOf(
                Expected(
                    "preset_pastel_macaron",
                    "Pastel Macaron",
                    true,
                    "Pastel & Minimal",
                    "pastel_macaron",
                    KeyCapStyle.BEVEL_3D,
                ),
                Expected(
                    "preset_ceramic_mechanical",
                    "Ceramic Mechanical",
                    true,
                    "Retro",
                    "ceramic_mechanical",
                    KeyCapStyle.BEVEL_3D,
                ),
                Expected(
                    "preset_slate_ombre",
                    "Slate Ombre",
                    true,
                    "Pastel & Minimal",
                    "slate_ombre",
                    KeyCapStyle.BEVEL_3D,
                ),
                Expected(
                    "preset_blush_porcelain",
                    "Blush Porcelain",
                    true,
                    "Pastel & Minimal",
                    "blush_porcelain",
                    KeyCapStyle.ROUNDED,
                ),
                Expected(
                    "preset_smoked_glass",
                    "Smoked Glass",
                    false,
                    "Inspired",
                    "smoked_glass",
                    KeyCapStyle.GLASS_PILL,
                ),
            )
        val parsedById =
            resolveThemesDir()
                .listFiles { f -> f.isFile && f.name.endsWith(".json") }
                .orEmpty()
                .map { KeyboardTheme.fromJson(it.readText()) }
                .associateBy { it.id }

        for (want in expected) {
            val theme = parsedById[want.id]
            assertNotNull("Expected ${want.id} preset", theme)
            theme!!
            assertEquals(want.name, theme.name)
            assertEquals(want.isLight, theme.isLight)
            assertEquals(want.category, theme.category)
            assertEquals(want.decorationId, theme.decorationId)
            assertEquals(want.capStyle, theme.keyStyle.capStyle)
            assertTrue(
                "${want.id} onSurface/surface contrast should be safe",
                contrastRatio(theme.colors.onSurface, theme.colors.surface) >= 4.5f,
            )
            assertTrue(
                "${want.id} enterFg/enterBg contrast should be safe",
                contrastRatio(theme.roleColors.enterFg!!, theme.roleColors.enterBg!!) >= 4.5f,
            )
        }
    }

    @Test
    fun `decoration rules colour columns and rows symmetrically`() {
        val pastel = ThemeDecorations.PASTEL_MACARON
        for (cols in listOf(10, 9, 7)) {
            for (i in 0 until cols) {
                assertEquals(
                    "Pastel column $i of $cols should mirror column ${cols - 1 - i}",
                    ThemeDecorations.keyFill(pastel, "q", 0, 4, i, cols),
                    ThemeDecorations.keyFill(pastel, "q", 0, 4, cols - 1 - i, cols),
                )
            }
        }
        assertNull(ThemeDecorations.keyFill(pastel, "SPACE", 3, 4, -1, 0))
        assertNull(ThemeDecorations.keyFill(null, "q", 0, 4, 0, 10))

        val slate = ThemeDecorations.SLATE_OMBRE
        val top = ThemeDecorations.keyFill(slate, "q", 0, 4, 0, 10)
        val home = ThemeDecorations.keyFill(slate, "a", 1, 4, 0, 9)
        val shiftRow = ThemeDecorations.keyFill(slate, "z", 2, 4, 0, 7)
        val actionRow = ThemeDecorations.keyFill(slate, "SPACE", 3, 4, -1, 0)
        assertEquals(Color(0xFFF4F6F8), top)
        assertEquals(Color(0xFFC8CDD3), home)
        assertEquals(Color(0xFF454C57), shiftRow)
        assertEquals(Color(0xFF454C57), actionRow)
        assertNull(ThemeDecorations.keyFill(slate, "ENTER", 3, 4, -1, 0))
        assertNull(ThemeDecorations.keyText(slate, "q", 0, 4))
        assertEquals(Color(0xFFF4F6F9), ThemeDecorations.keyText(slate, "z", 2, 4))
        assertNull(ThemeDecorations.keyText(slate, "ENTER", 3, 4))
        // Light legends on the dark band stay readable.
        assertTrue(contrastRatio(Color(0xFFF4F6F9), Color(0xFF454C57)) >= 4.5f)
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
                decorationId = "zap_cannon",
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
        assertEquals(original.decorationId, reparsed.decorationId)
        assertEquals(original.backgroundGradientColors, reparsed.backgroundGradientColors)
        assertEquals(original.backgroundGradientAngle, reparsed.backgroundGradientAngle, 0.01f)
        assertEquals(original.roleColors, reparsed.roleColors)
        assertEquals(KeyCapStyle.BEVEL_3D, reparsed.keyStyle.capStyle)
        assertEquals(11f, reparsed.keyStyle.cornerRadiusDp, 0.01f)
        assertEquals(4.2f, reparsed.keyStyle.bevelDepthDp, 0.01f)
        assertEquals(5f, reparsed.keyStyle.neonGlowRadiusDp, 0.01f)
    }
}
