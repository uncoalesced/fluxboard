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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSettingsModelStateTest {
    private val models =
        listOf(
            modelSpec(
                id = VoiceModelManifest.MODEL_ID_TINY,
                displayName = "Moonshine Tiny EN (Fastest)",
                tier = ChipClass.CLASS_A,
                diskMb = 42L,
                ramMb = 140,
                license = "MIT",
            ),
            modelSpec(
                id = VoiceModelManifest.MODEL_ID_BASE,
                displayName = "Moonshine Base EN (Balanced)",
                tier = ChipClass.CLASS_B,
                diskMb = 134L,
                ramMb = 290,
                license = "MIT",
            ),
            modelSpec(
                id = VoiceModelManifest.MODEL_ID_PARAKEET_110M,
                displayName = "Parakeet TDT 110M EN INT8 (Mid-Tier + Hotwords)",
                tier = ChipClass.CLASS_B,
                diskMb = 130L,
                ramMb = 240,
                license = "CC-BY-4.0 (weights) / Apache-2.0 (export)",
            ),
            modelSpec(
                id = VoiceModelManifest.MODEL_ID_PARAKEET_REDUX,
                displayName = "Parakeet TDT 0.6B Redux INT8 (High Accuracy)",
                tier = ChipClass.CLASS_C,
                diskMb = 639L,
                ramMb = 550,
                license = "CC-BY-4.0 (weights) / Apache-2.0 (export)",
            ),
            modelSpec(
                id = VoiceModelManifest.MODEL_ID_PARAKEET,
                displayName = "Parakeet TDT 0.6B v2 INT8 (Best Accuracy)",
                tier = ChipClass.CLASS_D,
                diskMb = 630L,
                ramMb = 950,
                license = "CC-BY-4.0 (weights) / Apache-2.0 (export)",
            ),
        )

    private fun assessment(
        chipClass: ChipClass = ChipClass.CLASS_B,
        recommendedModelId: String = VoiceModelManifest.MODEL_ID_BASE,
        parakeetEligible: Boolean = chipClass == ChipClass.CLASS_D,
    ): HardwareVoiceAssessment =
        HardwareVoiceAssessment(
            totalRamMb = 6144L,
            availableRamMb = 2200L,
            ramBracketLabel = "6 GB",
            cpuCores = 8,
            maxCoreClockKhz = 2_400_000,
            hasArmv82DotProd = true,
            hasI8mm = parakeetEligible,
            socModel = "TestSoC",
            abi = "arm64-v8a",
            initialClass = chipClass,
            recommendedModelId = recommendedModelId,
            parakeetEligible = parakeetEligible,
            notes = "6 GB, arm64-v8a, dotprod=true, i8mm=$parakeetEligible",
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
            architecture =
                if (tier == ChipClass.CLASS_A || id == VoiceModelManifest.MODEL_ID_BASE) {
                    VoiceModelArchitecture.MOONSHINE_V2
                } else {
                    VoiceModelArchitecture.TRANSDUCER
                },
            languageTag = "en",
            diskBytes = diskMb * 1024L * 1024L,
            estimatedRuntimeRamMb = ramMb,
            supportsDialects = setOf("en-US"),
            license = license,
            deviceVerified = false,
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
        assertEquals(VoiceModelManifest.MODEL_ID_BASE, state.activeModelId)

        val baseRow = state.rows.first { it.id == VoiceModelManifest.MODEL_ID_BASE }
        assertTrue(baseRow.isActive)
        assertTrue(baseRow.isRecommended)
        assertFalse(baseRow.isInstalled)
        assertEquals(VoiceModelRoleBadge.RECOMMENDED, baseRow.roleBadge)
        assertEquals(134L, baseRow.sizeMb)
        assertEquals(290, baseRow.ramMb)
        assertEquals("MIT", baseRow.license)

        val tinyRow = state.rows.first { it.id == VoiceModelManifest.MODEL_ID_TINY }
        assertFalse(tinyRow.isActive)
        assertFalse(tinyRow.isRecommended)
        assertFalse(tinyRow.isInstalled)
        assertNull(tinyRow.roleBadge)
    }

    @Test
    fun `manual override wins when installed and updates role badges`() {
        val installed =
            setOf(
                VoiceModelManifest.MODEL_ID_TINY,
                VoiceModelManifest.MODEL_ID_BASE,
                VoiceModelManifest.MODEL_ID_PARAKEET_110M,
            )
        val state =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = installed,
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = VoiceModelManifest.MODEL_ID_TINY,
            )

        assertFalse(state.isAutoSelected)
        assertEquals(VoiceModelManifest.MODEL_ID_TINY, state.activeModelId)

        val tinyRow = state.rows.first { it.id == VoiceModelManifest.MODEL_ID_TINY }
        assertTrue(tinyRow.isActive)
        assertTrue(tinyRow.isInstalled)
        assertEquals(VoiceModelRoleBadge.ACTIVE, tinyRow.roleBadge)

        val baseRow = state.rows.first { it.id == VoiceModelManifest.MODEL_ID_BASE }
        assertFalse(baseRow.isActive)
        assertTrue(baseRow.isRecommended)
        assertTrue(baseRow.isInstalled)
        assertEquals(VoiceModelRoleBadge.RECOMMENDED, baseRow.roleBadge)

        val parakeet110mRow =
            state.rows.first { it.id == VoiceModelManifest.MODEL_ID_PARAKEET_110M }
        assertFalse(parakeet110mRow.isActive)
        assertFalse(parakeet110mRow.isRecommended)
        assertTrue(parakeet110mRow.isInstalled)
        assertEquals(VoiceModelRoleBadge.INSTALLED, parakeet110mRow.roleBadge)
    }

    @Test
    fun `uninstalled manual override falls back to installed model or recommended`() {
        val fallbackInstalled =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = setOf(VoiceModelManifest.MODEL_ID_TINY),
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = VoiceModelManifest.MODEL_ID_PARAKEET,
            )
        assertEquals(VoiceModelManifest.MODEL_ID_TINY, fallbackInstalled.activeModelId)
        val tinyRow = fallbackInstalled.rows.first { it.id == VoiceModelManifest.MODEL_ID_TINY }
        assertTrue(tinyRow.isActive)
        assertEquals(VoiceModelRoleBadge.ACTIVE, tinyRow.roleBadge)

        val fallbackRecommended =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = emptySet(),
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = VoiceModelManifest.MODEL_ID_PARAKEET,
            )
        assertEquals(VoiceModelManifest.MODEL_ID_BASE, fallbackRecommended.activeModelId)
    }

    @Test
    fun `auto promotes class D parakeet only after passing benchmark`() {
        val flagship =
            assessment(
                chipClass = ChipClass.CLASS_D,
                recommendedModelId = VoiceModelManifest.MODEL_ID_BASE,
                parakeetEligible = true,
            )
        val installed =
            setOf(
                VoiceModelManifest.MODEL_ID_BASE,
                VoiceModelManifest.MODEL_ID_PARAKEET,
            )

        val withoutBench =
            resolveVoiceModelUiRows(
                models = models,
                assessment = flagship,
                installedIds = installed,
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = null,
            )
        assertEquals(VoiceModelManifest.MODEL_ID_BASE, withoutBench.activeModelId)

        val withPassingBench =
            resolveVoiceModelUiRows(
                models = models,
                assessment = flagship,
                installedIds = installed,
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = null,
                benchmarkLatency5sMs = 120L,
                benchmarkModelId = VoiceModelManifest.MODEL_ID_PARAKEET,
            )
        assertEquals(VoiceModelManifest.MODEL_ID_PARAKEET, withPassingBench.activeModelId)
    }

    @Test
    fun `hardware note appears only on class D model`() {
        val state =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = emptySet(),
                qualityPreference = VoiceQualityPreference.AUTO,
                modelOverride = null,
            )

        state.rows.forEach { row ->
            if (row.tier == ChipClass.CLASS_D) {
                assertNotNull(row.hardwareNote)
                assertTrue(row.hardwareNote!!.contains("i8mm"))
            } else {
                assertNull("Unexpected note on ${row.id}", row.hardwareNote)
            }
        }
    }

    @Test
    fun `non auto preference marks auto toggle off`() {
        val state =
            resolveVoiceModelUiRows(
                models = models,
                assessment = assessment(),
                installedIds = setOf(VoiceModelManifest.MODEL_ID_TINY),
                qualityPreference = VoiceQualityPreference.TINY,
                modelOverride = null,
            )

        assertFalse(state.isAutoSelected)
        assertEquals(VoiceModelManifest.MODEL_ID_TINY, state.activeModelId)
    }

    @Test
    fun `formatting helpers shorten display titles and licenses cleanly`() {
        assertEquals(
            "Moonshine Tiny EN",
            shortVoiceModelTitle("Moonshine Tiny EN (Fastest)"),
        )
        assertEquals(
            "Parakeet TDT 110M EN INT8",
            shortVoiceModelTitle("Parakeet TDT 110M EN INT8 (Mid-Tier + Hotwords)"),
        )
        assertEquals(
            "CC-BY-4.0 / Apache-2.0",
            shortVoiceLicense("CC-BY-4.0 (weights) / Apache-2.0 (export)"),
        )
        assertEquals("MIT", shortVoiceLicense("MIT"))
        assertEquals(
            VoiceQualityPreference.PARAKEET_REDUX,
            voiceQualityPreferenceForModelId(VoiceModelManifest.MODEL_ID_PARAKEET_REDUX),
        )
        assertNull(voiceQualityPreferenceForModelId("unknown-model"))
    }
}
