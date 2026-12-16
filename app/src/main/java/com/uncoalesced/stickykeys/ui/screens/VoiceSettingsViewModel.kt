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
    ) : ViewModel() {
        val manifest: VoiceModelManifest = VoiceManifestLoader.loadFromAssets(appContext.assets)
        val assessment: HardwareVoiceAssessment = DeviceVoiceProfile.probe(appContext)
        private val store = VoiceModelStore(appContext)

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
        val demotedTier = preferences.voiceDemotedTier

        private val _downloadProgress =
            MutableStateFlow<Map<String, VoiceDownloadProgress>>(emptyMap())
        val downloadProgress: StateFlow<Map<String, VoiceDownloadProgress>> =
            _downloadProgress.asStateFlow()

        init {
            refreshInstalled()
            manifest.models.forEach { spec ->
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

        fun refreshInstalled() {
            viewModelScope.launch(Dispatchers.IO) {
                store.cleanupAbandonedStaging()
                _installedIds.value = store.installedModelIds(manifest)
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
            viewModelScope.launch(Dispatchers.IO) {
                val removed = store.deleteModel(modelId)
                if (removed && preferences.voiceModelOverride.value == modelId) {
                    preferences.setVoiceModelOverride(null)
                }
                _installedIds.value = store.installedModelIds(manifest)
                _statusMessage.value =
                    if (removed) {
                        "Removed $modelId"
                    } else {
                        "Model is active in memory; wait a moment and try again"
                    }
            }
        }

        fun sideloadFiles(uris: List<Uri>) {
            if (uris.isEmpty()) return
            viewModelScope.launch(Dispatchers.IO) {
                _statusMessage.value = "Verifying SHA-256 and installing..."
                val result =
                    store.installSideloadedFiles(
                        manifest = manifest,
                        uris = uris,
                        resolver = appContext.contentResolver,
                    )
                _installedIds.value = store.installedModelIds(manifest)
                _statusMessage.value =
                    result.fold(
                        onSuccess = { spec -> "Installed ${spec.displayName} (SHA-256 verified)" },
                        onFailure = { err -> err.message ?: "Could not load selected model files" },
                    )
            }
        }

        fun runBenchmark(targetModelId: String? = null) {
            if (_isBenchmarkRunning.value) return
            viewModelScope.launch(Dispatchers.Default) {
                val installed = store.installedModelIds(manifest)
                _installedIds.value = installed
                val chosenId =
                    targetModelId
                        ?: DeviceVoiceProfile.chooseActiveModelId(
                            assessment = assessment,
                            preference =
                                VoiceQualityPreference.fromPref(
                                    preferences.voiceQualityPreference.value,
                                ),
                            manualOverrideModelId = preferences.voiceModelOverride.value,
                            demotedTierModelId = preferences.voiceDemotedTier.value,
                            benchmarkLatency5sMs = preferences.voiceBenchmarkLatencyMs.value,
                            thermalStatus = DeviceVoiceProfile.currentThermalStatus(appContext),
                            installedModelIds = installed,
                        )
                val spec = manifest.findModel(chosenId)
                if (spec == null || chosenId !in installed) {
                    _statusMessage.value = "Install a voice model first before benchmarking"
                    return@launch
                }
                _isBenchmarkRunning.value = true
                _statusMessage.value = "Running 5s audio benchmark on ${spec.displayName}..."
                val threads = assessment.cpuCores.coerceIn(1, 4)
                val outcome =
                    runCatching {
                        VoiceBenchmarkRunner.run5sBenchmark(
                            assets = appContext.assets,
                            factory = SherpaVoiceBackendFactory,
                            spec = spec,
                            modelDir = store.modelDir(spec.id),
                            threads = threads,
                        )
                    }
                _isBenchmarkRunning.value = false
                outcome.fold(
                    onSuccess = { result ->
                        _lastBenchmark.value = result
                        preferences.recordVoiceBenchmark(result.modelId, result.elapsedMs)
                        val verdict =
                            if (result.passes500MsCap) {
                                "Pass (<= 500 ms cap)"
                            } else {
                                "Slow (> 500 ms); lower tier recommended"
                            }
                        _statusMessage.value =
                            "${spec.displayName}: ${result.elapsedMs} ms -- $verdict"
                    },
                    onFailure = { err ->
                        _statusMessage.value = "Benchmark failed: ${err.message}"
                    },
                )
            }
        }
    }
