// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.ime.KeyboardMode
import com.uncoalesced.stickykeys.keyboardcore.ime.resolveKeyColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePresetsAndStudioTest {
    private val validCategories =
        listOf("Essentials", "Inspired", "Neon", "Retro", "Pastel & Minimal")

    private val newReferencePresetIds =
        listOf(
            "preset_crimson_obsidian_dark",
            "preset_crimson_obsidian_light",
            "preset_oxblood_charcoal_dark",
            "preset_oxblood_charcoal_light",
            "preset_onyx_minimal_dark",
            "preset_onyx_minimal_light",
            "preset_arachnid_web_dark",
            "preset_arachnid_web_light",
            "preset_indigo_wasd_light",
            "preset_indigo_wasd_dark",
            "preset_frost_white_light",
            "preset_frost_white_dark",
            "preset_tactile_monochrome_dark",
            "preset_tactile_monochrome_light",
            "preset_nocturne_ivory_dark",
            "preset_nocturne_ivory_light",
            "preset_caramel_boba_light",
            "preset_caramel_boba_dark",
            "preset_lemon_crate_dark",
            "preset_lemon_crate_light",
            "preset_walnut_craft_dark",
            "preset_walnut_craft_light",
            "preset_clover_moss_dark",
            "preset_clover_moss_light",
            "preset_prism_neon_dark",
            "preset_prism_neon_light",
            "preset_volt_split_dark",
            "preset_volt_split_light",
            "preset_tangerine_mint_dark",
            "preset_tangerine_mint_light",
            "preset_orchid_glass_dark",
            "preset_orchid_glass_light",
            "preset_kawaii_paw_light",
            "preset_kawaii_paw_dark",
            "preset_monochrome_sunbeam_dark",
            "preset_monochrome_sunbeam_light",
            "preset_cocoa_frost_light",
            "preset_cocoa_frost_dark",
            "preset_watermelon_slice_light",
            "preset_watermelon_slice_dark",
        )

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
                ((v + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
            }

        fun luminance(c: Color): Float =
            0.2126f * channel(c.red) + 0.7152f * channel(c.green) + 0.0722f * channel(c.blue)
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    @Test
    fun `all 72 asset theme presets parse cleanly with unique ids names and safe contrast`() {
        val files =
            resolveThemesDir()
                .listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.sortedBy { it.name }
                .orEmpty()
        assertEquals("Expected 72 theme presets in assets/themes", 72, files.size)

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
            assertTrue(
                "Preset id must start with preset_: ${parsed.id}",
                parsed.id.startsWith("preset_"),
            )
            assertEquals(
                "Filename must match fast-path id for ${parsed.id}",
                "${parsed.id.removePrefix("preset_")}.json",
                file.name,
            )
            assertTrue("Duplicate theme id ${parsed.id}", ids.add(parsed.id))
            assertTrue("Duplicate theme name ${parsed.name}", names.add(parsed.name))
            assertTrue(
                "Invalid category '${parsed.category}' in ${parsed.id}",
                parsed.category in validCategories,
            )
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
        assertTrue(
            "Expected all 40 new reference presets",
            ids.containsAll(newReferencePresetIds),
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
                        shiftFg = Color(0xFFF8FAFC),
                        backspaceBg = Color(0xFF475467),
                        backspaceFg = Color(0xFFF1F5F9),
                        enterBg = Color(0xFFEF2D56),
                        enterFg = Color(0xFF000000),
                        spacebarBg = Color(0xFF1D2939),
                        spacebarFg = Color(0xFFE2E8F0),
                        spacebarGradientEnd = Color(0xFFEF2D56),
                        modifierBg = Color(0xFF333333),
                        modifierFg = Color(0xFFF8FAFC),
                        toolbarSurface = Color(0xFF111111),
                        toolbarFg = Color(0xFFFFFFFF),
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

    @Test
    fun `all 40 new presets resolve via ThemeManager fast-path and satisfy R2 token invariants`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            assertEquals(40, newReferencePresetIds.size)

            val parsedPresets =
                newReferencePresetIds.map { presetId ->
                    val assetName = "${presetId.removePrefix("preset_")}.json"
                    val json =
                        context.assets
                            .open("themes/$assetName")
                            .bufferedReader()
                            .use { it.readText() }
                    val parsed = KeyboardTheme.fromJson(json)
                    assertEquals("Fast-path asset id mismatch for $assetName", presetId, parsed.id)
                    assertEquals(
                        "Sanitization modified ${parsed.id}",
                        parsed,
                        parsed.sanitized(),
                    )
                    val roundTripped = KeyboardTheme.fromJson(parsed.toJson().toString())
                    assertEquals("JSON round-trip mismatch for ${parsed.id}", parsed, roundTripped)
                    assertR2TokenAndDecorationInvariants(parsed)
                    parsed
                }

            val fastPathSampleIds =
                listOf(
                    "preset_crimson_obsidian_dark",
                    "preset_indigo_wasd_light",
                    "preset_caramel_boba_light",
                    "preset_prism_neon_dark",
                    "preset_watermelon_slice_light",
                )
            val prefs = KeyboardPreferences(context)
            for (sampleId in fastPathSampleIds) {
                prefs.setActiveThemeId(sampleId)
                val manager = ThemeManager(context, prefs)
                val active =
                    withTimeout(5_000L) {
                        manager.activeTheme.first { it?.id == sampleId }
                    }
                assertNotNull("ThemeManager fast-path failed to resolve $sampleId", active)
                assertEquals(sampleId, active!!.id)
                val loadedList =
                    withTimeout(5_000L) {
                        manager.availableThemes.first { it.size >= 72 }
                    }
                assertTrue(
                    "ThemeManager availableThemes missing new presets",
                    loadedList.map { it.id }.containsAll(parsedPresets.map { it.id }),
                )
            }
        }

    private fun assertR2TokenAndDecorationInvariants(theme: KeyboardTheme) {
        val c = theme.colors
        val rc = theme.roleColors

        assertTrue(
            "${theme.id} onSurface/surface >= 4.5",
            contrastRatio(c.onSurface, c.surface) >= 4.5f,
        )
        assertTrue(
            "${theme.id} onSurface/surfaceVariant >= 4.5",
            contrastRatio(c.onSurface, c.surfaceVariant) >= 4.5f,
        )
        assertTrue(
            "${theme.id} onSurfaceVariant/surfaceVariant >= 4.5",
            contrastRatio(c.onSurfaceVariant, c.surfaceVariant) >= 4.5f,
        )
        assertTrue(
            "${theme.id} onSurfaceVariant/background >= 3.0",
            contrastRatio(c.onSurfaceVariant, c.background) >= 3.0f,
        )
        assertTrue(
            "${theme.id} accentText/surfaceVariant >= 4.5",
            contrastRatio(c.accentText, c.surfaceVariant) >= 4.5f,
        )

        val toolbarFg = rc.toolbarFg ?: c.onSurface
        val toolbarSurface = rc.toolbarSurface ?: c.surface
        assertTrue(
            "${theme.id} toolbarFg/toolbarSurface >= 4.5",
            contrastRatio(toolbarFg, toolbarSurface) >= 4.5f,
        )
        val toolbarAccent = rc.toolbarAccent ?: c.primary
        assertTrue(
            "${theme.id} onPrimary/toolbarAccent >= 4.5",
            contrastRatio(c.onPrimary, toolbarAccent) >= 4.5f,
        )
        assertNotEquals(
            "${theme.id} outline must differ from background",
            c.background,
            c.outline,
        )

        assertNotNull("${theme.id} shiftBg required", rc.shiftBg)
        assertNotNull("${theme.id} backspaceBg required", rc.backspaceBg)
        assertNotNull("${theme.id} enterBg required", rc.enterBg)
        assertNotNull("${theme.id} enterFg required", rc.enterFg)
        assertNotNull("${theme.id} spacebarBg required", rc.spacebarBg)
        assertNotNull("${theme.id} modifierBg required", rc.modifierBg)
        assertNotNull("${theme.id} toolbarSurface required", rc.toolbarSurface)
        assertNotNull("${theme.id} toolbarAccent required", rc.toolbarAccent)

        assertTrue(
            "${theme.id} enterFg/enterBg >= 4.5",
            contrastRatio(rc.enterFg!!, rc.enterBg!!) >= 4.5f,
        )
        assertTrue(
            "${theme.id} shiftFg/shiftBg >= 4.5",
            contrastRatio(rc.shiftFg ?: c.onSurfaceVariant, rc.shiftBg!!) >= 4.5f,
        )
        assertTrue(
            "${theme.id} backspaceFg/backspaceBg >= 4.5",
            contrastRatio(rc.backspaceFg ?: c.onSurfaceVariant, rc.backspaceBg!!) >= 4.5f,
        )
        assertTrue(
            "${theme.id} spacebarFg/spacebarBg >= 4.5",
            contrastRatio(rc.spacebarFg ?: c.onSurfaceVariant, rc.spacebarBg!!) >= 4.5f,
        )
        assertTrue(
            "${theme.id} modifierFg/modifierBg >= 4.5",
            contrastRatio(rc.modifierFg ?: c.onSurfaceVariant, rc.modifierBg!!) >= 4.5f,
        )

        val letterRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        letterRows.forEachIndexed { rowIdx, rowChars ->
            val colCount = rowChars.length
            rowChars.forEachIndexed { colIdx, ch ->
                assertDecoratedKeyContrast(
                    theme = theme,
                    keyOutput = ch.toString(),
                    weight = 1f,
                    rowIndex = rowIdx,
                    rowCount = 4,
                    colIndex = colIdx,
                    colCount = colCount,
                )
            }
        }

        val specialKeys =
            listOf(
                "SHIFT" to 1.5f,
                "DEL" to 1.5f,
                "SYMBOLS" to 1.5f,
                "ABC" to 1.5f,
                "SPACE" to 4f,
                "ENTER" to 1.5f,
                "," to 1f,
                "." to 1f,
            )
        for ((keyOutput, weight) in specialKeys) {
            assertDecoratedKeyContrast(
                theme = theme,
                keyOutput = keyOutput,
                weight = weight,
                rowIndex = 3,
                rowCount = 4,
                colIndex = -1,
                colCount = 0,
            )
        }

        for (navKey in listOf("NAV_UP", "NAV_DOWN", "NAV_LEFT", "NAV_RIGHT")) {
            assertDecoratedKeyContrast(
                theme = theme,
                keyOutput = navKey,
                weight = 1f,
                rowIndex = 4,
                rowCount = 5,
                colIndex = -1,
                colCount = 0,
            )
        }
    }

    private fun assertDecoratedKeyContrast(
        theme: KeyboardTheme,
        keyOutput: String,
        weight: Float,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
    ) {
        val base =
            resolveKeyColors(
                keyOutput = keyOutput,
                weight = weight,
                mode = KeyboardMode.LETTERS_LOWER,
                palette = theme.colors,
                hasBackgroundImage = false,
                keyStyle = theme.keyStyle,
                roleColors = theme.roleColors,
            )
        val fill =
            ThemeDecorations.keyFill(
                decorationId = theme.decorationId,
                keyOutput = keyOutput,
                rowIndex = rowIndex,
                rowCount = rowCount,
                colIndex = colIndex,
                colCount = colCount,
                isLight = theme.isLight,
            ) ?: base.background
        val text =
            ThemeDecorations.keyText(
                decorationId = theme.decorationId,
                keyOutput = keyOutput,
                rowIndex = rowIndex,
                rowCount = rowCount,
                colIndex = colIndex,
                colCount = colCount,
                isLight = theme.isLight,
            ) ?: base.foreground
        assertTrue(
            "${theme.id} decorated key '$keyOutput' at ($rowIndex,$colIndex) contrast < 4.5",
            contrastRatio(text, fill) >= 4.5f,
        )
    }
}
