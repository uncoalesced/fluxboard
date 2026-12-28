// Engineered by uncoalesced
package com.uncoalesced.stickykeys.segmentation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.Build
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationFileSpec
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationManifestLoader
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelSpec
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

@HiltWorker
class SegmentationModelDownloadWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val store: SegmentationModelStore,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun getForegroundInfo(): ForegroundInfo {
            ensureNotificationChannel()
            return createForegroundInfo("Cutout model", 0)
        }

        override suspend fun doWork(): Result =
            withContext(Dispatchers.IO) {
                val modelId =
                    inputData.getString(KEY_MODEL_ID)
                        ?: return@withContext Result.failure(errorData("Missing model id"))
                val allowMetered = inputData.getBoolean(KEY_ALLOW_METERED, false)

                val manifest =
                    runCatching {
                        SegmentationManifestLoader.loadFromAssets(applicationContext.assets)
                    }.getOrElse {
                        return@withContext Result.failure(
                            errorData("Invalid segmentation manifest"),
                        )
                    }

                val spec =
                    manifest.findModel(modelId)
                        ?: return@withContext Result.failure(errorData("Unknown model: $modelId"))

                if (store.isModelInstalled(manifest, spec.id)) {
                    return@withContext Result.success(
                        workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to 100),
                    )
                }

                if (spec.files.isEmpty()) {
                    return@withContext Result.failure(errorData("Model has no files"))
                }

                val rootDir =
                    File(
                        applicationContext.filesDir,
                        SegmentationModelStore.SEGMENTATION_MODELS_DIR,
                    ).apply { mkdirs() }
                val availableBytes = StatFs(rootDir.absolutePath).availableBytes
                val cm =
                    applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE)
                        as? ConnectivityManager
                val isMetered = cm?.isActiveNetworkMetered == true

                val firstUrl = manifest.assetUrlFor(spec.files.first())
                when (
                    val check =
                        SegmentationDownloadPolicy.checkPreconditions(
                            spec = spec,
                            downloadUrl = firstUrl,
                            availableDiskBytes = availableBytes,
                            isMeteredNetwork = isMetered,
                            allowMetered = allowMetered,
                            runAttemptCount = runAttemptCount,
                        )
                ) {
                    SegmentationPreconditionResult.Allowed -> Unit
                    is SegmentationPreconditionResult.InsufficientSpace -> {
                        val mb = check.requiredBytes / (1024 * 1024)
                        return@withContext Result.failure(errorData("Need $mb MB free space"))
                    }
                    is SegmentationPreconditionResult.MeteredBlocked ->
                        return@withContext Result.failure(
                            errorData("Connect to Wi-Fi or allow mobile data to download"),
                        )
                    is SegmentationPreconditionResult.DisallowedUrl ->
                        return@withContext Result.failure(errorData("Disallowed download URL"))
                    is SegmentationPreconditionResult.RetryLimitExceeded ->
                        return@withContext Result.failure(
                            errorData("Download failed after 3 retries"),
                        )
                }

                ensureNotificationChannel()
                runCatching { setForeground(createForegroundInfo(spec.displayName, 0)) }
                    .onFailure { t ->
                        android.util.Log.w(
                            "FluxBoardCutout",
                            "Foreground promotion unavailable; continuing download in background",
                            t,
                        )
                    }
                setProgress(workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to 0))

                val stagingDir = store.stagingDir(spec.id).apply { mkdirs() }
                var completedBytes = 0L
                val totalModelBytes = spec.diskBytes.coerceAtLeast(1L)
                val modelMutex = modelLocks.computeIfAbsent(spec.id) { Mutex() }

                return@withContext modelMutex.withLock {
                    try {
                        for (fileSpec in spec.files) {
                            if (isStopped) {
                                return@withLock Result.failure(errorData("Download cancelled"))
                            }
                            val primaryUrl = manifest.assetUrlFor(fileSpec)
                            if (!SegmentationDownloadPolicy.isAllowedUrl(primaryUrl)) {
                                stagingDir.deleteRecursively()
                                return@withLock Result.failure(
                                    errorData("Disallowed download URL"),
                                )
                            }
                            val fallbackUrl =
                                spec.sourceUrl
                                    ?.takeIf {
                                        it.isNotBlank() &&
                                            it != primaryUrl &&
                                            SegmentationDownloadPolicy.isAllowedUrl(it)
                                    }
                            downloadAndVerifyFile(
                                spec = spec,
                                fileSpec = fileSpec,
                                initialUrl = primaryUrl,
                                fallbackUrl = fallbackUrl,
                                stagingDir = stagingDir,
                                baseCompletedBytes = completedBytes,
                                totalModelBytes = totalModelBytes,
                            )
                            completedBytes += fileSpec.sizeBytes
                        }
                        val promoted = store.promoteFromStaging(spec, stagingDir)
                        if (promoted.isFailure) {
                            stagingDir.deleteRecursively()
                            return@withLock Result.failure(
                                errorData(
                                    promoted.exceptionOrNull()?.message ?: "Integrity check failed",
                                ),
                            )
                        }
                        setProgress(workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to 100))
                        Result.success(workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to 100))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (bad: CorruptDownloadException) {
                        stagingDir.deleteRecursively()
                        Result.failure(errorData(bad.message ?: "Integrity verification failed"))
                    } catch (io: IOException) {
                        if (isStopped) {
                            Result.failure(errorData("Download cancelled"))
                        } else if (
                            runAttemptCount + 1 >= SegmentationDownloadPolicy.MAX_RETRY_ATTEMPTS
                        ) {
                            Result.failure(errorData(io.message ?: "Network error"))
                        } else {
                            Result.retry()
                        }
                    } catch (t: Throwable) {
                        Result.failure(errorData(t.message ?: "Download failed"))
                    }
                }
            }

        private suspend fun downloadAndVerifyFile(
            spec: SegmentationModelSpec,
            fileSpec: SegmentationFileSpec,
            initialUrl: String,
            fallbackUrl: String?,
            stagingDir: File,
            baseCompletedBytes: Long,
            totalModelBytes: Long,
        ) {
            val finalFile = File(stagingDir, fileSpec.localName)
            if (finalFile.isFile &&
                finalFile.length() == fileSpec.sizeBytes &&
                SegmentationModelStore
                    .sha256Hex(finalFile)
                    .equals(fileSpec.sha256, ignoreCase = true)
            ) {
                return
            }
            if (finalFile.exists()) finalFile.delete()

            val partFile = store.partialDownloadFile(spec.id, fileSpec.localName)
            var existing = if (partFile.isFile) partFile.length() else 0L
            if (existing > fileSpec.sizeBytes) {
                partFile.delete()
                existing = 0L
            }

            if (existing < fileSpec.sizeBytes) {
                var conn = openValidatedConnection(initialUrl, existing)
                var code = conn.responseCode
                if (code == HttpURLConnection.HTTP_NOT_FOUND && fallbackUrl != null) {
                    android.util.Log.w(
                        "FluxBoardCutout",
                        "Primary URL returned 404 for ${fileSpec.releaseAssetName}; " +
                            "falling back to sourceUrl",
                    )
                    conn.disconnect()
                    existing = 0L
                    partFile.delete()
                    conn = openValidatedConnection(fallbackUrl, 0L)
                    code = conn.responseCode
                    if (code != HttpURLConnection.HTTP_OK &&
                        code != HttpURLConnection.HTTP_PARTIAL
                    ) {
                        android.util.Log.w(
                            "FluxBoardCutout",
                            "Fallback URL returned HTTP $code for ${fileSpec.releaseAssetName}",
                        )
                    }
                }
                val cancelHook = coroutineContext[Job]?.invokeOnCompletion { conn.disconnect() }
                try {
                    val append =
                        when (code) {
                            HttpURLConnection.HTTP_PARTIAL -> true
                            HttpURLConnection.HTTP_OK -> {
                                existing = 0L
                                false
                            }
                            416 -> {
                                partFile.delete()
                                throw IOException("Range mismatch for ${fileSpec.localName}")
                            }
                            else ->
                                throw IOException(
                                    "HTTP $code downloading ${fileSpec.releaseAssetName}",
                                )
                        }
                    val buf = ByteArray(BUFFER_BYTES)
                    var downloaded = existing
                    var lastReportedPct = -1
                    conn.inputStream.use { input ->
                        FileOutputStream(partFile, append).use { output ->
                            while (true) {
                                if (isStopped) throw IOException("Download stopped")
                                val n = input.read(buf)
                                if (n <= 0) break
                                downloaded += n
                                if (downloaded > fileSpec.sizeBytes) {
                                    partFile.delete()
                                    throw CorruptDownloadException(
                                        "File exceeded expected size: ${fileSpec.localName}",
                                    )
                                }
                                output.write(buf, 0, n)
                                val frac =
                                    (baseCompletedBytes + downloaded).toDouble() / totalModelBytes
                                val pct = (frac * 100.0).toInt().coerceIn(0, 99)
                                if (pct != lastReportedPct && (pct % 5 == 0 || pct == 99)) {
                                    lastReportedPct = pct
                                    setProgress(
                                        workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to pct),
                                    )
                                    runCatching {
                                        setForegroundAsync(
                                            createForegroundInfo(spec.displayName, pct),
                                        )
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    cancelHook?.dispose()
                    conn.disconnect()
                }
            }

            if (!partFile.isFile || partFile.length() != fileSpec.sizeBytes) {
                throw IOException("Incomplete download for ${fileSpec.localName}")
            }
            val actualHash = SegmentationModelStore.sha256Hex(partFile)
            if (!actualHash.equals(fileSpec.sha256, ignoreCase = true)) {
                partFile.delete()
                throw CorruptDownloadException(
                    "SHA-256 verification failed for ${fileSpec.localName}",
                )
            }
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
        }

        private fun openValidatedConnection(
            initialUrl: String,
            existingBytes: Long,
        ): HttpURLConnection {
            if (!SegmentationDownloadPolicy.isAllowedUrl(initialUrl)) {
                throw CorruptDownloadException("Disallowed initial URL")
            }
            var currentUrl = initialUrl
            for (hop in 0..SegmentationDownloadPolicy.MAX_REDIRECT_HOPS) {
                val conn =
                    (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = READ_TIMEOUT_MS
                        instanceFollowRedirects = false
                        if (existingBytes > 0L) {
                            setRequestProperty("Range", "bytes=$existingBytes-")
                        }
                    }
                val code = conn.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                    code == HttpURLConnection.HTTP_MOVED_TEMP ||
                    code == HttpURLConnection.HTTP_SEE_OTHER ||
                    code == 307 ||
                    code == 308
                ) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank() ||
                        !SegmentationDownloadPolicy.isAllowedRedirectUrl(location)
                    ) {
                        throw CorruptDownloadException("Disallowed redirect target")
                    }
                    currentUrl = location
                    continue
                }
                return conn
            }
            throw IOException("Too many redirects downloading cutout model")
        }

        private fun createForegroundInfo(
            modelName: String,
            progressPercent: Int,
        ): ForegroundInfo {
            val text =
                if (progressPercent > 0) {
                    "Downloading $modelName ($progressPercent%)"
                } else {
                    "Preparing $modelName download"
                }
            val notification =
                NotificationCompat
                    .Builder(applicationContext, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle("FluxBoard cutout model")
                    .setContentText(text)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setProgress(100, progressPercent, progressPercent == 0)
                    .build()

            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                ForegroundInfo(NOTIFICATION_ID, notification)
            }
        }

        private fun ensureNotificationChannel() {
            val nm =
                applicationContext.getSystemService(Context.NOTIFICATION_SERVICE)
                    as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Cutout model downloads",
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
        }

        private fun errorData(message: String): Data = workDataOf(KEY_ERROR to message)

        private class CorruptDownloadException(
            message: String,
        ) : IllegalStateException(message)

        companion object {
            const val KEY_MODEL_ID = "model_id"
            const val KEY_ALLOW_METERED = "allow_metered"
            const val KEY_PROGRESS = "progress"
            const val KEY_ERROR = "error"

            private const val CHANNEL_ID = "segmentation_model_downloads"
            private const val NOTIFICATION_ID = 4022
            private const val CONNECT_TIMEOUT_MS = 15_000
            private const val READ_TIMEOUT_MS = 30_000
            private const val BUFFER_BYTES = 32 * 1024
            private val modelLocks = ConcurrentHashMap<String, Mutex>()
        }
    }
