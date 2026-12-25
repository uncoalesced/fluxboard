// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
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
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.ime.EnglishVariant
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.ui.components.LoadingScreen
import com.uncoalesced.stickykeys.ui.components.MiniKeyboardPreviewCard
import com.uncoalesced.stickykeys.ui.components.ScreenHeading
import com.uncoalesced.stickykeys.ui.components.SettingsGroup
import com.uncoalesced.stickykeys.ui.components.brandSliderColors
import com.uncoalesced.stickykeys.ui.components.brandSwitchColors
import java.text.NumberFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyboardSettingsScreen(
    viewModel: KeyboardSettingsViewModel = hiltViewModel(),
    onNavigateToThemeEditor: () -> Unit = {},
    onNavigateToLayoutEditor: () -> Unit = {},
    onNavigateToVoiceSettings: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()

    when (state) {
        is KeyboardSettingsUiState.Loading -> LoadingScreen()
        is KeyboardSettingsUiState.Success -> {
            val autoCap by viewModel.autoCapitalizeEnabled.collectAsState()
            val autoCorrect by viewModel.autoCorrectEnabled.collectAsState()
            val showNumberRow by viewModel.showNumberRow.collectAsState()
            val keySizePercent by viewModel.keySizePercent.collectAsState()
            val doubleSpacePeriod by viewModel.doubleSpacePeriod.collectAsState()
            val privateMode by viewModel.privateMode.collectAsState()
            val showKeyHints by viewModel.showKeyHints.collectAsState()
            val glideTyping by viewModel.glideTyping.collectAsState()
            val bloomTypeLearning by viewModel.bloomTypeLearning.collectAsState()
            val personalizedLearning by viewModel.personalizedLearning.collectAsState()
            val englishVariantOverride by viewModel.englishVariantOverride.collectAsState()
            val voiceOnboardingDone by viewModel.voiceOnboardingDone.collectAsState()
            val keyboardHeight by viewModel.keyboardHeightPercent.collectAsState()
            val keyboardBottomPadding by viewModel.keyboardBottomPaddingDp.collectAsState()

            val activeThemeId by viewModel.activeThemeId.collectAsState()
            val activeLayoutId by viewModel.activeLayoutId.collectAsState()

            val hapticsEnabled by viewModel.hapticsEnabled.collectAsState()
            val hapticsIntensity by viewModel.hapticsIntensity.collectAsState()

            val availableThemes by viewModel.themeManager.availableThemes.collectAsState()
            val availableLayouts by viewModel.layoutManager.availableLayouts.collectAsState()

            var stats by remember { mutableStateOf(viewModel.statsSnapshot()) }

            // Re-read whenever the screen resumes, not only when it is first composed.
            //
            // The counters live in the keyboard's process and reach storage when the
            // keyboard is hidden, so the numbers here are always a snapshot of what had been
            // flushed at the moment this screen was built. Once built it stayed built: coming
            // back to the app, or arriving through the keyboard's own settings shortcut with
            // this tab already open, showed whatever had been true the first time. Observed
            // on device reading 693 keys and 0 words while the phone had just recorded more
            // of both, which reads as the stat being broken rather than as staleness.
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
            var showResetAppearanceDialog by remember { mutableStateOf(false) }
            var showClearLearnedDataDialog by remember { mutableStateOf(false) }
            val context = LocalContext.current

            // Restructured (2c): a flat list of ~15 rows made "which setting was that" a
            // scroll-and-scan problem. Grouped cards give the screen landmarks; the search
            // bar exists for the same reason -- so a returning user does not have to
            // remember which group a setting landed in. Same items as before, same
            // ViewModel calls -- this is a layout change, not a behaviour change.
            var searchQuery by rememberSaveable { mutableStateOf("") }

            val labelAutoCap = stringResource(R.string.text_auto_capitalization)
            val labelAutoCorrect = stringResource(R.string.text_auto_correction)
            val labelGlideTyping = stringResource(R.string.text_glide_typing)
            val summaryGlideTyping = stringResource(R.string.text_glide_typing_summary)
            val labelBloomTypeLearning =
                stringResource(R.string.settings_bloom_learning_title)
            val summaryBloomTypeLearning =
                stringResource(R.string.settings_bloom_learning_summary)
            val labelPersonalizedLearning =
                stringResource(R.string.settings_personalized_learning_title)
            val summaryPersonalizedLearning =
                stringResource(R.string.settings_personalized_learning_summary)
            val labelClearLearnedData =
                stringResource(R.string.settings_clear_learned_data)
            val labelDoubleSpace = stringResource(R.string.text_double_space_period)
            val summaryDoubleSpace = stringResource(R.string.text_double_space_period_summary)
            val labelEnglishVariant = stringResource(R.string.text_english_variant)
            val labelEnglishVariantAuto = stringResource(R.string.text_english_variant_auto)
            val labelVoiceTyping = stringResource(R.string.text_voice_typing)
            val summaryVoiceTyping = stringResource(R.string.text_voice_typing_summary)

            val labelHeight = stringResource(R.string.text_keyboard_height)
            val summaryHeight = stringResource(R.string.text_keyboard_height_summary)
            val labelKeySize = stringResource(R.string.text_key_size)
            val summaryKeySize = stringResource(R.string.text_key_size_summary)
            val labelVibration = stringResource(R.string.text_vibration_feedback)
            val labelVibrationStrength = stringResource(R.string.text_vibration_strength)
            val labelBottomPadding = stringResource(R.string.text_keyboard_bottom_padding)
            val summaryBottomPadding = stringResource(R.string.text_keyboard_bottom_padding_summary)

            val labelTheme = stringResource(R.string.text_theme)
            val labelLayout = stringResource(R.string.text_layout)
            val labelNumberRow = stringResource(R.string.text_number_row)
            val summaryNumberRow = stringResource(R.string.text_number_row_summary)
            val labelKeyHints = stringResource(R.string.text_key_hints)
            val summaryKeyHints = stringResource(R.string.text_key_hints_summary)

            val labelPrivateMode = stringResource(R.string.text_private_mode)
            val summaryPrivateMode = stringResource(R.string.text_private_mode_summary)
            val labelClearClipboard = stringResource(R.string.text_clear_clipboard_history)

            val labelResetAppearance = stringResource(R.string.text_reset_keyboard_appearance)
            val summaryResetAppearance = stringResource(R.string.text_reset_appearance_summary)

            // Blank query matches everything; otherwise a plain case-insensitive substring
            // test against whichever labels the caller passes. No fuzzy matching, no
            // indexing -- the whole screen is under 30 items, so a linear scan per
            // recomposition costs nothing worth optimizing for.
            val keyboardIcon = ImageVector.vectorResource(R.drawable.ic_nav_keyboard)
            val tuneIcon = ImageVector.vectorResource(R.drawable.ic_tune)
            val themeIcon = ImageVector.vectorResource(R.drawable.ic_theme_mode)

            fun matches(vararg labels: String) =
                searchQuery.isBlank() || labels.any { it.contains(searchQuery, ignoreCase = true) }

            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
            ) {
                ScreenHeading(
                    text = "Keyboard",
                    modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                )

                // Hides itself once the keyboard is both enabled and selected. Above the
                // stats, because until it is gone there is nothing to count.
                com.uncoalesced.stickykeys.ui.components
                    .KeyboardSetupCard(
                        showVoiceSetup = !voiceOnboardingDone,
                        onEnableVoiceTyping = {
                            viewModel.setVoiceOnboardingDone(true)
                            onNavigateToVoiceSettings()
                        },
                        onSkipVoiceTyping = {
                            viewModel.setVoiceOnboardingDone(true)
                        },
                    )

                // YOUR TYPING
                //
                // First on the screen, above even the search field. Everything below it is a
                // control the user came here to change; this is the one group they came here
                // to *read*, and at the bottom of a long scroll it was reached by accident or
                // not at all. Present in every build, unlike the diagnostics group at the
                // foot of the screen -- this is the user's own data rather than a tester
                // artefact, and it never leaves the device. There is no share action here on
                // purpose.
                //
                // Not filtered by the search, unlike every group below. It sits above the
                // search field now, and hiding it as the user types would pull the field up
                // out from under their thumb on the first keystroke.
                run {
                    SettingsGroup(
                        title = stringResource(R.string.settings_group_your_typing),
                        icon = ImageVector.vectorResource(R.drawable.ic_stats),
                    ) {
                        // The two counts as figures rather than rows: they are what the panel
                        // is for, and side by side they read as a pair. Words are counted at
                        // the word boundary, not derived by dividing keystrokes by five the
                        // way the speed below is, so a glide is one word and several keys and
                        // the two numbers are allowed to disagree.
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
                        // Two readings of "accuracy", each labelled for what it measures.
                        // Deleting is not always a mistake and autocorrect being kept is a
                        // statement about the engine, so averaging them would produce one
                        // number that answers neither question.
                        StatRow(
                            "Typed without deleting",
                            stats.cleanKeystrokePercent?.let { "$it%" } ?: "-",
                        )
                        StatRow(
                            "Autocorrect kept",
                            stats.correctionsKeptPercent?.let { "$it%" } ?: "-",
                        )
                        StatRow(
                            "Key response",
                            stats.latency.deliveryAverageMs?.let { "$it ms" } ?: "-",
                        )
                        Text(
                            "Last 7 days",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        WeekBars(stats.keystrokesByDay)
                        OutlinedButton(
                            onClick = {
                                viewModel.clearStats()
                                stats = viewModel.statsSnapshot()
                            },
                            modifier = Modifier.padding(vertical = 8.dp),
                        ) {
                            Text("Reset stats")
                        }
                    }
                }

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

                // One-time nudge, due only after the keyboard is enabled and the user has
                // been into a customiser. Shows itself at most once, ever.
                com.uncoalesced.stickykeys.ui.components
                    .DefaultKeyboardPrompt(viewModel.appPreferences)

                // TYPING
                if (
                    matches(
                        labelAutoCap,
                        labelAutoCorrect,
                        labelGlideTyping,
                        labelDoubleSpace,
                        labelPersonalizedLearning,
                        labelEnglishVariant,
                        labelVoiceTyping,
                        summaryVoiceTyping,
                    )
                ) {
                    SettingsGroup(
                        title = stringResource(R.string.settings_group_typing),
                        icon = keyboardIcon,
                    ) {
                        if (matches(labelEnglishVariant)) {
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
                        if (matches(labelAutoCap)) {
                            SettingsSwitchRow(
                                title = labelAutoCap,
                                checked = autoCap,
                                onCheckedChange = { viewModel.setAutoCapitalize(it) },
                            )
                        }
                        if (matches(labelAutoCorrect)) {
                            SettingsSwitchRow(
                                title = labelAutoCorrect,
                                checked = autoCorrect,
                                onCheckedChange = { viewModel.setAutoCorrect(it) },
                            )
                        }
                        if (matches(labelGlideTyping, summaryGlideTyping)) {
                            SettingsSwitchRow(
                                title = labelGlideTyping,
                                summary = summaryGlideTyping,
                                checked = glideTyping,
                                onCheckedChange = { viewModel.setGlideTyping(it) },
                            )
                        }
                        if (glideTyping &&
                            matches(
                                labelBloomTypeLearning,
                                summaryBloomTypeLearning,
                            )
                        ) {
                            SettingsSwitchRow(
                                title = labelBloomTypeLearning,
                                summary = summaryBloomTypeLearning,
                                checked = bloomTypeLearning,
                                onCheckedChange = { viewModel.setBloomTypeLearning(it) },
                            )
                        }
                        if (matches(labelPersonalizedLearning, summaryPersonalizedLearning)) {
                            SettingsSwitchRow(
                                title = labelPersonalizedLearning,
                                summary = summaryPersonalizedLearning,
                                checked = personalizedLearning,
                                onCheckedChange = { viewModel.setPersonalizedLearning(it) },
                            )
                        }
                        if (matches(labelDoubleSpace, summaryDoubleSpace)) {
                            SettingsSwitchRow(
                                title = labelDoubleSpace,
                                summary = summaryDoubleSpace,
                                checked = doubleSpacePeriod,
                                onCheckedChange = { viewModel.setDoubleSpacePeriod(it) },
                            )
                        }
                        if (matches(labelVoiceTyping, summaryVoiceTyping)) {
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

                // SIZE & FEEL
                if (matches(labelHeight, labelKeySize, labelVibration, labelBottomPadding)) {
                    SettingsGroup(
                        title = stringResource(R.string.settings_group_size_and_feel),
                        icon = tuneIcon,
                    ) {
                        if (matches(labelHeight, summaryHeight)) {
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
                        if (matches(labelKeySize, summaryKeySize)) {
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
                        if (matches(labelBottomPadding, summaryBottomPadding)) {
                            SettingsSliderRow(
                                title = labelBottomPadding,
                                summary = summaryBottomPadding,
                                valueLabel = "${keyboardBottomPadding}dp",
                                value = keyboardBottomPadding.toFloat(),
                                onValueChange = {
                                    viewModel.setKeyboardBottomPaddingDp(it.toInt())
                                },
                                valueRange =
                                    percentRange(0, KeyboardPreferences.MAX_BOTTOM_PADDING_DP),
                                steps = KeyboardPreferences.MAX_BOTTOM_PADDING_DP / 2 - 1,
                            )
                        }
                        if (matches(labelHeight, labelBottomPadding)) {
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
                        if (matches(labelVibration)) {
                            SettingsSwitchRow(
                                title = labelVibration,
                                checked = hapticsEnabled,
                                onCheckedChange = { viewModel.setHapticsEnabled(it) },
                            )
                            if (hapticsEnabled) {
                                SettingsSliderRow(
                                    title = labelVibrationStrength,
                                    valueLabel = "$hapticsIntensity%",
                                    value = hapticsIntensity.toFloat(),
                                    // 0-100 percent, not a raw motor amplitude. The old 1..255
                                    // range was the value handed straight to the vibrator, so
                                    // it meant different strengths on different phones and
                                    // could never be turned down to nothing.
                                    onValueChange = { viewModel.setHapticsIntensity(it.toInt()) },
                                    valueRange = 0f..100f,
                                    steps = 99,
                                )
                            }
                        }
                    }
                }

                // APPEARANCE
                if (matches(labelTheme, labelLayout, labelNumberRow, labelKeyHints)) {
                    SettingsGroup(
                        title = stringResource(R.string.text_appearance),
                        icon = themeIcon,
                    ) {
                        val haptics = LocalHapticsManager.current
                        var layoutDropdownExpanded by remember { mutableStateOf(false) }

                        if (matches(labelTheme)) {
                            val currentTheme =
                                availableThemes.find { it.id == activeThemeId }
                                    ?: availableThemes.firstOrNull()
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
                                OutlinedButton(
                                    onClick = {
                                        haptics?.performKeyPressHaptic()
                                        viewModel.onCustomizerOpened()
                                        onNavigateToThemeEditor()
                                    },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Browse All ${availableThemes.size} Themes")
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        if (matches(labelLayout)) {
                            val currentLayoutName =
                                availableLayouts.find { it.id == activeLayoutId }?.name
                                    ?: "QWERTY"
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
                                    viewModel.onCustomizerOpened()
                                    onNavigateToLayoutEditor()
                                }) {
                                    Text(stringResource(R.string.text_customize_layout))
                                }
                            }
                            ExposedDropdownMenuBox(
                                expanded = layoutDropdownExpanded,
                                onExpandedChange = {
                                    layoutDropdownExpanded = !layoutDropdownExpanded
                                },
                            ) {
                                OutlinedTextField(
                                    value = currentLayoutName,
                                    onValueChange = {},
                                    readOnly = true,
                                    trailingIcon = {
                                        ExposedDropdownMenuDefaults.TrailingIcon(
                                            expanded = layoutDropdownExpanded,
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth().menuAnchor(),
                                )
                                ExposedDropdownMenu(
                                    expanded = layoutDropdownExpanded,
                                    onDismissRequest = { layoutDropdownExpanded = false },
                                ) {
                                    availableLayouts.forEach { layout ->
                                        DropdownMenuItem(
                                            text = { Text(layout.name) },
                                            onClick = {
                                                viewModel.setActiveLayout(layout.id)
                                                layoutDropdownExpanded = false
                                            },
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        if (matches(labelNumberRow, summaryNumberRow)) {
                            SettingsSwitchRow(
                                title = labelNumberRow,
                                summary = summaryNumberRow,
                                checked = showNumberRow,
                                onCheckedChange = { viewModel.setShowNumberRow(it) },
                            )
                        }
                        // Directly under the number row, because the two answer the same
                        // question -- what is printed on the keys -- and a user hunting for
                        // one will look here for the other.
                        if (matches(labelKeyHints, summaryKeyHints)) {
                            SettingsSwitchRow(
                                title = labelKeyHints,
                                summary = summaryKeyHints,
                                checked = showKeyHints,
                                onCheckedChange = { viewModel.setShowKeyHints(it) },
                            )
                        }
                    }
                }

                // PRIVACY
                if (matches(labelPrivateMode, labelClearClipboard, labelClearLearnedData)) {
                    SettingsGroup(
                        title = stringResource(R.string.settings_group_privacy),
                        icon = Icons.Outlined.Lock,
                    ) {
                        if (matches(labelPrivateMode, summaryPrivateMode)) {
                            SettingsSwitchRow(
                                title = labelPrivateMode,
                                summary = summaryPrivateMode,
                                checked = privateMode,
                                onCheckedChange = { viewModel.setPrivateMode(it) },
                            )
                        }
                        if (matches(labelClearClipboard)) {
                            Button(
                                onClick = { showClearClipboardDialog = true },
                                colors =
                                    ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                    ),
                                modifier = Modifier.padding(vertical = 8.dp),
                            ) {
                                Text(labelClearClipboard)
                            }
                        }
                        if (matches(labelClearLearnedData)) {
                            Button(
                                onClick = { showClearLearnedDataDialog = true },
                                colors =
                                    ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                    ),
                                modifier = Modifier.padding(vertical = 8.dp),
                            ) {
                                Text(labelClearLearnedData)
                            }
                        }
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
                            Text(
                                stringResource(R.string.settings_clear_learned_data_message),
                            )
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

                // Resolved in composable scope rather than with context.getString inside the
                // click handler: a LocalContext read is not invalidated by a Configuration
                // change, so the toast could show a stale-locale string after the user
                // switches language.
                val appearanceResetMessage = stringResource(R.string.text_appearance_reset)

                // IF SOMETHING BREAKS
                //
                // This exists because of a specific reported failure: a keyboard whose keys
                // stopped being drawn while still responding to touch, with no way back short
                // of uninstalling and reinstalling. The active theme id and layout id live in
                // SharedPreferences and the files themselves in filesDir, so that state
                // survives force-stop, cache clearing and reboot -- and the user is left with
                // a keyboard they cannot read and no control they can find to fix it, because
                // every control for fixing it is on a keyboard they cannot read.
                //
                // Deliberately not gated on diagnosing the cause. Whatever a saved theme or
                // layout does to the renderer, throwing both away returns the user to a
                // keyboard that is known to draw.
                if (matches(labelResetAppearance, summaryResetAppearance)) {
                    SettingsGroup(
                        title = stringResource(R.string.settings_group_troubleshooting),
                        icon = Icons.Outlined.Refresh,
                    ) {
                        Text(
                            summaryResetAppearance,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(onClick = { showResetAppearanceDialog = true }) {
                            Text(labelResetAppearance)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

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

                // Absent entirely from a stable or F-Droid build: USAGE_LOGGING is a
                // compile-time false there, so this whole block folds away rather than
                // showing a control for a file that is never written.
                if (viewModel.usageLoggingEnabled) {
                    val noUsageRecordedMessage =
                        stringResource(R.string.settings_diagnostics_no_usage)
                    val shareUsageLogTitle =
                        stringResource(R.string.settings_diagnostics_share_usage)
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
                                    // The chooser is the point: the destination is the
                                    // tester's choice every single time, and FluxBoard
                                    // never has one.
                                    context.startActivity(
                                        Intent.createChooser(send, shareUsageLogTitle),
                                    )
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

                Spacer(modifier = Modifier.height(32.dp))
            }
        }
    }
}

/**
 * One headline count: a large number over a small label.
 *
 * The number is in the body colour, not the accent. Watermelon is a fill under this palette and
 * measures 3.12 on the card, so a number in it would be decoration rather than a reading.
 */
@Composable
private fun StatFigure(
    label: String,
    value: Long,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = NumberFormat.getIntegerInstance().format(value),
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

/** One label and one value, the read-only counterpart to [SettingsSwitchRow]. */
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

/**
 * Seven days of keystroke counts as bars, oldest first.
 *
 * Deliberately not a charting library: seven numbers scaled against their own maximum is a
 * Row of Boxes, and the alternative is a dependency whose size has to be argued against the
 * 100MB budget for one figure on one screen.
 */
@Composable
private fun WeekBars(counts: List<Long>) {
    val peak = (counts.maxOrNull() ?: 0L).coerceAtLeast(1L)
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        counts.forEach { count ->
            // A day with any typing at all keeps a visible sliver, so an empty day and a
            // quiet one do not read as the same thing.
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

/** One title/switch row, with an optional summary line -- the repeated shape this screen had. */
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
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = brandSwitchColors(),
        )
    }
}

/**
 * A percent slider's range, built from the two preference bounds.
 *
 * Exists for the formatter rather than for the reader: `..` may not have a line break beside
 * it, and at this screen's nesting depth two fully-qualified `KeyboardPreferences` constants
 * either side of one do not fit in 100 columns. A call wraps where an operator cannot.
 */
private fun percentRange(
    min: Int,
    max: Int,
): ClosedFloatingPointRange<Float> = min.toFloat()..max.toFloat()

/** One title/value/slider block, with an optional summary line. */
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
        Slider(
            value = value,
            colors = brandSliderColors(),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
    }
}
