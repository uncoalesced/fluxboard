// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.BuildConfig
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.data.local.AppPreferences
import com.uncoalesced.stickykeys.data.local.ThemeMode
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.BloomMemoryVault
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.Graphite
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import com.uncoalesced.stickykeys.stickercore.segmentation.OnnxSubjectSegmenter
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationDownloadBridge
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationDownloadProgress
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationManifest
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelSpec
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelStore
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationTier
import com.uncoalesced.stickykeys.stickercore.segmentation.formatModelSizeMb
import com.uncoalesced.stickykeys.ui.components.LoadingScreen
import com.uncoalesced.stickykeys.ui.components.ScreenHeading
import com.uncoalesced.stickykeys.ui.components.SettingsGroup
import com.uncoalesced.stickykeys.ui.components.SettingsNavRow
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

sealed interface AppSettingsUiState {
    data object Loading : AppSettingsUiState

    data object Success : AppSettingsUiState
}

@HiltViewModel
class AppSettingsViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val appPreferences: AppPreferences,
        private val keyboardPreferences: KeyboardPreferences,
        private val segmentationStore: SegmentationModelStore,
        private val segmenter: OnnxSubjectSegmenter,
        private val segmentationDownloadBridge: SegmentationDownloadBridge,
        private val themeManager: ThemeManager,
        private val layoutManager: LayoutManager,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow<AppSettingsUiState>(AppSettingsUiState.Success)
        val uiState: StateFlow<AppSettingsUiState> = _uiState.asStateFlow()

        val developerModeEnabled: StateFlow<Boolean> = keyboardPreferences.developerModeEnabled
        val termuxCliRowEnabled: StateFlow<Boolean> = keyboardPreferences.termuxCliRowEnabled
        val termuxCliRowAllApps: StateFlow<Boolean> = keyboardPreferences.termuxCliRowAllApps
        val devShowDiagnosticsOverlay: StateFlow<Boolean> =
            keyboardPreferences.devShowDiagnosticsOverlay
        val devForceSuggestionsInNoSuggestions: StateFlow<Boolean> =
            keyboardPreferences.devForceSuggestionsInNoSuggestions
        val devLongPressDelayMs: StateFlow<Int> = keyboardPreferences.devLongPressDelayMs

        fun setDeveloperModeEnabled(enabled: Boolean) =
            keyboardPreferences.setDeveloperModeEnabled(enabled)

        fun setTermuxCliRowEnabled(enabled: Boolean) =
            keyboardPreferences.setTermuxCliRowEnabled(enabled)

        fun setTermuxCliRowAllApps(enabled: Boolean) =
            keyboardPreferences.setTermuxCliRowAllApps(enabled)

        fun setDevShowDiagnosticsOverlay(enabled: Boolean) =
            keyboardPreferences.setDevShowDiagnosticsOverlay(enabled)

        fun setDevForceSuggestionsInNoSuggestions(enabled: Boolean) =
            keyboardPreferences.setDevForceSuggestionsInNoSuggestions(enabled)

        fun setDevLongPressDelayMs(delayMs: Int) =
            keyboardPreferences.setDevLongPressDelayMs(delayMs)

        fun inspectBloomVaultFormat(): String =
            BloomMemoryVault.inspectDefaultVaultFormat(context.filesDir)

        val defaultExportFormat = appPreferences.defaultExportFormat

        fun setDefaultExportFormat(format: String) {
            appPreferences.setDefaultExportFormat(format)
        }

        val themeMode = appPreferences.themeMode

        fun setThemeMode(mode: ThemeMode) {
            appPreferences.setThemeMode(mode)
        }

        private val _segmentationManifest = MutableStateFlow<SegmentationManifest?>(null)
        val segmentationManifest: StateFlow<SegmentationManifest?> =
            _segmentationManifest.asStateFlow()

        private val _installedSegmentationIds = MutableStateFlow<Set<String>>(emptySet())
        val installedSegmentationIds: StateFlow<Set<String>> =
            _installedSegmentationIds.asStateFlow()

        private val _selectedCutoutTier = MutableStateFlow(segmentationStore.getSelectedTier())
        val selectedCutoutTier: StateFlow<SegmentationTier> = _selectedCutoutTier.asStateFlow()

        private val _segmentationDownloads =
            MutableStateFlow<Map<String, SegmentationDownloadProgress>>(emptyMap())
        val segmentationDownloads: StateFlow<Map<String, SegmentationDownloadProgress>> =
            _segmentationDownloads.asStateFlow()

        private var downloadObserverJob: Job? = null

        init {
            viewModelScope.launch {
                val loaded =
                    withContext(Dispatchers.IO) {
                        runCatching { segmenter.loadManifest() }.getOrNull()
                    }
                _segmentationManifest.value = loaded
                if (loaded != null) {
                    _installedSegmentationIds.value =
                        withContext(Dispatchers.IO) {
                            segmentationStore.installedModelIds(loaded)
                        }
                    observeSegmentationDownloads(loaded)
                }
            }
        }

        private fun observeSegmentationDownloads(manifest: SegmentationManifest) {
            downloadObserverJob?.cancel()
            val perModelFlows =
                manifest.models.map { segmentationDownloadBridge.observeDownload(it.id) }
            downloadObserverJob =
                viewModelScope.launch {
                    combine(perModelFlows) { arr -> arr.associateBy { it.modelId } }
                        .collect { map ->
                            val previous = _segmentationDownloads.value
                            _segmentationDownloads.value = map
                            val finished =
                                map.values.any { prog ->
                                    val prev = previous[prog.modelId]
                                    prev?.isRunning == true &&
                                        !prog.isRunning &&
                                        prog.progressPercent == 100
                                }
                            if (finished) {
                                _installedSegmentationIds.value =
                                    withContext(Dispatchers.IO) {
                                        segmentationStore.installedModelIds(manifest)
                                    }
                            }
                        }
                }
        }

        fun selectCutoutTier(tier: SegmentationTier) {
            _selectedCutoutTier.value = tier
            segmentationStore.setSelectedTier(tier)
        }

        fun downloadCutoutModel(
            modelId: String,
            allowMetered: Boolean = false,
        ) {
            segmentationDownloadBridge.enqueueDownload(modelId, allowMetered)
        }

        fun cancelCutoutDownload(modelId: String) {
            segmentationDownloadBridge.cancelDownload(modelId)
        }

        fun deleteCutoutModel(modelId: String) {
            val manifest = _segmentationManifest.value ?: return
            viewModelScope.launch {
                withContext(Dispatchers.IO) {
                    segmentationStore.deleteModel(modelId)
                }
                _installedSegmentationIds.value =
                    withContext(Dispatchers.IO) {
                        segmentationStore.installedModelIds(manifest)
                    }
            }
        }

        fun sideloadCutoutModel(
            uri: Uri,
            onResult: (Result<SegmentationModelSpec>) -> Unit,
        ) {
            val manifest = _segmentationManifest.value ?: return
            viewModelScope.launch {
                val result =
                    withContext(Dispatchers.IO) {
                        segmentationStore.installSideloadedModel(
                            manifest = manifest,
                            uri = uri,
                            resolver = context.contentResolver,
                        )
                    }
                if (result.isSuccess) {
                    result.getOrNull()?.let { spec ->
                        _selectedCutoutTier.value = spec.tier
                        segmentationStore.setSelectedTier(spec.tier)
                    }
                    _installedSegmentationIds.value =
                        withContext(Dispatchers.IO) {
                            segmentationStore.installedModelIds(manifest)
                        }
                }
                onResult(result)
            }
        }

        fun resetKeyboardAppearance() {
            viewModelScope.launch {
                themeManager.resetToDefaults()
                layoutManager.resetToDefaults()
            }
        }

        override fun onCleared() {
            downloadObserverJob?.cancel()
            super.onCleared()
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSettingsScreen(
    viewModel: AppSettingsViewModel = hiltViewModel(),
    onNavigateToManageCategories: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    when (state) {
        is AppSettingsUiState.Loading -> LoadingScreen()
        is AppSettingsUiState.Success -> {
            val currentExportFormat by viewModel.defaultExportFormat.collectAsStateWithLifecycle()
            var formatDropdownExpanded by remember { mutableStateOf(false) }

            val exportFormats =
                listOf(
                    "image/webp" to "Animated WebP",
                    "image/gif" to "Standard GIF",
                )
            val currentFormatLabel =
                // Falls back to the shipped default's label, not the other option's: this
                // only fires for a stored value neither entry matches, and naming the
                // format that is not in use would misreport what the next export produces.
                exportFormats.find { it.first == currentExportFormat }?.second ?: "Standard GIF"

            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        // Scrollable: the About section pushed the content past a phone screen,
                        // and a non-scrolling Column clips rather than scrolls -- the same
                        // failure the theme editor had.
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
            ) {
                // Brand header. Reuses the adaptive-icon foreground rather than shipping a
                // second copy of the same artwork: it is already packaged at five densities,
                // it is the transparent mark (so no black box on the light palette), and the
                // 108dp canvas padding just reads as margin at this size.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The launcher icon as the brand kit draws it: the mark on a Graphite tile
                    // with 22% corners. The foreground layer is the mark alone on a 108dp
                    // canvas, so the tile is drawn here rather than shipping a second asset.
                    Image(
                        painter = painterResource(R.drawable.ic_launcher_foreground),
                        contentDescription = null,
                        modifier =
                            Modifier
                                .size(64.dp)
                                .background(Graphite, RoundedCornerShape(22)),
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // The wordmark: lowercase, mono, with the accent square after it.
                            ScreenHeading(text = stringResource(R.string.app_name).lowercase())
                            if (IS_PRERELEASE) {
                                Spacer(modifier = Modifier.width(8.dp))
                                PrereleaseBadge()
                            }
                        }
                        Text(
                            text = BuildConfig.VERSION_NAME,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (IS_PRERELEASE) {
                    // Said once, plainly, where somebody deciding whether to trust this build
                    // will see it. A badge alone says "beta" without saying what follows from
                    // it, and what follows is the part a tester needs: things will break, and
                    // reporting them is the point of their having it.
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = stringResource(R.string.text_beta_notice_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.text_beta_notice_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }

                // App theme. The light palette existed in the design tokens from the start
                // but nothing ever selected it -- the app was hardcoded dark.
                SettingsGroup(
                    title = stringResource(R.string.text_app_theme),
                    icon = ImageVector.vectorResource(R.drawable.ic_theme_mode),
                ) {
                    val currentThemeMode by viewModel.themeMode.collectAsStateWithLifecycle()
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    ) {
                        val options =
                            listOf(
                                ThemeMode.SYSTEM to stringResource(R.string.text_theme_system),
                                ThemeMode.LIGHT to stringResource(R.string.text_theme_light),
                                ThemeMode.DARK to stringResource(R.string.text_theme_dark),
                            )
                        options.forEachIndexed { index, (mode, label) ->
                            SegmentedButton(
                                selected = currentThemeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                shape =
                                    SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = options.size,
                                    ),
                            ) {
                                Text(label)
                            }
                        }
                    }
                }

                SettingsGroup(
                    title = stringResource(R.string.text_stickers_group),
                    icon = ImageVector.vectorResource(R.drawable.ic_nav_stickers),
                ) {
                    SettingsNavRow(
                        title = stringResource(R.string.text_manage_categories),
                        summary =
                            stringResource(
                                R.string.text_add_rename_or_delete_your_sticker_categories,
                            ),
                        onClick = onNavigateToManageCategories,
                    )
                    Text(
                        stringResource(R.string.text_default_export_format),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                    )
                    ExposedDropdownMenuBox(
                        expanded = formatDropdownExpanded,
                        onExpandedChange = { formatDropdownExpanded = !formatDropdownExpanded },
                    ) {
                        OutlinedTextField(
                            value = currentFormatLabel,
                            onValueChange = {},
                            readOnly = true,
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(
                                    expanded = formatDropdownExpanded,
                                )
                            },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(),
                        )
                        ExposedDropdownMenu(
                            expanded = formatDropdownExpanded,
                            onDismissRequest = { formatDropdownExpanded = false },
                        ) {
                            exportFormats.forEach { (format, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        viewModel.setDefaultExportFormat(format)
                                        formatDropdownExpanded = false
                                    },
                                )
                            }
                        }
                    }
                    Text(
                        text = "This format is used when converting videos to stickers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                    )
                    CutoutModelTierSection(viewModel = viewModel)
                }

                // Transfer, which used to be a dock tab and then a screen of its own. The
                // controls are here now, in full, rather than a row that opened them.
                SettingsGroup(
                    title = stringResource(R.string.text_transfer_to_a_new_device),
                    icon = ImageVector.vectorResource(R.drawable.ic_transfer),
                ) {
                    TransferSection()
                }

                // Condensed troubleshooting section moved from the main Keyboard screen.
                val context = LocalContext.current
                var showResetAppearanceDialog by remember { mutableStateOf(false) }
                SettingsGroup(
                    title = stringResource(R.string.settings_group_troubleshooting),
                    icon = Icons.Outlined.Refresh,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = stringResource(R.string.text_reset_keyboard_appearance),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text =
                                    stringResource(
                                        R.string.text_reset_appearance_condensed_summary,
                                    ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = { showResetAppearanceDialog = true }) {
                            Text(stringResource(R.string.text_reset))
                        }
                    }
                }
                val appearanceResetMessage = stringResource(R.string.text_appearance_reset)
                if (showResetAppearanceDialog) {
                    AlertDialog(
                        onDismissRequest = { showResetAppearanceDialog = false },
                        title = {
                            Text(stringResource(R.string.text_reset_keyboard_appearance))
                        },
                        text = {
                            Text(stringResource(R.string.text_reset_appearance_confirm))
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    viewModel.resetKeyboardAppearance()
                                    showResetAppearanceDialog = false
                                    Toast
                                        .makeText(
                                            context,
                                            appearanceResetMessage,
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                },
                            ) {
                                Text(
                                    stringResource(R.string.text_reset),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showResetAppearanceDialog = false }) {
                                Text(stringResource(R.string.text_cancel))
                            }
                        },
                    )
                }

                // About
                //
                // Privacy summary tab, sponsor link, repository, author profile, and third-party
                // notices. The uncoalesced site is not live, so SITE_URL holds the profile until
                // there is a site.
                var showThirdPartyNoticesDialog by remember { mutableStateOf(false) }
                var aboutTabExpanded by remember { mutableStateOf(false) }
                SettingsGroup(
                    title = stringResource(R.string.text_about),
                    icon = Icons.Outlined.Info,
                ) {
                    Surface(
                        shape = StickyKeysTheme.shapes.small,
                        color = StickyKeysTheme.colors.background,
                        border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(role = Role.Button) {
                                            aboutTabExpanded = !aboutTabExpanded
                                        }.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = stringResource(R.string.about_fluxboard_title),
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = stringResource(R.string.about_fluxboard_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Icon(
                                    imageVector =
                                        if (aboutTabExpanded) {
                                            Icons.Rounded.KeyboardArrowUp
                                        } else {
                                            Icons.Rounded.KeyboardArrowDown
                                        },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            AnimatedVisibility(visible = aboutTabExpanded) {
                                Column(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp)
                                            .padding(bottom = 8.dp),
                                ) {
                                    HorizontalDivider(
                                        color = StickyKeysTheme.colors.outline,
                                        modifier = Modifier.padding(bottom = 10.dp),
                                    )
                                    Text(
                                        text =
                                            stringResource(
                                                R.string.about_fluxboard_privacy_body,
                                            ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    HorizontalDivider(
                                        color = StickyKeysTheme.colors.outline,
                                        modifier = Modifier.padding(top = 10.dp),
                                    )
                                    LinkRow(
                                        label = stringResource(R.string.about_sponsor_label),
                                        url = SPONSOR_URL,
                                    )
                                }
                            }
                        }
                    }
                    LinkRow(
                        label = stringResource(R.string.text_source_code),
                        url = REPO_URL,
                    )
                    LinkRow(
                        label = stringResource(R.string.text_uncoalesced),
                        url = SITE_URL,
                    )
                    SettingsNavRow(
                        title = "Third-party notices & credits",
                        summary = "Dictionaries, optional models, and native runtime licenses",
                        onClick = { showThirdPartyNoticesDialog = true },
                    )
                }
                if (showThirdPartyNoticesDialog) {
                    ThirdPartyNoticesDialog(
                        onDismiss = { showThirdPartyNoticesDialog = false },
                    )
                }

                // Developer mode toggle at the bottom of Settings: unlocks Termux CLI keys,
                // engine tuning, and local diagnostics without cluttering the standard UI.
                DeveloperModeSection(viewModel = viewModel)

                Text(
                    text = "${stringResource(R.string.app_name)} ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 88.dp),
                )
            }
        }
    }
}

/**
 * One tappable link row.
 *
 * Launched with a plain try/catch rather than a `resolveActivity` check first: package
 * visibility filtering on Android 11+ makes that return null even when the launch would
 * succeed, so checking is less reliable than trying.
 */
@Composable
private fun LinkRow(
    label: String,
    url: String,
) {
    val context = LocalContext.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(
                url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_open_external),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ThirdPartyNoticesDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Third-party notices & credits",
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text =
                        "Dictionaries & LM (\"FLC2\" / \"FLB2\"):\n" +
                            "- AOSP LatinIME wordlists (Apache-2.0)\n" +
                            "- SCOWL 2020.12.07 + VarCon, cap 70 " +
                            "(MIT-like / PD / Ispell BSD-style)\n" +
                            "- 12Dicts 6.0.2 (Public Domain)\n" +
                            "- CSpell en_US / en_GB / software-terms (MIT)\n" +
                            "- US Census 1990 names (Public Domain)\n" +
                            "- GammaCorpus v2 50k (Apache-2.0)\n" +
                            "- Formal Indian English delta (MIT)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text =
                        "Optional cutout model (Studio):\n" +
                            "- BiRefNet-Lite FP16 512px (MIT)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text =
                        "Native & runtime libraries:\n" +
                            "- TinyASR + Silero VAD (Apache-2.0 / MIT, offline voice)\n" +
                            "- onnxruntime-android v1.23.0 (MIT)\n" +
                            "- Rust :native-core: jni 0.21, libc 0.2 " +
                            "(MIT / Apache-2.0)\n" +
                            "- AbsentMotion (Apache-2.0, GIF89a encoder & UX)\n" +
                            "- gifq (MIT, GIF size estimation reference)\n" +
                            "- ZXing 4.3.0 (Apache-2.0)\n" +
                            "- ImageToolbox patterns (Apache-2.0, T8RIN)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text =
                        "Full notices live in THIRD_PARTY_NOTICES.txt and " +
                            "dictionary-tools/LICENSES.md in the source repository.",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FluxMono,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = "Close",
                    color = StickyKeysTheme.colors.accentText,
                )
            }
        },
    )
}

/** The repository. Real, public, and where the source actually lives. */
private const val REPO_URL = "https://github.com/uncoalesced/fluxboard"

/** GitHub Sponsors page for uncoalesced. */
private const val SPONSOR_URL = "https://github.com/sponsors/uncoalesced"

/**
 * uncoalesced.
 *
 * The author's profile rather than this repository -- the row next to it already points at the
 * repository, and two rows leading to the same page is a link that looks like information and
 * is not. Points here until the site is live; one line to change when it is.
 */
private const val SITE_URL = "https://github.com/uncoalesced"

/**
 * Whether this build is a pre-release, derived from the version rather than declared.
 *
 * A separate flag would be a second thing to remember at release time, and the one that gets
 * forgotten is always the one that makes a stable build announce itself as a beta -- or worse,
 * a beta stay silent. The version string is already the thing that has to be right.
 */
private val IS_PRERELEASE: Boolean =
    BuildConfig.VERSION_NAME.contains("BETA", ignoreCase = true) ||
        BuildConfig.VERSION_NAME.contains("ALPHA", ignoreCase = true) ||
        BuildConfig.VERSION_NAME.contains("RC", ignoreCase = true) ||
        BuildConfig.VERSION_NAME.contains("TESTING", ignoreCase = true)

/** The word itself, next to the app name, in the one colour reserved for saying "not final". */
@Composable
private fun PrereleaseBadge() {
    val label =
        when {
            BuildConfig.VERSION_NAME.contains("TESTING", ignoreCase = true) -> "TESTING"
            BuildConfig.VERSION_NAME.contains("BETA", ignoreCase = true) -> "BETA"
            BuildConfig.VERSION_NAME.contains("ALPHA", ignoreCase = true) -> "ALPHA"
            else -> "PRE-RELEASE"
        }
    Surface(
        color = MaterialTheme.colorScheme.tertiary,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onTertiary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun CutoutModelTierSection(viewModel: AppSettingsViewModel) {
    val context = LocalContext.current
    val manifest by viewModel.segmentationManifest.collectAsStateWithLifecycle()
    val installedIds by viewModel.installedSegmentationIds.collectAsStateWithLifecycle()
    val selectedTier by viewModel.selectedCutoutTier.collectAsStateWithLifecycle()
    val downloads by viewModel.segmentationDownloads.collectAsStateWithLifecycle()
    val sideloadOkTemplate = stringResource(R.string.settings_cutout_sideload_ok)

    val sideloadLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                viewModel.sideloadCutoutModel(uri) { result ->
                    val message =
                        result.fold(
                            onSuccess = { spec -> sideloadOkTemplate.format(spec.displayName) },
                            onFailure = { err -> err.message ?: "Import failed" },
                        )
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            }
        }

    HorizontalDivider(
        color = StickyKeysTheme.colors.outline,
        modifier = Modifier.padding(vertical = 8.dp),
    )
    Text(
        text = stringResource(R.string.settings_cutout_tier_title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 4.dp),
    )
    Text(
        text = stringResource(R.string.settings_cutout_tier_summary),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val studioModels =
            manifest
                ?.models
                ?.filter {
                    it.tier ==
                        com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationTier.STUDIO
                }.orEmpty()
        studioModels.forEach { spec ->
            val installed = spec.id in installedIds
            val progress = downloads[spec.id]
            val isRunning = progress?.isRunning == true
            val error = progress?.errorMessage
            val needsMeteredConfirm = error?.contains("mobile data", ignoreCase = true) == true

            Surface(
                shape = StickyKeysTheme.shapes.small,
                color = StickyKeysTheme.colors.background,
                border =
                    BorderStroke(
                        1.dp,
                        if (installed) {
                            StickyKeysTheme.colors.primary
                        } else {
                            StickyKeysTheme.colors.outline
                        },
                    ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text =
                                    "BiRefNet-Lite FP16 · " +
                                        "${formatModelSizeMb(spec.diskBytes)}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text =
                                    if (installed) {
                                        stringResource(R.string.settings_cutout_installed) +
                                            " · ${spec.license}"
                                    } else {
                                        stringResource(R.string.settings_cutout_not_installed) +
                                            " · ${spec.license}"
                                    },
                                fontFamily = FluxMono,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        when {
                            isRunning ->
                                TextButton(onClick = { viewModel.cancelCutoutDownload(spec.id) }) {
                                    Text(stringResource(R.string.text_cancel))
                                }
                            installed ->
                                TextButton(onClick = { viewModel.deleteCutoutModel(spec.id) }) {
                                    Text(
                                        stringResource(R.string.text_delete),
                                        color = StickyKeysTheme.colors.error,
                                    )
                                }
                            else ->
                                TextButton(
                                    onClick = {
                                        viewModel.downloadCutoutModel(
                                            spec.id,
                                            allowMetered = needsMeteredConfirm,
                                        )
                                    },
                                ) {
                                    Text(
                                        if (needsMeteredConfirm) {
                                            stringResource(R.string.cutout_download_anyway)
                                        } else {
                                            stringResource(R.string.cutout_download)
                                        },
                                        color = StickyKeysTheme.colors.accentText,
                                    )
                                }
                        }
                    }
                    if (isRunning) {
                        LinearProgressIndicator(
                            progress = { (progress?.progressPercent ?: 0) / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = StickyKeysTheme.colors.primary,
                        )
                    } else if (error != null) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = StickyKeysTheme.colors.error,
                        )
                    }
                }
            }
        }
    }

    OutlinedButton(
        onClick = { sideloadLauncher.launch(arrayOf("*/*")) },
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp),
    ) {
        Text(stringResource(R.string.settings_cutout_sideload))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeveloperModeSection(viewModel: AppSettingsViewModel) {
    val devEnabled by viewModel.developerModeEnabled.collectAsStateWithLifecycle()
    val termuxRow by viewModel.termuxCliRowEnabled.collectAsStateWithLifecycle()
    val termuxAllApps by viewModel.termuxCliRowAllApps.collectAsStateWithLifecycle()
    val diagnosticsOverlay by viewModel.devShowDiagnosticsOverlay.collectAsStateWithLifecycle()
    val forceSuggestions by
        viewModel.devForceSuggestionsInNoSuggestions.collectAsStateWithLifecycle()
    val longPressMs by viewModel.devLongPressDelayMs.collectAsStateWithLifecycle()
    val vaultFormat = remember(devEnabled) { viewModel.inspectBloomVaultFormat() }

    SettingsGroup(
        title = "Developer mode",
        icon = Icons.Outlined.Build,
    ) {
        DeveloperToggleRow(
            title = "Developer mode",
            summary = "Expose Termux CLI keys, engine tuning, and local diagnostics",
            checked = devEnabled,
            onCheckedChange = viewModel::setDeveloperModeEnabled,
        )

        AnimatedVisibility(visible = devEnabled) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(
                    color = StickyKeysTheme.colors.outline,
                    modifier = Modifier.padding(vertical = 6.dp),
                )

                DeveloperToggleRow(
                    title = "Termux CLI key row",
                    summary =
                        "Show ESC, TAB, CTRL, ALT, arrows, and CLI symbols in Termux (com.termux)",
                    checked = termuxRow,
                    onCheckedChange = viewModel::setTermuxCliRowEnabled,
                )

                DeveloperToggleRow(
                    title = "Show CLI row in all apps",
                    summary = "Keep the CLI key row visible in SSH clients and code editors too",
                    checked = termuxAllApps,
                    enabled = termuxRow,
                    onCheckedChange = viewModel::setTermuxCliRowAllApps,
                )

                DeveloperToggleRow(
                    title = "Live IME diagnostics strip",
                    summary = "Show active package, field kind, and Bloom vault status above keys",
                    checked = diagnosticsOverlay,
                    onCheckedChange = viewModel::setDevShowDiagnosticsOverlay,
                )

                DeveloperToggleRow(
                    title = "Override NO_SUGGESTIONS fields",
                    summary =
                        "Offer predictions in fields that suppress them (never passwords/incognito)",
                    checked = forceSuggestions,
                    onCheckedChange = viewModel::setDevForceSuggestionsInNoSuggestions,
                )

                HorizontalDivider(
                    color = StickyKeysTheme.colors.outline,
                    modifier = Modifier.padding(vertical = 6.dp),
                )

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Long-press delay",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = "Fine-tune symbol and alternate key hold threshold",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "$longPressMs ms",
                        fontFamily = FluxMono,
                        fontSize = 12.sp,
                        color = StickyKeysTheme.colors.accentText,
                    )
                }

                val minDelay = KeyboardPreferences.MIN_DEV_LONG_PRESS_DELAY_MS.toFloat()
                val maxDelay = KeyboardPreferences.MAX_DEV_LONG_PRESS_DELAY_MS.toFloat()
                Slider(
                    value = longPressMs.toFloat(),
                    onValueChange = { raw ->
                        val snapped = ((raw / 25f).toInt() * 25)
                        viewModel.setDevLongPressDelayMs(snapped)
                    },
                    valueRange = minDelay..maxDelay,
                    colors =
                        SliderDefaults.colors(
                            thumbColor = StickyKeysTheme.colors.primary,
                            activeTrackColor = StickyKeysTheme.colors.primary,
                            inactiveTrackColor = StickyKeysTheme.colors.outline,
                        ),
                    track = { sliderState ->
                        val span =
                            sliderState.valueRange.endInclusive - sliderState.valueRange.start
                        val fraction =
                            ((sliderState.value - sliderState.valueRange.start) / span)
                                .coerceIn(0f, 1f)
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .background(
                                        StickyKeysTheme.colors.outline,
                                        RoundedCornerShape(2.dp),
                                    ),
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth(fraction)
                                        .height(4.dp)
                                        .background(
                                            StickyKeysTheme.colors.primary,
                                            RoundedCornerShape(2.dp),
                                        ),
                            )
                        }
                    },
                )

                Surface(
                    shape = StickyKeysTheme.shapes.small,
                    color = StickyKeysTheme.colors.background,
                    border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "LOCAL DIAGNOSTICS",
                            fontFamily = FluxMono,
                            fontSize = 11.sp,
                            color = StickyKeysTheme.colors.accentText,
                        )
                        Text(
                            text = "Bloom vault: $vaultFormat",
                            fontFamily = FluxMono,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text =
                                "Build: ${BuildConfig.VERSION_NAME} " +
                                    "(${BuildConfig.VERSION_CODE}) · API ${Build.VERSION.SDK_INT}",
                            fontFamily = FluxMono,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "ABIs: ${Build.SUPPORTED_ABIS.joinToString(", ")}",
                            fontFamily = FluxMono,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeveloperToggleRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, role = Role.Switch) {
                    onCheckedChange(!checked)
                }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color =
                    if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}
