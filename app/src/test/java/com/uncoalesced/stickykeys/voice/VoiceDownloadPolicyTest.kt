// Engineered by uncoalesced
package com.uncoalesced.stickykeys.voice

import com.uncoalesced.stickykeys.keyboardcore.voice.ChipClass
import com.uncoalesced.stickykeys.keyboardcore.voice.ModelFileSpec
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelArchitecture
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelManifest
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelSpec
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceVadSpec
import org.junit.Assert.assertFalse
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

    @Test
    fun `isAllowedUrl validates every file URL in a multi-file model spec`() {
        val multiFileManifest =
            VoiceModelManifest(
                schemaVersion = 1,
                baseUrl = VoiceModelManifest.ALLOWED_MODELS_BASE_URL,
                vad =
                    VoiceVadSpec(
                        id = "silero-vad",
                        assetPath = "vad/silero_vad.onnx",
                        sizeBytes = 1024L,
                        sha256 = "0".repeat(64),
                        license = "MIT",
                    ),
                models =
                    listOf(
                        tinySpec.copy(
                            files =
                                listOf(
                                    ModelFileSpec(
                                        "encoder_model.ort",
                                        "tiny_encoder.ort",
                                        1024L,
                                        "a".repeat(64),
                                    ),
                                    ModelFileSpec(
                                        "decoder_model.ort",
                                        "tiny_decoder.ort",
                                        1024L,
                                        "b".repeat(64),
                                    ),
                                    ModelFileSpec(
                                        "tokens.txt",
                                        "tiny_tokens.txt",
                                        128L,
                                        "c".repeat(64),
                                    ),
                                ),
                        ),
                    ),
            )

        val spec = multiFileManifest.models.first()
        val validUrls = spec.files.map { multiFileManifest.assetUrlFor(it) }
        assertTrue(validUrls.all { VoiceDownloadPolicy.isAllowedUrl(it) })

        val tamperedUrls =
            listOf(
                validUrls[0],
                "${VoiceModelManifest.ALLOWED_MODELS_BASE_URL}../evil_decoder.ort",
                "${VoiceModelManifest.ALLOWED_MODELS_BASE_URL}tiny_tokens.txt?cache=0",
            )
        assertTrue(VoiceDownloadPolicy.isAllowedUrl(tamperedUrls[0]))
        assertFalse(VoiceDownloadPolicy.isAllowedUrl(tamperedUrls[1]))
        assertFalse(VoiceDownloadPolicy.isAllowedUrl(tamperedUrls[2]))
        assertFalse(
            VoiceDownloadPolicy.isAllowedUrl(
                "${VoiceModelManifest.ALLOWED_MODELS_BASE_URL}tokens.txt#frag",
            ),
        )
        assertFalse(VoiceDownloadPolicy.isAllowedUrl("https://evil.example/tokens.txt"))
        assertFalse(tamperedUrls.all { VoiceDownloadPolicy.isAllowedUrl(it) })
    }
}
