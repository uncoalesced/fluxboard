// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceVoiceProfileTest {
    @Test
    fun `ramBracketFor classifies all ten physical memory tiers`() {
        assertEquals("<= 2 GB", DeviceVoiceProfile.ramBracketFor(1950))
        assertEquals("3 GB", DeviceVoiceProfile.ramBracketFor(2900))
        assertEquals("4 GB", DeviceVoiceProfile.ramBracketFor(3800))
        assertEquals("6 GB", DeviceVoiceProfile.ramBracketFor(5800))
        assertEquals("8 GB", DeviceVoiceProfile.ramBracketFor(7600))
        assertEquals("10 GB", DeviceVoiceProfile.ramBracketFor(9800))
        assertEquals("12 GB", DeviceVoiceProfile.ramBracketFor(11900))
        assertEquals("16 GB", DeviceVoiceProfile.ramBracketFor(15800))
        assertEquals("18-24 GB", DeviceVoiceProfile.ramBracketFor(18432))
        assertEquals(">= 24 GB", DeviceVoiceProfile.ramBracketFor(24576))
    }

    @Test
    fun `parseCpuFeatureTokens matches i8mm only as whole token not inside svei8mm`() {
        val sveOnly = "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 asimddp sve svei8mm"
        val tokensNoI8mm = DeviceVoiceProfile.parseCpuFeatureTokens(sveOnly)
        assertTrue("asimddp" in tokensNoI8mm)
        assertFalse("i8mm" in tokensNoI8mm)

        val realI8mm = "Features\t: fp asimd asimddp i8mm svei8mm"
        val tokensWithI8mm = DeviceVoiceProfile.parseCpuFeatureTokens(realI8mm)
        assertTrue("asimddp" in tokensWithI8mm)
        assertTrue("i8mm" in tokensWithI8mm)
    }

    @Test
    fun `redmiNote11 snapdragon 680 classifies as class A tinyasr`() {
        val assessment =
            DeviceVoiceProfile.assessFromSignals(
                totalRamMb = 3800,
                availableRamMb = 1400,
                cpuInfoText = "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32",
                cpuCores = 8,
                maxCoreClockKhz = 2_400_000,
                abi = "arm64-v8a",
                socModel = "SM6225",
            )
        assertEquals(ChipClass.CLASS_A, assessment.initialClass)
        assertEquals(VoiceModelManifest.MODEL_ID_TINYASR_EN, assessment.recommendedModelId)
    }

    @Test
    fun `sixGb with dotprod is class B and 8gb i8mm is class D recommending tinyasr`() {
        val classB =
            DeviceVoiceProfile.assessFromSignals(
                totalRamMb = 5800,
                availableRamMb = 2100,
                cpuInfoText = "Features\t: fp asimd asimddp",
                cpuCores = 8,
                maxCoreClockKhz = 2_200_000,
                abi = "arm64-v8a",
                socModel = "SM7125",
            )
        assertEquals(ChipClass.CLASS_B, classB.initialClass)
        assertEquals(VoiceModelManifest.MODEL_ID_TINYASR_EN, classB.recommendedModelId)

        val classC =
            DeviceVoiceProfile.assessFromSignals(
                totalRamMb = 7600,
                availableRamMb = 2600,
                cpuInfoText = "Features\t: fp asimd asimddp svei8mm",
                cpuCores = 8,
                maxCoreClockKhz = 2_840_000,
                abi = "arm64-v8a",
                socModel = "SM8250",
            )
        assertEquals(ChipClass.CLASS_C, classC.initialClass)

        val classD =
            DeviceVoiceProfile.assessFromSignals(
                totalRamMb = 11900,
                availableRamMb = 4500,
                cpuInfoText = "Features\t: fp asimd asimddp i8mm",
                cpuCores = 8,
                maxCoreClockKhz = 3_300_000,
                abi = "arm64-v8a",
                socModel = "SM8650",
            )
        assertEquals(ChipClass.CLASS_D, classD.initialClass)
        assertEquals(VoiceModelManifest.MODEL_ID_TINYASR_EN, classD.recommendedModelId)
    }

    @Test
    fun `chooseActiveModelId honors installed manual override and falls back to tinyasr`() {
        val flagship =
            DeviceVoiceProfile.assessFromSignals(
                totalRamMb = 11900,
                availableRamMb = 4500,
                cpuInfoText = "Features\t: fp asimd asimddp i8mm",
                cpuCores = 8,
                maxCoreClockKhz = 3_300_000,
                abi = "arm64-v8a",
                socModel = "SM8650",
            )
        val installed = setOf(VoiceModelManifest.MODEL_ID_TINYASR_EN, "fr-de")

        assertEquals(
            "fr-de",
            DeviceVoiceProfile.chooseActiveModelId(
                assessment = flagship,
                preference = VoiceQualityPreference.AUTO,
                manualOverrideModelId = "fr-de",
                demotedTierModelId = null,
                benchmarkLatency5sMs = 0L,
                thermalStatus = 0,
                installedModelIds = installed,
            ),
        )

        assertEquals(
            VoiceModelManifest.MODEL_ID_TINYASR_EN,
            DeviceVoiceProfile.chooseActiveModelId(
                assessment = flagship,
                preference = VoiceQualityPreference.AUTO,
                manualOverrideModelId = "not-installed",
                demotedTierModelId = null,
                benchmarkLatency5sMs = 0L,
                thermalStatus = 0,
                installedModelIds = installed,
            ),
        )

        // Legacy saved preferences map cleanly to AUTO without crashing.
        assertEquals(VoiceQualityPreference.AUTO, VoiceQualityPreference.fromPref("parakeet"))
        assertEquals(VoiceQualityPreference.AUTO, VoiceQualityPreference.fromPref("base"))
        assertEquals(VoiceQualityPreference.TINYASR, VoiceQualityPreference.fromPref("tinyasr"))
    }
}
