// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch5Decorations
import org.junit.Assert.assertEquals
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
class Batch5ThemesTest {
    private data class ExpectedPreset(
        val id: String,
        val name: String,
        val isLight: Boolean,
        val category: String,
        val decorationId: String,
        val capStyle: KeyCapStyle,
    )

    private val expectedPresets =
        listOf(
            ExpectedPreset(
                id = "preset_kawaii_paw_light",
                name = "Kawaii Paw",
                isLight = true,
                category = "Pastel & Minimal",
                decorationId = Batch5Decorations.KAWAII_PAW,
                capStyle = KeyCapStyle.BEVEL_3D,
            ),
            ExpectedPreset(
                id = "preset_kawaii_paw_dark",
                name = "Midnight Kitty",
                isLight = false,
                category = "Pastel & Minimal",
                decorationId = Batch5Decorations.KAWAII_PAW,
                capStyle = KeyCapStyle.BEVEL_3D,
            ),
            ExpectedPreset(
                id = "preset_monochrome_sunbeam_dark",
                name = "Monochrome Sunbeam",
                isLight = false,
                category = "Inspired",
                decorationId = Batch5Decorations.MONOCHROME_SUNBEAM,
                capStyle = KeyCapStyle.GLASS_PILL,
            ),
            ExpectedPreset(
                id = "preset_monochrome_sunbeam_light",
                name = "Sunlit Conservatory",
                isLight = true,
                category = "Inspired",
                decorationId = Batch5Decorations.MONOCHROME_SUNBEAM,
                capStyle = KeyCapStyle.GLASS_PILL,
            ),
            ExpectedPreset(
                id = "preset_cocoa_frost_light",
                name = "Cocoa Frost",
                isLight = true,
                category = "Pastel & Minimal",
                decorationId = Batch5Decorations.COCOA_FROST,
                capStyle = KeyCapStyle.ROUNDED,
            ),
            ExpectedPreset(
                id = "preset_cocoa_frost_dark",
                name = "Espresso Frost",
                isLight = false,
                category = "Pastel & Minimal",
                decorationId = Batch5Decorations.COCOA_FROST,
                capStyle = KeyCapStyle.ROUNDED,
            ),
            ExpectedPreset(
                id = "preset_watermelon_slice_light",
                name = "Watermelon Slice",
                isLight = true,
                category = "Pastel & Minimal",
                decorationId = Batch5Decorations.WATERMELON_SLICE,
                capStyle = KeyCapStyle.BEVEL_3D,
            ),
            ExpectedPreset(
                id = "preset_watermelon_slice_dark",
                name = "Midnight Watermelon",
                isLight = false,
                category = "Pastel & Minimal",
                decorationId = Batch5Decorations.WATERMELON_SLICE,
                capStyle = KeyCapStyle.BEVEL_3D,
            ),
        )

