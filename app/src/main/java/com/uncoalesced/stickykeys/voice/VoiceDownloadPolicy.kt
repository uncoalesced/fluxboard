// Engineered by uncoalesced
package com.uncoalesced.stickykeys.voice

import com.uncoalesced.stickykeys.keyboardcore.voice.TinyAsrManifest
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelManifest
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelSpec
import java.net.URI

sealed interface DownloadPreconditionResult {
    data object Allowed : DownloadPreconditionResult

    data class DisallowedUrl(
        val url: String,
    ) : DownloadPreconditionResult

    data class InsufficientSpace(
        val requiredBytes: Long,
        val availableBytes: Long,
    ) : DownloadPreconditionResult

    data class MeteredBlocked(
        val sizeBytes: Long,
    ) : DownloadPreconditionResult

    data class RetryLimitExceeded(
        val attemptCount: Int,
    ) : DownloadPreconditionResult
}

object VoiceDownloadPolicy {
    const val MAX_RETRY_ATTEMPTS = 3
    const val MAX_REDIRECT_HOPS = 5
    const val METERED_GUARD_THRESHOLD_BYTES = 100L * 1024L * 1024L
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
            downloadUrl.startsWith(VoiceModelManifest.ALLOWED_MODELS_BASE_URL) ||
                downloadUrl.startsWith(TinyAsrManifest.ALLOWED_TINYASR_BASE_URL) ||
                downloadUrl.startsWith(TinyAsrManifest.ALLOWED_TINYASR_FALLBACK_BASE_URL)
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
        spec: VoiceModelSpec,
        downloadUrl: String,
        availableDiskBytes: Long,
        isMeteredNetwork: Boolean,
        allowMetered: Boolean,
        runAttemptCount: Int,
    ): DownloadPreconditionResult {
        if (!isAllowedUrl(downloadUrl)) {
            return DownloadPreconditionResult.DisallowedUrl(downloadUrl)
        }
        if (runAttemptCount >= MAX_RETRY_ATTEMPTS) {
            return DownloadPreconditionResult.RetryLimitExceeded(runAttemptCount)
        }
        val requiredBytes = spec.diskBytes * SPACE_HEADROOM_MULTIPLIER
        if (availableDiskBytes < requiredBytes) {
            return DownloadPreconditionResult.InsufficientSpace(requiredBytes, availableDiskBytes)
        }
        if (spec.diskBytes > METERED_GUARD_THRESHOLD_BYTES && isMeteredNetwork && !allowMetered) {
            return DownloadPreconditionResult.MeteredBlocked(spec.diskBytes)
        }
        return DownloadPreconditionResult.Allowed
    }
}
