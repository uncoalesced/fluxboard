// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch4Decorations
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
class Batch4ThemesTest {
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

    private val batch4Slugs =
        listOf(
            "prism_neon_dark",
            "prism_neon_light",
            "volt_split_dark",
            "volt_split_light",
            "tangerine_mint_dark",
            "tangerine_mint_light",
            "orchid_glass_dark",
            "orchid_glass_light",
        )

    private val validCategories =
        setOf(
            "Essentials",
            "Inspired",
            "Neon",
            "Retro",
            "Pastel & Minimal",
        )

    @Test
    fun `all 8 batch 4 presets parse round trip and satisfy all contrast invariants`() {
        val themesDir = resolveThemesDir()
        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()

        for (slug in batch4Slugs) {
            val file = File(themesDir, "$slug.json")
            assertTrue("Missing preset file ${file.path}", file.isFile)

            val parsed = KeyboardTheme.fromJson(file.readText())
            assertEquals("preset_$slug", parsed.id)
            assertTrue("Duplicate id ${parsed.id}", ids.add(parsed.id))
            assertTrue("Duplicate name ${parsed.name}", names.add(parsed.name))
            assertTrue(
                "Invalid category ${parsed.category} in ${parsed.id}",
                parsed.category in validCategories,
            )
            assertEquals(
                "Sanitization modified ${parsed.id}",
                parsed,
                parsed.sanitized(),
            )

            val roundTripped = KeyboardTheme.fromJson(parsed.toJson().toString())
            assertEquals("Round-trip mismatch in ${parsed.id}", parsed, roundTripped)

            val c = parsed.colors
            val rc = parsed.roleColors
            assertNotEquals(
                "Outline must differ from background in ${parsed.id}",
                c.outline,
                c.background,
            )

            assertTrue(
                "${parsed.id} onSurface vs surface < 4.5",
                contrastRatio(c.onSurface, c.surface) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} onSurface vs surfaceVariant < 4.5",
                contrastRatio(c.onSurface, c.surfaceVariant) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} onSurfaceVariant vs surfaceVariant < 4.5",
                contrastRatio(c.onSurfaceVariant, c.surfaceVariant) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} onSurfaceVariant vs background < 3.0",
                contrastRatio(c.onSurfaceVariant, c.background) >= 3.0f,
            )
            assertTrue(
                "${parsed.id} accentText vs surfaceVariant < 4.5",
                contrastRatio(c.accentText, c.surfaceVariant) >= 4.5f,
            )

            val toolbarFg = rc.toolbarFg ?: c.onSurface
            val toolbarBg = rc.toolbarSurface ?: c.surface
            assertTrue(
                "${parsed.id} toolbarFg vs toolbarSurface < 4.5",
                contrastRatio(toolbarFg, toolbarBg) >= 4.5f,
            )
            val toolbarAccent = rc.toolbarAccent ?: c.primary
            assertTrue(
                "${parsed.id} toolbarAccent vs toolbarSurface < 3.0",
                contrastRatio(toolbarAccent, toolbarBg) >= 3.0f,
            )
            assertTrue(
                "${parsed.id} onPrimary vs toolbarAccent < 4.5",
                contrastRatio(c.onPrimary, toolbarAccent) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} onPrimary vs primary < 4.5",
                contrastRatio(c.onPrimary, c.primary) >= 4.5f,
            )

            val trayColor =
                lerp(
                    c.background,
                    Color.Black,
                    if (parsed.isLight) 0.08f else 0.28f,
                )
            val gutterButtonBg = c.surfaceVariant.copy(alpha = 0.85f).compositeOver(trayColor)
            assertTrue(
                "${parsed.id} OneHandedSideGutter composited contrast < 4.5",
                contrastRatio(c.onSurfaceVariant, gutterButtonBg) >= 4.5f,
            )

            assertNotNull("${parsed.id} missing shiftBg", rc.shiftBg)
            assertNotNull("${parsed.id} missing backspaceBg", rc.backspaceBg)
            assertNotNull("${parsed.id} missing enterBg", rc.enterBg)
            assertNotNull("${parsed.id} missing enterFg", rc.enterFg)
            assertNotNull("${parsed.id} missing spacebarBg", rc.spacebarBg)
            assertNotNull("${parsed.id} missing modifierBg", rc.modifierBg)
            assertNotNull("${parsed.id} missing toolbarSurface", rc.toolbarSurface)
            assertNotNull("${parsed.id} missing toolbarAccent", rc.toolbarAccent)

            assertTrue(
                "${parsed.id} enterFg vs enterBg < 4.5",
                contrastRatio(rc.enterFg!!, rc.enterBg!!) >= 4.5f,
            )
            rc.shiftFg?.let { fg ->
                assertTrue(
                    "${parsed.id} shiftFg vs shiftBg < 4.5",
                    contrastRatio(fg, rc.shiftBg!!) >= 4.5f,
                )
            }
            rc.backspaceFg?.let { fg ->
                assertTrue(
                    "${parsed.id} backspaceFg vs backspaceBg < 4.5",
                    contrastRatio(fg, rc.backspaceBg!!) >= 4.5f,
                )
            }
            rc.spacebarFg?.let { fg ->
                assertTrue(
                    "${parsed.id} spacebarFg vs spacebarBg < 4.5",
                    contrastRatio(fg, rc.spacebarBg!!) >= 4.5f,
                )
            }
            rc.modifierFg?.let { fg ->
                assertTrue(
                    "${parsed.id} modifierFg vs modifierBg < 4.5",
                    contrastRatio(fg, rc.modifierBg!!) >= 4.5f,
                )
            }
        }
    }

    @Test
    fun `prism neon presets enable border and haze for per-column rainbow styling`() {
        val themesDir = resolveThemesDir()
        val dark = KeyboardTheme.fromJson(File(themesDir, "prism_neon_dark.json").readText())
        val light = KeyboardTheme.fromJson(File(themesDir, "prism_neon_light.json").readText())

        assertFalse(dark.isLight)
        assertTrue(light.isLight)
        for (theme in listOf(dark, light)) {
            assertEquals(Batch4Decorations.PRISM_NEON, theme.decorationId)
            assertEquals(KeyCapStyle.NEON_OUTLINE, theme.keyStyle.capStyle)
            assertTrue(theme.keyStyle.borderEnabled)
            assertTrue(theme.keyStyle.hazeOpacity > 0f)
        }
    }

    @Test
    fun `volt split presets use dark ink on electric yellow toolbar and role keys`() {
        val themesDir = resolveThemesDir()
        val dark = KeyboardTheme.fromJson(File(themesDir, "volt_split_dark.json").readText())
        val light = KeyboardTheme.fromJson(File(themesDir, "volt_split_light.json").readText())

        for (theme in listOf(dark, light)) {
            val rc = theme.roleColors
            assertEquals(Color(0xFFFFD900), rc.toolbarSurface)
            assertNotNull(rc.toolbarFg)
            assertTrue(contrastRatio(rc.toolbarFg!!, rc.toolbarSurface!!) >= 10f)
            assertTrue(contrastRatio(rc.shiftFg!!, rc.shiftBg!!) >= 10f)
            assertTrue(contrastRatio(rc.backspaceFg!!, rc.backspaceBg!!) >= 10f)
            assertTrue(contrastRatio(rc.modifierFg!!, rc.modifierBg!!) >= 10f)
            assertTrue(contrastRatio(rc.enterFg!!, rc.enterBg!!) >= 10f)
        }
    }

    @Test
    fun `batch 4 decorations override typing keys role keys and nav arrows in dark and light`() {
        assertTrue(Batch4Decorations.supports(Batch4Decorations.PRISM_NEON))
        assertTrue(Batch4Decorations.supports(Batch4Decorations.VOLT_SPLIT))
        assertTrue(Batch4Decorations.supports(Batch4Decorations.TANGERINE_MINT))
        assertTrue(Batch4Decorations.supports(Batch4Decorations.ORCHID_GLASS))
        assertFalse(Batch4Decorations.supports("nonexistent_theme"))

        val navKeys = listOf("NAV_UP", "NAV_DOWN", "NAV_LEFT", "NAV_RIGHT")
        val roleKeys = listOf("SHIFT", "DEL", "SYMBOLS", "SPACE", "ENTER")

        for (isLight in listOf(false, true)) {
            val prismSurface = if (isLight) Color(0xFFFFFFFF) else Color(0xFF0B0B0F)
            for (col in 0 until 10) {
                val text =
                    ThemeDecorations.keyText(
                        decorationId = Batch4Decorations.PRISM_NEON,
                        keyOutput = "q",
                        rowIndex = 0,
                        rowCount = 4,
                        colIndex = col,
                        colCount = 10,
                        isLight = isLight,
                    )
                val border =
                    ThemeDecorations.keyBorder(
                        decorationId = Batch4Decorations.PRISM_NEON,
                        keyOutput = "q",
                        rowIndex = 0,
                        rowCount = 4,
                        colIndex = col,
                        colCount = 10,
                        isLight = isLight,
                    )
                val haze =
                    ThemeDecorations.keyHaze(
                        decorationId = Batch4Decorations.PRISM_NEON,
                        keyOutput = "q",
                        rowIndex = 0,
                        rowCount = 4,
                        colIndex = col,
                        colCount = 10,
                        isLight = isLight,
                    )
                assertNotNull(text)
                assertNotNull(border)
                assertNotNull(haze)
                assertTrue(
                    "Prism col $col isLight=$isLight contrast < 4.5",
                    contrastRatio(text!!, prismSurface) >= 4.5f,
                )
            }
            for (key in navKeys + roleKeys) {
                val text =
                    ThemeDecorations.keyText(
                        decorationId = Batch4Decorations.PRISM_NEON,
                        keyOutput = key,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                val border =
                    ThemeDecorations.keyBorder(
                        decorationId = Batch4Decorations.PRISM_NEON,
                        keyOutput = key,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                val haze =
                    ThemeDecorations.keyHaze(
                        decorationId = Batch4Decorations.PRISM_NEON,
                        keyOutput = key,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                assertNotNull("Prism missing keyText for $key", text)
                assertNotNull("Prism missing keyBorder for $key", border)
                assertNotNull("Prism missing keyHaze for $key", haze)
                assertTrue(
                    "Prism $key isLight=$isLight contrast < 4.5",
                    contrastRatio(text!!, prismSurface) >= 4.5f,
                )
            }

            for (row in 0 until 4) {
                for (col in 0 until 10) {
                    val fill =
                        ThemeDecorations.keyFill(
                            decorationId = Batch4Decorations.TANGERINE_MINT,
                            keyOutput = "a",
                            rowIndex = row,
                            rowCount = 4,
                            colIndex = col,
                            colCount = 10,
                            isLight = isLight,
                        )
                    val text =
                        ThemeDecorations.keyText(
                            decorationId = Batch4Decorations.TANGERINE_MINT,
                            keyOutput = "a",
                            rowIndex = row,
                            rowCount = 4,
                            colIndex = col,
                            colCount = 10,
                            isLight = isLight,
                        )
                    val brush =
                        ThemeDecorations.keyGradientBrush(
                            decorationId = Batch4Decorations.TANGERINE_MINT,
                            keyOutput = "a",
                            rowIndex = row,
                            rowCount = 4,
                            colIndex = col,
                            colCount = 10,
                            size = Size(80f, 100f),
                            isLight = isLight,
                        )
                    assertNotNull(fill)
                    assertNotNull(text)
                    assertNotNull(brush)
                    assertTrue(
                        "TangerineMint ($row,$col) isLight=$isLight contrast < 4.5",
                        contrastRatio(text!!, fill!!) >= 4.5f,
                    )
                }
            }
            for (key in navKeys + roleKeys) {
                val fill =
                    ThemeDecorations.keyFill(
                        decorationId = Batch4Decorations.TANGERINE_MINT,
                        keyOutput = key,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                val text =
                    ThemeDecorations.keyText(
                        decorationId = Batch4Decorations.TANGERINE_MINT,
                        keyOutput = key,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                val brush =
                    ThemeDecorations.keyGradientBrush(
                        decorationId = Batch4Decorations.TANGERINE_MINT,
                        keyOutput = key,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        size = Size(80f, 100f),
                        isLight = isLight,
                    )
                assertNotNull("TangerineMint missing keyFill for $key", fill)
                assertNotNull("TangerineMint missing keyText for $key", text)
                assertNotNull("TangerineMint missing keyGradientBrush for $key", brush)
                assertTrue(
                    "TangerineMint $key isLight=$isLight contrast < 4.5",
                    contrastRatio(text!!, fill!!) >= 4.5f,
                )
            }
        }
    }
}
