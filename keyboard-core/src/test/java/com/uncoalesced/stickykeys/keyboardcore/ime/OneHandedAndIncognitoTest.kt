// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OneHandedAndIncognitoTest {
    @Test
    fun `docked left rounds only right inner corners`() {
        val corners = oneHandedCardCornerRadii(dockedRight = false)
        assertEquals(0.dp, corners.topStart)
        assertEquals(0.dp, corners.bottomStart)
        assertEquals(16.dp, corners.topEnd)
        assertEquals(16.dp, corners.bottomEnd)
        assertNotNull(corners.toRoundedCornerShape())
    }

    @Test
    fun `docked right rounds only left inner corners`() {
        val corners = oneHandedCardCornerRadii(dockedRight = true)
        assertEquals(16.dp, corners.topStart)
        assertEquals(16.dp, corners.bottomStart)
        assertEquals(0.dp, corners.topEnd)
        assertEquals(0.dp, corners.bottomEnd)
        assertNotNull(corners.toRoundedCornerShape())
    }

    @Test
    fun `tray color darkens light theme by 8 percent toward black`() {
        val bg = Color(0xFFFFFFFF)
        val tray = oneHandedTrayColor(background = bg, isLight = true)
        val expected = lerp(bg, Color.Black, 0.08f)
        assertEquals(expected.red, tray.red, 0.001f)
        assertEquals(expected.green, tray.green, 0.001f)
        assertEquals(expected.blue, tray.blue, 0.001f)
        assertTrue(tray.red < bg.red)
    }

    @Test
    fun `tray color darkens dark theme by 28 percent toward black`() {
        val bg = Color(0xFF1E1E1E)
        val tray = oneHandedTrayColor(background = bg, isLight = false)
        val expected = lerp(bg, Color.Black, 0.28f)
        assertEquals(expected.red, tray.red, 0.001f)
        assertEquals(expected.green, tray.green, 0.001f)
        assertEquals(expected.blue, tray.blue, 0.001f)
        assertTrue(tray.red < bg.red)
        assertTrue(tray.green < bg.green)
        assertTrue(tray.blue < bg.blue)
    }

    @Test
    fun `dark tray darkens more strongly than light tray`() {
        val neutral = Color(0xFF808080)
        val lightTray = oneHandedTrayColor(background = neutral, isLight = true)
        val darkTray = oneHandedTrayColor(background = neutral, isLight = false)
        assertTrue(darkTray.red < lightTray.red)
    }
}
