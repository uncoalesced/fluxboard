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
        assertEquals("Centre colour organise", gb)

        val ca =
            personalizer.personalize(
                "CENTER color organize",
                EnglishVariant.CA,
                isIncognitoOrSensitive = false,
            )
        assertEquals("CENTRE colour organize", ca)

        val us =
            personalizer.personalize(
                "Center color organize",
                EnglishVariant.US,
                isIncognitoOrSensitive = false,
            )
        assertEquals("Center color organize", us)

        val ph =
            personalizer.personalize(
                "Center color organize",
                EnglishVariant.PH,
                isIncognitoOrSensitive = false,
            )
        assertEquals("Center color organize", ph)
    }

    @Test
    fun `personal lexicon shields two-strike words unless incognito mode is active`() {
        val entries = VoicePersonalizer.parseVarconStream(sampleVarcon.byteInputStream())
        val lexicon = BloomPersonalLexicon()
        // One strike is not shielded yet; two strikes shield against VarCon rewrite.
        lexicon.recordOccurrence("center", increment = 1)
        lexicon.recordOccurrence("color", increment = 2)
        val personalizer = VoicePersonalizer(entries, lexicon)

        val normal =
            personalizer.personalize(
                "color and center",
                EnglishVariant.GB,
                isIncognitoOrSensitive = false,
            )
        assertEquals("color and centre", normal)

        // Incognito bypasses personal lexicon completely
        val incognito =
            personalizer.personalize(
                "color and center",
                EnglishVariant.GB,
                isIncognitoOrSensitive = true,
            )
        assertEquals("colour and centre", incognito)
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
