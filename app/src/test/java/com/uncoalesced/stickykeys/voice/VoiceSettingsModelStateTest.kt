// Engineered by uncoalesced
package com.uncoalesced.stickykeys.voice

import com.uncoalesced.stickykeys.keyboardcore.voice.ChipClass
import com.uncoalesced.stickykeys.keyboardcore.voice.HardwareVoiceAssessment
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelArchitecture
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelManifest
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelSpec
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceQualityPreference
import com.uncoalesced.stickykeys.ui.screens.VoiceModelRoleBadge
import com.uncoalesced.stickykeys.ui.screens.resolveVoiceModelUiRows
import com.uncoalesced.stickykeys.ui.screens.shortVoiceLicense
import com.uncoalesced.stickykeys.ui.screens.shortVoiceModelTitle
import com.uncoalesced.stickykeys.ui.screens.voiceQualityPreferenceForModelId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSettingsModelStateTest {
    private val models =
        listOf(
            modelSpec(
                id = VoiceModelManifest.MODEL_ID_TINYASR_EN,
                displayName = "TinyASR English (Streaming + Second-Pass)",
                tier = ChipClass.CLASS_A,
                diskMb = 82L,
                ramMb = 95,
                license = "Apache-2.0",
            ),
            modelSpec(
                id = "fr-de",
                displayName = "TinyASR FR/DE (Streaming)",
                tier = ChipClass.CLASS_A,
                diskMb = 76L,
                ramMb = 95,
                license = "Apache-2.0",
            ),
        )

    private fun assessment(
        chipClass: ChipClass = ChipClass.CLASS_B,
        recommendedModelId: String = VoiceModelManifest.MODEL_ID_TINYASR_EN,
    ): HardwareVoiceAssessment =
        HardwareVoiceAssessment(
            totalRamMb = 6144L,
            availableRamMb = 2200L,
            ramBracketLabel = "6 GB",
            cpuCores = 8,
            maxCoreClockKhz = 2_400_000,
            hasArmv82DotProd = true,
            hasI8mm = false,
            socModel = "TestSoC",
            abi = "arm64-v8a",
            initialClass = chipClass,
            recommendedModelId = recommendedModelId,
            notes = "6 GB, arm64-v8a, dotprod=true, i8mm=false",
        )

    private fun modelSpec(
        id: String,
        displayName: String,
        tier: ChipClass,
        diskMb: Long,
        ramMb: Int,
        license: String,
    ): VoiceModelSpec =
        VoiceModelSpec(
            id = id,
            displayName = displayName,
            tier = tier,
            architecture = VoiceModelArchitecture.TINYASR,
            languageTag = "en",
            diskBytes = diskMb * 1024L * 1024L,
            estimatedRuntimeRamMb = ramMb,
            supportsDialects = setOf("en-US"),
            license = license,
            deviceVerified = true,
            files = emptyList(),
        )

    @Test
    fun `auto selection with no models installed resolves to recommended model`() {
        val state =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = emptySet(),
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = null,
            )

        assertTrue(state.isAutoSelected)
        assertEquals(VoiceModelManifest.MODEL_ID_TINYASR_EN, state.activeModelId)

        val enRow = state.rows.first { it.id == VoiceModelManifest.MODEL_ID_TINYASR_EN }
        assertTrue(enRow.isActive)
        assertTrue(enRow.isRecommended)
        assertFalse(enRow.isInstalled)
        assertEquals(VoiceModelRoleBadge.RECOMMENDED, enRow.roleBadge)
        assertEquals(82L, enRow.sizeMb)
        assertEquals(95, enRow.ramMb)
        assertEquals("Apache-2.0", enRow.license)

        val frRow = state.rows.first { it.id == "fr-de" }
        assertFalse(frRow.isActive)
        assertFalse(frRow.isRecommended)
        assertFalse(frRow.isInstalled)
        assertNull(frRow.roleBadge)
    }

    @Test
    fun `manual override wins when installed and updates role badges`() {
        val installed = setOf(VoiceModelManifest.MODEL_ID_TINYASR_EN, "fr-de")
        val state =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = installed,
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = "fr-de",
            )

        assertFalse(state.isAutoSelected)
        assertEquals("fr-de", state.activeModelId)

        val frRow = state.rows.first { it.id == "fr-de" }
        assertTrue(frRow.isActive)
        assertTrue(frRow.isInstalled)
        assertEquals(VoiceModelRoleBadge.ACTIVE, frRow.roleBadge)

        val enRow = state.rows.first { it.id == VoiceModelManifest.MODEL_ID_TINYASR_EN }
        assertFalse(enRow.isActive)
        assertTrue(enRow.isRecommended)
        assertTrue(enRow.isInstalled)
        assertEquals(VoiceModelRoleBadge.RECOMMENDED, enRow.roleBadge)
    }

    @Test
    fun `uninstalled manual override falls back to installed model or recommended`() {
        val fallbackInstalled =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = setOf("fr-de"),
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = VoiceModelManifest.MODEL_ID_TINYASR_EN,
            )
        assertEquals("fr-de", fallbackInstalled.activeModelId)
        val frRow = fallbackInstalled.rows.first { it.id == "fr-de" }
        assertTrue(frRow.isActive)
        assertEquals(VoiceModelRoleBadge.ACTIVE, frRow.roleBadge)

        val fallbackRecommended =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = emptySet(),
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = "fr-de",
            )
        assertEquals(VoiceModelManifest.MODEL_ID_TINYASR_EN, fallbackRecommended.activeModelId)
    }

    @Test
    fun `non auto preference marks auto toggle off`() {
        val state =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = setOf(VoiceModelManifest.MODEL_ID_TINYASR_EN),
                qualityPreference = VoiceQualityPreference.TINYASR,
                modelOverride = null,
            )

        assertFalse(state.isAutoSelected)
        assertEquals(VoiceModelManifest.MODEL_ID_TINYASR_EN, state.activeModelId)
    }

    @Test
    fun `formatting helpers shorten display titles and licenses cleanly`() {
        assertEquals(
            "TinyASR English",
            shortVoiceModelTitle("TinyASR English (Streaming + Second-Pass)"),
        )
        assertEquals("Apache-2.0", shortVoiceLicense("Apache-2.0 (Telegram)"))
        assertEquals(
            VoiceQualityPreference.TINYASR,
            voiceQualityPreferenceForModelId(VoiceModelManifest.MODEL_ID_TINYASR_EN),
        )
        assertNull(voiceQualityPreferenceForModelId("unknown-model"))
    }
}
