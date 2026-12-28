// Engineered by uncoalesced
package com.uncoalesced.stickykeys.segmentation

import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationArchitecture
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationFileSpec
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationManifest
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelSpec
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationTensorSpec
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationTier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentationDownloadPolicyTest {
    private val dummyTensor =
        SegmentationTensorSpec(
            inputName = "input",
            inputShape = listOf(1, 3, 320, 320),
            inputWidth = 320,
            inputHeight = 320,
            inputLayout = "NCHW",
            inputDtype = "float32",
            colorOrder = "RGB",
            rescaleFactor = 1f / 255f,
            mean = floatArrayOf(0.485f, 0.456f, 0.406f),
            std = floatArrayOf(0.229f, 0.224f, 0.225f),
            outputName = "output",
            outputShape = listOf(1, 1, 320, 320),
            outputDtype = "float32",
            applySigmoid = false,
            minMaxNormalize = true,
        )

    private val fastSpec =
        SegmentationModelSpec(
            id = "seg-fast",
            displayName = "Fast",
            tier = SegmentationTier.FAST,
            chipClass = "CLASS_A",
            architecture = SegmentationArchitecture.U2NETP,
            diskBytes = 4_574_861L,
            estimatedRuntimeRamMb = 45,
            license = "Apache-2.0",
            copyrightNotice = "",
            sourceUrl = "",
            deviceVerified = false,
            tensor = dummyTensor,
            files =
                listOf(
                    SegmentationFileSpec(
                        localName = "u2netp.onnx",
                        releaseAssetName = "u2netp.onnx",
                        sizeBytes = 4_574_861L,
                        sha256 = "a".repeat(64),
                    ),
                ),
        )

    private val balancedSpec =
        fastSpec.copy(
            id = "seg-balanced",
            tier = SegmentationTier.BALANCED,
            diskBytes = 44_229_662L,
        )

    @Test
    fun `isAllowedUrl accepts only pinned sticker-models-v1 HTTPS URLs`() {
        val ok = "${SegmentationManifest.ALLOWED_MODELS_BASE_URL}u2netp.onnx"
        assertTrue(SegmentationDownloadPolicy.isAllowedUrl(ok))

        assertFalse(
            SegmentationDownloadPolicy.isAllowedUrl(
                SegmentationManifest.ALLOWED_MODELS_BASE_URL
                    .replace("https://", "http://") + "u2netp.onnx",
            ),
        )
        assertFalse(
            SegmentationDownloadPolicy.isAllowedUrl(
                "${SegmentationManifest.ALLOWED_MODELS_BASE_URL}../u2netp.onnx",
            ),
        )
        assertFalse(
            SegmentationDownloadPolicy.isAllowedUrl(
                "${SegmentationManifest.ALLOWED_MODELS_BASE_URL}u2netp.onnx?x=1",
            ),
        )
        assertFalse(
            SegmentationDownloadPolicy.isAllowedUrl(
                "${SegmentationManifest.ALLOWED_MODELS_BASE_URL}u2netp.onnx#frag",
            ),
        )
        assertFalse(SegmentationDownloadPolicy.isAllowedUrl("https://evil.example/u2netp.onnx"))
    }

    @Test
    fun `isAllowedRedirectUrl permits only HTTPS GitHub release asset CDNs`() {
        assertTrue(
            SegmentationDownloadPolicy.isAllowedRedirectUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/12345",
            ),
        )
        assertTrue(
            SegmentationDownloadPolicy.isAllowedRedirectUrl(
                "https://release-assets.githubusercontent.com/abc/u2netp.onnx?sig=xyz",
            ),
        )
        assertFalse(
            SegmentationDownloadPolicy.isAllowedRedirectUrl(
                "http://objects.githubusercontent.com/github-production-release-asset/12345",
            ),
        )
        assertFalse(
            SegmentationDownloadPolicy.isAllowedRedirectUrl(
                "https://user@objects.githubusercontent.com/12345",
            ),
        )
        assertFalse(
            SegmentationDownloadPolicy.isAllowedRedirectUrl(
                "https://evil.example/u2netp.onnx",
            ),
        )
    }

    @Test
    fun `checkPreconditions enforces space retry and metered guards`() {
        val url = "${SegmentationManifest.ALLOWED_MODELS_BASE_URL}u2netp.onnx"

        assertTrue(
            SegmentationDownloadPolicy.checkPreconditions(
                spec = fastSpec,
                downloadUrl = "https://evil.example/u2netp.onnx",
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = 0,
            ) is SegmentationPreconditionResult.DisallowedUrl,
        )

        assertTrue(
            SegmentationDownloadPolicy.checkPreconditions(
                spec = fastSpec,
                downloadUrl = url,
                availableDiskBytes = fastSpec.diskBytes + 1024L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = 0,
            ) is SegmentationPreconditionResult.InsufficientSpace,
        )

        assertTrue(
            SegmentationDownloadPolicy.checkPreconditions(
                spec = fastSpec,
                downloadUrl = url,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = false,
                allowMetered = false,
                runAttemptCount = SegmentationDownloadPolicy.MAX_RETRY_ATTEMPTS,
            ) is SegmentationPreconditionResult.RetryLimitExceeded,
        )

        assertTrue(
            SegmentationDownloadPolicy.checkPreconditions(
                spec = balancedSpec,
                downloadUrl = url,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = true,
                allowMetered = false,
                runAttemptCount = 0,
            ) is SegmentationPreconditionResult.MeteredBlocked,
        )

        assertTrue(
            SegmentationDownloadPolicy.checkPreconditions(
                spec = balancedSpec,
                downloadUrl = url,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = true,
                allowMetered = true,
                runAttemptCount = 0,
            ) is SegmentationPreconditionResult.Allowed,
        )

        // Small Fast tier (~4.4 MB) allowed on metered network without override.
        assertTrue(
            SegmentationDownloadPolicy.checkPreconditions(
                spec = fastSpec,
                downloadUrl = url,
                availableDiskBytes = 10_000_000_000L,
                isMeteredNetwork = true,
                allowMetered = false,
                runAttemptCount = 0,
            ) is SegmentationPreconditionResult.Allowed,
        )
    }
}
