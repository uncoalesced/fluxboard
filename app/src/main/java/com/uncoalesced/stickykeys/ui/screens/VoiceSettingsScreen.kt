// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.voice.ChipClass
import com.uncoalesced.stickykeys.keyboardcore.voice.DeviceVoiceProfile
import com.uncoalesced.stickykeys.keyboardcore.voice.HardwareVoiceAssessment
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceBenchmarkResult
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceDownloadProgress
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelManifest
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelSpec
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceQualityPreference
import com.uncoalesced.stickykeys.ui.components.LoadingScreen
import com.uncoalesced.stickykeys.ui.components.brandSliderColors
import com.uncoalesced.stickykeys.ui.components.brandSwitchColors
import java.util.Locale
import kotlin.math.roundToInt

private val VoiceCardShape = RoundedCornerShape(14.dp)
private val CompactButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
private val ParentheticalSuffixRegex = Regex("\\s*\\([^)]*\\)")

internal enum class VoiceModelRoleBadge(
    val label: String,
) {
    ACTIVE("Active"),
    RECOMMENDED("Recommended"),
    INSTALLED("Installed"),
}

internal data class VoiceModelUiRow(
    val id: String,
    val displayTitle: String,
    val tier: ChipClass,
    val isActive: Boolean,
    val isRecommended: Boolean,
    val isInstalled: Boolean,
    val roleBadge: VoiceModelRoleBadge?,
    val sizeMb: Long,
    val ramMb: Int,
    val license: String,
    val hardwareNote: String?,
)

internal data class VoiceModelsUiState(
    val activeModelId: String,
    val isAutoSelected: Boolean,
    val rows: List<VoiceModelUiRow>,
)

internal fun shortVoiceModelTitle(displayName: String): String =
    displayName.replace(ParentheticalSuffixRegex, "").trim().ifBlank { displayName.trim() }

internal fun shortVoiceLicense(license: String): String =
    license.replace(ParentheticalSuffixRegex, "").trim().ifBlank { license.trim() }

internal fun voiceQualityPreferenceForModelId(modelId: String): VoiceQualityPreference? =
    when (modelId) {
        VoiceModelManifest.MODEL_ID_TINY -> VoiceQualityPreference.TINY
        VoiceModelManifest.MODEL_ID_BASE -> VoiceQualityPreference.BASE
        VoiceModelManifest.MODEL_ID_PARAKEET_110M -> VoiceQualityPreference.PARAKEET_110M
        VoiceModelManifest.MODEL_ID_PARAKEET_REDUX -> VoiceQualityPreference.PARAKEET_REDUX
        VoiceModelManifest.MODEL_ID_PARAKEET -> VoiceQualityPreference.PARAKEET
        else -> null
    }

