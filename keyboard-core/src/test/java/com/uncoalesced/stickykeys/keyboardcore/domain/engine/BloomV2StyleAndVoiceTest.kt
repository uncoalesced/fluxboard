// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import com.uncoalesced.stickykeys.keyboardcore.voice.VoicePersonalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BloomV2StyleAndVoiceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `surface form cache learns brand casing and elongations after two strikes`() {
        val cache = BloomSurfaceFormCache()
        cache.recordSurfaceForm("FluxBoard", atSentenceStart = false)
        assertNull(cache.preferredFormOf("fluxboard"))

        cache.recordSurfaceForm("FluxBoard", atSentenceStart = false)
        assertEquals("FluxBoard", cache.preferredFormOf("fluxboard"))

        cache.recordSurfaceForm("okayyy", atSentenceStart = false)
        cache.recordSurfaceForm("okayyy", atSentenceStart = false)
        assertEquals("okayyy", cache.preferredElongationFor("okay"))
    }

    @Test
    fun `trigram cache predicts phrase continuation and rolls back cleanly`() {
        val trigrams = BloomPersonalTrigramCache()
        trigrams.recordTransition("see", "you", "soon")
        trigrams.recordTransition("see", "you", "soon")

        val boosted = trigrams.boostFor("see", "you", "soon")
        assertTrue("Expected positive trigram boost, got $boosted", boosted > 0f)

        trigrams.rollbackTransition("see", "you", "soon")
        trigrams.rollbackTransition("see", "you", "soon")
        assertEquals(0f, trigrams.boostFor("see", "you", "soon"), 0.001f)
    }

    @Test
    fun `style profile tracks contraction preference word emoji affinity and vault persistence`() {
        val surfaces = BloomSurfaceFormCache()
        surfaces.recordSurfaceForm("FluxBoard", atSentenceStart = false)
        surfaces.recordSurfaceForm("FluxBoard", atSentenceStart = false)

        val trigrams = BloomPersonalTrigramCache()
        trigrams.recordTransition("on", "my", "way")

        val style = BloomStyleProfile()
        repeat(3) { style.recordContractionChoice("dont", usedApostrophe = false) }
        assertTrue(style.prefersBareContraction("dont"))
        style.recordContractionChoice("cant", usedApostrophe = true)
        assertFalse(style.prefersBareContraction("cant"))

        val rocketGlyph = String(Character.toChars(0x1F680))
        style.recordWordEmojiAffinity("launch", rocketGlyph)
        style.recordWordEmojiAffinity("launch", rocketGlyph)
        assertEquals(rocketGlyph, style.topEmojiForWord("launch"))

        val file = tempFolder.newFile("bloom_style_v2.bin")
        BloomStyleVault.save(file, surfaces, trigrams, style)

        val loadedSurfaces = BloomSurfaceFormCache()
        val loadedTrigrams = BloomPersonalTrigramCache()
        val loadedStyle = BloomStyleProfile()
        assertTrue(BloomStyleVault.load(file, loadedSurfaces, loadedTrigrams, loadedStyle))
        assertEquals("FluxBoard", loadedSurfaces.preferredFormOf("fluxboard"))
        assertTrue(loadedStyle.prefersBareContraction("dont"))
        assertEquals(rocketGlyph, loadedStyle.topEmojiForWord("launch"))
    }

    @Test
    fun `voice personalizer applies learned surface forms and respects incognito`() {
        val lexicon = BloomPersonalLexicon()
        lexicon.recordOccurrence("fluxboard", increment = 3)
        lexicon.recordOccurrence("rahul", increment = 3)

        val surfaces = BloomSurfaceFormCache()
        surfaces.recordSurfaceForm("FluxBoard", atSentenceStart = false)
        surfaces.recordSurfaceForm("FluxBoard", atSentenceStart = false)
        surfaces.recordSurfaceForm("Rahul", atSentenceStart = false)
        surfaces.recordSurfaceForm("Rahul", atSentenceStart = false)

        val personalizer =
            VoicePersonalizer(
                varconMap = emptyMap(),
                lexicon = lexicon,
                surfaceForms = surfaces,
            )

        val out =
            personalizer.personalize(
                "testing fluxboard with rauhl",
                EnglishVariant.US,
                isIncognitoOrSensitive = false,
            )
        assertEquals("testing FluxBoard with Rahul", out)

        val incognitoOut =
            personalizer.personalize(
                "testing fluxboard with rauhl",
                EnglishVariant.US,
                isIncognitoOrSensitive = true,
            )
        assertEquals("testing fluxboard with rauhl", incognitoOut)
    }
}
