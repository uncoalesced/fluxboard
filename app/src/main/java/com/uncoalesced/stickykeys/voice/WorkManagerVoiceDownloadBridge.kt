// Engineered by uncoalesced
package com.uncoalesced.stickykeys.voice

import android.content.Context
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

        override fun enqueueDownload(
            modelId: String,
            allowMetered: Boolean,
        ) {
            val networkType =
                if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED
            val request =
                OneTimeWorkRequestBuilder<VoiceModelDownloadWorker>()
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkType(networkType)
                            .setRequiresStorageNotLow(true)
                            .build(),
                    ).setInputData(
                        workDataOf(
                            VoiceModelDownloadWorker.KEY_MODEL_ID to modelId,
                            VoiceModelDownloadWorker.KEY_ALLOW_METERED to allowMetered,
                        ),
                    ).addTag(uniqueWorkName(modelId))
                    .build()

            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(uniqueWorkName(modelId), ExistingWorkPolicy.REPLACE, request)
        }

        override fun cancelDownload(modelId: String) {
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

        private fun mapWorkInfosToProgress(
            modelId: String,
            infos: List<WorkInfo>,
        ): VoiceDownloadProgress {
            val info = infos.firstOrNull() ?: return VoiceDownloadProgress(modelId, false, 0)
            return when (info.state) {
                WorkInfo.State.ENQUEUED,
                WorkInfo.State.RUNNING,
                WorkInfo.State.BLOCKED,
                -> {
                    val pct = info.progress.getInt(VoiceModelDownloadWorker.KEY_PROGRESS, 0)
                    VoiceDownloadProgress(modelId, true, pct)
                }
                WorkInfo.State.SUCCEEDED ->
                    VoiceDownloadProgress(modelId, false, 100)
                WorkInfo.State.FAILED -> {
                    val err =
                        info.outputData.getString(VoiceModelDownloadWorker.KEY_ERROR)
                            ?: "Download failed"
                    VoiceDownloadProgress(modelId, false, 0, err)
                }
                WorkInfo.State.CANCELLED ->
                    VoiceDownloadProgress(modelId, false, 0)
            }
        }

        private fun uniqueWorkName(modelId: String): String = "voice_dl_$modelId"

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }
