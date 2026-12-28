// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.ime.ThemeStudioInteractivePreview
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyCapStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyboardTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.TypeScale
import com.uncoalesced.stickykeys.ui.components.ColorPickerSheet
import com.uncoalesced.stickykeys.ui.components.MiniKeyboardPreviewCard
import com.uncoalesced.stickykeys.ui.components.ScreenHeading
import com.uncoalesced.stickykeys.ui.components.SettingsGroup
import com.uncoalesced.stickykeys.ui.components.brandSliderColors
import com.uncoalesced.stickykeys.ui.components.brandSwitchColors
import com.uncoalesced.stickykeys.ui.components.displayLabel
import kotlin.math.roundToInt

private val GALLERY_CATEGORIES =
    listOf("All", "Custom", "Essentials", "Inspired", "Neon", "Retro", "Pastel & Minimal")

private enum class BrightnessFilter(
    val label: String,
) {
    ALL("All"),
    LIGHT("Light"),
    DARK("Dark"),
}

private enum class ColorTarget(
    val title: String,
) {
    ACCENT("Accent Color"),
    BACKGROUND("Background Color"),
    KEY_SURFACE("Key Surface"),
    MODIFIER_SURFACE("Modifier Keys"),
    KEY_TEXT("Key Glyph Text"),
    ENTER_KEY("Enter Key Fill"),
    SPACEBAR("Spacebar Fill"),
    SPACEBAR_END("Spacebar Gradient End"),
    TOOLBAR_SURFACE("Toolbar Capsule"),
    BORDER_COLOR("Key Border Color"),
    HAZE_COLOR("Key Glow / Haze"),
    GRADIENT_START("Gradient Start"),
    GRADIENT_END("Gradient End"),
}

@Composable
fun ThemeEditorScreen(
    onNavigateBack: () -> Unit,
    onOpenPreview: () -> Unit = {},
    viewModel: ThemeEditorViewModel = hiltViewModel(),
) {
    val themes by viewModel.availableThemes.collectAsStateWithLifecycle()
    val activeTheme by viewModel.activeTheme.collectAsStateWithLifecycle()
    val draftTheme by viewModel.draftTheme.collectAsStateWithLifecycle()
    val haptics = LocalHapticsManager.current
    val context = LocalContext.current

    var inStudio by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("All") }
    var brightnessFilter by remember { mutableStateOf(BrightnessFilter.ALL) }
    var showNewThemeDialog by remember { mutableStateOf(false) }
    var themeToDelete by remember { mutableStateOf<KeyboardTheme?>(null) }

    if (showNewThemeDialog) {
        AlertDialog(
            onDismissRequest = { showNewThemeDialog = false },
            title = { Text("Create New Theme") },
            text = { Text("Choose a starting base for your custom theme.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNewThemeDialog = false
                        haptics?.performKeyPressHaptic()
                        viewModel.createNewCustomTheme(isLight = false) {
                            inStudio = true
                        }
                    },
                ) {
                    Text("Dark Theme")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showNewThemeDialog = false }) {
                        Text(stringResource(R.string.text_cancel))
                    }
                    TextButton(
                        onClick = {
                            showNewThemeDialog = false
                            haptics?.performKeyPressHaptic()
                            viewModel.createNewCustomTheme(isLight = true) {
                                inStudio = true
                            }
                        },
                    ) {
                        Text("Light Theme")
                    }
                }
            },
        )
    }

    val pendingDelete = themeToDelete
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { themeToDelete = null },
            title = { Text(stringResource(R.string.title_delete_theme)) },
            text = {
                Text(
                    stringResource(
                        R.string.msg_delete_theme_confirm,
                        pendingDelete.name,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteCustomTheme(pendingDelete.id)
                        themeToDelete = null
                    },
                ) {
                    Text(
                        stringResource(R.string.text_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { themeToDelete = null }) {
                    Text(stringResource(R.string.text_cancel))
                }
            },
        )
    }

    val imagePickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent(),
        ) { uri: Uri? ->
            if (uri != null) {
                viewModel.updateActiveThemeBackgroundImage(uri, context)
            }
        }

    Scaffold(
        containerColor = StickyKeysTheme.colors.background,
    ) { padding ->
        AnimatedContent(
            targetState = inStudio,
            modifier = Modifier.fillMaxSize().padding(padding),
            label = "theme-gallery-studio",
        ) { studioActive ->
            if (!studioActive) {
                ThemeGalleryView(
                    themes = themes,
                    activeTheme = activeTheme,
                    selectedCategory = selectedCategory,
                    brightnessFilter = brightnessFilter,
                    onSelectCategory = {
                        haptics?.performDetentTick()
                        selectedCategory = it
                    },
                    onSelectBrightness = {
                        haptics?.performDetentTick()
                        brightnessFilter = it
                    },
                    onNavigateBack = onNavigateBack,
                    onSelectTheme = { viewModel.setActiveTheme(it.id) },
                    onCustomizeActive = {
                        val target = activeTheme ?: themes.firstOrNull()
                        if (target != null) {
                            haptics?.performKeyPressHaptic()
                            viewModel.beginEditing(target)
                            inStudio = true
                        }
                    },
                    onCreateNew = {
                        haptics?.performKeyPressHaptic()
                        showNewThemeDialog = true
                    },
                    onRequestDelete = { themeToDelete = it },
                )
            } else {
                val studioTheme = draftTheme ?: activeTheme ?: KeyboardTheme.fallback()
                ThemeStudioView(
                    theme = studioTheme,
                    onBackToGallery = {
                        haptics?.performKeyPressHaptic()
                        inStudio = false
                    },
                    onOpenPreview = onOpenPreview,
                    onPickBackgroundImage = { imagePickerLauncher.launch("image/*") },
                    onDeleteTheme = {
                        if (!studioTheme.id.startsWith("preset_")) {
                            themeToDelete = studioTheme
                            inStudio = false
                        }
                    },
                    viewModel = viewModel,
                )
            }
        }
    }
}

