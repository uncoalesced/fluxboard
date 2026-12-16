// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The symbols page's currency key follows the locale, and `$` is never lost from it.
 */
class CurrencyKeyTest {
    @Test
    fun `the key shows the currency of the locale`() {
        assertEquals("$", currencySymbolFor(Locale.US))
        assertEquals("£", currencySymbolFor(Locale.UK))
        assertEquals("₹", currencySymbolFor(Locale("en", "IN")))
    }

    @Test
    fun `a locale with no region or a long symbol falls back to the dollar`() {
        // No region means no currency, and Currency.getInstance throws for it.
        assertEquals("$", currencySymbolFor(Locale("en")))
        // "CHF" would not fit on a key.
        assertEquals("$", currencySymbolFor(Locale("de", "CH")))
    }

    @Test
    fun `a local symbol opens the strip on itself and keeps the dollar`() {
        val rows = withLocalCurrency(KeyboardLayouts.symbolsPrimaryRows, "£")
        val key = rows.flatten().first { it.output == "£" }
        val strip = key.alternates!!
        assertEquals("£", strip[key.alternatesDefaultIndex])
        assertTrue("$" in strip)
        assertTrue(CURRENCY_ALTERNATES.all { it in strip })
    }

    @Test
    fun `a symbol already in the strip is not added twice`() {
        val rows = withLocalCurrency(KeyboardLayouts.symbolsPrimaryRows, "₹")
        val key = rows.flatten().first { it.output == "₹" }
        assertEquals(CURRENCY_ALTERNATES, key.alternates)
        assertEquals(CURRENCY_ALTERNATES.indexOf("₹"), key.alternatesDefaultIndex)
    }

    @Test
    fun `the dollar leaves the rows untouched`() {
        val rows = KeyboardLayouts.symbolsPrimaryRows
        assertSame(rows, withLocalCurrency(rows, "$"))
    }
}
