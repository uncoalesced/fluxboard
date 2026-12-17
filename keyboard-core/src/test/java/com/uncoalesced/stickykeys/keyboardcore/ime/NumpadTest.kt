// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.text.InputType
import com.uncoalesced.stickykeys.keyboardcore.R
import com.uncoalesced.stickykeys.keyboardcore.layout.KeyGlyph
import com.uncoalesced.stickykeys.keyboardcore.layout.keyGlyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The number pad: which fields open it, what its column offers, and the shape of its grid.
 *
 * The column is the part a field can refuse. A host's DigitsKeyListener drops any character it
 * did not ask for, so a key that offers one looks broken; these cases pin that each flag adds
 * exactly its own characters.
 */
class NumpadTest {
    private val number = InputType.TYPE_CLASS_NUMBER

    @Test
    fun `only number, phone and date fields open on the pad`() {
        assertTrue(numpadColumnFor(number, '.') != null)
        assertTrue(numpadColumnFor(InputType.TYPE_CLASS_PHONE, '.') != null)
        assertTrue(numpadColumnFor(InputType.TYPE_CLASS_DATETIME, '.') != null)
        assertNull(numpadColumnFor(InputType.TYPE_CLASS_TEXT, '.'))
        assertNull(numpadColumnFor(0, '.'))
        // A PIN keeps its own pad, which has no column and no way out.
        assertNull(
            numpadColumnFor(number or InputType.TYPE_NUMBER_VARIATION_PASSWORD, '.'),
        )
    }

    @Test
    fun `a plain number field gets no separator and no minus sign`() {
        assertEquals(listOf("/", ":", "+", "%"), numpadColumnFor(number, '.'))
    }

    @Test
    fun `the decimal flag adds the separators and the signed flag adds the signs`() {
        val decimal = numpadColumnFor(number or InputType.TYPE_NUMBER_FLAG_DECIMAL, '.')!!
        assertEquals(listOf(".", ","), decimal.take(2))
        assertFalse("-" in decimal)

        val signed = numpadColumnFor(number or InputType.TYPE_NUMBER_FLAG_SIGNED, '.')!!
        assertEquals(listOf("-", "+"), signed.take(2))
        assertFalse("." in signed)
        assertFalse("," in signed)
    }

    @Test
    fun `the locale separator leads and the other one follows it`() {
        val both = InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        assertEquals(
            listOf(",", "-", "+", "."),
            numpadColumnFor(number or both, ',')!!.take(4),
        )
        assertEquals(numpadColumnFor(number or both, ','), fullNumpadColumn(','))
    }

    @Test
    fun `phone, date and time fields get their own symbols`() {
        assertEquals(
            listOf("+", "*", "#", "(", ")", "-", ".", ",", ";", "/", "N"),
            numpadColumnFor(InputType.TYPE_CLASS_PHONE, '.'),
        )
        assertEquals(
            listOf("/", "-", ".", ":", ","),
            numpadColumnFor(
                InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE,
                '.',
            ),
        )
        assertEquals(
            listOf(":", ".", "-", "/"),
            numpadColumnFor(
                InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME,
                '.',
            ),
        )
    }

    @Test
    fun `no digit on the pad waits out a hold before it commits`() {
        val digits =
            KeyboardLayouts.numpadRows.flatten().filter { it.output.all(Char::isDigit) }
        assertEquals(10, digits.size)
        for (digit in digits) {
            assertEquals(
                LongPress.None,
                longPressFor(digit.output, digit.hint, digit.alternates),
            )
        }
    }

    @Test
    fun `every row of the pad is the same width and none ends on a blank`() {
        val widths = KeyboardLayouts.numpadRows.map { row -> row.sumOf { it.weight.toDouble() } }
        widths.forEach { assertEquals(widths.first(), it, 0.001) }
        // A blank at the right end would fold into the key before it: a low tap aimed at Enter
        // in a one-time-code field would then type a digit.
        assertTrue(KeyboardLayouts.numpadRows.none { it.last().output == KeyboardLayouts.SPACER })
        val outputs = KeyboardLayouts.numpadRows.flatten().map { it.output }
        assertTrue(listOf("DEL", "SPACE", "ENTER", "ABC").all { it in outputs })
    }

    @Test
    fun `numpad SPACE key uses compact icon glyph while QWERTY keeps blank label`() {
        assertEquals(
            KeyGlyph.Icon(R.drawable.ic_key_space, "Space"),
            keyGlyph("SPACE", compactSpaceIcon = true),
        )
        assertEquals(KeyGlyph.Label(" "), keyGlyph("SPACE"))
    }
}
