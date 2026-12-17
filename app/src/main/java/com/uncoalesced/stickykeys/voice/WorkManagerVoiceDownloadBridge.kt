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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
        private val flows = ConcurrentHashMap<String, MutableStateFlow<VoiceDownloadProgress>>()
        private val observed = ConcurrentHashMap.newKeySet<String>()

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
            ensureObserving(modelId)
        }

        override fun cancelDownload(modelId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName(modelId))
            flowFor(modelId).value =
                VoiceDownloadProgress(modelId, isRunning = false, progressPercent = 0)
        }

        override fun observeDownload(modelId: String): StateFlow<VoiceDownloadProgress> {
            ensureObserving(modelId)
            return flowFor(modelId).asStateFlow()
        }

        private fun flowFor(modelId: String): MutableStateFlow<VoiceDownloadProgress> =
            flows.computeIfAbsent(modelId) {
                MutableStateFlow(
                    VoiceDownloadProgress(modelId, isRunning = false, progressPercent = 0),
                )
            }

        private fun ensureObserving(modelId: String) {
            if (!observed.add(modelId)) return
            scope.launch {
                WorkManager
                    .getInstance(context)
                    .getWorkInfosForUniqueWorkFlow(uniqueWorkName(modelId))
                    .collect { infos ->
                        val info = infos.firstOrNull()
                        val target = flowFor(modelId)
                        if (info == null) {
                            target.value = VoiceDownloadProgress(modelId, false, 0)
                        } else {
                            when (info.state) {
                                WorkInfo.State.ENQUEUED,
                                WorkInfo.State.RUNNING,
                                WorkInfo.State.BLOCKED,
                                -> {
                                    val pct =
                                        info.progress.getInt(
                                            VoiceModelDownloadWorker.KEY_PROGRESS,
                                            0,
                                        )
                                    target.value = VoiceDownloadProgress(modelId, true, pct)
                                }
                                WorkInfo.State.SUCCEEDED ->
                                    target.value = VoiceDownloadProgress(modelId, false, 100)
                                WorkInfo.State.FAILED -> {
                                    val err =
                                        info.outputData.getString(
                                            VoiceModelDownloadWorker.KEY_ERROR,
                                        ) ?: "Download failed"
                                    target.value = VoiceDownloadProgress(modelId, false, 0, err)
                                }
                                WorkInfo.State.CANCELLED ->
                                    target.value = VoiceDownloadProgress(modelId, false, 0)
                            }
                        }
                    }
            }
        }

        private fun uniqueWorkName(modelId: String): String = "voice_dl_$modelId"
    }
