// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationArrowRowVisibilityTest {
    @Test
    fun `arrow row renders only on letter and symbol pages when enabled`() {
        val allowed =
            setOf(
                KeyboardMode.LETTERS_LOWER,
                KeyboardMode.LETTERS_UPPER,
                KeyboardMode.LETTERS_CAPS_LOCK,
                KeyboardMode.SYMBOLS,
                KeyboardMode.SYMBOLS_SHIFTED,
            )
        for (mode in KeyboardMode.entries) {
            val actual =
                shouldShowNavigationArrowRow(
                    showArrowRow = true,
                    isEmojiSearchKeyboard = false,
                    mode = mode,
                    fieldKind = FieldKind.NORMAL,
                )
            if (mode in allowed) {
                assertTrue("Expected arrows visible for $mode", actual)
            } else {
                assertFalse("Expected arrows hidden for $mode", actual)
            }
        }
    }

    @Test
    fun `arrow row is hidden when disabled in emoji search or in pin fields`() {
        for (mode in KeyboardMode.entries) {
            assertFalse(
                shouldShowNavigationArrowRow(
                    showArrowRow = false,
                    isEmojiSearchKeyboard = false,
                    mode = mode,
                    fieldKind = FieldKind.NORMAL,
                ),
            )
            assertFalse(
                shouldShowNavigationArrowRow(
                    showArrowRow = true,
                    isEmojiSearchKeyboard = true,
                    mode = mode,
                    fieldKind = FieldKind.NORMAL,
                ),
            )
            assertFalse(
                shouldShowNavigationArrowRow(
                    showArrowRow = true,
                    isEmojiSearchKeyboard = false,
                    mode = mode,
                    fieldKind = FieldKind.PIN,
                ),
            )
        }
    }
}
