// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import com.uncoalesced.stickykeys.keyboardcore.domain.engine.SmartKeyHitbox
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.TouchPoint
import com.uncoalesced.stickykeys.keyboardcore.layout.KeyDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class EnglishVariantTest {
    @Test
    fun `all ten English variants map from their locale tags`() {
        val expected =
            listOf(
                "en-US" to EnglishVariant.US,
                "en-GB" to EnglishVariant.GB,
                "en-IN" to EnglishVariant.IN,
                "en-AU" to EnglishVariant.AU,
                "en-CA" to EnglishVariant.CA,
                "en-NZ" to EnglishVariant.NZ,
                "en-IE" to EnglishVariant.IE,
                "en-ZA" to EnglishVariant.ZA,
                "en-SG" to EnglishVariant.SG,
                "en-PH" to EnglishVariant.PH,
            )
        expected.forEach { (tag, variant) ->
            assertEquals(
                "tag $tag",
                variant,
                EnglishVariant.resolve(listOf(Locale.forLanguageTag(tag))),
            )
        }
    }

    @Test
    fun `first en entry in multi-locale list wins and unknown falls back to US`() {
        val frThenIn = listOf(Locale.FRANCE, Locale.forLanguageTag("en-IN"))
        assertEquals(EnglishVariant.IN, EnglishVariant.resolve(frThenIn))

        val unknownEn = listOf(Locale.forLanguageTag("en-KE"))
        assertEquals(EnglishVariant.US, EnglishVariant.resolve(unknownEn))

        val bareEnThenGb = listOf(Locale.ENGLISH, Locale.UK)
        assertEquals(EnglishVariant.US, EnglishVariant.resolve(bareEnThenGb))

        val nonEnglish = listOf(Locale.JAPAN, Locale.GERMANY)
        assertEquals(EnglishVariant.US, EnglishVariant.resolve(nonEnglish))
    }

    @Test
    fun `manual override takes precedence over system locales`() {
        val locales = listOf(Locale.forLanguageTag("en-IN"))
        assertEquals(
            EnglishVariant.AU,
            EnglishVariant.resolve(locales, overrideTag = "en-AU"),
        )
        assertEquals(
            EnglishVariant.IN,
            EnglishVariant.resolve(locales, overrideTag = EnglishVariant.OVERRIDE_AUTO),
        )
    }

    @Test
    fun `every variant picks its dictionary asset and currency keeps dollar reachable`() {
        assertEquals("base_dict.bin", EnglishVariant.US.dictAsset)
        assertEquals("base_dict.bin", EnglishVariant.PH.dictAsset)
        assertEquals("base_dict_en_GB.bin", EnglishVariant.GB.dictAsset)
        assertEquals("base_dict_en_GB.bin", EnglishVariant.IN.dictAsset)
        assertEquals("base_dict_en_AU.bin", EnglishVariant.AU.dictAsset)
        assertEquals("base_dict_en_CA.bin", EnglishVariant.CA.dictAsset)

        assertEquals("$", EnglishVariant.US.currencySymbol)
        assertEquals("\u00A3", EnglishVariant.GB.currencySymbol)
        assertEquals("\u20B9", EnglishVariant.IN.currencySymbol)
        assertEquals("\u20AC", EnglishVariant.IE.currencySymbol)
        assertEquals("\u20B1", EnglishVariant.PH.currencySymbol)

        val baseCurrencyKey =
            KeyDefinition(
                id = "key_$",
                output = "$",
                alternates = CURRENCY_ALTERNATES,
                alternatesDefaultIndex = CURRENCY_DEFAULT_INDEX,
            )
        EnglishVariant.entries.forEach { variant ->
            val localized =
                withLocalCurrency(listOf(listOf(baseCurrencyKey)), variant.currencySymbol)
            val key = localized.first().first()
            assertEquals(variant.currencySymbol, key.output)
            assertTrue(
                "$ missing from ${variant.tag} currency alternates",
                "$" in (key.alternates ?: emptyList()),
            )
        }
    }

    @Test
    fun `SmartKeyHitbox returns finite neutral distance for non-QWERTY characters`() {
        SmartKeyHitbox.resetCentroids()
        val touch = TouchPoint('\u00E9', 0f, 0f)
        val dist = SmartKeyHitbox.euclideanDistance(touch, 'e')
        val maha = SmartKeyHitbox.mahalanobisDistance(touch, 'e')
        assertTrue(dist.isFinite() && dist < Float.MAX_VALUE)
        assertTrue(maha.isFinite() && maha < Float.MAX_VALUE)
    }
}