internal fun resolveVoiceModelUiRows(
    models: List<VoiceModelSpec>,
    assessment: HardwareVoiceAssessment,
    installedIds: Set<String>,
    qualityPreference: VoiceQualityPreference,
    modelOverride: String?,
    benchmarkLatency5sMs: Long = 0L,
    benchmarkModelId: String? = null,
    demotedTierModelId: String? = null,
    thermalStatus: Int = 0,
): VoiceModelsUiState {
    val chosenId =
        DeviceVoiceProfile.chooseActiveModelId(
            assessment = assessment,
            preference = qualityPreference,
            manualOverrideModelId = modelOverride,
            demotedTierModelId = demotedTierModelId,
            benchmarkLatency5sMs = benchmarkLatency5sMs,
            thermalStatus = thermalStatus,
            installedModelIds = installedIds,
            benchmarkModelId = benchmarkModelId,
        )
    val modelIds = models.map { it.id }.toSet()
    val activeModelId =
        when {
            !modelOverride.isNullOrBlank() &&
                modelOverride in installedIds &&
                modelOverride in modelIds -> modelOverride
            chosenId in modelIds -> chosenId
            assessment.recommendedModelId in modelIds -> assessment.recommendedModelId
            else -> models.firstOrNull()?.id ?: assessment.recommendedModelId
        }
    val isAutoSelected =
        modelOverride.isNullOrBlank() && qualityPreference == VoiceQualityPreference.AUTO
    val rows =
        models.map { spec ->
            val isInstalled = spec.id in installedIds
            val isActive = spec.id == activeModelId
            val isRecommended = spec.id == assessment.recommendedModelId
            val roleBadge =
                when {
                    isActive && isInstalled -> VoiceModelRoleBadge.ACTIVE
                    isRecommended -> VoiceModelRoleBadge.RECOMMENDED
                    isActive -> VoiceModelRoleBadge.ACTIVE
                    isInstalled -> VoiceModelRoleBadge.INSTALLED
                    else -> null
                }
            val hardwareNote =
                if (spec.tier == ChipClass.CLASS_D) {
                    "Requires 8+ GB flagship SoC (i8mm); auto-demotes if > 500 ms."
                } else {
                    null
                }
            VoiceModelUiRow(
                id = spec.id,
                displayTitle = shortVoiceModelTitle(spec.displayName),
                tier = spec.tier,
                isActive = isActive,
                isRecommended = isRecommended,
                isInstalled = isInstalled,
                roleBadge = roleBadge,
                sizeMb = spec.diskBytes / (1024L * 1024L),
                ramMb = spec.estimatedRuntimeRamMb,
                license = shortVoiceLicense(spec.license),
                hardwareNote = hardwareNote,
            )
        }
    return VoiceModelsUiState(
        activeModelId = activeModelId,
        isAutoSelected = isAutoSelected,
        rows = rows,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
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
    val modelUiState =
        remember(
            loadedManifest.models,
            loadedAssessment,
            installedIds,
            qualityPref,
            modelOverride,
            savedLatencyMs,
            savedBenchmarkModel,
        ) {
            resolveVoiceModelUiRows(
                models = loadedManifest.models,
                assessment = loadedAssessment,
                installedIds = installedIds,
                qualityPreference = qualityPref,
                modelOverride = modelOverride,
                benchmarkLatency5sMs = savedLatencyMs,
                benchmarkModelId = savedBenchmarkModel,
            )
        }
    val activeRow =
        modelUiState.rows.firstOrNull { it.id == modelUiState.activeModelId }

    var profileExpanded by rememberSaveable { mutableStateOf(false) }
    var noticesExpanded by rememberSaveable { mutableStateOf(false) }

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
                Surface(
                    shape = VoiceCardShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            DeviceCapabilityStrip(
                activeModelTitle = activeRow?.displayTitle ?: modelUiState.activeModelId,
                assessment = loadedAssessment,
                savedLatencyMs = savedLatencyMs,
                savedBenchmarkModel = savedBenchmarkModel,
                lastBenchmark = lastBenchmark,
                expanded = profileExpanded,
                onToggle = { profileExpanded = !profileExpanded },
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Offline models",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Auto",
                        fontFamily = FluxMono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = modelUiState.isAutoSelected,
                        onCheckedChange = { enableAuto ->
                            if (enableAuto) {
                                viewModel.setQualityPreference(VoiceQualityPreference.AUTO)
                            } else {
                                val activeId = modelUiState.activeModelId
                                val fallbackInstalled = installedIds.firstOrNull()
                                when {
                                    activeId in installedIds ->
                                        viewModel.setManualOverride(activeId)
                                    fallbackInstalled != null ->
                                        viewModel.setManualOverride(fallbackInstalled)
                                    else -> {
                                        val prefForActive =
                                            voiceQualityPreferenceForModelId(activeId)
                                                ?: VoiceQualityPreference.BASE
                                        viewModel.setQualityPreference(prefForActive)
                                    }
                                }
                            }
                        },
                        colors = brandSwitchColors(),
                    )
                }
            }

            modelUiState.rows.forEach { row ->
                VoiceModelCard(
                    row = row,
                    progress = downloadProgress[row.id],
                    isBenchmarking = isBenchmarking,
                    onDownload = { viewModel.startDownload(row.id) },
                    onCancelDownload = { viewModel.cancelDownload(row.id) },
                    onUse = { viewModel.setManualOverride(row.id) },
                    onTest = { viewModel.runBenchmark(row.id) },
                    onDelete = { viewModel.deleteModel(row.id) },
                )
            }

            DictationSettingsCard(
                wifiOnlyDownloads = wifiOnlyDownloads,
                onWifiOnlyChange = viewModel::setWifiOnlyDownloads,
                autoStopDelayMs = autoStopDelayMs,
                onAutoStopDelayChange = viewModel::setAutoStopDelayMs,
                onDetentTick = { haptics?.performDetentTick() },
                isBenchmarking = isBenchmarking,
                canBenchmark = installedIds.isNotEmpty(),
                onLoadModelFile = { filePicker.launch(arrayOf("*/*")) },
                onRunBenchmark = { viewModel.runBenchmark() },
            )

            NoticesAccordionCard(
                expanded = noticesExpanded,
                onToggle = { noticesExpanded = !noticesExpanded },
            )

            Spacer(modifier = Modifier.height(88.dp))
        }
    }
}

