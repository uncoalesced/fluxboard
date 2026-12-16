// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import kotlinx.coroutines.flow.StateFlow

data class VoiceDownloadProgress(
    val modelId: String,
    val isRunning: Boolean,
    val progressPercent: Int,
    val errorMessage: String? = null,
)

interface VoiceDownloadBridge {
    fun enqueueDownload(
        modelId: String,
        allowMetered: Boolean,
    )

    fun cancelDownload(modelId: String)

    fun observeDownload(modelId: String): StateFlow<VoiceDownloadProgress>
}
