// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import com.uncoalesced.stickykeys.keyboardcore.domain.engine.SmartKeyHitbox
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.TouchPoint
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.trieFrequencyOf
import com.uncoalesced.stickykeys.keyboardcore.layout.KeyDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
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
        assertEquals("base_dict_en_IN.bin", EnglishVariant.IN.dictAsset)
        assertEquals("base_dict_en_AU.bin", EnglishVariant.AU.dictAsset)
        assertEquals("base_dict_en_CA.bin", EnglishVariant.CA.dictAsset)

        assertEquals(false, EnglishVariant.US.usesDayMonthOrder)
        assertEquals(true, EnglishVariant.GB.usesDayMonthOrder)
        assertEquals(true, EnglishVariant.AU.usesDayMonthOrder)
        assertEquals(true, EnglishVariant.CA.usesDayMonthOrder)
        assertEquals(true, EnglishVariant.IN.usesDayMonthOrder)

        assertEquals('.', EnglishVariant.US.decimalSeparator)
        assertEquals('.', EnglishVariant.GB.decimalSeparator)
        assertEquals('.', EnglishVariant.AU.decimalSeparator)
        assertEquals('.', EnglishVariant.CA.decimalSeparator)
        assertEquals('.', EnglishVariant.IN.decimalSeparator)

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

    @Test
    fun `base_dict_en_IN loads as valid FLCT trie with British spellings and Indian words`() {
        val asset =
            File("src/test/assets/${EnglishVariant.IN.dictAsset}")
                .takeIf { it.exists() }
                ?: File("keyboard-core/src/test/assets/${EnglishVariant.IN.dictAsset}")
        assertTrue("missing ${asset.path}", asset.exists())

        val bytes = asset.readBytes()
        assertTrue(bytes.size > 4)
        assertEquals("FLCT", String(bytes, 0, 4, Charsets.US_ASCII))

        val buf = ByteBuffer.wrap(bytes)
        val colour = trieFrequencyOf(buf, "colour")
        val color = trieFrequencyOf(buf, "color")
        assertNotNull("colour missing from en-IN dict", colour)
        assertNotNull("color secondary fallback missing from en-IN dict", color)
        assertTrue("expected colour ($colour) > color ($color)", colour!! > color!!)

        val expectedPairs =
            listOf(
                "organise" to "organize",
                "aluminium" to "aluminum",
                "favour" to "favor",
            )
        expectedPairs.forEach { (gb, us) ->
            val gbFreq = trieFrequencyOf(buf, gb)
            val usFreq = trieFrequencyOf(buf, us)
            assertNotNull("$gb missing from en-IN dict", gbFreq)
            assertTrue(
                "expected $gb ($gbFreq) > $us ($usFreq)",
                usFreq == null || gbFreq!! > usFreq,
            )
        }

        val expectedWords =
            listOf(
                "lakh",
                "lakhs",
                "crore",
                "crores",
                "rupee",
                "rupees",
                "paisa",
                "paise",
                "prepone",
                "preponed",
                "chai",
                "roti",
                "naan",
                "paneer",
                "biryani",
                "masala",
                "kurta",
                "saree",
                "diwali",
                "holi",
                "ganesh",
                "wicket",
                "bowler",
                "batsman",
                "sixer",
                "autorickshaw",
                "rickshaw",
                "hostel",
                "tiffin",
                "bungalow",
                "veranda",
                "canteen",
                "petrol",
                "lorry",
                "queue",
                "tyre",
                "cheque",
                "honour",
                "programme",
                "centre",
                "metre",
                "litre",
                "licence",
                "defence",
                "realise",
                "jugaad",
                "aadhaar",
                "upi",
                "dhokla",
                "poha",
                "chappal",
            )
        expectedWords.forEach { word ->
            assertNotNull(
                "expected '$word' in ${EnglishVariant.IN.dictAsset}",
                trieFrequencyOf(buf, word),
            )
        }
    }
}