@Composable
private fun DeviceCapabilityStrip(
    activeModelTitle: String,
    assessment: HardwareVoiceAssessment,
    savedLatencyMs: Long,
    savedBenchmarkModel: String?,
    lastBenchmark: VoiceBenchmarkResult?,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val toggleLabel =
        if (expanded) {
            "Collapse device capability details"
        } else {
            "Expand device capability details"
        }
    Surface(
        shape = VoiceCardShape,
        color = StickyKeysTheme.colors.surface,
        contentColor = StickyKeysTheme.colors.onSurface,
        border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onToggle)
                        .semantics { contentDescription = toggleLabel }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = activeModelTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = assessment.initialClass.name,
                    containerColor = StickyKeysTheme.colors.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    borderColor = StickyKeysTheme.colors.outline,
                )
                if (savedLatencyMs > 0L) {
                    Text(
                        text = "$savedLatencyMs ms",
                        fontFamily = FluxMono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Icon(
                    imageVector =
                        if (expanded) {
                            Icons.Default.KeyboardArrowUp
                        } else {
                            Icons.Default.KeyboardArrowDown
                        },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HorizontalDivider(color = StickyKeysTheme.colors.outline)
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CapabilityDetailRow(
                            label = "Hardware",
                            value =
                                "${assessment.ramBracketLabel} RAM, " +
                                    "${assessment.cpuCores} cores, ${assessment.socModel}",
                        )
                        CapabilityDetailRow(
                            label = "ISA",
                            value = assessment.notes,
                        )
                        CapabilityDetailRow(
                            label = "Recommended",
                            value = assessment.recommendedModelId,
                        )
                        if (savedLatencyMs > 0L && savedBenchmarkModel != null) {
                            CapabilityDetailRow(
                                label = "Last 5s test",
                                value = "$savedLatencyMs ms ($savedBenchmarkModel)",
                            )
                        }
                        lastBenchmark?.transcript?.takeIf { it.isNotBlank() }?.let { transcript ->
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Preview: \"$transcript\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CapabilityDetailRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label.uppercase(Locale.US),
            fontFamily = FluxMono,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.04.em,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(92.dp),
        )
        Text(
            text = value,
            fontFamily = FluxMono,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun VoiceModelCard(
    row: VoiceModelUiRow,
    progress: VoiceDownloadProgress?,
    isBenchmarking: Boolean,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onUse: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
) {
    val borderColor =
        if (row.isActive) {
            StickyKeysTheme.colors.primary
        } else {
            StickyKeysTheme.colors.outline
        }
    Surface(
        shape = VoiceCardShape,
        color = StickyKeysTheme.colors.surface,
        contentColor = StickyKeysTheme.colors.onSurface,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = row.displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${row.sizeMb} MB",
                    fontFamily = FluxMono,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
                row.roleBadge?.let { badge ->
                    when (badge) {
                        VoiceModelRoleBadge.ACTIVE ->
                            StatusPill(
                                text = badge.label,
                                containerColor = StickyKeysTheme.colors.primary.copy(alpha = 0.14f),
                                contentColor = StickyKeysTheme.colors.accentText,
                                borderColor = StickyKeysTheme.colors.primary.copy(alpha = 0.45f),
                            )
                        VoiceModelRoleBadge.RECOMMENDED ->
                            StatusPill(
                                text = badge.label,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                borderColor = StickyKeysTheme.colors.outline,
                            )
                        VoiceModelRoleBadge.INSTALLED ->
                            StatusPill(
                                text = badge.label,
                                containerColor = Color.Transparent,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                borderColor = StickyKeysTheme.colors.outline,
                            )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "~${row.ramMb} MB RAM · ${row.license}",
                    fontFamily = FluxMono,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                row.hardwareNote?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = StickyKeysTheme.colors.accentText,
                    )
                }
            }

            if (progress?.isRunning == true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LinearProgressIndicator(
                        progress = { progress.progressPercent / 100f },
                        color = StickyKeysTheme.colors.primary,
                        trackColor = StickyKeysTheme.colors.outline,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onCancelDownload,
                        contentPadding = CompactButtonPadding,
                    ) {
                        Text(
                            text = "Cancel (${progress.progressPercent}%)",
                            fontFamily = FluxMono,
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            } else {
                progress?.errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (!row.isInstalled) {
                    Button(
                        onClick = onDownload,
                        contentPadding = CompactButtonPadding,
                        modifier = Modifier.heightIn(min = 36.dp),
                    ) {
                        Text(text = "Download", maxLines = 1, softWrap = false)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (row.isActive) {
                            FilledTonalButton(
                                onClick = {},
                                enabled = false,
                                contentPadding = CompactButtonPadding,
                                colors =
                                    ButtonDefaults.filledTonalButtonColors(
                                        disabledContainerColor =
                                            StickyKeysTheme.colors.primary.copy(alpha = 0.14f),
                                        disabledContentColor = StickyKeysTheme.colors.accentText,
                                    ),
                                modifier = Modifier.heightIn(min = 36.dp),
                            ) {
                                Text(text = "Active", maxLines = 1, softWrap = false)
                            }
                        } else {
                            OutlinedButton(
                                onClick = onUse,
                                contentPadding = CompactButtonPadding,
                                modifier = Modifier.heightIn(min = 36.dp),
                            ) {
                                Text(text = "Use", maxLines = 1, softWrap = false)
                            }
                        }
                        OutlinedButton(
                            onClick = onTest,
                            enabled = !isBenchmarking,
                            contentPadding = CompactButtonPadding,
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text(text = "Test", maxLines = 1, softWrap = false)
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        TextButton(
                            onClick = onDelete,
                            enabled = !isBenchmarking,
                            contentPadding = CompactButtonPadding,
                            colors =
                                ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text(text = "Delete", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
) {
    Surface(
        shape = StickyKeysTheme.shapes.small,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Text(
            text = text,
            fontFamily = FluxMono,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun DictationSettingsCard(
    wifiOnlyDownloads: Boolean,
    onWifiOnlyChange: (Boolean) -> Unit,
    autoStopDelayMs: Long,
    onAutoStopDelayChange: (Long) -> Unit,
    onDetentTick: () -> Unit,
    isBenchmarking: Boolean,
    canBenchmark: Boolean,
    onLoadModelFile: () -> Unit,
    onRunBenchmark: () -> Unit,
) {
    val delaySteps = 12
    val currentStep = ((autoStopDelayMs - 1000L) / 250L).toInt().coerceIn(0, delaySteps)
    var lastDetentStep by remember { mutableIntStateOf(currentStep) }
    val delayLabel = String.format(Locale.US, "%.2fs", autoStopDelayMs / 1000f)

    Surface(
        shape = VoiceCardShape,
        color = StickyKeysTheme.colors.surface,
        contentColor = StickyKeysTheme.colors.onSurface,
        border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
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
                    onCheckedChange = onWifiOnlyChange,
                    colors = brandSwitchColors(),
                )
            }

            HorizontalDivider(color = StickyKeysTheme.colors.outline)

            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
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
                        fontFamily = FluxMono,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StickyKeysTheme.colors.accentText,
                    )
                }
                Text(
                    text = "Ends dictation and commits after you stop speaking",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = currentStep.toFloat(),
                    onValueChange = { raw ->
                        val step = raw.roundToInt().coerceIn(0, delaySteps)
                        if (step != lastDetentStep) {
                            lastDetentStep = step
                            onDetentTick()
                        }
                        onAutoStopDelayChange(1000L + step * 250L)
                    },
                    valueRange = 0f..delaySteps.toFloat(),
                    steps = delaySteps - 1,
                    colors = brandSliderColors(),
                )
            }

            HorizontalDivider(color = StickyKeysTheme.colors.outline)

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onLoadModelFile,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1.15f).heightIn(min = 44.dp),
                ) {
                    Text(
                        text = stringResource(R.string.voice_settings_load_file),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = onRunBenchmark,
                    enabled = !isBenchmarking && canBenchmark,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.weight(0.85f).heightIn(min = 44.dp),
                ) {
                    Text(
                        text =
                            stringResource(
                                if (isBenchmarking) {
                                    R.string.voice_settings_benchmarking
                                } else {
                                    R.string.voice_settings_run_benchmark
                                },
                            ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun NoticesAccordionCard(
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val toggleLabel =
        if (expanded) {
            "Collapse offline and third-party notices"
        } else {
            "Expand offline and third-party notices"
        }
    Surface(
        shape = VoiceCardShape,
        color = StickyKeysTheme.colors.surface,
        contentColor = StickyKeysTheme.colors.onSurface,
        border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = onToggle)
                        .semantics { contentDescription = toggleLabel }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.voice_settings_notices_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Icon(
                    imageVector =
                        if (expanded) {
                            Icons.Default.KeyboardArrowUp
                        } else {
                            Icons.Default.KeyboardArrowDown
                        },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = StickyKeysTheme.colors.outline)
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
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}
