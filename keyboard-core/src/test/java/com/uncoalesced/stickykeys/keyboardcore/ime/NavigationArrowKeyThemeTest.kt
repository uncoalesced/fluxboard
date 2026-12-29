// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.R
import com.uncoalesced.stickykeys.keyboardcore.layout.KeyGlyph
import com.uncoalesced.stickykeys.keyboardcore.layout.keyGlyph
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyCapStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyRoleColors
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorations
import com.uncoalesced.stickykeys.keyboardcore.theme.darkStickyKeysColors
import com.uncoalesced.stickykeys.keyboardcore.theme.lightStickyKeysColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationArrowKeyThemeTest {
    @Test
    fun `nav arrow tokens resolve to dedicated vector drawables and spoken labels`() {
        val expected =
            listOf(
                Triple("NAV_UP", R.drawable.ic_key_nav_up, "Cursor up"),
                Triple("NAV_DOWN", R.drawable.ic_key_nav_down, "Cursor down"),
                Triple("NAV_LEFT", R.drawable.ic_key_nav_left, "Cursor left"),
                Triple("NAV_RIGHT", R.drawable.ic_key_nav_right, "Cursor right"),
            )
        for ((token, iconRes, label) in expected) {
            val glyph = keyGlyph(token) as KeyGlyph.Icon
            assertEquals(iconRes, glyph.res)
            assertEquals(label, glyph.description)
            assertEquals(label, accessibleKeyLabel(token))
        }
    }

    @Test
    fun `arrow keys inherit full theme colors borders and haze across styles`() {
        val darkPalette = darkStickyKeysColors()
        val lightPalette = lightStickyKeysColors()
        val darkResolved =
            resolveKeyColors(
                keyOutput = "NAV_LEFT",
                weight = 1f,
                mode = KeyboardMode.LETTERS_LOWER,
                palette = darkPalette,
                hasBackgroundImage = false,
            )
        assertEquals(darkPalette.surface, darkResolved.background)
        assertEquals(darkPalette.onSurface, darkResolved.foreground)
        assertNull(darkResolved.border)

        val lightResolved =
            resolveKeyColors(
                keyOutput = "NAV_UP",
                weight = 1f,
                mode = KeyboardMode.LETTERS_LOWER,
                palette = lightPalette,
                hasBackgroundImage = false,
            )
        assertEquals(lightPalette.surface, lightResolved.background)
        assertEquals(lightPalette.onSurface, lightResolved.foreground)

        val customStyle =
            KeyStyle(
                fillColor = Color(0xFF1A2230),
                textColor = Color(0xFFFFD600),
                borderEnabled = true,
                borderColor = Color(0xFF00E5FF),
                borderWidth = 1.5.dp,
                hazeOpacity = 0.4f,
                hazeColor = Color(0xFF00E5FF),
                capStyle = KeyCapStyle.BEVEL_3D,
                bevelDepthDp = 4f,
            )
        val styledResolved =
            resolveKeyColors(
                keyOutput = "NAV_RIGHT",
                weight = 1f,
                mode = KeyboardMode.LETTERS_LOWER,
                palette = darkPalette,
                hasBackgroundImage = false,
                keyStyle = customStyle,
                roleColors = KeyRoleColors(),
            )
        assertEquals(Color(0xFF1A2230), styledResolved.background)
        assertEquals(Color(0xFFFFD600), styledResolved.foreground)
        assertEquals(Color(0xFF00E5FF), styledResolved.border)
        assertNotNull(styledResolved.haze)
    }

    @Test
    fun `arrow keys apply background image transparency and theme decorations consistently`() {
        val imageResolved =
            resolveKeyColors(
                keyOutput = "NAV_DOWN",
                weight = 1f,
                mode = KeyboardMode.LETTERS_LOWER,
                palette = darkStickyKeysColors(),
                hasBackgroundImage = true,
            )
        assertEquals(0.75f, imageResolved.background.alpha, 0.001f)

        val slateFill =
            ThemeDecorations.keyFill(
                decorationId = ThemeDecorations.SLATE_OMBRE,
                keyOutput = "NAV_DOWN",
                rowIndex = 4,
                rowCount = 5,
                colIndex = -1,
                colCount = 0,
            )
        val slateText =
            ThemeDecorations.keyText(
                decorationId = ThemeDecorations.SLATE_OMBRE,
                keyOutput = "NAV_DOWN",
                rowIndex = 4,
                rowCount = 5,
            )
        assertNotNull(slateFill)
        assertNotNull(slateText)

        // Pastel Macaron only colors typing slots (colIndex >= 0), keeping nav keys neutral.
        val pastelFill =
            ThemeDecorations.keyFill(
                decorationId = ThemeDecorations.PASTEL_MACARON,
                keyOutput = "NAV_UP",
                rowIndex = 4,
                rowCount = 5,
                colIndex = -1,
                colCount = 0,
            )
        assertNull(pastelFill)
    }
}
