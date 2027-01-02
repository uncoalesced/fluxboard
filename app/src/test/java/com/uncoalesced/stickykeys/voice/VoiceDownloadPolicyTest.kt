// Engineered by uncoalesced
package com.uncoalesced.stickykeys.voice

import com.uncoalesced.stickykeys.keyboardcore.voice.ChipClass
import com.uncoalesced.stickykeys.keyboardcore.voice.ModelFileSpec
import com.uncoalesced.stickykeys.keyboardcore.voice.TinyAsrManifest
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelArchitecture
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelManifest
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelSpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDownloadPolicyTest {
    private val smallSpec =
        VoiceModelSpec(
            id = VoiceModelManifest.MODEL_ID_TINYASR_EN,
            displayName = "TinyASR English",
            tier = ChipClass.CLASS_A,
            architecture = VoiceModelArchitecture.TINYASR,
            languageTag = "en",
            diskBytes = 44L * 1024 * 1024,
            estimatedRuntimeRamMb = 95,
            supportsDialects = setOf("en-US"),
            license = "Apache-2.0",
            deviceVerified = true,
            files =
                listOf(
                    ModelFileSpec(
                        localName = "en-ru-uk.tzf",
                        releaseAssetName = "en-ru-uk.tzf.gz",
                        sizeBytes = 44L * 1024 * 1024,
                        sha256 = "a".repeat(64),
                        downloadUrl = "${TinyAsrManifest.ALLOWED_TINYASR_BASE_URL}en-ru-uk.tzf.gz",
                    ),
                ),
        )

    private val largeSpec =
        smallSpec.copy(
            id = "large-pack",
            diskBytes = 141L * 1024 * 1024,
        )

    @Test
    fun `rejects disallowed URLs enforces 2x disk headroom metered guard and retry limit`() {
        val badUrl =
            VoiceDownloadPolicy.checkPreconditions(
                spec = smallSpec,
                downloadUrl = "https://huggingface.co/random/model.tzf.gz",
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = 0,
            )
        assertTrue(badUrl is DownloadPreconditionResult.DisallowedUrl)

        val traversalUrl =
            VoiceDownloadPolicy.checkPreconditions(
                spec = smallSpec,
                downloadUrl = "${TinyAsrManifest.ALLOWED_TINYASR_BASE_URL}../en-ru-uk.tzf.gz?x=1",
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = 0,
            )
        assertTrue(traversalUrl is DownloadPreconditionResult.DisallowedUrl)

        val validUrl = "${TinyAsrManifest.ALLOWED_TINYASR_BASE_URL}en-ru-uk.tzf.gz"
        val lowDisk =
            VoiceDownloadPolicy.checkPreconditions(
                spec = smallSpec,
                downloadUrl = validUrl,
                availableDiskBytes = smallSpec.diskBytes + 1024L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = 0,
            )
        assertTrue(lowDisk is DownloadPreconditionResult.InsufficientSpace)

        val retries =
            VoiceDownloadPolicy.checkPreconditions(
                spec = smallSpec,
                downloadUrl = validUrl,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = VoiceDownloadPolicy.MAX_RETRY_ATTEMPTS,
            )
        assertTrue(retries is DownloadPreconditionResult.RetryLimitExceeded)

        val meteredBlocked =
            VoiceDownloadPolicy.checkPreconditions(
                spec = largeSpec,
                downloadUrl = validUrl,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = true,
                allowMetered = false,
                runAttemptCount = 0,
            )
        assertTrue(meteredBlocked is DownloadPreconditionResult.MeteredBlocked)

        val meteredExplicitOk =
            VoiceDownloadPolicy.checkPreconditions(
                spec = largeSpec,
                downloadUrl = validUrl,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = true,
                allowMetered = true,
                runAttemptCount = 0,
            )
        assertTrue(meteredExplicitOk is DownloadPreconditionResult.Allowed)
    }

    @Test
    fun `isAllowedUrl validates TinyASR primary and HuggingFace fallback URLs`() {
        val manifest =
            VoiceModelManifest(
                schemaVersion = 1,
                baseUrl = TinyAsrManifest.ALLOWED_TINYASR_BASE_URL,
                models = listOf(smallSpec),
            )

        val spec = manifest.models.first()
        val validUrls = spec.files.map { manifest.assetUrlFor(it) }
        assertTrue(validUrls.all { VoiceDownloadPolicy.isAllowedUrl(it) })
        assertTrue(
            VoiceDownloadPolicy.isAllowedUrl(
                "${TinyAsrManifest.ALLOWED_TINYASR_FALLBACK_BASE_URL}en-ru-uk.tzf.gz",
            ),
        )

        assertFalse(
            VoiceDownloadPolicy.isAllowedUrl(
                "${TinyAsrManifest.ALLOWED_TINYASR_BASE_URL}../evil.tzf.gz",
            ),
        )
        assertFalse(
            VoiceDownloadPolicy.isAllowedUrl(
                "${TinyAsrManifest.ALLOWED_TINYASR_BASE_URL}en-ru-uk.tzf.gz?cache=0",
            ),
        )
        assertFalse(
            VoiceDownloadPolicy.isAllowedUrl(
                "${TinyAsrManifest.ALLOWED_TINYASR_BASE_URL}en-ru-uk.tzf.gz#frag",
            ),
        )
        assertFalse(VoiceDownloadPolicy.isAllowedUrl("https://evil.example/en-ru-uk.tzf.gz"))
    }
}
