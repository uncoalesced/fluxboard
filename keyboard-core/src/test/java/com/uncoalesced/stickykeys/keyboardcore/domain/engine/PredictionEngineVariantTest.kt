// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardDatabase
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class PredictionEngineVariantTest {
    private lateinit var database: KeyboardDatabase
    private lateinit var engine: PredictionEngine

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        database =
            Room
                .inMemoryDatabaseBuilder(context, KeyboardDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        engine = PredictionEngine(context, database.personalDictionaryDao(), FakeLanguageModel())
        runBlocking {
            engine.initialize()
        }
    }

    @After
    fun teardown() {
        database.close()
    }

    @Test
    fun `en-GB keeps color known while ranking colour above it`() =
        runBlocking {
            engine.setEnglishVariant(EnglishVariant.GB)

            assertNull(engine.getAutoCorrection("color"))
            val suggestions = engine.getSuggestions("colo")
            val colourIndex = suggestions.indexOf("colour")
            assertTrue("expected colour in $suggestions", colourIndex >= 0)
            val colorIndex = suggestions.indexOf("color")
            assertTrue(
                "expected colour ($colourIndex) before color ($colorIndex) in $suggestions",
                colorIndex < 0 || colourIndex < colorIndex,
            )
        }

    @Test
    fun `switching between CA, AU and US dictionaries swaps active spellings`() =
        runBlocking {
            engine.setEnglishVariant(EnglishVariant.CA)
            assertNull(engine.getAutoCorrection("color"))
            assertNull(engine.getAutoCorrection("organize"))
            assertTrue("colour" in engine.getSuggestions("colo"))

            engine.setEnglishVariant(EnglishVariant.AU)
            assertNull(engine.getAutoCorrection("color"))
            assertTrue("colour" in engine.getSuggestions("colo"))

            engine.setEnglishVariant(EnglishVariant.US)
            val usSuggestions = engine.getSuggestions("colo")
            assertEquals("color", usSuggestions.firstOrNull())
        }

    @Test
    fun `en-IN loads dedicated dictionary with British spellings and Indian vocabulary`() =
        runBlocking {
            engine.setEnglishVariant(EnglishVariant.IN)

            assertNull(engine.getAutoCorrection("color"))
            val colourSuggestions = engine.getSuggestions("colo")
            val colourIndex = colourSuggestions.indexOf("colour")
            val colorIndex = colourSuggestions.indexOf("color")
            assertTrue("expected colour in $colourSuggestions", colourIndex >= 0)
            assertTrue(
                "expected colour ($colourIndex) before color ($colorIndex) in $colourSuggestions",
                colorIndex < 0 || colourIndex < colorIndex,
            )

            val indianWords =
                listOf(
                    "lakh",
                    "crore",
                    "rupee",
                    "paisa",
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
                    "hostel",
                    "tiffin",
                    "bungalow",
                    "petrol",
                    "lorry",
                    "tyre",
                    "cheque",
                    "jugaad",
                )
            indianWords.forEach { word ->
                assertNull(
                    "expected en-IN word '$word' to be accepted without autocorrect",
                    engine.getAutoCorrection(word),
                )
            }
        }
}
