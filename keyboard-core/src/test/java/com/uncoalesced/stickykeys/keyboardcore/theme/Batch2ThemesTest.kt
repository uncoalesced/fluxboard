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
import com.uncoalesced.stickykeys.keyboardcore.ime.KeyboardMode
import com.uncoalesced.stickykeys.keyboardcore.ime.resolveKeyColors
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch2Decorations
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Batch2ThemesTest {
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

    private val batch2Slugs =
        listOf(
            "indigo_wasd_light",
            "indigo_wasd_dark",
            "frost_white_light",
            "frost_white_dark",
            "tactile_monochrome_dark",
            "tactile_monochrome_light",
            "nocturne_ivory_dark",
            "nocturne_ivory_light",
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
    fun `all 8 batch 2 presets parse round trip and satisfy all contrast invariants`() {
        val themesDir = resolveThemesDir()
        val ids = mutableSetOf<String>()
        val names = mutableSetOf<String>()
        val navKeys = listOf("NAV_UP", "NAV_DOWN", "NAV_LEFT", "NAV_RIGHT")

        for (slug in batch2Slugs) {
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

            for (nav in navKeys) {
                val resolved =
                    resolveKeyColors(
                        keyOutput = nav,
                        weight = 1f,
                        mode = KeyboardMode.LETTERS_LOWER,
                        palette = c,
                        hasBackgroundImage = false,
                        keyStyle = parsed.keyStyle,
                        roleColors = rc,
                    )
                val fill =
                    ThemeDecorations.keyFill(
                        decorationId = parsed.decorationId,
                        keyOutput = nav,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        isLight = parsed.isLight,
                    ) ?: resolved.background
                val text =
                    ThemeDecorations.keyText(
                        decorationId = parsed.decorationId,
                        keyOutput = nav,
                        rowIndex = 4,
                        rowCount = 5,
                        colIndex = -1,
                        colCount = 0,
                        isLight = parsed.isLight,
                    ) ?: resolved.foreground
                assertTrue(
                    "${parsed.id} $nav contrast < 4.5",
                    contrastRatio(text, fill) >= 4.5f,
                )
            }
        }
    }

    @Test
    fun `indigo wasd presets and decorations highlight wasd gold and cobalt modifiers`() {
        val themesDir = resolveThemesDir()
        val light = KeyboardTheme.fromJson(File(themesDir, "indigo_wasd_light.json").readText())
        val dark = KeyboardTheme.fromJson(File(themesDir, "indigo_wasd_dark.json").readText())

        assertTrue(light.isLight)
        assertFalse(dark.isLight)
        assertEquals("Indigo WASD", light.name)
        assertEquals("Indigo Arcade Dark", dark.name)
        assertEquals(Batch2Decorations.INDIGO_WASD, light.decorationId)
        assertEquals(Batch2Decorations.INDIGO_WASD, dark.decorationId)

        assertTrue(Batch2Decorations.supports(Batch2Decorations.INDIGO_WASD))
        for (isLight in listOf(false, true)) {
            for (key in listOf("w", "a", "s", "d", "W", "A", "S", "D")) {
                val fill =
                    ThemeDecorations.keyFill(
                        decorationId = Batch2Decorations.INDIGO_WASD,
                        keyOutput = key,
                        rowIndex = 1,
                        rowCount = 4,
                        colIndex = 1,
                        colCount = 9,
                        isLight = isLight,
                    )
                val text =
                    ThemeDecorations.keyText(
                        decorationId = Batch2Decorations.INDIGO_WASD,
                        keyOutput = key,
                        rowIndex = 1,
                        rowCount = 4,
                        colIndex = 1,
                        colCount = 9,
                        isLight = isLight,
                    )
                assertNotNull("Expected gold fill for $key", fill)
                assertNotNull("Expected dark ink for $key", text)
                assertTrue(
                    "Indigo WASD $key isLight=$isLight contrast < 4.5",
                    contrastRatio(text!!, fill!!) >= 4.5f,
                )
            }

            for (mod in listOf("SYMBOLS", "ABC")) {
                val fill =
                    ThemeDecorations.keyFill(
                        decorationId = Batch2Decorations.INDIGO_WASD,
                        keyOutput = mod,
                        rowIndex = 3,
                        rowCount = 4,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                val text =
                    ThemeDecorations.keyText(
                        decorationId = Batch2Decorations.INDIGO_WASD,
                        keyOutput = mod,
                        rowIndex = 3,
                        rowCount = 4,
                        colIndex = -1,
                        colCount = 0,
                        isLight = isLight,
                    )
                assertNotNull("Expected cobalt fill for $mod", fill)
                assertEquals(Color.White, text)
                assertTrue(
                    "Indigo WASD $mod isLight=$isLight contrast < 4.5",
                    contrastRatio(text!!, fill!!) >= 4.5f,
                )
            }

            assertNull(
                ThemeDecorations.keyFill(
                    decorationId = Batch2Decorations.INDIGO_WASD,
                    keyOutput = "NAV_UP",
                    rowIndex = 4,
                    rowCount = 5,
                    colIndex = -1,
                    colCount = 0,
                    isLight = isLight,
                ),
            )
        }
    }

    @Test
    fun `frost white presets pair 3d bevel keys with accessible blue enter`() {
        val themesDir = resolveThemesDir()
        val light = KeyboardTheme.fromJson(File(themesDir, "frost_white_light.json").readText())
        val dark = KeyboardTheme.fromJson(File(themesDir, "frost_white_dark.json").readText())

        assertTrue(light.isLight)
        assertFalse(dark.isLight)
        assertEquals("Frost White", light.name)
        assertEquals("Frost Graphite", dark.name)
        assertEquals(KeyCapStyle.BEVEL_3D, light.keyStyle.capStyle)
        assertEquals(KeyCapStyle.BEVEL_3D, dark.keyStyle.capStyle)
        assertNull(light.decorationId)
        assertNull(dark.decorationId)
        assertTrue(contrastRatio(light.roleColors.enterFg!!, light.roleColors.enterBg!!) >= 4.5f)
        assertTrue(contrastRatio(dark.roleColors.enterFg!!, dark.roleColors.enterBg!!) >= 4.5f)
    }

    @Test
    fun `tactile monochrome presets contrast silver letters against dark role keys`() {
        val themesDir = resolveThemesDir()
        val dark =
            KeyboardTheme.fromJson(File(themesDir, "tactile_monochrome_dark.json").readText())
        val light =
            KeyboardTheme.fromJson(File(themesDir, "tactile_monochrome_light.json").readText())

        assertFalse(dark.isLight)
        assertTrue(light.isLight)
        assertEquals("Tactile Monochrome", dark.name)
        assertEquals("Tactile Studio Light", light.name)

        for (theme in listOf(dark, light)) {
            assertEquals(KeyCapStyle.BEVEL_3D, theme.keyStyle.capStyle)
            val letter =
                resolveKeyColors(
                    keyOutput = "q",
                    weight = 1f,
                    mode = KeyboardMode.LETTERS_LOWER,
                    palette = theme.colors,
                    hasBackgroundImage = false,
                    keyStyle = theme.keyStyle,
                    roleColors = theme.roleColors,
                )
            val space =
                resolveKeyColors(
                    keyOutput = "SPACE",
                    weight = 4f,
                    mode = KeyboardMode.LETTERS_LOWER,
                    palette = theme.colors,
                    hasBackgroundImage = false,
                    keyStyle = theme.keyStyle,
                    roleColors = theme.roleColors,
                )
            assertTrue(contrastRatio(letter.foreground, letter.background) >= 12f)
            assertTrue(contrastRatio(space.foreground, space.background) >= 12f)

            for (darkRole in listOf("SHIFT", "DEL", "SYMBOLS", "ENTER")) {
                val resolved =
                    resolveKeyColors(
                        keyOutput = darkRole,
                        weight = 1.5f,
                        mode = KeyboardMode.LETTERS_LOWER,
                        palette = theme.colors,
                        hasBackgroundImage = false,
                        keyStyle = theme.keyStyle,
                        roleColors = theme.roleColors,
                    )
                assertEquals(Color.White, resolved.foreground)
                assertTrue(
                    "${theme.id} $darkRole contrast < 10",
                    contrastRatio(resolved.foreground, resolved.background) >= 10f,
                )
            }
        }
    }

    @Test
    fun `nocturne ivory presets and celestial spacebar overlay render cleanly in dark and light`() {
        val themesDir = resolveThemesDir()
        val dark = KeyboardTheme.fromJson(File(themesDir, "nocturne_ivory_dark.json").readText())
        val light = KeyboardTheme.fromJson(File(themesDir, "nocturne_ivory_light.json").readText())

        assertFalse(dark.isLight)
        assertTrue(light.isLight)
        assertEquals("Nocturne Ivory", dark.name)
        assertEquals("Daylight Slate Cream", light.name)
        assertEquals(Color(0xFF0F1322), dark.colors.background)
        assertEquals(Color(0xFF0F1322), dark.roleColors.toolbarSurface)
        assertNotNull(dark.roleColors.toolbarFg)
        assertTrue(
            contrastRatio(dark.roleColors.toolbarFg!!, dark.roleColors.toolbarSurface!!) >= 10f,
        )
        assertTrue(Batch2Decorations.supports(Batch2Decorations.NOCTURNE_IVORY))
        assertFalse(Batch2Decorations.supports("unknown_batch2_id"))

        val drawScope = CanvasDrawScope()
        val bitmap = Bitmap.createBitmap(160, 48, Bitmap.Config.ARGB_8888).asImageBitmap()
        val canvas = Canvas(bitmap)

        for (isLight in listOf(false, true)) {
            for (key in listOf("y", "a", "l", "n", ".")) {
                val fill =
                    ThemeDecorations.keyFill(
                        decorationId = Batch2Decorations.NOCTURNE_IVORY,
                        keyOutput = key,
                        rowIndex = 1,
                        rowCount = 4,
                        colIndex = 0,
                        colCount = 9,
                        isLight = isLight,
                    )
                val text =
                    ThemeDecorations.keyText(
                        decorationId = Batch2Decorations.NOCTURNE_IVORY,
                        keyOutput = key,
                        rowIndex = 1,
                        rowCount = 4,
                        colIndex = 0,
                        colCount = 9,
                        isLight = isLight,
                    )
                assertNotNull("Missing fill for $key", fill)
                assertNotNull("Missing text for $key", text)
                assertTrue(
                    "Nocturne Ivory $key isLight=$isLight contrast < 4.5",
                    contrastRatio(text!!, fill!!) >= 4.5f,
                )
            }

            for (pressed in listOf(false, true)) {
                drawScope.draw(
                    density = Density(1f),
                    layoutDirection = LayoutDirection.Ltr,
                    canvas = canvas,
                    size = Size(160f, 48f),
                ) {
                    ThemeDecorations.drawKeyOverlay(
                        scope = this,
                        decorationId = Batch2Decorations.NOCTURNE_IVORY,
                        keyOutput = "SPACE",
                        rowIndex = 3,
                        rowCount = 4,
                        colIndex = -1,
                        colCount = 0,
                        cornerPx = 12f,
                        isPressed = pressed,
                        isLight = isLight,
                    )
                }
            }
        }
    }
}