@Composable
private fun ThemeGalleryView(
    themes: List<KeyboardTheme>,
    activeTheme: KeyboardTheme?,
    selectedCategory: String,
    brightnessFilter: BrightnessFilter,
    onSelectCategory: (String) -> Unit,
    onSelectBrightness: (BrightnessFilter) -> Unit,
    onNavigateBack: () -> Unit,
    onSelectTheme: (KeyboardTheme) -> Unit,
    onCustomizeActive: () -> Unit,
    onCreateNew: () -> Unit,
    onRequestDelete: (KeyboardTheme) -> Unit,
) {
    val filteredThemes =
        remember(themes, selectedCategory, brightnessFilter) {
            themes.filter { theme ->
                val matchesCategory =
                    when (selectedCategory) {
                        "All" -> true
                        "Custom" -> !theme.id.startsWith("preset_")
                        else -> theme.category.equals(selectedCategory, ignoreCase = true)
                    }
                val matchesBrightness =
                    when (brightnessFilter) {
                        BrightnessFilter.ALL -> true
                        BrightnessFilter.LIGHT -> theme.isLight
                        BrightnessFilter.DARK -> !theme.isLight
                    }
                matchesCategory && matchesBrightness
            }
        }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                )
            }
            ScreenHeading(
                text = "Themes",
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = onCreateNew,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("New")
            }
        }

        if (activeTheme != null) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                shape = StickyKeysTheme.shapes.medium,
                color = StickyKeysTheme.colors.surface,
                border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "ACTIVE THEME",
                            fontFamily = FluxMono,
                            fontSize = 11.sp,
                            color = StickyKeysTheme.colors.accentText,
                        )
                        Text(
                            text = activeTheme.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Button(
                        onClick = onCustomizeActive,
                        shape = CircleShape,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Customize")
                    }
                }
            }
        }

        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(GALLERY_CATEGORIES) { category ->
                val selected = category == selectedCategory
                FilterChip(
                    selected = selected,
                    onClick = { onSelectCategory(category) },
                    label = { Text(category) },
                    colors =
                        FilterChipDefaults.filterChipColors(
                            selectedContainerColor = StickyKeysTheme.colors.primary,
                            selectedLabelColor = StickyKeysTheme.colors.onPrimary,
                        ),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BrightnessFilter.entries.forEach { option ->
                val selected = option == brightnessFilter
                FilterChip(
                    selected = selected,
                    onClick = { onSelectBrightness(option) },
                    label = { Text(option.label) },
                    colors =
                        FilterChipDefaults.filterChipColors(
                            selectedContainerColor = StickyKeysTheme.colors.surfaceVariant,
                            selectedLabelColor = StickyKeysTheme.colors.accentText,
                        ),
                )
            }
        }

        if (filteredThemes.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text =
                            if (selectedCategory == "Custom") {
                                if (brightnessFilter == BrightnessFilter.ALL) {
                                    "No custom themes yet"
                                } else {
                                    "No ${brightnessFilter.label.lowercase()} custom themes yet"
                                }
                            } else if (brightnessFilter == BrightnessFilter.ALL) {
                                "No themes in $selectedCategory"
                            } else {
                                val tone = brightnessFilter.label.lowercase()
                                "No $tone themes in $selectedCategory"
                            },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(onClick = onCreateNew) {
                        Text("Create in Theme Studio")
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding =
                    PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 88.dp,
                    ),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items = filteredThemes, key = { it.id }) { theme ->
                    MiniKeyboardPreviewCard(
                        theme = theme,
                        isSelected = theme.id == activeTheme?.id,
                        onSelect = { onSelectTheme(theme) },
                        previewHeight = 68.dp,
                        compact = true,
                        onDelete =
                            if (!theme.id.startsWith("preset_")) {
                                { onRequestDelete(theme) }
                            } else {
                                null
                            },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeStudioView(
    theme: KeyboardTheme,
    onBackToGallery: () -> Unit,
    onOpenPreview: () -> Unit,
    onPickBackgroundImage: () -> Unit,
    onDeleteTheme: () -> Unit,
    viewModel: ThemeEditorViewModel,
) {
    val haptics = LocalHapticsManager.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var activeColorTarget by remember { mutableStateOf<ColorTarget?>(null) }
    val scrollState = rememberScrollState()

    val currentTarget = activeColorTarget
    if (currentTarget != null) {
        val currentValue = resolveColorTargetValue(theme, currentTarget)
        val resetAction = resolveResetAction(viewModel, currentTarget)
        ColorPickerSheet(
            title = currentTarget.title,
            initialColor = currentValue,
            onColorSelected = { picked ->
                applyColorTarget(viewModel, theme, currentTarget, picked)
            },
            onDismiss = { activeColorTarget = null },
            onResetToDefault = resetAction,
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Studio Top Bar
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBackToGallery) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to gallery",
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "THEME STUDIO",
                    fontFamily = FluxMono,
                    fontSize = 11.sp,
                    color = StickyKeysTheme.colors.accentText,
                )
                Text(
                    text = theme.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onOpenPreview) {
                Text("Full Test")
            }
        }

        // Pinned Interactive Live Keyboard Preview
        ThemeStudioInteractivePreview(
            theme = theme,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 4 Tactile Studio Tabs
        val tabs = listOf("Colors", "Keys", "Background", "Manage")
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = StickyKeysTheme.colors.surface,
            contentColor = StickyKeysTheme.colors.primary,
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = {
                        haptics?.performDetentTick()
                        selectedTab = index
                    },
                    content = {
                        Text(
                            text = title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
                        )
                    },
                )
            }
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
        ) {
            when (selectedTab) {
                0 -> {
                    SettingsGroup(title = "Palette") {
                        ColorTileRow("Accent Color", theme.colors.primary) {
                            activeColorTarget = ColorTarget.ACCENT
                        }
                        ColorTileRow("Background", theme.colors.background) {
                            activeColorTarget = ColorTarget.BACKGROUND
                        }
                        ColorTileRow("Key Surface", theme.colors.surface) {
                            activeColorTarget = ColorTarget.KEY_SURFACE
                        }
                        ColorTileRow("Key Glyph Text", theme.colors.onSurface) {
                            activeColorTarget = ColorTarget.KEY_TEXT
                        }
                    }

                    SettingsGroup(title = "Key Roles") {
                        ColorTileRow(
                            "Enter Key",
                            theme.roleColors.enterBg ?: theme.colors.primary,
                        ) {
                            activeColorTarget = ColorTarget.ENTER_KEY
                        }
                        ColorTileRow(
                            "Spacebar",
                            theme.roleColors.spacebarBg ?: theme.colors.surfaceVariant,
                        ) {
                            activeColorTarget = ColorTarget.SPACEBAR
                        }
                        ColorTileRow(
                            "Modifier Keys",
                            theme.roleColors.modifierBg ?: theme.colors.surfaceVariant,
                        ) {
                            activeColorTarget = ColorTarget.MODIFIER_SURFACE
                        }
                        ColorTileRow(
                            "Toolbar Capsule",
                            theme.roleColors.toolbarSurface ?: theme.colors.surface,
                        ) {
                            activeColorTarget = ColorTarget.TOOLBAR_SURFACE
                        }
                    }

                    val hasGrad = theme.backgroundGradientColors.size >= 2
                    SettingsGroup(title = "Background Gradient") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Enable gradient")
                            Switch(
                                checked = hasGrad,
                                onCheckedChange = { enabled ->
                                    haptics?.performDetentTick()
                                    if (enabled) {
                                        viewModel.updateBackgroundGradient(
                                            colors =
                                                listOf(
                                                    theme.colors.background,
                                                    theme.colors.primaryVariant,
                                                ),
                                            angleDegrees = theme.backgroundGradientAngle,
                                        )
                                    } else {
                                        viewModel.updateBackgroundGradient(emptyList(), 135f)
                                    }
                                },
                                colors = brandSwitchColors(),
                            )
                        }
                        if (hasGrad) {
                            ColorTileRow("Gradient Start", theme.backgroundGradientColors.first()) {
                                activeColorTarget = ColorTarget.GRADIENT_START
                            }
                            ColorTileRow("Gradient End", theme.backgroundGradientColors.last()) {
                                activeColorTarget = ColorTarget.GRADIENT_END
                            }
                            ColorTileRow(
                                "Spacebar Gradient End",
                                theme.roleColors.spacebarGradientEnd ?: theme.colors.primary,
                            ) {
                                activeColorTarget = ColorTarget.SPACEBAR_END
                            }
                        }
                    }
                }

                1 -> {
                    val ks = theme.keyStyle
                    SettingsGroup(title = "Keycap Shape & Finish") {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            KeyCapStyle.entries.forEach { capStyle ->
                                val selected = ks.capStyle == capStyle
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        haptics?.performKeyPressHaptic()
                                        viewModel.updateKeyStyle { it.copy(capStyle = capStyle) }
                                    },
                                    label = { Text(capStyle.displayLabel()) },
                                    colors =
                                        FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = StickyKeysTheme.colors.primary,
                                            selectedLabelColor = StickyKeysTheme.colors.onPrimary,
                                        ),
                                )
                            }
                        }
                    }

                    SettingsGroup(title = "Geometry & Lighting") {
                        StudioSliderRow(
                            label = "Corner Radius",
                            valueText = "${ks.cornerRadiusDp.roundToInt()} dp",
                            value = ks.cornerRadiusDp,
                            range = 0f..20f,
                            steps = 19,
                        ) { next ->
                            viewModel.updateKeyStyle { it.copy(cornerRadiusDp = next) }
                        }

                        if (ks.capStyle == KeyCapStyle.BEVEL_3D) {
                            StudioSliderRow(
                                label = "3D Bevel Depth",
                                valueText = "${"%.1f".format(ks.bevelDepthDp)} dp",
                                value = ks.bevelDepthDp,
                                range = 1f..6f,
                                steps = 9,
                            ) { next ->
                                viewModel.updateKeyStyle { it.copy(bevelDepthDp = next) }
                            }
                        }

                        if (ks.capStyle == KeyCapStyle.NEON_OUTLINE) {
                            StudioSliderRow(
                                label = "Neon Glow Spread",
                                valueText = "${"%.1f".format(ks.neonGlowRadiusDp)} dp",
                                value = ks.neonGlowRadiusDp,
                                range = 0f..14f,
                                steps = 13,
                            ) { next ->
                                viewModel.updateKeyStyle { it.copy(neonGlowRadiusDp = next) }
                            }
                        }

                        StudioSliderRow(
                            label = "Key Fill Opacity",
                            valueText = "${(ks.fillOpacity * 100).roundToInt()}%",
                            value = ks.fillOpacity,
                            range = 0f..1f,
                        ) { next ->
                            viewModel.updateKeyStyle { it.copy(fillOpacity = next) }
                        }

                        StudioSliderRow(
                            label = "Glyph Text Opacity",
                            valueText = "${(ks.textOpacity * 100).roundToInt()}%",
                            value = ks.textOpacity,
                            range = KeyboardTheme.MIN_VISIBLE_ALPHA..1f,
                        ) { next ->
                            viewModel.updateKeyStyle { it.copy(textOpacity = next) }
                        }
                    }

                    SettingsGroup(title = "Border & Haze") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Key Outline Border")
                            Switch(
                                checked = ks.borderEnabled,
                                onCheckedChange = { checked ->
                                    haptics?.performDetentTick()
                                    viewModel.updateKeyStyle { it.copy(borderEnabled = checked) }
                                },
                                colors = brandSwitchColors(),
                            )
                        }
                        if (ks.borderEnabled) {
                            ColorTileRow("Border Color", ks.borderColor ?: theme.colors.outline) {
                                activeColorTarget = ColorTarget.BORDER_COLOR
                            }
                        }
                        StudioSliderRow(
                            label = "Shadow Haze Opacity",
                            valueText = "${(ks.hazeOpacity * 100).roundToInt()}%",
                            value = ks.hazeOpacity,
                            range = 0f..1f,
                        ) { next ->
                            viewModel.updateKeyStyle { it.copy(hazeOpacity = next) }
                        }
                        if (ks.hazeOpacity > 0f) {
                            ColorTileRow("Haze Glow Color", ks.hazeColor ?: theme.colors.primary) {
                                activeColorTarget = ColorTarget.HAZE_COLOR
                            }
                        }
                    }
                }

                2 -> {
                    SettingsGroup(title = "Background Photo") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = onPickBackgroundImage,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Select Photo")
                            }
                            if (theme.backgroundImagePath != null) {
                                OutlinedButton(
                                    onClick = { viewModel.removeActiveThemeBackgroundImage() },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Remove Photo")
                                }
                            }
                        }
                        if (theme.backgroundImagePath != null) {
                            val bgAlphaPercent =
                                (theme.keyStyle.backgroundImageOpacity * 100).roundToInt()
                            StudioSliderRow(
                                label = "Photo Opacity",
                                valueText = "$bgAlphaPercent%",
                                value = theme.keyStyle.backgroundImageOpacity,
                                range = 0.05f..1f,
                            ) { next ->
                                viewModel.updateKeyStyle { it.copy(backgroundImageOpacity = next) }
                            }
                            StudioSliderRow(
                                label =
                                    if (theme.isLight) {
                                        "Light Scrim Overlay"
                                    } else {
                                        "Dark Scrim Overlay"
                                    },
                                valueText = "${(theme.imageOverlayOpacity * 100).roundToInt()}%",
                                value = theme.imageOverlayOpacity,
                                range = 0f..0.9f,
                            ) { next ->
                                viewModel.updateActiveThemeOverlayOpacity(next)
                            }
                        }
                    }

                    if (theme.backgroundGradientColors.size >= 2) {
                        SettingsGroup(title = "Gradient Angle") {
                            StudioSliderRow(
                                label = "Angle",
                                valueText = "${theme.backgroundGradientAngle.roundToInt()} deg",
                                value = theme.backgroundGradientAngle,
                                range = 0f..360f,
                                steps = 7,
                            ) { angle ->
                                viewModel.updateBackgroundGradient(
                                    colors = theme.backgroundGradientColors,
                                    angleDegrees = angle,
                                )
                            }
                        }
                    }
                }

                3 -> {
                    SettingsGroup(title = "Identity & Typography") {
                        OutlinedTextField(
                            value = theme.name,
                            onValueChange = { viewModel.updateDraftName(it) },
                            label = { Text("Theme Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        )

                        Text(
                            text = "KEY LABEL SCALE",
                            fontFamily = FluxMono,
                            fontSize = 11.sp,
                            color = StickyKeysTheme.colors.accentText,
                            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TypeScale.entries.forEach { scale ->
                                FilterChip(
                                    selected = theme.typeScale == scale,
                                    onClick = {
                                        haptics?.performDetentTick()
                                        viewModel.updateDraftTypeScale(scale)
                                    },
                                    label = { Text(scale.name) },
                                    colors =
                                        FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = StickyKeysTheme.colors.primary,
                                            selectedLabelColor = StickyKeysTheme.colors.onPrimary,
                                        ),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Light Theme Mode")
                            Switch(
                                checked = theme.isLight,
                                onCheckedChange = { light ->
                                    haptics?.performDetentTick()
                                    viewModel.updateDraftIsLight(light)
                                },
                                colors = brandSwitchColors(),
                            )
                        }
                    }

                    SettingsGroup(title = "Actions") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    haptics?.performKeyPressHaptic()
                                    viewModel.duplicateTheme(theme)
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Duplicate")
                            }
                            OutlinedButton(
                                onClick = {
                                    haptics?.performDetentTick()
                                    viewModel.resetDraftToBaseline()
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Reset Edits")
                            }
                        }
                        if (!theme.id.startsWith("preset_")) {
                            TextButton(
                                onClick = onDeleteTheme,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Delete Custom Theme",
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorTileRow(
    label: String,
    color: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(StickyKeysTheme.shapes.small)
                .clickable(onClick = onClick)
                .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyLarge)
        Box(
            modifier =
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(1.dp, StickyKeysTheme.colors.outline, CircleShape),
        )
    }
}

@Composable
private fun StudioSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit,
) {
    val haptics = LocalHapticsManager.current
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = valueText,
                fontFamily = FluxMono,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = {
                onValueChange(it)
            },
            onValueChangeFinished = { haptics?.performDetentTick() },
            valueRange = range,
            steps = steps,
            colors = brandSliderColors(),
        )
    }
}

private fun resolveColorTargetValue(
    theme: KeyboardTheme,
    target: ColorTarget,
): Color =
    when (target) {
        ColorTarget.ACCENT -> theme.colors.primary
        ColorTarget.BACKGROUND -> theme.colors.background
        ColorTarget.KEY_SURFACE -> theme.colors.surface
        ColorTarget.MODIFIER_SURFACE -> theme.roleColors.modifierBg ?: theme.colors.surfaceVariant
        ColorTarget.KEY_TEXT -> theme.colors.onSurface
        ColorTarget.ENTER_KEY -> theme.roleColors.enterBg ?: theme.colors.primary
        ColorTarget.SPACEBAR -> theme.roleColors.spacebarBg ?: theme.colors.surfaceVariant
        ColorTarget.SPACEBAR_END -> theme.roleColors.spacebarGradientEnd ?: theme.colors.primary
        ColorTarget.TOOLBAR_SURFACE -> theme.roleColors.toolbarSurface ?: theme.colors.surface
        ColorTarget.BORDER_COLOR -> theme.keyStyle.borderColor ?: theme.colors.outline
        ColorTarget.HAZE_COLOR -> theme.keyStyle.hazeColor ?: theme.colors.primary
        ColorTarget.GRADIENT_START ->
            theme.backgroundGradientColors.firstOrNull() ?: theme.colors.background
        ColorTarget.GRADIENT_END ->
            theme.backgroundGradientColors.lastOrNull() ?: theme.colors.primaryVariant
    }

private fun resolveResetAction(
    viewModel: ThemeEditorViewModel,
    target: ColorTarget,
): (() -> Unit)? =
    when (target) {
        ColorTarget.MODIFIER_SURFACE -> {
            { viewModel.updateRoleColors { it.copy(modifierBg = null) } }
        }
        ColorTarget.ENTER_KEY -> {
            { viewModel.updateRoleColors { it.copy(enterBg = null, enterFg = null) } }
        }
        ColorTarget.SPACEBAR -> {
            { viewModel.updateRoleColors { it.copy(spacebarBg = null) } }
        }
        ColorTarget.SPACEBAR_END -> {
            { viewModel.updateRoleColors { it.copy(spacebarGradientEnd = null) } }
        }
        ColorTarget.TOOLBAR_SURFACE -> {
            { viewModel.updateRoleColors { it.copy(toolbarSurface = null, toolbarAccent = null) } }
        }
        ColorTarget.BORDER_COLOR -> {
            { viewModel.updateKeyStyle { it.copy(borderColor = null) } }
        }
        ColorTarget.HAZE_COLOR -> {
            { viewModel.updateKeyStyle { it.copy(hazeColor = null) } }
        }
        else -> null
    }

private fun applyColorTarget(
    viewModel: ThemeEditorViewModel,
    theme: KeyboardTheme,
    target: ColorTarget,
    picked: Color,
) {
    when (target) {
        ColorTarget.ACCENT ->
            viewModel.updateCoreColors {
                it.copy(primary = picked, accentText = picked)
            }
        ColorTarget.BACKGROUND ->
            viewModel.updateCoreColors { it.copy(background = picked) }
        ColorTarget.KEY_SURFACE ->
            viewModel.updateCoreColors { it.copy(surface = picked) }
        ColorTarget.MODIFIER_SURFACE ->
            viewModel.updateRoleColors { it.copy(modifierBg = picked) }
        ColorTarget.KEY_TEXT ->
            viewModel.updateCoreColors { it.copy(onSurface = picked) }
        ColorTarget.ENTER_KEY ->
            viewModel.updateRoleColors { it.copy(enterBg = picked) }
        ColorTarget.SPACEBAR ->
            viewModel.updateRoleColors { it.copy(spacebarBg = picked) }
        ColorTarget.SPACEBAR_END ->
            viewModel.updateRoleColors { it.copy(spacebarGradientEnd = picked) }
        ColorTarget.TOOLBAR_SURFACE ->
            viewModel.updateRoleColors { it.copy(toolbarSurface = picked) }
        ColorTarget.BORDER_COLOR ->
            viewModel.updateKeyStyle { it.copy(borderColor = picked, borderEnabled = true) }
        ColorTarget.HAZE_COLOR ->
            viewModel.updateKeyStyle {
                it.copy(hazeColor = picked, hazeOpacity = it.hazeOpacity.coerceAtLeast(0.25f))
            }
        ColorTarget.GRADIENT_START -> {
            val end = theme.backgroundGradientColors.lastOrNull() ?: theme.colors.primaryVariant
            viewModel.updateBackgroundGradient(listOf(picked, end), theme.backgroundGradientAngle)
        }
        ColorTarget.GRADIENT_END -> {
            val start = theme.backgroundGradientColors.firstOrNull() ?: theme.colors.background
            viewModel.updateBackgroundGradient(listOf(start, picked), theme.backgroundGradientAngle)
        }
    }
}
