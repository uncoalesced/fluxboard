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
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch1Decorations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Batch1ThemesTest {
    private val validCategories =
        setOf("Essentials", "Inspired", "Neon", "Retro", "Pastel & Minimal")

    private val batch1Files =
        listOf(
            "crimson_obsidian_dark.json",
            "crimson_obsidian_light.json",
            "oxblood_charcoal_dark.json",
            "oxblood_charcoal_light.json",
            "onyx_minimal_dark.json",
            "onyx_minimal_light.json",
            "arachnid_web_dark.json",
            "arachnid_web_light.json",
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
                Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
            }

        fun luminance(c: Color): Float =
            0.2126f * channel(c.red) + 0.7152f * channel(c.green) + 0.0722f * channel(c.blue)

        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
    }

    private fun compositeOver(
        foreground: Color,
        alpha: Float,
        background: Color,
    ): Color {
        val inv = 1f - alpha
        return Color(
            red = foreground.red * alpha + background.red * inv,
            green = foreground.green * alpha + background.green * inv,
            blue = foreground.blue * alpha + background.blue * inv,
            alpha = 1f,
        )
    }

    @Test
    fun `all 8 batch 1 presets parse cleanly round trip and satisfy contrast invariants`() {
        val dir = resolveThemesDir()
        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()

        for (fileName in batch1Files) {
            val file = File(dir, fileName)
            assertTrue("Missing preset file $fileName", file.isFile)
            val parsed = KeyboardTheme.fromJson(file.readText())
            val expectedId = "preset_${fileName.removeSuffix(".json")}"
            assertEquals("ID must match filename fast-path for $fileName", expectedId, parsed.id)
            assertTrue("Duplicate id ${parsed.id}", ids.add(parsed.id))
            assertTrue("Duplicate name ${parsed.name}", names.add(parsed.name))
            assertTrue(
                "Invalid category '${parsed.category}' in ${parsed.id}",
                parsed.category in validCategories,
            )
            assertEquals(
                "Theme ${parsed.id} must survive sanitization unchanged",
                parsed,
                parsed.sanitized(),
            )

            val reparsed = KeyboardTheme.fromJson(parsed.toJson().toString())
            assertEquals("Round-trip mismatch for ${parsed.id}", parsed, reparsed)

            val c = parsed.colors
            val rc = parsed.roleColors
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
            val toolbarAccent = rc.toolbarAccent ?: c.primary
            assertTrue(
                "${parsed.id} toolbarAccent/toolbarSurface >= 3.0",
                contrastRatio(toolbarAccent, toolbarSurface) >= 3.0f,
            )
            assertTrue(
                "${parsed.id} onPrimary/toolbarAccent >= 4.5",
                contrastRatio(c.onPrimary, toolbarAccent) >= 4.5f,
            )
            assertTrue(
                "${parsed.id} onPrimary/primary >= 4.5",
                contrastRatio(c.onPrimary, c.primary) >= 4.5f,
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
                "${parsed.id} outline must be distinct from background",
                c.background,
                c.outline,
            )
            assertTrue(
                "${parsed.id} outline vs background contrast >= 1.25",
                contrastRatio(c.outline, c.background) >= 1.25f,
            )
        }
    }

    @Test
    fun `onyx minimal surfaces remain visible against background in mini preview cards`() {
        val dir = resolveThemesDir()
        for (fileName in listOf("onyx_minimal_dark.json", "onyx_minimal_light.json")) {
            val theme = KeyboardTheme.fromJson(File(dir, fileName).readText())
            val c = theme.colors
            val rc = theme.roleColors
            assertEquals(KeyCapStyle.BORDERLESS, theme.keyStyle.capStyle)

            val dashSurface = compositeOver(c.surface, 0.4f, c.background)
            val dashSurfaceVariant = compositeOver(c.surfaceVariant, 0.4f, c.background)
            assertTrue(
                "$fileName surface @ 0.4f must contrast with background >= 1.3",
                contrastRatio(dashSurface, c.background) >= 1.3f,
            )
            assertTrue(
                "$fileName surfaceVariant @ 0.4f must contrast with background >= 1.3",
                contrastRatio(dashSurfaceVariant, c.background) >= 1.3f,
            )

            val borderlessForegrounds =
                listOf(
                    "onSurface" to c.onSurface,
                    "shiftFg" to (rc.shiftFg ?: c.onSurfaceVariant),
                    "backspaceFg" to (rc.backspaceFg ?: c.onSurfaceVariant),
                    "enterFg" to (rc.enterFg ?: c.onSurfaceVariant),
                    "spacebarFg" to (rc.spacebarFg ?: c.onSurfaceVariant),
                    "modifierFg" to (rc.modifierFg ?: c.onSurfaceVariant),
                )
            for ((label, fg) in borderlessForegrounds) {
                assertTrue(
                    "$fileName $label vs background >= 4.5",
                    contrastRatio(fg, c.background) >= 4.5f,
                )
            }
        }
    }

    @Test
    fun `batch 1 decorations support expected ids and render cleanly in dark and light modes`() {
        val expectedIds =
            listOf(
                Batch1Decorations.OXBLOOD_CHARCOAL,
                Batch1Decorations.ONYX_MINIMAL,
                Batch1Decorations.ARACHNID_WEB,
            )
        for (id in expectedIds) {
            assertTrue("Expected support for $id", Batch1Decorations.supports(id))
            assertNull(ThemeDecorations.keyFill(id, "q", 0, 4, 0, 10, isLight = false))
            assertNull(ThemeDecorations.keyFill(id, "q", 0, 4, 0, 10, isLight = true))
            assertNull(ThemeDecorations.keyText(id, "q", 0, 4, 0, 10, isLight = false))
            assertNull(ThemeDecorations.keyText(id, "q", 0, 4, 0, 10, isLight = true))
        }
        assertFalse(Batch1Decorations.supports("unknown_decoration"))

        val drawScope = CanvasDrawScope()
        val panelBitmap = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888).asImageBitmap()
        val panelCanvas = Canvas(panelBitmap)
        val keyBitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).asImageBitmap()
        val keyCanvas = Canvas(keyBitmap)

        val keysToRender =
            listOf(
                Triple("q", 0, 0),
                Triple("a", 1, 3),
                Triple("SHIFT", 2, -1),
                Triple("DEL", 2, -1),
                Triple("SYMBOLS", 3, -1),
                Triple("SPACE", 3, -1),
                Triple("ENTER", 3, -1),
                Triple("NAV_UP", 4, -1),
                Triple("NAV_DOWN", 4, -1),
                Triple("NAV_LEFT", 4, -1),
                Triple("NAV_RIGHT", 4, -1),
            )

        for (id in expectedIds) {
            for (isLight in listOf(false, true)) {
                drawScope.draw(
                    density = Density(2f),
                    layoutDirection = LayoutDirection.Ltr,
                    canvas = panelCanvas,
                    size = Size(240f, 120f),
                ) {
                    ThemeDecorations.drawPanelBackground(
                        scope = this,
                        decorationId = id,
                        isLight = isLight,
                    )
                }

                for ((output, row, col) in keysToRender) {
                    val colCount = if (col >= 0) 10 else 0
                    for (pressed in listOf(false, true)) {
                        drawScope.draw(
                            density = Density(2f),
                            layoutDirection = LayoutDirection.Ltr,
                            canvas = keyCanvas,
                            size = Size(64f, 48f),
                        ) {
                            ThemeDecorations.drawKeyOverlay(
                                scope = this,
                                decorationId = id,
                                keyOutput = output,
                                rowIndex = row,
                                rowCount = 5,
                                colIndex = col,
                                colCount = colCount,
                                cornerPx = 8f,
                                isPressed = pressed,
                                isLight = isLight,
                            )
                        }
                    }
                }
            }
        }
    }
}
