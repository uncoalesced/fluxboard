// Engineered by uncoalesced
package com.uncoalesced.stickykeys.segmentation

import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationManifest
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelSpec
import java.net.URI

sealed interface SegmentationPreconditionResult {
    data object Allowed : SegmentationPreconditionResult

    data class DisallowedUrl(
        val url: String,
    ) : SegmentationPreconditionResult

    data class InsufficientSpace(
        val requiredBytes: Long,
        val availableBytes: Long,
    ) : SegmentationPreconditionResult

    data class MeteredBlocked(
        val sizeBytes: Long,
    ) : SegmentationPreconditionResult

    data class RetryLimitExceeded(
        val attemptCount: Int,
    ) : SegmentationPreconditionResult
}

object SegmentationDownloadPolicy {
    const val MAX_RETRY_ATTEMPTS = 3
    const val MAX_REDIRECT_HOPS = 5
    const val METERED_GUARD_THRESHOLD_BYTES = 40L * 1024L * 1024L
    const val SPACE_HEADROOM_MULTIPLIER = 2L

    private val ALLOWED_REDIRECT_HOSTS =
        setOf(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "github-releases.githubusercontent.com",
            "huggingface.co",
        )

    private val ALLOWED_REDIRECT_SUFFIXES =
        listOf(
            ".hf.co",
            ".huggingface.co",
        )

    fun isAllowedUrl(downloadUrl: String): Boolean {
        val allowedPrefix =
            downloadUrl.startsWith(SegmentationManifest.ALLOWED_MODELS_BASE_URL) ||
                downloadUrl.startsWith("https://huggingface.co/studioludens/")
        return allowedPrefix &&
            !downloadUrl.contains("..") &&
            !downloadUrl.contains('?') &&
            !downloadUrl.contains('#') &&
            !downloadUrl.contains('@')
    }

    fun isAllowedRedirectUrl(redirectUrl: String): Boolean {
        val uri = runCatching { URI(redirectUrl) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        val hostAllowed =
            host in ALLOWED_REDIRECT_HOSTS ||
                ALLOWED_REDIRECT_SUFFIXES.any { suffix -> host.endsWith(suffix) }
        if (!hostAllowed) return false
        if (uri.path.orEmpty().contains("..")) return false
        return true
    }

    fun checkPreconditions(
        spec: SegmentationModelSpec,
        downloadUrl: String,
        availableDiskBytes: Long,
        isMeteredNetwork: Boolean,
        allowMetered: Boolean,
        runAttemptCount: Int,
    ): SegmentationPreconditionResult {
        if (!isAllowedUrl(downloadUrl)) {
            return SegmentationPreconditionResult.DisallowedUrl(downloadUrl)
        }
        if (runAttemptCount >= MAX_RETRY_ATTEMPTS) {
            return SegmentationPreconditionResult.RetryLimitExceeded(runAttemptCount)
        }
        val requiredBytes = spec.diskBytes * SPACE_HEADROOM_MULTIPLIER
        if (availableDiskBytes < requiredBytes) {
            return SegmentationPreconditionResult.InsufficientSpace(
                requiredBytes,
                availableDiskBytes,
            )
        }
        if (spec.diskBytes > METERED_GUARD_THRESHOLD_BYTES && isMeteredNetwork && !allowMetered) {
            return SegmentationPreconditionResult.MeteredBlocked(spec.diskBytes)
        }
        return SegmentationPreconditionResult.Allowed
    }
}
