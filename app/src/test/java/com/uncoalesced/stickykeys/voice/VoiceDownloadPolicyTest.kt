// Engineered by uncoalesced
package com.uncoalesced.stickykeys.voice

import com.uncoalesced.stickykeys.keyboardcore.voice.ChipClass
import com.uncoalesced.stickykeys.keyboardcore.voice.ModelFileSpec
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelArchitecture
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelManifest
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelSpec
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDownloadPolicyTest {
    private val tinySpec =
        VoiceModelSpec(
            id = VoiceModelManifest.MODEL_ID_TINY,
            displayName = "Tiny",
            tier = ChipClass.CLASS_A,
            architecture = VoiceModelArchitecture.MOONSHINE_V2,
            languageTag = "en",
            diskBytes = 44L * 1024 * 1024,
            estimatedRuntimeRamMb = 140,
            supportsDialects = setOf("en-US"),
            license = "MIT",
            deviceVerified = false,
            files =
                listOf(
                    ModelFileSpec(
                        "encoder_model.ort",
                        "tiny.ort",
                        44L * 1024 * 1024,
                        "a".repeat(64),
                    ),
                ),
        )

    private val baseSpec =
        tinySpec.copy(
            id = VoiceModelManifest.MODEL_ID_BASE,
            tier = ChipClass.CLASS_B,
            diskBytes = 141L * 1024 * 1024,
        )

    @Test
    fun `rejects non-models-v1 URLs enforces 2x disk headroom metered guard and retry limit`() {
        val badUrl =
            VoiceDownloadPolicy.checkPreconditions(
                spec = tinySpec,
                downloadUrl = "https://huggingface.co/model.ort",
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = 0,
            )
        assertTrue(badUrl is DownloadPreconditionResult.DisallowedUrl)

        val traversalUrl =
            VoiceDownloadPolicy.checkPreconditions(
                spec = tinySpec,
                downloadUrl = "${VoiceModelManifest.ALLOWED_MODELS_BASE_URL}../tiny.ort?x=1",
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = 0,
            )
        assertTrue(traversalUrl is DownloadPreconditionResult.DisallowedUrl)

        val validUrl = "${VoiceModelManifest.ALLOWED_MODELS_BASE_URL}tiny.ort"
        val lowDisk =
            VoiceDownloadPolicy.checkPreconditions(
                spec = tinySpec,
                downloadUrl = validUrl,
                availableDiskBytes = tinySpec.diskBytes + 1024L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = 0,
            )
        assertTrue(lowDisk is DownloadPreconditionResult.InsufficientSpace)

        val retries =
            VoiceDownloadPolicy.checkPreconditions(
                spec = tinySpec,
                downloadUrl = validUrl,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = VoiceDownloadPolicy.MAX_RETRY_ATTEMPTS,
            )
        assertTrue(retries is DownloadPreconditionResult.RetryLimitExceeded)

        val meteredBlocked =
            VoiceDownloadPolicy.checkPreconditions(
                spec = baseSpec,
                downloadUrl = validUrl,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = true,
                allowMetered = false,
                runAttemptCount = 0,
            )
        assertTrue(meteredBlocked is DownloadPreconditionResult.MeteredBlocked)

        val meteredExplicitOk =
            VoiceDownloadPolicy.checkPreconditions(
                spec = baseSpec,
                downloadUrl = validUrl,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = true,
                allowMetered = true,
                runAttemptCount = 0,
            )
        assertTrue(meteredExplicitOk is DownloadPreconditionResult.Allowed)
    }
}
