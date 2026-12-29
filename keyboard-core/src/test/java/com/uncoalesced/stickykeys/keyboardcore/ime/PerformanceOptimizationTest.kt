// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalDictionaryDao
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.CandidateSource
import com.uncoalesced.stickykeys.keyboardcore.domain.decoder.RustDecoderEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.LanguageModel
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyboardTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import com.uncoalesced.stickykeys.keyboardcore.theme.TypeScale
import com.uncoalesced.stickykeys.keyboardcore.theme.darkStickyKeysColors
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PerformanceOptimizationTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `keyStyle resolveFill preserves fallback alpha when fillColor is null`() {
        val style = KeyStyle.Default
        val semiTransparent = Color(0xFF223344).copy(alpha = 0.75f)
        val resolved = style.resolveFill(semiTransparent)
        assertEquals(0.75f, resolved.alpha, 0.004f)

        val scaled = KeyStyle(fillOpacity = 0.5f).resolveFill(semiTransparent)
        assertEquals(0.375f, scaled.alpha, 0.005f)

        val explicit =
            KeyStyle(fillColor = Color.Red, fillOpacity = 0.8f).resolveFill(semiTransparent)
        assertEquals(0.8f, explicit.alpha, 0.004f)
        assertEquals(1f, explicit.red, 0.001f)
    }

    @Test
    fun `themeManager saveCustomTheme updates availableThemes in place`() =
        runBlocking {
            val filesDir = tempFolder.newFolder("theme_files")
            val context = mockk<Context>(relaxed = true)
            val assets = mockk<android.content.res.AssetManager>(relaxed = true)
            every { context.filesDir } returns filesDir
            every { context.assets } returns assets
            every { assets.list("themes") } returns emptyArray()
            val prefs = mockk<KeyboardPreferences>(relaxed = true)
            val activeThemeId = MutableStateFlow("preset_default_dark")
            every { prefs.activeThemeId } returns activeThemeId
            every { prefs.setActiveThemeId(any()) } answers { activeThemeId.value = firstArg() }

            val manager = ThemeManager(context, prefs)
            val initial = withTimeout(5_000L) { manager.availableThemes.first { it.isNotEmpty() } }
            val initialCount = initial.size

            val custom =
                KeyboardTheme(
                    id = "custom_perf_test",
                    name = "Custom Perf",
                    isLight = false,
                    colors = darkStickyKeysColors(),
                    typeScale = TypeScale.MEDIUM,
                    category = "Custom",
                )
            manager.saveCustomTheme(custom)
            val afterAdd = manager.availableThemes.value
            assertEquals(initialCount + 1, afterAdd.size)
            assertTrue(afterAdd.any { it.id == "custom_perf_test" && it.name == "Custom Perf" })

            val updated = custom.copy(name = "Custom Perf Updated")
            manager.saveCustomTheme(updated)
            val afterUpdate = manager.availableThemes.value
            assertEquals(initialCount + 1, afterUpdate.size)
            assertTrue(
                afterUpdate.any { it.id == "custom_perf_test" && it.name == "Custom Perf Updated" },
            )
            assertEquals(initial.first().id, afterUpdate.first().id)

            manager.deleteCustomTheme("custom_perf_test")
            assertEquals(initialCount, manager.availableThemes.value.size)
        }

    @Test
    fun `parseWireCandidates matches edge cases without regex or split`() {
        val wire =
            listOf(
                "",
                "alpha\t0.95\t0.25\t0\t3\t0.5\r",
                "bad_nan\tNaN\t0.1\t0\t0\t0.0",
                "bad_inf\t1.0\tInfinity\t0\t0\t0.0",
                "too_few\t0.5\t0.1",
                "personal\t0.8\t0.1\t2\t1\t0.25\textra",
                "neg_score\t-0.5\t0.0\t1\t32\t1.0",
                "",
            ).joinToString("\n")

        val parsed = RustDecoderEngine.parseWireCandidates(wire)
        assertEquals(3, parsed.size)
        assertEquals("alpha", parsed[0].text)
        assertEquals(0.95f, parsed[0].score, 0.0001f)
        assertEquals(0.25f, parsed[0].confidenceMargin, 0.0001f)
        assertEquals(CandidateSource.BASE_TRIE, parsed[0].source)
        assertTrue(parsed[0].flags.isVerbatim)
        assertTrue(parsed[0].flags.isExactMatchPromoted)
        assertEquals(0.5f, parsed[0].editCost, 0.0001f)

        assertEquals("personal", parsed[1].text)
        assertEquals(CandidateSource.PERSONAL, parsed[1].source)
        assertEquals(0.25f, parsed[1].editCost, 0.0001f)

        assertEquals("neg_score", parsed[2].text)
        assertEquals(-0.5f, parsed[2].score, 0.0001f)
        assertEquals(CandidateSource.NAMES_TRIE, parsed[2].source)
        assertTrue(parsed[2].flags.isRejectedVetoed)
    }

    @Test
    fun `stickerThumbnailCache stores and retrieves synchronously`() {
        StickerThumbnailCache.evictAll()
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).asImageBitmap()
        val key = "sticker-sync:123"
        assertNull(StickerThumbnailCache.get(key))
        StickerThumbnailCache.put(key, bmp)
        val hit = StickerThumbnailCache.get(key)
        assertNotNull(hit)
        assertSame(bmp, hit)
        StickerThumbnailCache.evictAll()
        assertNull(StickerThumbnailCache.get(key))
    }

    @Test
    fun `predictionEngine initializePersonalOnly defers legacy dictionary initialization`() =
        runTest {
            val filesDir = tempFolder.newFolder("pred_files")
            val context = mockk<Context>(relaxed = true)
            every { context.filesDir } returns filesDir
            val dao = mockk<PersonalDictionaryDao>(relaxed = true)
            val lm = mockk<LanguageModel>(relaxed = true)
            coEvery { lm.initialize() } returns Unit

            val engine = PredictionEngine(context, dao, lm)
            engine.initializePersonalOnly()
            coVerify(exactly = 0) { lm.initialize() }

            engine.getSuggestions("hi")
            coVerify(exactly = 1) { lm.initialize() }
        }
}
