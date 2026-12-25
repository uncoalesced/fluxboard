// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.voice.DeviceVoiceProfile
import com.uncoalesced.stickykeys.keyboardcore.voice.HardwareVoiceAssessment
import com.uncoalesced.stickykeys.keyboardcore.voice.SherpaVoiceBackendFactory
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceBenchmarkResult
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceBenchmarkRunner
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceDownloadBridge
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceDownloadProgress
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceManifestLoader
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelManifest
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelStore
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceQualityPreference
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class VoiceSettingsViewModel
    @Inject
    constructor(
        @ApplicationContext private val appContext: Context,
        private val preferences: KeyboardPreferences,
        private val downloadBridge: VoiceDownloadBridge,
        private val store: VoiceModelStore,
    ) : ViewModel() {
        private val _manifest = MutableStateFlow<VoiceModelManifest?>(null)
        val manifest: StateFlow<VoiceModelManifest?> = _manifest.asStateFlow()

        private val _assessment = MutableStateFlow<HardwareVoiceAssessment?>(null)
        val assessment: StateFlow<HardwareVoiceAssessment?> = _assessment.asStateFlow()

        private val _installedIds = MutableStateFlow<Set<String>>(emptySet())
        val installedIds: StateFlow<Set<String>> = _installedIds.asStateFlow()

        private val _isBenchmarkRunning = MutableStateFlow(false)
        val isBenchmarkRunning: StateFlow<Boolean> = _isBenchmarkRunning.asStateFlow()

        private val _lastBenchmark = MutableStateFlow<VoiceBenchmarkResult?>(null)
        val lastBenchmark: StateFlow<VoiceBenchmarkResult?> = _lastBenchmark.asStateFlow()

        private val _statusMessage = MutableStateFlow<String?>(null)
        val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

        val qualityPreference = preferences.voiceQualityPreference
        val modelOverride = preferences.voiceModelOverride
        val savedBenchmarkLatencyMs = preferences.voiceBenchmarkLatencyMs
        val savedBenchmarkModelId = preferences.voiceBenchmarkModelId
        val wifiOnlyDownloads = preferences.voiceWifiOnlyDownloads
        val autoStopDelayMs = preferences.voiceAutoStopDelayMs

        private val _downloadProgress =
            MutableStateFlow<Map<String, VoiceDownloadProgress>>(emptyMap())
        val downloadProgress: StateFlow<Map<String, VoiceDownloadProgress>> =
            _downloadProgress.asStateFlow()

        init {
            viewModelScope.launch(Dispatchers.IO) {
                val loadedManifest = VoiceManifestLoader.loadFromAssets(appContext.assets)
                val hardware = DeviceVoiceProfile.probe(appContext)
                _manifest.value = loadedManifest
                _assessment.value = hardware
                store.cleanupAbandonedStaging(activeDownloadIds())
                _installedIds.value = store.installedModelIds(loadedManifest)

                loadedManifest.models.forEach { spec ->
                    viewModelScope.launch {
                        downloadBridge.observeDownload(spec.id).collect { progress ->
                            _downloadProgress.value =
                                _downloadProgress.value.toMutableMap().apply {
                                    put(spec.id, progress)
                                }
                            if (!progress.isRunning && progress.progressPercent == 100) {
                                refreshInstalled()
                            }
                        }
                    }
                }
            }
        }

        fun refreshInstalled() {
            val loadedManifest = _manifest.value ?: return
            viewModelScope.launch(Dispatchers.IO) {
                store.cleanupAbandonedStaging(activeDownloadIds())
                _installedIds.value = store.installedModelIds(loadedManifest)
            }
        }

        fun setQualityPreference(pref: VoiceQualityPreference) {
            preferences.setVoiceQualityPreference(pref.prefValue)
            preferences.setVoiceModelOverride(null)
            preferences.setVoiceDemotedTier(null)
        }

        fun setManualOverride(modelId: String?) {
            preferences.setVoiceModelOverride(modelId)
        }

        fun setWifiOnlyDownloads(wifiOnly: Boolean) {
            preferences.setVoiceWifiOnlyDownloads(wifiOnly)
        }

        fun setAutoStopDelayMs(delayMs: Long) {
            preferences.setVoiceAutoStopDelayMs(delayMs)
        }

        fun startDownload(modelId: String) {
            _statusMessage.value = null
            downloadBridge.enqueueDownload(
                modelId = modelId,
                allowMetered = !preferences.voiceWifiOnlyDownloads.value,
            )
        }

        fun cancelDownload(modelId: String) {
            downloadBridge.cancelDownload(modelId)
        }

        fun deleteModel(modelId: String) {
            val loadedManifest = _manifest.value ?: return
            if (_isBenchmarkRunning.value) return
            viewModelScope.launch(Dispatchers.IO) {
                val removed = store.deleteModel(modelId)
                if (removed && preferences.voiceModelOverride.value == modelId) {
                    preferences.setVoiceModelOverride(null)
                }
                _installedIds.value = store.installedModelIds(loadedManifest)
                _statusMessage.value =
                    if (removed) {
                        "Removed $modelId"
                    } else {
                        "Model is busy in memory; try again shortly"
                    }
            }
        }

        fun sideloadFiles(uris: List<Uri>) {
            val loadedManifest = _manifest.value ?: return
            if (uris.isEmpty()) return
            viewModelScope.launch(Dispatchers.IO) {
                _statusMessage.value = "Verifying SHA-256 and installing..."
                val result =
                    store.installSideloadedFiles(
                        manifest = loadedManifest,
                        uris = uris,
                        resolver = appContext.contentResolver,
                    )
                _installedIds.value = store.installedModelIds(loadedManifest)
                _statusMessage.value =
                    result.fold(
                        onSuccess = { spec -> "Installed ${spec.displayName} (SHA-256 verified)" },
                        onFailure = { err -> err.message ?: "Could not load selected model files" },
                    )
            }
        }

        fun runBenchmark(targetModelId: String? = null) {
            val loadedManifest = _manifest.value ?: return
            val hardware = _assessment.value ?: return
            if (_isBenchmarkRunning.value) return
            _isBenchmarkRunning.value = true
            viewModelScope.launch(Dispatchers.Default) {
                try {
                    val installed = store.installedModelIds(loadedManifest)
                    _installedIds.value = installed
                    val chosenId =
                        targetModelId
                            ?: DeviceVoiceProfile.chooseActiveModelId(
                                assessment = hardware,
                                preference =
                                    VoiceQualityPreference.fromPref(
                                        preferences.voiceQualityPreference.value,
                                    ),
                                manualOverrideModelId = preferences.voiceModelOverride.value,
                                demotedTierModelId = preferences.voiceDemotedTier.value,
                                benchmarkLatency5sMs = preferences.voiceBenchmarkLatencyMs.value,
                                thermalStatus = DeviceVoiceProfile.currentThermalStatus(appContext),
                                installedModelIds = installed,
                                benchmarkModelId = preferences.voiceBenchmarkModelId.value,
                            )
                    val spec = loadedManifest.findModel(chosenId)
                    if (spec == null || chosenId !in installed) {
                        _statusMessage.value = "Install a voice model first before benchmarking"
                        return@launch
                    }
                    _statusMessage.value = "Running 5s audio benchmark on ${spec.displayName}..."
                    store.releaseActiveSessions()
                    val threads = hardware.cpuCores.coerceIn(1, 4)
                    val previousActive = store.activeModelId
                    store.activeModelId = spec.id
                    val outcome =
                        try {
                            runCatching {
                                VoiceBenchmarkRunner.run5sBenchmark(
                                    assets = appContext.assets,
                                    factory = SherpaVoiceBackendFactory,
                                    spec = spec,
                                    modelDir = store.modelDir(spec.id),
                                    threads = threads,
                                )
                            }
                        } finally {
                            store.activeModelId = previousActive
                        }
                    outcome.fold(
                        onSuccess = { result ->
                            _lastBenchmark.value = result
                            preferences.recordVoiceBenchmark(result.modelId, result.elapsedMs)
                            val isParakeet =
                                result.modelId == VoiceModelManifest.MODEL_ID_PARAKEET
                            val passed =
                                if (isParakeet) {
                                    result.parakeetProjectedOk
                                } else {
                                    result.passes500MsCap
                                }
                            if (passed) {
                                preferences.setVoiceDemotedTier(null)
                            }
                            val verdict =
                                if (passed) {
                                    if (isParakeet) {
                                        "Pass (15s projected <= 500 ms cap)"
                                    } else {
                                        "Pass (<= 500 ms cap)"
                                    }
                                } else {
                                    "Slow (> 500 ms cap); lower tier recommended"
                                }
                            _statusMessage.value =
                                "${spec.displayName}: ${result.elapsedMs} ms -- $verdict"
                        },
                        onFailure = { err ->
                            _statusMessage.value = "Benchmark failed: ${err.message}"
                        },
                    )
                } finally {
                    _isBenchmarkRunning.value = false
                }
            }
        }

        private fun activeDownloadIds(): Set<String> =
            _downloadProgress.value
                .filterValues { it.isRunning }
                .keys
    }
