// Engineered by uncoalesced
package com.uncoalesced.stickykeys.download

import kotlinx.coroutines.Job
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

class CorruptDownloadException(
    message: String,
) : IllegalStateException(message)

object ValidatedModelDownloader {
    const val DEFAULT_CONNECT_TIMEOUT_MS = 15_000
    const val DEFAULT_READ_TIMEOUT_MS = 30_000
    const val DEFAULT_MAX_REDIRECT_HOPS = 5
    private const val BUFFER_BYTES = 32 * 1024

    fun openValidatedConnection(
        initialUrl: String,
        existingBytes: Long,
        isAllowedInitialUrl: (String) -> Boolean,
        isAllowedRedirectUrl: (String) -> Boolean,
        maxRedirectHops: Int = DEFAULT_MAX_REDIRECT_HOPS,
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    ): HttpURLConnection {
        if (!isAllowedInitialUrl(initialUrl)) {
            throw CorruptDownloadException("Disallowed initial URL")
        }
        var currentUrl = initialUrl
        for (hop in 0..maxRedirectHops) {
            val conn =
                (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = connectTimeoutMs
                    readTimeout = readTimeoutMs
                    instanceFollowRedirects = false
                    setRequestProperty("Accept-Encoding", "identity")
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                    }
                }
            val code =
                try {
                    conn.responseCode
                } catch (io: IOException) {
                    conn.disconnect()
                    throw io
                }
            if (isRedirectStatus(code)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw CorruptDownloadException("Disallowed redirect target")
                }
                val resolvedUrl =
                    runCatching { URI(currentUrl).resolve(location).toString() }
                        .getOrNull()
                        ?: throw CorruptDownloadException("Disallowed redirect target")
                if (!isAllowedRedirectUrl(resolvedUrl)) {
                    throw CorruptDownloadException("Disallowed redirect target")
                }
                currentUrl = resolvedUrl
                continue
            }
            return conn
        }
        throw IOException("Too many redirects downloading model")
    }

    suspend fun downloadAndVerifyFile(
        localName: String,
        releaseAssetName: String,
        expectedSizeBytes: Long,
        expectedSha256: String,
        initialUrl: String,
        fallbackUrl: String? = null,
        finalFile: File,
        partFile: File,
        isAllowedInitialUrl: (String) -> Boolean,
        isAllowedRedirectUrl: (String) -> Boolean,
        maxRedirectHops: Int = DEFAULT_MAX_REDIRECT_HOPS,
        baseCompletedBytes: Long = 0L,
        totalModelBytes: Long = expectedSizeBytes.coerceAtLeast(1L),
        isStopped: () -> Boolean = { false },
        onProgressPercent: suspend (Int) -> Unit = {},
        onFallbackUrlUsed: (() -> Unit)? = null,
        onFallbackHttpError: ((Int) -> Unit)? = null,
    ) {
        if (finalFile.isFile &&
            finalFile.length() == expectedSizeBytes &&
            sha256Hex(finalFile).equals(expectedSha256, ignoreCase = true)
        ) {
            return
        }
        if (finalFile.exists()) finalFile.delete()
        partFile.parentFile?.mkdirs()

        var existing = if (partFile.isFile) partFile.length() else 0L
        if (existing > expectedSizeBytes) {
            partFile.delete()
            existing = 0L
        }

        if (existing < expectedSizeBytes) {
            val activeConn = AtomicReference<HttpURLConnection?>(null)
            val cancelHook =
                coroutineContext[Job]?.invokeOnCompletion {
                    activeConn.get()?.disconnect()
                }
            try {
                var currentUrl = initialUrl
                var conn =
                    openValidatedConnection(
                        initialUrl = currentUrl,
                        existingBytes = existing,
                        isAllowedInitialUrl = isAllowedInitialUrl,
                        isAllowedRedirectUrl = isAllowedRedirectUrl,
                        maxRedirectHops = maxRedirectHops,
                    )
                activeConn.set(conn)
                var code = conn.responseCode

                if (code == 416 && existing > 0L) {
                    activeConn.getAndSet(null)?.disconnect()
                    partFile.delete()
                    existing = 0L
                    conn =
                        openValidatedConnection(
                            initialUrl = currentUrl,
                            existingBytes = 0L,
                            isAllowedInitialUrl = isAllowedInitialUrl,
                            isAllowedRedirectUrl = isAllowedRedirectUrl,
                            maxRedirectHops = maxRedirectHops,
                        )
                    activeConn.set(conn)
                    code = conn.responseCode
                }

                if (code == HttpURLConnection.HTTP_NOT_FOUND && !fallbackUrl.isNullOrBlank()) {
                    if (!isAllowedInitialUrl(fallbackUrl) || !isAllowedRedirectUrl(fallbackUrl)) {
                        activeConn.getAndSet(null)?.disconnect()
                        throw CorruptDownloadException("Disallowed fallback URL")
                    }
                    onFallbackUrlUsed?.invoke()
                    activeConn.getAndSet(null)?.disconnect()
                    existing = 0L
                    partFile.delete()
                    currentUrl = fallbackUrl
                    conn =
                        openValidatedConnection(
                            initialUrl = currentUrl,
                            existingBytes = 0L,
                            isAllowedInitialUrl = isAllowedInitialUrl,
                            isAllowedRedirectUrl = isAllowedRedirectUrl,
                            maxRedirectHops = maxRedirectHops,
                        )
                    activeConn.set(conn)
                    code = conn.responseCode
                    if (code != HttpURLConnection.HTTP_OK &&
                        code != HttpURLConnection.HTTP_PARTIAL
                    ) {
                        onFallbackHttpError?.invoke(code)
                    }
                }

                val append =
                    when (code) {
                        HttpURLConnection.HTTP_PARTIAL -> true
                        HttpURLConnection.HTTP_OK -> {
                            existing = 0L
                            false
                        }
                        416 -> {
                            partFile.delete()
                            throw IOException("Range mismatch for $localName")
                        }
                        else ->
                            throw IOException(
                                "HTTP $code downloading $releaseAssetName",
                            )
                    }

                val buf = ByteArray(BUFFER_BYTES)
                var downloaded = existing
                var lastReportedPct = -1
                val safeTotalBytes = totalModelBytes.coerceAtLeast(1L)
                try {
                    conn.inputStream.use { input ->
                        FileOutputStream(partFile, append).use { output ->
                            while (true) {
                                if (isStopped()) throw IOException("Download stopped")
                                val n = input.read(buf)
                                if (n <= 0) break
                                downloaded += n
                                if (downloaded > expectedSizeBytes) {
                                    throw CorruptDownloadException(
                                        "File exceeded expected size: $localName",
                                    )
                                }
                                output.write(buf, 0, n)
                                val frac =
                                    (baseCompletedBytes + downloaded).toDouble() / safeTotalBytes
                                val pct = (frac * 100.0).toInt().coerceIn(0, 99)
                                if (pct != lastReportedPct && (pct % 5 == 0 || pct == 99)) {
                                    lastReportedPct = pct
                                    onProgressPercent(pct)
                                }
                            }
                        }
                    }
                } catch (bad: CorruptDownloadException) {
                    partFile.delete()
                    throw bad
                }
            } finally {
                cancelHook?.dispose()
                activeConn.getAndSet(null)?.disconnect()
            }
        }

        if (!partFile.isFile || partFile.length() != expectedSizeBytes) {
            throw IOException("Incomplete download for $localName")
        }
        val actualHash = sha256Hex(partFile)
        if (!actualHash.equals(expectedSha256, ignoreCase = true)) {
            partFile.delete()
            throw CorruptDownloadException(
                "SHA-256 verification failed for $localName",
            )
        }
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(BUFFER_BYTES)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun isRedirectStatus(code: Int): Boolean =
        code == HttpURLConnection.HTTP_MOVED_PERM ||
            code == HttpURLConnection.HTTP_MOVED_TEMP ||
            code == HttpURLConnection.HTTP_SEE_OTHER ||
            code == 307 ||
            code == 308
}
