// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.data.local.ClipboardAutoClearDuration
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.OneHandedMode
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.TypingStatsSnapshot
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.ui.components.DefaultKeyboardPrompt
import com.uncoalesced.stickykeys.ui.components.KeyboardSetupCard
import com.uncoalesced.stickykeys.ui.components.LoadingScreen
import com.uncoalesced.stickykeys.ui.components.MiniKeyboardPreviewCard
import com.uncoalesced.stickykeys.ui.components.MiniLayoutPreviewCard
import com.uncoalesced.stickykeys.ui.components.ScreenHeading
import com.uncoalesced.stickykeys.ui.components.SettingsGroup
import com.uncoalesced.stickykeys.ui.components.brandSliderColors
import com.uncoalesced.stickykeys.ui.components.brandSwitchColors
import java.text.NumberFormat

private fun matchesQuery(
    query: String,
    vararg labels: String,
): Boolean = query.isBlank() || labels.any { it.contains(query, ignoreCase = true) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyboardSettingsScreen(
    viewModel: KeyboardSettingsViewModel = hiltViewModel(),
    onNavigateToThemeEditor: () -> Unit = {},
    onNavigateToLayoutEditor: () -> Unit = {},
    onNavigateToVoiceSettings: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    when (state) {
        is KeyboardSettingsUiState.Loading -> LoadingScreen()
        is KeyboardSettingsUiState.Success -> {
            var stats by remember { mutableStateOf(viewModel.statsSnapshot()) }

            // Re-read whenever the screen resumes, not only when it is first composed.
            val statsLifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(statsLifecycleOwner) {
                val observer =
                    LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            stats = viewModel.statsSnapshot()
                        }
                    }
                statsLifecycleOwner.lifecycle.addObserver(observer)
                onDispose { statsLifecycleOwner.lifecycle.removeObserver(observer) }
            }

            var showClearClipboardDialog by remember { mutableStateOf(false) }
            var showClearLearnedDataDialog by remember { mutableStateOf(false) }
            var searchQuery by rememberSaveable { mutableStateOf("") }
            val context = LocalContext.current

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
            ) {
                item(key = "heading") {
                    ScreenHeading(
                        text = "Keyboard",
                        modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                    )
                }

                item(key = "setup") {
                    KeyboardSetupSection(
                        viewModel = viewModel,
                        onNavigateToVoiceSettings = onNavigateToVoiceSettings,
                    )
                }

                item(key = "typing_stats") {
                    YourTypingSection(
                        stats = stats,
                        onClearStats = {
                            viewModel.clearStats()
                            stats = viewModel.statsSnapshot()
                        },
                    )
                }

                item(key = "search") {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search settings") },
                        leadingIcon = {
                            Icon(imageVector = Icons.Outlined.Search, contentDescription = null)
                        },
                        singleLine = true,
                        shape = StickyKeysTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                    )
                }

                item(key = "default_prompt") {
                    DefaultKeyboardPrompt(viewModel.appPreferences)
                }

                item(key = "typing") {
                    TypingSection(
                        viewModel = viewModel,
                        searchQuery = searchQuery,
                        onNavigateToVoiceSettings = onNavigateToVoiceSettings,
                    )
                }

                item(key = "size_feel") {
                    SizeAndFeelSection(
                        viewModel = viewModel,
                        searchQuery = searchQuery,
                    )
                }

                item(key = "appearance") {
                    AppearanceSection(
                        viewModel = viewModel,
                        searchQuery = searchQuery,
                        onNavigateToThemeEditor = onNavigateToThemeEditor,
                        onNavigateToLayoutEditor = onNavigateToLayoutEditor,
                    )
                }

                item(key = "privacy") {
                    PrivacySection(
                        viewModel = viewModel,
                        searchQuery = searchQuery,
                        onShowClearClipboard = { showClearClipboardDialog = true },
                        onShowClearLearnedData = { showClearLearnedDataDialog = true },
                    )
                }

                if (viewModel.usageLoggingEnabled) {
                    item(key = "diagnostics") {
                        DiagnosticsSection(viewModel = viewModel)
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(88.dp))
                }
            }

            if (showClearLearnedDataDialog) {
                val learnedDataClearedMessage =
                    stringResource(R.string.settings_learned_data_cleared)
                AlertDialog(
                    onDismissRequest = { showClearLearnedDataDialog = false },
                    title = {
                        Text(stringResource(R.string.settings_clear_learned_data_title))
                    },
                    text = {
                        Text(stringResource(R.string.settings_clear_learned_data_message))
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.clearLearnedData()
                                showClearLearnedDataDialog = false
                                Toast
                                    .makeText(
                                        context,
                                        learnedDataClearedMessage,
                                        Toast.LENGTH_SHORT,
                                    ).show()
                            },
                        ) {
                            Text(
                                stringResource(R.string.text_clear),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showClearLearnedDataDialog = false }) {
                            Text(stringResource(R.string.text_cancel))
                        }
                    },
                )
            }

            if (showClearClipboardDialog) {
                AlertDialog(
                    onDismissRequest = { showClearClipboardDialog = false },
                    title = { Text(stringResource(R.string.text_clear_clipboard_history)) },
                    text = { Text(stringResource(R.string.text_clear_clipboard_confirm)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                viewModel.clearClipboardHistory()
                                showClearClipboardDialog = false
                            },
                        ) {
                            Text(
                                stringResource(R.string.text_clear),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showClearClipboardDialog = false }) {
                            Text(stringResource(R.string.text_cancel))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun KeyboardSetupSection(
    viewModel: KeyboardSettingsViewModel,
    onNavigateToVoiceSettings: () -> Unit,
) {
    val voiceOnboardingDone by viewModel.voiceOnboardingDone.collectAsStateWithLifecycle()
    val englishVariantOverride by viewModel.englishVariantOverride.collectAsStateWithLifecycle()
    KeyboardSetupCard(
        showVoiceSetup = !voiceOnboardingDone,
        onEnableVoiceTyping = {
            viewModel.setVoiceOnboardingDone(true)
            onNavigateToVoiceSettings()
        },
        onSkipVoiceTyping = {
            viewModel.setVoiceOnboardingDone(true)
        },
        englishVariantOverride = englishVariantOverride,
        onSelectEnglishVariant = { viewModel.setEnglishVariantOverride(it) },
    )
}

@Composable
private fun YourTypingSection(
    stats: TypingStatsSnapshot,
    onClearStats: () -> Unit,
) {
    SettingsGroup(
        title = stringResource(R.string.settings_group_your_typing),
        icon = ImageVector.vectorResource(R.drawable.ic_stats),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        ) {
            StatFigure(
                label = "Keys typed",
                value = stats.keystrokes,
                modifier = Modifier.weight(1f),
            )
            StatFigure(
                label = "Words typed",
                value = stats.words,
                modifier = Modifier.weight(1f),
            )
        }
        StatRow(
            "Speed",
            stats.wordsPerMinute?.let { "$it words a minute" }
                ?: "Not enough typing yet",
        )
        StatRow("Time spent typing", "${stats.activeMs / 60_000} min")
        StatRow(
            "Typed without deleting",
            stats.cleanKeystrokePercent?.let { "$it%" } ?: "-",
        )
        StatRow(
            "Glide vs. tap",
            stats.glidePercent?.let { "$it% glide · ${100 - it}% tap" } ?: "-",
        )
        StatRow(
            "Autocorrect kept",
            stats.correctionsKeptPercent?.let { "$it%" } ?: "-",
        )
        Text(
            "Last 7 days",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
        WeekBars(stats.keystrokesByDay)
        OutlinedButton(
            onClick = onClearStats,
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            Text("Reset stats")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypingSection(
    viewModel: KeyboardSettingsViewModel,
    searchQuery: String,
    onNavigateToVoiceSettings: () -> Unit,
) {
    val labelAutoCap = stringResource(R.string.text_auto_capitalization)
    val labelAutoCorrect = stringResource(R.string.text_auto_correction)
    val labelGlideTyping = stringResource(R.string.text_glide_typing)
    val summaryGlideTyping = stringResource(R.string.text_glide_typing_summary)
    val labelBloomTypeLearning = stringResource(R.string.settings_bloom_learning_title)
    val summaryBloomTypeLearning = stringResource(R.string.settings_bloom_learning_summary)
    val labelPersonalizedLearning =
        stringResource(R.string.settings_personalized_learning_title)
    val summaryPersonalizedLearning =
        stringResource(R.string.settings_personalized_learning_summary)
    val labelSuggestEmojis =
        stringResource(R.string.settings_suggest_emojis_title)
    val summarySuggestEmojis =
        stringResource(R.string.settings_suggest_emojis_summary)
    val labelDoubleSpace = stringResource(R.string.text_double_space_period)
    val summaryDoubleSpace = stringResource(R.string.text_double_space_period_summary)
    val labelEnglishVariant = stringResource(R.string.text_english_variant)
    val labelEnglishVariantAuto = stringResource(R.string.text_english_variant_auto)
    val labelVoiceTyping = stringResource(R.string.text_voice_typing)
    val summaryVoiceTyping = stringResource(R.string.text_voice_typing_summary)

    if (
        !matchesQuery(
            searchQuery,
            labelAutoCap,
            labelAutoCorrect,
            labelGlideTyping,
            labelDoubleSpace,
            labelPersonalizedLearning,
            labelSuggestEmojis,
            labelEnglishVariant,
            labelVoiceTyping,
            summaryVoiceTyping,
        )
    ) {
        return
    }

    val autoCap by viewModel.autoCapitalizeEnabled.collectAsStateWithLifecycle()
    val autoCorrect by viewModel.autoCorrectEnabled.collectAsStateWithLifecycle()
    val doubleSpacePeriod by viewModel.doubleSpacePeriod.collectAsStateWithLifecycle()
    val glideTyping by viewModel.glideTyping.collectAsStateWithLifecycle()
    val bloomTypeLearning by viewModel.bloomTypeLearning.collectAsStateWithLifecycle()
    val personalizedLearning by viewModel.personalizedLearning.collectAsStateWithLifecycle()
    val suggestEmojis by viewModel.suggestEmojis.collectAsStateWithLifecycle()
    val englishVariantOverride by viewModel.englishVariantOverride.collectAsStateWithLifecycle()
    val keyboardIcon = ImageVector.vectorResource(R.drawable.ic_nav_keyboard)

    SettingsGroup(
        title = stringResource(R.string.settings_group_typing),
        icon = keyboardIcon,
    ) {
        if (matchesQuery(searchQuery, labelEnglishVariant)) {
            var variantExpanded by remember { mutableStateOf(false) }
            val selectedVariantLabel =
                EnglishVariant.fromTag(englishVariantOverride)?.displayName
                    ?: labelEnglishVariantAuto
            Text(
                labelEnglishVariant,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
            )
            ExposedDropdownMenuBox(
                expanded = variantExpanded,
                onExpandedChange = { variantExpanded = !variantExpanded },
            ) {
                OutlinedTextField(
                    value = selectedVariantLabel,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(
                            expanded = variantExpanded,
                        )
                    },
                    modifier = Modifier.fillMaxWidth().menuAnchor(),
                )
                ExposedDropdownMenu(
                    expanded = variantExpanded,
                    onDismissRequest = { variantExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(labelEnglishVariantAuto) },
                        onClick = {
                            viewModel.setEnglishVariantOverride(
                                EnglishVariant.OVERRIDE_AUTO,
                            )
                            variantExpanded = false
                        },
                    )
                    EnglishVariant.entries.forEach { variant ->
                        DropdownMenuItem(
                            text = { Text(variant.displayName) },
                            onClick = {
                                viewModel.setEnglishVariantOverride(variant.tag)
                                variantExpanded = false
                            },
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
        if (matchesQuery(searchQuery, labelAutoCap)) {
            SettingsSwitchRow(
                title = labelAutoCap,
                checked = autoCap,
                onCheckedChange = { viewModel.setAutoCapitalize(it) },
            )
        }
        if (matchesQuery(searchQuery, labelAutoCorrect)) {
            SettingsSwitchRow(
                title = labelAutoCorrect,
                checked = autoCorrect,
                onCheckedChange = { viewModel.setAutoCorrect(it) },
            )
        }
        if (matchesQuery(searchQuery, labelGlideTyping, summaryGlideTyping)) {
            SettingsSwitchRow(
                title = labelGlideTyping,
                summary = summaryGlideTyping,
                checked = glideTyping,
                onCheckedChange = { viewModel.setGlideTyping(it) },
            )
        }
        if (glideTyping &&
            matchesQuery(searchQuery, labelBloomTypeLearning, summaryBloomTypeLearning)
        ) {
            SettingsSwitchRow(
                title = labelBloomTypeLearning,
                summary = summaryBloomTypeLearning,
                checked = bloomTypeLearning,
                onCheckedChange = { viewModel.setBloomTypeLearning(it) },
            )
        }
        if (matchesQuery(searchQuery, labelPersonalizedLearning, summaryPersonalizedLearning)) {
            SettingsSwitchRow(
                title = labelPersonalizedLearning,
                summary = summaryPersonalizedLearning,
                checked = personalizedLearning,
                onCheckedChange = { viewModel.setPersonalizedLearning(it) },
            )
        }
        if (matchesQuery(searchQuery, labelSuggestEmojis, summarySuggestEmojis)) {
            SettingsSwitchRow(
                title = labelSuggestEmojis,
                summary = summarySuggestEmojis,
                checked = suggestEmojis,
                onCheckedChange = { viewModel.setSuggestEmojis(it) },
            )
        }
        if (matchesQuery(searchQuery, labelDoubleSpace, summaryDoubleSpace)) {
            SettingsSwitchRow(
                title = labelDoubleSpace,
                summary = summaryDoubleSpace,
                checked = doubleSpacePeriod,
                onCheckedChange = { viewModel.setDoubleSpacePeriod(it) },
            )
        }
        if (matchesQuery(searchQuery, labelVoiceTyping, summaryVoiceTyping)) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onNavigateToVoiceSettings)
                        .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = labelVoiceTyping,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = summaryVoiceTyping,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onNavigateToVoiceSettings) {
                    Text("Manage")
                }
            }
        }
    }
}

@Composable
private fun SizeAndFeelSection(
    viewModel: KeyboardSettingsViewModel,
    searchQuery: String,
) {
    val labelHeight = stringResource(R.string.text_keyboard_height)
    val summaryHeight = stringResource(R.string.text_keyboard_height_summary)
    val labelKeySize = stringResource(R.string.text_key_size)
    val summaryKeySize = stringResource(R.string.text_key_size_summary)
    val labelVibration = stringResource(R.string.text_vibration_feedback)
    val labelVibrationStrength = stringResource(R.string.text_vibration_strength)
    val labelBottomPadding = stringResource(R.string.text_keyboard_bottom_padding)
    val summaryBottomPadding = stringResource(R.string.text_keyboard_bottom_padding_summary)

    if (!matchesQuery(searchQuery, labelHeight, labelKeySize, labelVibration, labelBottomPadding)) {
        return
    }

    val tuneIcon = ImageVector.vectorResource(R.drawable.ic_tune)

    SettingsGroup(
        title = stringResource(R.string.settings_group_size_and_feel),
        icon = tuneIcon,
    ) {
        if (matchesQuery(searchQuery, labelHeight, summaryHeight)) {
            val keyboardHeight by viewModel.keyboardHeightPercent.collectAsStateWithLifecycle()
            SettingsSliderRow(
                title = labelHeight,
                summary = summaryHeight,
                valueLabel = "$keyboardHeight%",
                value = keyboardHeight.toFloat(),
                onValueChange = { viewModel.setKeyboardHeightPercent(it.toInt()) },
                valueRange =
                    percentRange(
                        KeyboardPreferences.MIN_KEYBOARD_HEIGHT_PERCENT,
                        KeyboardPreferences.MAX_KEYBOARD_HEIGHT_PERCENT,
                    ),
                steps =
                    (
                        KeyboardPreferences.MAX_KEYBOARD_HEIGHT_PERCENT -
                            KeyboardPreferences.MIN_KEYBOARD_HEIGHT_PERCENT
                    ) / 5 - 1,
            )
        }
        if (matchesQuery(searchQuery, labelKeySize, summaryKeySize)) {
            val keySizePercent by viewModel.keySizePercent.collectAsStateWithLifecycle()
            SettingsSliderRow(
                title = labelKeySize,
                summary = summaryKeySize,
                valueLabel = "$keySizePercent%",
                value = keySizePercent.toFloat(),
                onValueChange = { viewModel.setKeySizePercent(it.toInt()) },
                valueRange =
                    percentRange(
                        KeyboardPreferences.MIN_KEY_SIZE_PERCENT,
                        KeyboardPreferences.MAX_KEY_SIZE_PERCENT,
                    ),
                steps =
                    (
                        KeyboardPreferences.MAX_KEY_SIZE_PERCENT -
                            KeyboardPreferences.MIN_KEY_SIZE_PERCENT
                    ) / 5 - 1,
            )
        }
        if (matchesQuery(searchQuery, labelBottomPadding, summaryBottomPadding)) {
            val keyboardBottomPadding by
                viewModel.keyboardBottomPaddingDp.collectAsStateWithLifecycle()
            SettingsSliderRow(
                title = labelBottomPadding,
                summary = summaryBottomPadding,
                valueLabel = "${keyboardBottomPadding}dp",
                value = keyboardBottomPadding.toFloat(),
                onValueChange = { viewModel.setKeyboardBottomPaddingDp(it.toInt()) },
                valueRange = percentRange(0, KeyboardPreferences.MAX_BOTTOM_PADDING_DP),
                steps = KeyboardPreferences.MAX_BOTTOM_PADDING_DP / 2 - 1,
            )
        }
        if (matchesQuery(searchQuery, labelHeight, labelBottomPadding)) {
            TextButton(
                onClick = {
                    viewModel.setKeyboardHeightPercent(
                        KeyboardPreferences.DEFAULT_KEYBOARD_HEIGHT_PERCENT,
                    )
                    viewModel.setKeyboardBottomPaddingDp(
                        KeyboardPreferences.DEFAULT_BOTTOM_PADDING_DP,
                    )
                },
            ) {
                Text(stringResource(R.string.text_reset_to_default))
            }
        }
        if (matchesQuery(searchQuery, labelVibration)) {
            val hapticsEnabled by viewModel.hapticsEnabled.collectAsStateWithLifecycle()
            SettingsSwitchRow(
                title = labelVibration,
                checked = hapticsEnabled,
                onCheckedChange = { viewModel.setHapticsEnabled(it) },
            )
            if (hapticsEnabled) {
                val hapticsIntensity by viewModel.hapticsIntensity.collectAsStateWithLifecycle()
                SettingsSliderRow(
                    title = labelVibrationStrength,
                    valueLabel = "$hapticsIntensity%",
                    value = hapticsIntensity.toFloat(),
                    onValueChange = { viewModel.setHapticsIntensity(it.toInt()) },
                    valueRange = 0f..100f,
                    steps = 99,
                )
            }
        }
        if (matchesQuery(searchQuery, "One-handed mode", "left", "right")) {
            val oneHandedMode by viewModel.oneHandedMode.collectAsStateWithLifecycle()
            Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Text("One-handed mode", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Dock the keyboard to one side for easier thumb reach.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OneHandedMode.entries.forEach { mode ->
                        val label =
                            when (mode) {
                                OneHandedMode.OFF -> "Off"
                                OneHandedMode.LEFT -> "Left"
                                OneHandedMode.RIGHT -> "Right"
                            }
                        if (oneHandedMode == mode) {
                            Button(
                                onClick = { viewModel.setOneHandedMode(mode) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(label)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { viewModel.setOneHandedMode(mode) },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(label)
                            }
                        }
                    }
                }
            }
        }
        if (matchesQuery(searchQuery, "Volume controls", "left", "media")) {
            val volumeControlsOnLeft by viewModel.volumeControlsOnLeft.collectAsStateWithLifecycle()
            SettingsSwitchRow(
                title = "Volume controls on left",
                summary =
                    "Place the media volume capsule on the left so system volume overlays " +
                        "do not cover it.",
                checked = volumeControlsOnLeft,
                onCheckedChange = { viewModel.setVolumeControlsOnLeft(it) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceSection(
    viewModel: KeyboardSettingsViewModel,
    searchQuery: String,
    onNavigateToThemeEditor: () -> Unit,
    onNavigateToLayoutEditor: () -> Unit,
) {
    val labelTheme = stringResource(R.string.text_theme)
    val labelLayout = stringResource(R.string.text_layout)
    val labelNumberRow = stringResource(R.string.text_number_row)
    val summaryNumberRow = stringResource(R.string.text_number_row_summary)
    val labelKeyHints = stringResource(R.string.text_key_hints)
    val summaryKeyHints = stringResource(R.string.text_key_hints_summary)

    if (!matchesQuery(searchQuery, labelTheme, labelLayout, labelNumberRow, labelKeyHints)) {
        return
    }

    val themeIcon = ImageVector.vectorResource(R.drawable.ic_theme_mode)

    SettingsGroup(
        title = stringResource(R.string.text_appearance),
        icon = themeIcon,
    ) {
        val haptics = LocalHapticsManager.current
        val activeThemeId by viewModel.activeThemeId.collectAsStateWithLifecycle()
        val availableThemes by
            viewModel.themeManager.availableThemes.collectAsStateWithLifecycle()
        val currentTheme =
            availableThemes.find { it.id == activeThemeId }
                ?: availableThemes.firstOrNull()

        if (matchesQuery(searchQuery, labelTheme)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    labelTheme,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        haptics?.performKeyPressHaptic()
                        viewModel.onCustomizerOpened()
                        onNavigateToThemeEditor()
                    },
                ) {
                    Text(stringResource(R.string.text_customize_theme))
                }
            }
            if (currentTheme != null) {
                MiniKeyboardPreviewCard(
                    theme = currentTheme,
                    isSelected = true,
                    onSelect = {
                        viewModel.onCustomizerOpened()
                        onNavigateToThemeEditor()
                    },
                    previewHeight = 104.dp,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                )
            }
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(
                    items = availableThemes.take(12),
                    key = { it.id },
                ) { theme ->
                    MiniKeyboardPreviewCard(
                        theme = theme,
                        isSelected = theme.id == activeThemeId,
                        onSelect = { viewModel.setActiveTheme(theme.id) },
                        previewHeight = 56.dp,
                        compact = true,
                        modifier = Modifier.width(126.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val customCount = availableThemes.count { !it.id.startsWith("preset_") }
                val presetCount = availableThemes.size - customCount
                val browseLabel =
                    if (customCount > 0) {
                        "Browse $presetCount Themes + $customCount Custom"
                    } else {
                        "Browse All $presetCount Themes"
                    }
                OutlinedButton(
                    onClick = {
                        haptics?.performKeyPressHaptic()
                        viewModel.onCustomizerOpened()
                        onNavigateToThemeEditor()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = browseLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        if (matchesQuery(searchQuery, labelLayout)) {
            val activeLayoutId by viewModel.activeLayoutId.collectAsStateWithLifecycle()
            val availableLayouts by
                viewModel.layoutManager.availableLayouts.collectAsStateWithLifecycle()
            val currentLayout =
                availableLayouts.find { it.id == activeLayoutId }
                    ?: availableLayouts.find { it.id == LayoutManager.DEFAULT_LAYOUT_ID }
                    ?: remember { LayoutManager.buildDefaultLayout() }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    labelLayout,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    haptics?.performKeyPressHaptic()
                    viewModel.onCustomizerOpened()
                    onNavigateToLayoutEditor()
                }) {
                    Text(stringResource(R.string.text_customize_layout))
                }
            }
            MiniLayoutPreviewCard(
                layout = currentLayout,
                theme = currentTheme,
                isSelected = true,
                onSelect = {
                    viewModel.onCustomizerOpened()
                    onNavigateToLayoutEditor()
                },
                previewHeight = 96.dp,
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            )
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(
                    items = availableLayouts,
                    key = { it.id },
                ) { layout ->
                    MiniLayoutPreviewCard(
                        layout = layout,
                        theme = currentTheme,
                        isSelected = layout.id == currentLayout.id,
                        onSelect = { viewModel.setActiveLayout(layout.id) },
                        previewHeight = 64.dp,
                        compact = true,
                        modifier = Modifier.width(168.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (matchesQuery(searchQuery, labelNumberRow, summaryNumberRow)) {
            val showNumberRow by viewModel.showNumberRow.collectAsStateWithLifecycle()
            SettingsSwitchRow(
                title = labelNumberRow,
                summary = summaryNumberRow,
                checked = showNumberRow,
                onCheckedChange = { viewModel.setShowNumberRow(it) },
            )
        }
        if (matchesQuery(searchQuery, "Arrow keys", "navigation", "cursor")) {
            val showArrowRow by viewModel.showArrowRow.collectAsStateWithLifecycle()
            SettingsSwitchRow(
                title = "Arrow keys",
                summary = "Show a compact cursor navigation row at the bottom of the keyboard.",
                checked = showArrowRow,
                onCheckedChange = { viewModel.setShowArrowRow(it) },
            )
        }
        if (matchesQuery(searchQuery, labelKeyHints, summaryKeyHints)) {
            val showKeyHints by viewModel.showKeyHints.collectAsStateWithLifecycle()
            SettingsSwitchRow(
                title = labelKeyHints,
                summary = summaryKeyHints,
                checked = showKeyHints,
                onCheckedChange = { viewModel.setShowKeyHints(it) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrivacySection(
    viewModel: KeyboardSettingsViewModel,
    searchQuery: String,
    onShowClearClipboard: () -> Unit,
    onShowClearLearnedData: () -> Unit,
) {
    val labelPrivateMode = stringResource(R.string.text_private_mode)
    val summaryPrivateMode = stringResource(R.string.text_private_mode_summary)
    val labelClearClipboard = stringResource(R.string.text_clear_clipboard_history)
    val labelClearLearnedData = stringResource(R.string.settings_clear_learned_data)
    val labelClipboardOptions = stringResource(R.string.settings_clipboard_options_title)
    val labelClipboardAutoClear = stringResource(R.string.settings_clipboard_auto_clear_label)

    if (
        !matchesQuery(
            searchQuery,
            labelPrivateMode,
            labelClearClipboard,
            labelClearLearnedData,
            labelClipboardOptions,
            labelClipboardAutoClear,
            "clipboard",
            "clear",
            "history",
        )
    ) {
        return
    }

    val privateMode by viewModel.privateMode.collectAsStateWithLifecycle()
    val clipboardAutoClear by viewModel.clipboardAutoClear.collectAsStateWithLifecycle()
    var autoClearExpanded by remember { mutableStateOf(false) }

    val autoClearLabels =
        mapOf(
            ClipboardAutoClearDuration.THIRTY_MINUTES to
                stringResource(R.string.clipboard_clear_30m),
            ClipboardAutoClearDuration.ONE_HOUR to stringResource(R.string.clipboard_clear_1h),
            ClipboardAutoClearDuration.THREE_HOURS to stringResource(R.string.clipboard_clear_3h),
            ClipboardAutoClearDuration.SIX_HOURS to stringResource(R.string.clipboard_clear_6h),
            ClipboardAutoClearDuration.TWELVE_HOURS to stringResource(R.string.clipboard_clear_12h),
            ClipboardAutoClearDuration.ONE_DAY to stringResource(R.string.clipboard_clear_1d),
            ClipboardAutoClearDuration.THREE_DAYS to stringResource(R.string.clipboard_clear_3d),
            ClipboardAutoClearDuration.SIX_DAYS to stringResource(R.string.clipboard_clear_6d),
            ClipboardAutoClearDuration.NEVER to stringResource(R.string.clipboard_clear_never),
        )

    SettingsGroup(
        title = stringResource(R.string.settings_group_privacy),
        icon = Icons.Outlined.Lock,
    ) {
        if (matchesQuery(searchQuery, labelPrivateMode, summaryPrivateMode)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(labelPrivateMode, style = MaterialTheme.typography.titleSmall)
                    Text(
                        summaryPrivateMode,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = privateMode,
                    onCheckedChange = { viewModel.setPrivateMode(it) },
                    colors = brandSwitchColors(),
                )
            }
        }
        if (matchesQuery(searchQuery, labelClearLearnedData)) {
            Button(
                onClick = onShowClearLearnedData,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
            ) {
                Text(labelClearLearnedData)
            }
        }
        if (
            matchesQuery(
                searchQuery,
                labelClipboardOptions,
                labelClipboardAutoClear,
                labelClearClipboard,
                "clipboard",
                "history",
            )
        ) {
            HorizontalDivider(
                color = StickyKeysTheme.colors.outline,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Text(
                text = labelClipboardOptions,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
            )
            Text(
                text = labelClipboardAutoClear,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            ExposedDropdownMenuBox(
                expanded = autoClearExpanded,
                onExpandedChange = { autoClearExpanded = !autoClearExpanded },
            ) {
                OutlinedTextField(
                    value = autoClearLabels[clipboardAutoClear] ?: clipboardAutoClear.storageKey,
                    onValueChange = {},
                    readOnly = true,
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = autoClearExpanded)
                    },
                    modifier = Modifier.fillMaxWidth().menuAnchor(),
                )
                ExposedDropdownMenu(
                    expanded = autoClearExpanded,
                    onDismissRequest = { autoClearExpanded = false },
                ) {
                    ClipboardAutoClearDuration.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(autoClearLabels.getValue(option)) },
                            onClick = {
                                viewModel.setClipboardAutoClear(option)
                                autoClearExpanded = false
                            },
                        )
                    }
                }
            }
            Button(
                onClick = onShowClearClipboard,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
            ) {
                Text(labelClearClipboard)
            }
        }
    }
}

@Composable
private fun DiagnosticsSection(viewModel: KeyboardSettingsViewModel) {
    val context = LocalContext.current
    val noUsageRecordedMessage = stringResource(R.string.settings_diagnostics_no_usage)
    val shareUsageLogTitle = stringResource(R.string.settings_diagnostics_share_usage)

    SettingsGroup(
        title = stringResource(R.string.settings_group_diagnostics),
        icon = Icons.Outlined.Info,
    ) {
        Text(
            stringResource(R.string.settings_diagnostics_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 8.dp),
        ) {
            Button(onClick = {
                val uri = viewModel.usageLogUri()
                if (uri == null) {
                    Toast
                        .makeText(
                            context,
                            noUsageRecordedMessage,
                            Toast.LENGTH_SHORT,
                        ).show()
                } else {
                    val send =
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/markdown"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    context.startActivity(Intent.createChooser(send, shareUsageLogTitle))
                }
            }) {
                Text(shareUsageLogTitle)
            }
            OutlinedButton(onClick = { viewModel.clearUsageLog() }) {
                Text(stringResource(R.string.text_clear))
            }
        }
    }
}

@Composable
private fun StatFigure(
    label: String,
    value: Long,
    modifier: Modifier = Modifier,
) {
    val formatter = remember { NumberFormat.getIntegerInstance() }
    Column(modifier = modifier) {
        Text(
            text = formatter.format(value),
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatRow(
    title: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun WeekBars(counts: List<Long>) {
    val peak = (counts.maxOrNull() ?: 0L).coerceAtLeast(1L)
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        counts.forEach { count ->
            val fraction =
                if (count == 0L) 0.02f else (count.toFloat() / peak).coerceAtLeast(0.08f)
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(fraction)
                        .background(
                            StickyKeysTheme.colors.primary,
                            StickyKeysTheme.shapes.small,
                        ),
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    summary: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (summary != null) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = brandSwitchColors(),
        )
    }
}

private fun percentRange(
    min: Int,
    max: Int,
): ClosedFloatingPointRange<Float> = min.toFloat()..max.toFloat()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    summary: String? = null,
) {
    // Snap discrete values cleanly without rendering tick dots or stop indicators on the track.
    val stepSize =
        if (steps > 0) {
            (valueRange.endInclusive - valueRange.start) / (steps + 1)
        } else {
            0f
        }
    val snappedOnChange: (Float) -> Unit = { raw ->
        if (stepSize > 0f) {
            val idx = kotlin.math.round((raw - valueRange.start) / stepSize)
            onValueChange(
                (valueRange.start + idx * stepSize)
                    .coerceIn(valueRange.start, valueRange.endInclusive),
            )
        } else {
            onValueChange(raw.coerceIn(valueRange.start, valueRange.endInclusive))
        }
    }
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (summary != null) {
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                valueLabel,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1f)
        val fraction =
            ((value - valueRange.start) / span)
                .coerceIn(0f, 1f)
        val activeColor = StickyKeysTheme.colors.primary
        val inactiveColor = StickyKeysTheme.colors.outline
        val trackShape = RoundedCornerShape(50)
        Slider(
            value = value,
            colors = brandSliderColors(),
            onValueChange = snappedOnChange,
            valueRange = valueRange,
            steps = 0,
            track = {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .background(inactiveColor, trackShape),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .background(activeColor, trackShape),
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
    }
}
