// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalCliRowTest {
    @Test
    fun `cli row stays hidden when developer mode is off`() {
        assertFalse(
            shouldShowTermuxCliRow(
                developerModeEnabled = false,
                termuxCliRowEnabled = true,
                termuxCliRowAllApps = true,
                editorPackageName = TERMUX_PACKAGE_NAME,
                isEmojiSearchKeyboard = false,
                fieldKind = FieldKind.NORMAL,
            ),
        )
    }

    @Test
    fun `cli row shows only in Termux by default when developer mode is on`() {
        assertTrue(
            shouldShowTermuxCliRow(
                developerModeEnabled = true,
                termuxCliRowEnabled = true,
                termuxCliRowAllApps = false,
                editorPackageName = TERMUX_PACKAGE_NAME,
                isEmojiSearchKeyboard = false,
                fieldKind = FieldKind.NORMAL,
            ),
        )
        assertFalse(
            shouldShowTermuxCliRow(
                developerModeEnabled = true,
                termuxCliRowEnabled = true,
                termuxCliRowAllApps = false,
                editorPackageName = "com.whatsapp",
                isEmojiSearchKeyboard = false,
                fieldKind = FieldKind.NORMAL,
            ),
        )
    }

    @Test
    fun `cli row shows in other apps when all-apps enabled except PIN and emoji search`() {
        assertTrue(
            shouldShowTermuxCliRow(
                developerModeEnabled = true,
                termuxCliRowEnabled = true,
                termuxCliRowAllApps = true,
                editorPackageName = "org.connectbot",
                isEmojiSearchKeyboard = false,
                fieldKind = FieldKind.NORMAL,
            ),
        )
        assertFalse(
            shouldShowTermuxCliRow(
                developerModeEnabled = true,
                termuxCliRowEnabled = true,
                termuxCliRowAllApps = true,
                editorPackageName = TERMUX_PACKAGE_NAME,
                isEmojiSearchKeyboard = false,
                fieldKind = FieldKind.PIN,
            ),
        )
        assertFalse(
            shouldShowTermuxCliRow(
                developerModeEnabled = true,
                termuxCliRowEnabled = true,
                termuxCliRowAllApps = true,
                editorPackageName = TERMUX_PACKAGE_NAME,
                isEmojiSearchKeyboard = true,
                fieldKind = FieldKind.NORMAL,
            ),
        )
    }

    @Test
    fun `ctrl modifier maps standard POSIX control signals`() {
        assertEquals("\u0003", ctrlControlCharFor("c"))
        assertEquals("\u0003", ctrlControlCharFor("C"))
        assertEquals("\u0004", ctrlControlCharFor("d"))
        assertEquals("\u000C", ctrlControlCharFor("l"))
        assertEquals("\u001A", ctrlControlCharFor("z"))
        assertEquals("\u0001", ctrlControlCharFor("a"))
        assertEquals("\u001B", ctrlControlCharFor("["))
        assertNull(ctrlControlCharFor("ab"))
        assertNull(ctrlControlCharFor("1"))
    }

    @Test
    fun `alt modifier prefixes ESC to printable ASCII characters`() {
        assertEquals("\u001Bb", altEscapeSequenceFor("b"))
        assertEquals("\u001Bf", altEscapeSequenceFor("f"))
        assertEquals("\u001B.", altEscapeSequenceFor("."))
        assertNull(altEscapeSequenceFor("ab"))
    }
}