    private val validCategories =
        setOf("Essentials", "Inspired", "Neon", "Retro", "Pastel & Minimal")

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
    fun `all 8 batch 5 presets load round trip cleanly and satisfy all contrast invariants`() {
        val themesDir = resolveThemesDir()
        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()

        for (expected in expectedPresets) {
            val fileName = "${expected.id.removePrefix("preset_")}.json"
            val file = File(themesDir, fileName)
            assertTrue("Missing preset file ${file.path}", file.isFile)

            val raw = file.readText()
            val parsed = KeyboardTheme.fromJson(raw)
            assertTrue("Duplicate id ${parsed.id}", ids.add(parsed.id))
            assertTrue("Duplicate name ${parsed.name}", names.add(parsed.name))

            assertEquals(expected.id, parsed.id)
            assertEquals(expected.name, parsed.name)
            assertEquals(expected.isLight, parsed.isLight)
            assertEquals(expected.category, parsed.category)
            assertTrue(
                "Invalid category ${parsed.category} in ${parsed.id}",
                parsed.category in validCategories,
            )
            assertEquals(expected.decorationId, parsed.decorationId)
            assertEquals(expected.capStyle, parsed.keyStyle.capStyle)
            assertEquals(
                "sanitized() must match parsed for ${parsed.id}",
                parsed,
                parsed.sanitized(),
            )

            val roundTripped = KeyboardTheme.fromJson(parsed.toJson().toString())
            assertEquals(parsed, roundTripped)

            val c = parsed.colors
            val rc = parsed.roleColors
            assertNotNull("Missing shiftBg in ${parsed.id}", rc.shiftBg)
            assertNotNull("Missing backspaceBg in ${parsed.id}", rc.backspaceBg)
            assertNotNull("Missing enterBg in ${parsed.id}", rc.enterBg)
            assertNotNull("Missing enterFg in ${parsed.id}", rc.enterFg)
            assertNotNull("Missing spacebarBg in ${parsed.id}", rc.spacebarBg)
            assertNotNull("Missing modifierBg in ${parsed.id}", rc.modifierBg)
            assertNotNull("Missing toolbarSurface in ${parsed.id}", rc.toolbarSurface)
            assertNotNull("Missing toolbarAccent in ${parsed.id}", rc.toolbarAccent)

            assertTrue(
                "${parsed.id} onSurface/surface >= 4.5",
                contrastRatio(c.onSurface, c.surface) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} onSurface/surfaceVariant >= 4.5",
                contrastRatio(c.onSurface, c.surfaceVariant) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} onSurfaceVariant/surfaceVariant >= 4.5",
                contrastRatio(c.onSurfaceVariant, c.surfaceVariant) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} onSurfaceVariant/background >= 3.0",
                contrastRatio(c.onSurfaceVariant, c.background) >= 3.0f,
            )
            assertTrue(
                "${parsed.id} accentText/surfaceVariant >= 4.5",
                contrastRatio(c.accentText, c.surfaceVariant) >= 4.5f,
            )
            val toolbarFg = rc.toolbarFg ?: c.onSurface
            val toolbarSurface = rc.toolbarSurface ?: c.surface
            assertTrue(
                "${parsed.id} toolbarFg/toolbarSurface >= 4.5",
                contrastRatio(toolbarFg, toolbarSurface) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} toolbarAccent/toolbarSurface >= 3.0",
                contrastRatio(rc.toolbarAccent ?: c.primary, toolbarSurface) >= 3.0f,
            )
            assertTrue(
                "${parsed.id} onPrimary/primary >= 4.5",
                contrastRatio(c.onPrimary, c.primary) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} onPrimary/toolbarAccent >= 4.5",
                contrastRatio(c.onPrimary, rc.toolbarAccent ?: c.primary) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} enterFg/enterBg >= 4.5",
                contrastRatio(rc.enterFg!!, rc.enterBg!!) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} shiftFg/shiftBg >= 4.5",
                contrastRatio(
                    rc.shiftFg ?: c.onSurfaceVariant,
                    rc.shiftBg ?: c.surfaceVariant,
                ) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} backspaceFg/backspaceBg >= 4.5",
                contrastRatio(
                    rc.backspaceFg ?: c.onSurfaceVariant,
                    rc.backspaceBg ?: c.surfaceVariant,
                ) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} spacebarFg/spacebarBg >= 4.5",
                contrastRatio(
                    rc.spacebarFg ?: c.onSurfaceVariant,
                    rc.spacebarBg ?: c.surfaceVariant,
                ) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} modifierFg/modifierBg >= 4.5",
                contrastRatio(
                    rc.modifierFg ?: c.onSurfaceVariant,
                    rc.modifierBg ?: c.surfaceVariant,
                ) >= 4.5f,
            )
            assertNotEquals(
                "${parsed.id} outline must differ from background",
                c.background,
                c.outline,
            )
        }
    }

    @Test
    fun `batch 5 decorations support all 4 themes and handle nav keys in dark and light`() {
        assertTrue(Batch5Decorations.supports(Batch5Decorations.KAWAII_PAW))
        assertTrue(Batch5Decorations.supports(Batch5Decorations.MONOCHROME_SUNBEAM))
        assertTrue(Batch5Decorations.supports(Batch5Decorations.COCOA_FROST))
        assertTrue(Batch5Decorations.supports(Batch5Decorations.WATERMELON_SLICE))

        val navKeys = listOf("NAV_UP", "NAV_DOWN", "NAV_LEFT", "NAV_RIGHT")

        for (isLight in listOf(false, true)) {
            // Kawaii Paw: WASD and NAV_* keys have explicit contrast-safe overrides.
            for (key in listOf("w", "a", "s", "d") + navKeys) {
                val fill =
                    ThemeDecorations.keyFill(
                        decorationId = Batch5Decorations.KAWAII_PAW,
                        keyOutput = key,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                val text =
                    ThemeDecorations.keyText(
                        decorationId = Batch5Decorations.KAWAII_PAW,
                        keyOutput = key,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                assertNotNull("Kawaii Paw fill missing for $key (isLight=$isLight)", fill)
                assertNotNull("Kawaii Paw text missing for $key (isLight=$isLight)", text)
                assertTrue(
                    "Kawaii Paw contrast < 4.5 for $key (isLight=$isLight)",
                    contrastRatio(text!!, fill!!) >= 4.5f,
                )
            }
            assertNull(
                ThemeDecorations.keyFill(
                    decorationId = Batch5Decorations.KAWAII_PAW,
                    keyOutput = "q",
                    rowIndex = 0,
                    rowCount = 4,
                    colIndex = 0,
                    colCount = 10,
                    isLight = isLight,
                ),
            )

            // Watermelon Slice: letter rows, special keys, and NAV_* keys have distinct tones.
            val melonKeys =
                listOf("q", "e", "a", "j", "z", "SHIFT", "DEL", "SPACE", "ENTER") + navKeys
            for (key in melonKeys) {
                val fill =
                    ThemeDecorations.keyFill(
                        decorationId = Batch5Decorations.WATERMELON_SLICE,
                        keyOutput = key,
                        rowIndex = if (key in navKeys) 4 else 1,
                        rowCount = if (key in navKeys) 5 else 4,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                val text =
                    ThemeDecorations.keyText(
                        decorationId = Batch5Decorations.WATERMELON_SLICE,
                        keyOutput = key,
                        rowIndex = if (key in navKeys) 4 else 1,
                        rowCount = if (key in navKeys) 5 else 4,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                assertNotNull("Watermelon fill missing for $key (isLight=$isLight)", fill)
                assertNotNull("Watermelon text missing for $key (isLight=$isLight)", text)
                assertTrue(
                    "Watermelon contrast < 4.5 for $key (isLight=$isLight)",
                    contrastRatio(text!!, fill!!) >= 4.5f,
                )
            }

            // Distinct tones for coral ("q"), cream ("e"), and rind ("a")
            val qFill =
                ThemeDecorations.keyFill(
                    Batch5Decorations.WATERMELON_SLICE,
                    "q",
                    0,
                    4,
                    0,
                    10,
                    isLight,
                )
            val eFill =
                ThemeDecorations.keyFill(
                    Batch5Decorations.WATERMELON_SLICE,
                    "e",
                    0,
                    4,
                    2,
                    10,
                    isLight,
                )
            val aFill =
                ThemeDecorations.keyFill(
                    Batch5Decorations.WATERMELON_SLICE,
                    "a",
                    1,
                    4,
                    0,
                    9,
                    isLight,
                )
            assertNotEquals(qFill, eFill)
            assertNotEquals(qFill, aFill)
            assertNotEquals(eFill, aFill)
        }
    }

    @Test
    fun `batch 5 decorations handle zero tiny and standard sizes cleanly in dark and light`() {
        val decorationIds =
            listOf(
                Batch5Decorations.KAWAII_PAW,
                Batch5Decorations.MONOCHROME_SUNBEAM,
                Batch5Decorations.COCOA_FROST,
                Batch5Decorations.WATERMELON_SLICE,
            )
        val drawScope = CanvasDrawScope()
        val bitmap = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888).asImageBitmap()
        val canvas = Canvas(bitmap)
        val density = Density(2f)

        val panelSizes =
            listOf(
                Size.Zero,
                Size(1f, 1f),
                Size(12f, 8f),
                Size(240f, 120f),
            )
        val keySizes =
            listOf(
                Size.Zero,
                Size(1f, 1f),
                Size(12f, 8f),
                Size(64f, 48f),
                Size(180f, 44f),
            )
        val keysToRender =
            listOf(
                Triple("q", 0, 0),
                Triple("w", 0, 1),
                Triple("a", 1, 0),
                Triple("j", 1, 6),
                Triple("SHIFT", 2, -1),
                Triple("SPACE", 3, -1),
                Triple("ENTER", 3, -1),
                Triple("NAV_UP", 4, -1),
                Triple("NAV_DOWN", 4, -1),
                Triple("NAV_LEFT", 4, -1),
                Triple("NAV_RIGHT", 4, -1),
            )

        for (id in decorationIds) {
            for (isLight in listOf(false, true)) {
                for (panelSize in panelSizes) {
                    drawScope.draw(
                        density = density,
                        layoutDirection = LayoutDirection.Ltr,
                        canvas = canvas,
                        size = panelSize,
                    ) {
                        ThemeDecorations.drawPanelBackground(
                            scope = this,
                            decorationId = id,
                            isLight = isLight,
                        )
                    }
                }
                for (keySize in keySizes) {
                    for ((output, row, col) in keysToRender) {
                        drawScope.draw(
                            density = density,
                            layoutDirection = LayoutDirection.Ltr,
                            canvas = canvas,
                            size = keySize,
                        ) {
                            ThemeDecorations.drawKeyOverlay(
                                scope = this,
                                decorationId = id,
                                keyOutput = output,
                                rowIndex = row,
                                rowCount = 5,
                                colIndex = col,
                                colCount = if (col >= 0) 10 else 0,
                                cornerPx = 8f,
                                isPressed = false,
                                isLight = isLight,
                            )
                        }
                    }
                }
            }
        }
    }
}
