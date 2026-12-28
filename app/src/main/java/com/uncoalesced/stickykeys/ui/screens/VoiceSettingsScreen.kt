// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.voice.ChipClass
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceQualityPreference
import com.uncoalesced.stickykeys.ui.components.LoadingScreen
import com.uncoalesced.stickykeys.ui.components.brandSliderColors
import com.uncoalesced.stickykeys.ui.components.brandSwitchColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsScreen(
    onBack: () -> Unit,
    viewModel: VoiceSettingsViewModel = hiltViewModel(),
) {
    val manifest by viewModel.manifest.collectAsStateWithLifecycle()
    val assessment by viewModel.assessment.collectAsStateWithLifecycle()
    val installedIds by viewModel.installedIds.collectAsStateWithLifecycle()
    val qualityPrefRaw by viewModel.qualityPreference.collectAsStateWithLifecycle()
    val modelOverride by viewModel.modelOverride.collectAsStateWithLifecycle()
    val savedLatencyMs by viewModel.savedBenchmarkLatencyMs.collectAsStateWithLifecycle()
    val savedBenchmarkModel by viewModel.savedBenchmarkModelId.collectAsStateWithLifecycle()
    val wifiOnlyDownloads by viewModel.wifiOnlyDownloads.collectAsStateWithLifecycle()
    val autoStopDelayMs by viewModel.autoStopDelayMs.collectAsStateWithLifecycle()
    val haptics = LocalHapticsManager.current
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val isBenchmarking by viewModel.isBenchmarkRunning.collectAsStateWithLifecycle()
    val lastBenchmark by viewModel.lastBenchmark.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()

    val loadedManifest = manifest
    val loadedAssessment = assessment
    if (loadedManifest == null || loadedAssessment == null) {
        LoadingScreen()
        return
    }

    val qualityPref = VoiceQualityPreference.fromPref(qualityPrefRaw)

    val filePicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments(),
        ) { uris: List<Uri> ->
            if (uris.isNotEmpty()) {
                viewModel.sideloadFiles(uris)
            }
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.voice_settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 16.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            statusMessage?.let { msg ->
                Card(
                    colors =
                        CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.voice_settings_device_profile),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text =
                            "Tier: ${loadedAssessment.initialClass} " +
                                "(${loadedAssessment.ramBracketLabel}, " +
                                "${loadedAssessment.cpuCores} cores, " +
                                "${loadedAssessment.socModel})",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = loadedAssessment.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text =
                            "Recommended offline model: " +
                                loadedAssessment.recommendedModelId,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                    if (savedLatencyMs > 0 && savedBenchmarkModel != null) {
                        Text(
                            text =
                                "Last 5s benchmark ($savedBenchmarkModel): $savedLatencyMs ms",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    lastBenchmark?.let { b ->
                        if (b.transcript.isNotBlank()) {
                            Text(
                                text = "Preview: \"${b.transcript}\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.voice_settings_model_selection),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    VoiceQualityPreference.entries.forEach { pref ->
                        val selected = qualityPref == pref && modelOverride == null
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .selectable(
                                        selected = selected,
                                        role = Role.RadioButton,
                                        onClick = { viewModel.setQualityPreference(pref) },
                                    ).padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = null,
                            )
                            Text(
                                text = pref.label,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.voice_settings_wifi_only),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = stringResource(R.string.voice_settings_wifi_only_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = wifiOnlyDownloads,
                            onCheckedChange = viewModel::setWifiOnlyDownloads,
                            colors = brandSwitchColors(),
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    val delaySteps = 12 // 1.0s to 4.0s in 250ms steps
                    val currentStep =
                        ((autoStopDelayMs - 1000L) / 250L)
                            .toInt()
                            .coerceIn(0, delaySteps)
                    var lastDetentStep by remember { mutableIntStateOf(currentStep) }
                    val delayLabel =
                        String.format(java.util.Locale.US, "%.2fs", autoStopDelayMs / 1000f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Auto-stop silence delay",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = delayLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = "Automatically ends dictation and commits after you stop speaking",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = currentStep.toFloat(),
                        onValueChange = { raw ->
                            val step = raw.roundToInt().coerceIn(0, delaySteps)
                            if (step != lastDetentStep) {
                                lastDetentStep = step
                                haptics?.performDetentTick()
                            }
                            viewModel.setAutoStopDelayMs(1000L + step * 250L)
                        },
                        valueRange = 0f..delaySteps.toFloat(),
                        steps = delaySteps - 1,
                        colors = brandSliderColors(),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.voice_settings_load_file))
                }
                Button(
                    onClick = { viewModel.runBenchmark() },
                    enabled = !isBenchmarking && installedIds.isNotEmpty(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        stringResource(
                            if (isBenchmarking) {
                                R.string.voice_settings_benchmarking
                            } else {
                                R.string.voice_settings_run_benchmark
                            },
                        ),
                    )
                }
            }

            Text(
                text = stringResource(R.string.voice_settings_available_models),
                style = MaterialTheme.typography.titleMedium,
            )
            loadedManifest.models.forEach { spec ->
                val installed = spec.id in installedIds
                val progress = downloadProgress[spec.id]
                val sizeMb = spec.diskBytes / (1024L * 1024L)
                val isOverridden = modelOverride == spec.id
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = spec.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = if (installed) "Installed ($sizeMb MB)" else "$sizeMb MB",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            text =
                                "Tier ${spec.tier} · ~${spec.estimatedRuntimeRamMb} MB RAM · " +
                                    "License: ${spec.license}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!spec.deviceVerified) {
                            val note =
                                when {
                                    spec.id == loadedAssessment.recommendedModelId ->
                                        "Default target for this hardware class; run 5s test " +
                                            "after installing."
                                    spec.tier == ChipClass.CLASS_D ->
                                        "Requires 8+ GB flagship SoC (i8mm) and passing " +
                                            "benchmark; auto-demotes if > 500 ms."
                                    else ->
                                        "Verified via upstream artifacts; benchmark on device " +
                                            "for exact latency."
                                }
                            Text(
                                text = note,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (progress?.isRunning == true) {
                            LinearProgressIndicator(
                                progress = { progress.progressPercent / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            TextButton(onClick = { viewModel.cancelDownload(spec.id) }) {
                                Text("Cancel (${progress.progressPercent}%)")
                            }
                        } else {
                            progress?.errorMessage?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            val actionPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            val overrideLabel = if (isOverridden) "Using override" else "Use this"
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (!installed) {
                                    Button(onClick = { viewModel.startDownload(spec.id) }) {
                                        Text("Download", maxLines = 1, softWrap = false)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { viewModel.runBenchmark(spec.id) },
                                        enabled = !isBenchmarking,
                                        contentPadding = actionPadding,
                                    ) {
                                        Text("Test latency", maxLines = 1, softWrap = false)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            viewModel.setManualOverride(
                                                if (isOverridden) null else spec.id,
                                            )
                                        },
                                        contentPadding = actionPadding,
                                    ) {
                                        Text(overrideLabel, maxLines = 1, softWrap = false)
                                    }
                                    TextButton(
                                        onClick = { viewModel.deleteModel(spec.id) },
                                        enabled = !isBenchmarking,
                                        contentPadding = actionPadding,
                                    ) {
                                        Text("Delete", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.voice_settings_notices_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text =
                            "All audio is processed 100% on device by sherpa-onnx (Apache-2.0) " +
                                "and Silero VAD v5 (MIT). Nothing leaves your phone. Voice " +
                                "input is disabled in incognito, private mode, password, and " +
                                "PIN fields.\n" +
                                "• Moonshine Tiny / Base EN: MIT License (Useful Sensors)\n" +
                                "• NVIDIA Parakeet 110M / Redux / 0.6B: CC-BY-4.0 / Apache-2.0\n" +
                                "• VarCon dialect table: MIT/BSD-like copyright Kevin Atkinson",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
