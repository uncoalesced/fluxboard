// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomPersonalLexicon
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoicePersonalizerTest {
    private val sampleVarcon =
        """
        # test varcon
        color	colour	colour	colour
        center	centre	centre	centre
        organize	organise	organize	organise
        defense	defence	defence	defence
        """.trimIndent()

    @Test
    fun `applies regional spelling while preserving capitalization and canadian z rule`() {
        val entries = VoicePersonalizer.parseVarconStream(sampleVarcon.byteInputStream())
        val personalizer = VoicePersonalizer(entries, lexicon = null)

        val gb =
            personalizer.personalize(
                "Center color organize",
                EnglishVariant.GB,
                isIncognitoOrSensitive = false,
            )
        assertEquals("Centre colour organise", gb.finalText)

        val ca =
            personalizer.personalize(
                "CENTER color organize",
                EnglishVariant.CA,
                isIncognitoOrSensitive = false,
            )
        assertEquals("CENTRE colour organize", ca.finalText)

        val us =
            personalizer.personalize(
                "Center color organize",
                EnglishVariant.US,
                isIncognitoOrSensitive = false,
            )
        assertEquals("Center color organize", us.finalText)
    }

    @Test
    fun `personal lexicon shields known words unless incognito mode is active`() {
        val entries = VoicePersonalizer.parseVarconStream(sampleVarcon.byteInputStream())
        val lexicon = BloomPersonalLexicon()
        lexicon.recordOccurrence("color", increment = 2)
        val personalizer = VoicePersonalizer(entries, lexicon)

        // Normal session shields user's typed word "color" against VarCon UK conversion
        val normal =
            personalizer.personalize(
                "color and center",
                EnglishVariant.GB,
                isIncognitoOrSensitive = false,
            )
        assertEquals("color and centre", normal.finalText)

        // Incognito bypasses personal lexicon completely
        val incognito =
            personalizer.personalize(
                "color and center",
                EnglishVariant.GB,
                isIncognitoOrSensitive = true,
            )
        assertEquals("colour and centre", incognito.finalText)
    }

    @Test
    fun `real model_manifest asset parses cleanly with pinned github release URL`() {
        val manifestFile = File("src/main/assets/voice/model_manifest.json")
        val resolved =
            if (manifestFile.isFile) {
                manifestFile
            } else {
                File("keyboard-core/src/main/assets/voice/model_manifest.json")
            }
        val manifest = VoiceManifestLoader.parse(resolved.readText())
        assertEquals(3, manifest.models.size)
        for (model in manifest.models) {
            for (fileSpec in model.files) {
                val url = manifest.assetUrlFor(fileSpec)
                assertTrue(url.startsWith(VoiceModelManifest.ALLOWED_MODELS_BASE_URL))
            }
        }
    }
}
