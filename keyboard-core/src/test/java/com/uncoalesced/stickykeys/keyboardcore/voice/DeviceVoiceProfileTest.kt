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
    fun `redmiNote11 snapdragon 680 classifies as class A tiny`() {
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
        assertFalse(assessment.parakeetEligible)
    }

    @Test
    fun `sixGb with dotprod classifies as class B base and 8gb i8mm as class D candidate`() {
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
        assertTrue(classD.parakeetEligible)
        assertEquals(VoiceModelManifest.MODEL_ID_TINYASR_EN, classD.recommendedModelId)
    }

    @Test
    fun `parakeet 15s projection and thermal demotion enforce 500ms budget`() {
        assertTrue(DeviceVoiceProfile.isParakeetPassingBenchmark(150))
        assertFalse(DeviceVoiceProfile.isParakeetPassingBenchmark(180))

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
        val installedAll =
            setOf(
                VoiceModelManifest.MODEL_ID_TINY,
                VoiceModelManifest.MODEL_ID_BASE,
                VoiceModelManifest.MODEL_ID_PARAKEET,
            )

        // Tiny passing benchmark must NOT auto-promote to Parakeet (#7)
        assertEquals(
            VoiceModelManifest.MODEL_ID_BASE,
            DeviceVoiceProfile.chooseActiveModelId(
                assessment = flagship,
                preference = VoiceQualityPreference.AUTO,
                manualOverrideModelId = null,
                demotedTierModelId = null,
                benchmarkLatency5sMs = 150,
                thermalStatus = 0,
                installedModelIds = installedAll,
                benchmarkModelId = VoiceModelManifest.MODEL_ID_TINY,
            ),
        )

        // Passing Parakeet benchmark promotes Parakeet
        assertEquals(
            VoiceModelManifest.MODEL_ID_PARAKEET,
            DeviceVoiceProfile.chooseActiveModelId(
                assessment = flagship,
                preference = VoiceQualityPreference.AUTO,
                manualOverrideModelId = null,
                demotedTierModelId = null,
                benchmarkLatency5sMs = 150,
                thermalStatus = 0,
                installedModelIds = installedAll,
                benchmarkModelId = VoiceModelManifest.MODEL_ID_PARAKEET,
            ),
        )

        // Thermal severe demotes Parakeet -> Base
        assertEquals(
            VoiceModelManifest.MODEL_ID_BASE,
            DeviceVoiceProfile.chooseActiveModelId(
                assessment = flagship,
                preference = VoiceQualityPreference.AUTO,
                manualOverrideModelId = null,
                demotedTierModelId = null,
                benchmarkLatency5sMs = 150,
                thermalStatus = 3,
                installedModelIds = installedAll,
                benchmarkModelId = VoiceModelManifest.MODEL_ID_PARAKEET,
            ),
        )

        // When Tiny is preferred and absent, fallback prefers Base before Parakeet
        assertEquals(
            VoiceModelManifest.MODEL_ID_BASE,
            DeviceVoiceProfile.chooseActiveModelId(
                assessment = flagship,
                preference = VoiceQualityPreference.TINY,
                manualOverrideModelId = null,
                demotedTierModelId = null,
                benchmarkLatency5sMs = 0L,
                thermalStatus = 0,
                installedModelIds =
                    setOf(
                        VoiceModelManifest.MODEL_ID_PARAKEET,
                        VoiceModelManifest.MODEL_ID_BASE,
                    ),
                benchmarkModelId = null,
            ),
        )
    }
}
