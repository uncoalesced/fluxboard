// Engineered by uncoalesced
package com.uncoalesced.stickykeys.voice

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceDownloadBridge
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceDownloadProgress
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkManagerVoiceDownloadBridge
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : VoiceDownloadBridge {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val flows = ConcurrentHashMap<String, StateFlow<VoiceDownloadProgress>>()
        private val activeWorkIds = ConcurrentHashMap<String, UUID>()
        private val allowMeteredByModel = ConcurrentHashMap<String, Boolean>()

        override fun enqueueDownload(
            modelId: String,
            allowMetered: Boolean,
        ) {
            val networkType =
                if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED
            // Avoid setRequiresStorageNotLow(true) on expedited WorkRequests: Android 12+
            // JobInfo.Builder rejects that constraint combination. Disk space is checked inside
            // VoiceModelDownloadWorker via StatFs before downloading.
            val request =
                OneTimeWorkRequestBuilder<VoiceModelDownloadWorker>()
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkType(networkType)
                            .build(),
                    ).setInputData(
                        workDataOf(
                            VoiceModelDownloadWorker.KEY_MODEL_ID to modelId,
                            VoiceModelDownloadWorker.KEY_ALLOW_METERED to allowMetered,
                        ),
                    ).addTag(uniqueWorkName(modelId))
                    .build()

            activeWorkIds[modelId] = request.id
            allowMeteredByModel[modelId] = allowMetered
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(uniqueWorkName(modelId), ExistingWorkPolicy.REPLACE, request)
        }

        override fun cancelDownload(modelId: String) {
            activeWorkIds.remove(modelId)
            allowMeteredByModel.remove(modelId)
            WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName(modelId))
        }

        override fun observeDownload(modelId: String): StateFlow<VoiceDownloadProgress> =
            flows.computeIfAbsent(modelId) { id ->
                WorkManager
                    .getInstance(context)
                    .getWorkInfosForUniqueWorkFlow(uniqueWorkName(id))
                    .map { infos -> mapWorkInfosToProgress(id, infos) }
                    .stateIn(
                        scope = scope,
                        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                        initialValue =
                            VoiceDownloadProgress(id, isRunning = false, progressPercent = 0),
                    )
            }

        internal fun mapWorkInfosToProgress(
            modelId: String,
            infos: List<WorkInfo>,
        ): VoiceDownloadProgress {
            val expectedId = activeWorkIds[modelId]
            val info =
                if (expectedId != null) {
                    infos.firstOrNull { it.id == expectedId }
                        // Ignore stale terminal results from a superseded attempt while REPLACE
                        // transitions to the newly enqueued request id.
                        ?: return VoiceDownloadProgress(
                            modelId = modelId,
                            isRunning = true,
                            progressPercent = 0,
                        )
                } else {
                    infos.firstOrNull() ?: return VoiceDownloadProgress(modelId, false, 0)
                }
            return when (info.state) {
                WorkInfo.State.ENQUEUED,
                WorkInfo.State.BLOCKED,
                -> {
                    val allowMetered = allowMeteredByModel[modelId] ?: true
                    val cm =
                        context.getSystemService(Context.CONNECTIVITY_SERVICE)
                            as? ConnectivityManager
                    if (!allowMetered && cm?.isActiveNetworkMetered == true) {
                        VoiceDownloadProgress(
                            modelId = modelId,
                            isRunning = false,
                            progressPercent = 0,
                            errorMessage =
                                "Waiting for Wi-Fi (turn off Wi-Fi only in Voice Settings)",
                        )
                    } else {
                        val pct = info.progress.getInt(VoiceModelDownloadWorker.KEY_PROGRESS, 0)
                        VoiceDownloadProgress(modelId, true, pct)
                    }
                }
                WorkInfo.State.RUNNING -> {
                    val pct = info.progress.getInt(VoiceModelDownloadWorker.KEY_PROGRESS, 0)
                    VoiceDownloadProgress(modelId, true, pct)
                }
                WorkInfo.State.SUCCEEDED -> {
                    activeWorkIds.remove(modelId, info.id)
                    allowMeteredByModel.remove(modelId)
                    VoiceDownloadProgress(modelId, false, 100)
                }
                WorkInfo.State.FAILED -> {
                    // Never replay a stale terminal FAILED result from a prior install/session
                    // before the user initiates a download in this process.
                    if (expectedId == null) {
                        VoiceDownloadProgress(modelId, false, 0)
                    } else {
                        activeWorkIds.remove(modelId, info.id)
                        allowMeteredByModel.remove(modelId)
                        val err =
                            info.outputData.getString(VoiceModelDownloadWorker.KEY_ERROR)
                                ?: "Download failed"
                        VoiceDownloadProgress(modelId, false, 0, err)
                    }
                }
                WorkInfo.State.CANCELLED -> {
                    activeWorkIds.remove(modelId, info.id)
                    allowMeteredByModel.remove(modelId)
                    VoiceDownloadProgress(modelId, false, 0)
                }
            }
        }

        private fun uniqueWorkName(modelId: String): String = "voice_dl_$modelId"

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
