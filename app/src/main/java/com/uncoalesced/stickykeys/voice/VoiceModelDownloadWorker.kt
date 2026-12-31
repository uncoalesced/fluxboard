// Engineered by uncoalesced
package com.uncoalesced.stickykeys.voice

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
import com.uncoalesced.stickykeys.download.CorruptDownloadException
import com.uncoalesced.stickykeys.download.ValidatedModelDownloader
import com.uncoalesced.stickykeys.keyboardcore.voice.ModelFileSpec
import com.uncoalesced.stickykeys.keyboardcore.voice.TinyAsrVadAsset
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceManifestLoader
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelArchitecture
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelSpec
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

@HiltWorker
class VoiceModelDownloadWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val store: VoiceModelStore,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun getForegroundInfo(): ForegroundInfo {
            ensureNotificationChannel()
            return createForegroundInfo("Speech model", 0)
        }

        override suspend fun doWork(): Result =
            withContext(Dispatchers.IO) {
                val modelId =
                    inputData.getString(KEY_MODEL_ID)
                        ?: return@withContext Result.failure(errorData("Missing model id"))
                val allowMetered = inputData.getBoolean(KEY_ALLOW_METERED, false)

                val manifest =
                    runCatching {
                        VoiceManifestLoader.loadFromAssets(applicationContext.assets)
                    }.getOrElse {
                        return@withContext Result.failure(errorData("Invalid model manifest"))
                    }

                val spec =
                    manifest.findModel(modelId)
                        ?: return@withContext Result.failure(errorData("Unknown model: $modelId"))

                if (store.isModelInstalled(manifest, spec.id)) {
                    return@withContext Result.success(
                        workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to 100),
                    )
                }

                val rootDir =
                    File(applicationContext.filesDir, VoiceModelStore.VOICE_MODELS_DIR).apply {
                        mkdirs()
                    }
                val availableBytes = StatFs(rootDir.absolutePath).availableBytes
                val cm =
                    applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE)
                        as? ConnectivityManager
                val isMetered = cm?.isActiveNetworkMetered == true

                if (spec.files.isEmpty()) {
                    return@withContext Result.failure(errorData("Model has no files"))
                }
                val firstUrl =
                    runCatching { manifest.assetUrlFor(spec.files.first()) }.getOrElse {
                        return@withContext Result.failure(errorData("Disallowed download URL"))
                    }
                when (
                    val check =
                        VoiceDownloadPolicy.checkPreconditions(
                            spec = spec,
                            downloadUrl = firstUrl,
                            availableDiskBytes = availableBytes,
                            isMeteredNetwork = isMetered,
                            allowMetered = allowMetered,
                            runAttemptCount = runAttemptCount,
                        )
                ) {
                    DownloadPreconditionResult.Allowed -> Unit
                    is DownloadPreconditionResult.InsufficientSpace -> {
                        val mb = check.requiredBytes / (1024 * 1024)
                        return@withContext Result.failure(
                            errorData("Need $mb MB free space"),
                        )
                    }
                    is DownloadPreconditionResult.MeteredBlocked ->
                        return@withContext Result.failure(
                            errorData("Connect to Wi-Fi or allow mobile data for large models"),
                        )
                    is DownloadPreconditionResult.DisallowedUrl ->
                        return@withContext Result.failure(errorData("Disallowed download URL"))
                    is DownloadPreconditionResult.RetryLimitExceeded ->
                        return@withContext Result.failure(
                            errorData("Download failed after 3 retries"),
                        )
                }

                ensureNotificationChannel()
                // On Android 12+ background IME starts can throw
                // ForegroundServiceStartNotAllowedException; proceed in normal background worker
                // mode instead of aborting the download.
                val foregroundPromoted =
                    runCatching { setForeground(createForegroundInfo(spec.displayName, 0)) }
                        .onFailure { t ->
                            android.util.Log.w(
                                "FluxBoardVoice",
                                "Foreground promotion unavailable; continuing in background",
                                t,
                            )
                        }.isSuccess
                setProgress(workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to 0))

                val stagingDir = store.stagingDir(spec.id).apply { mkdirs() }
                var completedBytes = 0L
                val sharedVad =
                    if (spec.architecture == VoiceModelArchitecture.TINYASR) {
                        manifest.tinyAsrManifest?.vad
                    } else {
                        null
                    }
                val needsSharedVad = sharedVad != null && !store.isSharedVadInstalled(sharedVad)
                val totalDownloadBytes =
                    (
                        spec.files.sumOf { it.compressedSizeBytes ?: it.sizeBytes } +
                            if (needsSharedVad) sharedVad!!.gzBytes else 0L
                    ).coerceAtLeast(1L)
                val modelMutex = modelLocks.computeIfAbsent(spec.id) { Mutex() }

                return@withContext modelMutex.withLock {
                    try {
                        if (needsSharedVad && sharedVad != null) {
                            if (isStopped) {
                                return@withLock Result.failure(errorData("Download cancelled"))
                            }
                            downloadAndInstallSharedVad(
                                spec = spec,
                                vad = sharedVad,
                                stagingDir = stagingDir,
                                baseCompletedBytes = completedBytes,
                                totalDownloadBytes = totalDownloadBytes,
                                foregroundPromoted = foregroundPromoted,
                            )
                            completedBytes += sharedVad.gzBytes
                        }

                        for (fileSpec in spec.files) {
                            if (isStopped) {
                                return@withLock Result.failure(errorData("Download cancelled"))
                            }
                            val url = manifest.assetUrlFor(fileSpec)
                            if (!VoiceDownloadPolicy.isAllowedUrl(url)) {
                                stagingDir.deleteRecursively()
                                return@withLock Result.failure(
                                    errorData("Disallowed download URL"),
                                )
                            }
                            val fallbackUrl =
                                fileSpec.fallbackUrl?.takeIf {
                                    it.isNotBlank() &&
                                        it != url &&
                                        VoiceDownloadPolicy.isAllowedUrl(it)
                                }
                            val gzBytes = fileSpec.compressedSizeBytes
                            val gzSha = fileSpec.compressedSha256
                            if (gzBytes != null && gzSha != null) {
                                downloadDecompressAndVerifyFile(
                                    spec = spec,
                                    fileSpec = fileSpec,
                                    url = url,
                                    fallbackUrl = fallbackUrl,
                                    stagingDir = stagingDir,
                                    baseCompletedBytes = completedBytes,
                                    totalModelBytes = totalDownloadBytes,
                                    foregroundPromoted = foregroundPromoted,
                                )
                                completedBytes += gzBytes
                            } else {
                                downloadAndVerifyFile(
                                    spec = spec,
                                    fileSpec = fileSpec,
                                    url = url,
                                    fallbackUrl = fallbackUrl,
                                    stagingDir = stagingDir,
                                    baseCompletedBytes = completedBytes,
                                    totalModelBytes = totalDownloadBytes,
                                    foregroundPromoted = foregroundPromoted,
                                )
                                completedBytes += fileSpec.sizeBytes
                            }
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
                        } else if (runAttemptCount + 1 >= VoiceDownloadPolicy.MAX_RETRY_ATTEMPTS) {
                            Result.failure(errorData(io.message ?: "Network error"))
                        } else {
                            Result.retry()
                        }
                    } catch (t: Throwable) {
                        Result.failure(errorData(t.message ?: "Download failed"))
                    }
                }
            }

        private suspend fun downloadAndInstallSharedVad(
            spec: VoiceModelSpec,
            vad: TinyAsrVadAsset,
            stagingDir: File,
            baseCompletedBytes: Long,
            totalDownloadBytes: Long,
            foregroundPromoted: Boolean,
        ) {
            val gzFile = File(stagingDir, vad.filenameGz)
            val partFile = store.partialDownloadFile(spec.id, vad.filenameGz)
            val fallbackUrl =
                vad.fallbackUrl().takeIf {
                    it != vad.url && VoiceDownloadPolicy.isAllowedUrl(it)
                }
            ValidatedModelDownloader.downloadAndVerifyFile(
                localName = vad.filenameGz,
                releaseAssetName = vad.filenameGz,
                expectedSizeBytes = vad.gzBytes,
                expectedSha256 = vad.gzSha256,
                initialUrl = vad.url,
                fallbackUrl = fallbackUrl,
                finalFile = gzFile,
                partFile = partFile,
                isAllowedInitialUrl = VoiceDownloadPolicy::isAllowedUrl,
                isAllowedRedirectUrl = VoiceDownloadPolicy::isAllowedRedirectUrl,
                maxRedirectHops = VoiceDownloadPolicy.MAX_REDIRECT_HOPS,
                baseCompletedBytes = baseCompletedBytes,
                totalModelBytes = totalDownloadBytes,
                isStopped = { isStopped },
                onProgressPercent = { pct ->
                    setProgress(workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to pct))
                    if (foregroundPromoted) {
                        runCatching {
                            setForeground(createForegroundInfo(spec.displayName, pct))
                        }
                    }
                },
            )
            val installed = store.installSharedVadFromGzip(gzFile, vad)
            if (installed.isFailure) {
                gzFile.delete()
                throw CorruptDownloadException(
                    installed.exceptionOrNull()?.message ?: "VAD extraction failed",
                )
            }
        }

        private suspend fun downloadDecompressAndVerifyFile(
            spec: VoiceModelSpec,
            fileSpec: ModelFileSpec,
            url: String,
            fallbackUrl: String?,
            stagingDir: File,
            baseCompletedBytes: Long,
            totalModelBytes: Long,
            foregroundPromoted: Boolean,
        ) {
            val gzBytes = requireNotNull(fileSpec.compressedSizeBytes)
            val gzSha = requireNotNull(fileSpec.compressedSha256)
            val gzFile = File(stagingDir, fileSpec.releaseAssetName)
            val partFile = store.partialDownloadFile(spec.id, fileSpec.releaseAssetName)
            ValidatedModelDownloader.downloadAndVerifyFile(
                localName = fileSpec.releaseAssetName,
                releaseAssetName = fileSpec.releaseAssetName,
                expectedSizeBytes = gzBytes,
                expectedSha256 = gzSha,
                initialUrl = url,
                fallbackUrl = fallbackUrl,
                finalFile = gzFile,
                partFile = partFile,
                isAllowedInitialUrl = VoiceDownloadPolicy::isAllowedUrl,
                isAllowedRedirectUrl = VoiceDownloadPolicy::isAllowedRedirectUrl,
                maxRedirectHops = VoiceDownloadPolicy.MAX_REDIRECT_HOPS,
                baseCompletedBytes = baseCompletedBytes,
                totalModelBytes = totalModelBytes,
                isStopped = { isStopped },
                onProgressPercent = { pct ->
                    setProgress(workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to pct))
                    if (foregroundPromoted) {
                        runCatching {
                            setForeground(createForegroundInfo(spec.displayName, pct))
                        }
                    }
                },
            )
            val extracted =
                store.installGzippedAssetAtomically(
                    gzFile = gzFile,
                    expectedGzBytes = gzBytes,
                    expectedGzSha256 = gzSha,
                    expectedRawBytes = fileSpec.sizeBytes,
                    expectedRawSha256 = fileSpec.sha256,
                    targetFile = File(stagingDir, fileSpec.localName),
                )
            if (extracted.isFailure) {
                gzFile.delete()
                throw CorruptDownloadException(
                    extracted.exceptionOrNull()?.message ?: "Model extraction failed",
                )
            }
        }

        private suspend fun downloadAndVerifyFile(
            spec: VoiceModelSpec,
            fileSpec: ModelFileSpec,
            url: String,
            fallbackUrl: String?,
            stagingDir: File,
            baseCompletedBytes: Long,
            totalModelBytes: Long,
            foregroundPromoted: Boolean,
        ) {
            ValidatedModelDownloader.downloadAndVerifyFile(
                localName = fileSpec.localName,
                releaseAssetName = fileSpec.releaseAssetName,
                expectedSizeBytes = fileSpec.sizeBytes,
                expectedSha256 = fileSpec.sha256,
                initialUrl = url,
                fallbackUrl = fallbackUrl,
                finalFile = File(stagingDir, fileSpec.localName),
                partFile = store.partialDownloadFile(spec.id, fileSpec.localName),
                isAllowedInitialUrl = VoiceDownloadPolicy::isAllowedUrl,
                isAllowedRedirectUrl = VoiceDownloadPolicy::isAllowedRedirectUrl,
                maxRedirectHops = VoiceDownloadPolicy.MAX_REDIRECT_HOPS,
                baseCompletedBytes = baseCompletedBytes,
                totalModelBytes = totalModelBytes,
                isStopped = { isStopped },
                onProgressPercent = { pct ->
                    setProgress(workDataOf(KEY_MODEL_ID to spec.id, KEY_PROGRESS to pct))
                    if (foregroundPromoted) {
                        runCatching {
                            setForeground(createForegroundInfo(spec.displayName, pct))
                        }
                    }
                },
            )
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
                    .setContentTitle("FluxBoard offline voice")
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
                        "Voice model downloads",
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
        }

        private fun errorData(message: String): Data = workDataOf(KEY_ERROR to message)

        companion object {
            const val KEY_MODEL_ID = "model_id"
            const val KEY_ALLOW_METERED = "allow_metered"
            const val KEY_PROGRESS = "progress"
            const val KEY_ERROR = "error"

            private const val CHANNEL_ID = "voice_model_downloads"
            private const val NOTIFICATION_ID = 4021
            private val modelLocks = ConcurrentHashMap<String, Mutex>()
        }
    }
