// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.uncoalesced.stickykeys.keyboardcore.ime.KeyboardMode
import com.uncoalesced.stickykeys.keyboardcore.ime.resolveKeyColors
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch3Decorations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Batch3ThemesTest {
    private val expectedFileNames =
        listOf(
            "caramel_boba_light.json",
            "caramel_boba_dark.json",
            "lemon_crate_dark.json",
            "lemon_crate_light.json",
            "walnut_craft_dark.json",
            "walnut_craft_light.json",
            "clover_moss_dark.json",
            "clover_moss_light.json",
        )

    private val validCategories =
        setOf("Essentials", "Inspired", "Neon", "Retro", "Pastel & Minimal")

    private val navKeys = listOf("NAV_UP", "NAV_DOWN", "NAV_LEFT", "NAV_RIGHT")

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
    fun `all 8 batch 3 presets parse round-trip sanitize and pass contrast invariants`() {
        val dir = resolveThemesDir()
        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        val loaded = mutableMapOf<String, KeyboardTheme>()

        for (fileName in expectedFileNames) {
            val file = File(dir, fileName)
            assertTrue("Missing preset file $fileName", file.isFile)
            val parsed = KeyboardTheme.fromJson(file.readText())
            assertTrue("ID must start with preset_: ${parsed.id}", parsed.id.startsWith("preset_"))
            assertEquals(
                "Filename must match id suffix",
                "${parsed.id.removePrefix("preset_")}.json",
                fileName,
            )
            assertTrue("Duplicate id ${parsed.id}", ids.add(parsed.id))
            assertTrue("Duplicate name ${parsed.name}", names.add(parsed.name))
            assertTrue(
                "Invalid category ${parsed.category} in ${parsed.id}",
                parsed.category in validCategories,
            )
            assertEquals("Sanitized theme changed for ${parsed.id}", parsed, parsed.sanitized())

            val reparsed = KeyboardTheme.fromJson(parsed.toJson().toString())
            assertEquals(parsed.id, reparsed.id)
            assertEquals(parsed.name, reparsed.name)
            assertEquals(parsed.isLight, reparsed.isLight)
            assertEquals(parsed.category, reparsed.category)
            assertEquals(parsed.decorationId, reparsed.decorationId)
            assertEquals(parsed.colors, reparsed.colors)
            assertEquals(parsed.roleColors, reparsed.roleColors)
            assertEquals(parsed.backgroundGradientColors, reparsed.backgroundGradientColors)
            assertEquals(parsed.keyStyle.capStyle, reparsed.keyStyle.capStyle)

            assertThemeContrastAndTokens(parsed)
            loaded[parsed.id] = parsed
        }

        val walnutDark = loaded.getValue("preset_walnut_craft_dark")
        assertFalse(walnutDark.isLight)
        assertEquals(Color(0xFFC9B596), walnutDark.roleColors.toolbarSurface)
        assertEquals(Color(0xFF241408), walnutDark.roleColors.toolbarFg)
        assertTrue(
            contrastRatio(
                walnutDark.roleColors.toolbarFg!!,
                walnutDark.roleColors.toolbarSurface!!,
            ) >= 4.5f,
        )
    }

    private fun assertThemeContrastAndTokens(theme: KeyboardTheme) {
        val c = theme.colors
        val r = theme.roleColors
        assertTrue("${theme.id} onSurface/surface", contrastRatio(c.onSurface, c.surface) >= 4.5f)
        assertTrue(
            "${theme.id} onSurface/surfaceVariant",
            contrastRatio(c.onSurface, c.surfaceVariant) >= 4.5f,
        )
        assertTrue(
            "${theme.id} onSurfaceVariant/surfaceVariant",
            contrastRatio(c.onSurfaceVariant, c.surfaceVariant) >= 4.5f,
        )
        assertTrue(
            "${theme.id} onSurfaceVariant/background",
            contrastRatio(c.onSurfaceVariant, c.background) >= 3.0f,
        )
        assertTrue(
            "${theme.id} accentText/surfaceVariant",
            contrastRatio(c.accentText, c.surfaceVariant) >= 4.5f,
        )
        val toolbarFg = r.toolbarFg ?: c.onSurface
        val toolbarSurface = r.toolbarSurface ?: c.surface
        assertTrue(
            "${theme.id} toolbarFg/toolbarSurface",
            contrastRatio(toolbarFg, toolbarSurface) >= 4.5f,
        )
        val toolbarAccent = r.toolbarAccent ?: c.primary
        assertTrue(
            "${theme.id} onPrimary/primary",
            contrastRatio(c.onPrimary, c.primary) >= 4.5f,
        )
        assertTrue(
            "${theme.id} onPrimary/toolbarAccent",
            contrastRatio(c.onPrimary, toolbarAccent) >= 4.5f,
        )
        assertTrue(
            "${theme.id} toolbarAccent/toolbarSurface",
            contrastRatio(toolbarAccent, toolbarSurface) >= 3.0f,
        )
        assertNotEquals("${theme.id} outline/background", c.outline, c.background)

        assertNotNull("${theme.id} shiftBg", r.shiftBg)
        assertNotNull("${theme.id} backspaceBg", r.backspaceBg)
        assertNotNull("${theme.id} enterBg", r.enterBg)
        assertNotNull("${theme.id} enterFg", r.enterFg)
        assertNotNull("${theme.id} spacebarBg", r.spacebarBg)
        assertNotNull("${theme.id} modifierBg", r.modifierBg)
        assertNotNull("${theme.id} toolbarSurface", r.toolbarSurface)
        assertNotNull("${theme.id} toolbarAccent", r.toolbarAccent)

        assertTrue(
            "${theme.id} enterFg/enterBg",
            contrastRatio(r.enterFg!!, r.enterBg!!) >= 4.5f,
        )
        assertTrue(
            "${theme.id} shiftFg/shiftBg",
            contrastRatio(r.shiftFg ?: c.onSurfaceVariant, r.shiftBg!!) >= 4.5f,
        )
        assertTrue(
            "${theme.id} backspaceFg/backspaceBg",
            contrastRatio(r.backspaceFg ?: c.onSurfaceVariant, r.backspaceBg!!) >= 4.5f,
        )
        assertTrue(
            "${theme.id} spacebarFg/spacebarBg",
            contrastRatio(r.spacebarFg ?: c.onSurfaceVariant, r.spacebarBg!!) >= 4.5f,
        )
        r.spacebarGradientEnd?.let { endBg ->
            assertTrue(
                "${theme.id} spacebarFg/spacebarGradientEnd",
                contrastRatio(r.spacebarFg ?: c.onSurfaceVariant, endBg) >= 4.5f,
            )
        }
        assertTrue(
            "${theme.id} modifierFg/modifierBg",
            contrastRatio(r.modifierFg ?: c.onSurfaceVariant, r.modifierBg!!) >= 4.5f,
        )

        val resolvedShift =
            resolveKeyColors(
                keyOutput = "SHIFT",
                weight = 1.5f,
                mode = KeyboardMode.LETTERS_LOWER,
                palette = c,
                hasBackgroundImage = false,
                keyStyle = theme.keyStyle,
                roleColors = r,
            )
        assertTrue(contrastRatio(resolvedShift.foreground, resolvedShift.background) >= 4.5f)
    }

    @Test
    fun `batch 3 decorations style letters nav keys and modes with safe contrast`() {
        val decorationIds =
            listOf(
                Batch3Decorations.CARAMEL_BOBA,
                Batch3Decorations.LEMON_CRATE,
                Batch3Decorations.WALNUT_CRAFT,
                Batch3Decorations.CLOVER_MOSS,
            )

        for (id in decorationIds) {
            assertTrue(Batch3Decorations.supports(id))
            for (isLight in listOf(false, true)) {
                for (row in 0..2) {
                    for (col in 0..9) {
                        val fill =
                            ThemeDecorations.keyFill(
                                decorationId = id,
                                keyOutput = "q",
                                rowIndex = row,
                                rowCount = 4,
                                colIndex = col,
                                colCount = 10,
                                isLight = isLight,
                            )
                        val text =
                            ThemeDecorations.keyText(
                                decorationId = id,
                                keyOutput = "q",
                                rowIndex = row,
                                rowCount = 4,
                                colIndex = col,
                                colCount = 10,
                                isLight = isLight,
                            )
                        assertNotNull("$id fill null at ($row,$col) isLight=$isLight", fill)
                        assertNotNull("$id text null at ($row,$col) isLight=$isLight", text)
                        assertTrue(
                            "$id low contrast at ($row,$col) isLight=$isLight",
                            contrastRatio(text!!, fill!!) >= 4.5f,
                        )
                    }
                }

                for (nav in navKeys) {
                    val fill =
                        ThemeDecorations.keyFill(
                            decorationId = id,
                            keyOutput = nav,
                            rowIndex = 4,
                            rowCount = 5,
                            colIndex = -1,
                            colCount = 0,
                            isLight = isLight,
                        )
                    val text =
                        ThemeDecorations.keyText(
                            decorationId = id,
                            keyOutput = nav,
                            rowIndex = 4,
                            rowCount = 5,
                            colIndex = -1,
                            colCount = 0,
                            isLight = isLight,
                        )
                    assertNotNull("$id $nav fill null isLight=$isLight", fill)
                    assertNotNull("$id $nav text null isLight=$isLight", text)
                    assertTrue(
                        "$id $nav contrast low isLight=$isLight",
                        contrastRatio(text!!, fill!!) >= 4.5f,
                    )
                }
            }
        }

        for (isLight in listOf(false, true)) {
            assertNotNull(
                ThemeDecorations.keyBorder(
                    decorationId = Batch3Decorations.CARAMEL_BOBA,
                    keyOutput = "a",
                    rowIndex = 1,
                    rowCount = 4,
                    colIndex = 0,
                    colCount = 9,
                    isLight = isLight,
                ),
            )
            assertNotNull(
                ThemeDecorations.keyBorder(
                    decorationId = Batch3Decorations.CARAMEL_BOBA,
                    keyOutput = "SPACE",
                    rowIndex = 3,
                    rowCount = 4,
                    colIndex = -1,
                    colCount = 0,
                    isLight = isLight,
                ),
            )
            assertNotNull(
                ThemeDecorations.keyGradientBrush(
                    decorationId = Batch3Decorations.CARAMEL_BOBA,
                    keyOutput = "a",
                    rowIndex = 1,
                    rowCount = 4,
                    colIndex = 0,
                    colCount = 9,
                    size = Size(80f, 100f),
                    isLight = isLight,
                ),
            )
            assertNotNull(
                ThemeDecorations.keyGradientBrush(
                    decorationId = Batch3Decorations.CARAMEL_BOBA,
                    keyOutput = "SPACE",
                    rowIndex = 3,
                    rowCount = 4,
                    colIndex = -1,
                    colCount = 0,
                    size = Size(320f, 100f),
                    isLight = isLight,
                ),
            )
        }
    }
}
