// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.creation

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.ui.components.ErrorScreen

@Composable
fun CutoutPreviewScreen(
    uriString: String,
    viewModel: CutoutPreviewViewModel = hiltViewModel(),
    onSaveComplete: () -> Unit,
    onTouchUp: (origUri: String, segUri: String) -> Unit,
    onManualCrop: (origUri: String) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsState()
    var isSaving by remember { mutableStateOf(false) }
    var isPreparingTouchUp by remember { mutableStateOf(false) }

    LaunchedEffect(uriString) {
        viewModel.loadAndProcess(context, uriString)
    }

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text(stringResource(R.string.text_auto_cutout_title)) },
                navigationIcon = {
                    TextButton(onClick = onCancel) {
                        Text(
                            stringResource(R.string.text_cancel),
                            color = StickyKeysTheme.colors.error,
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { onManualCrop(uriString) }) {
                        Text(
                            stringResource(R.string.text_manual_crop),
                            color = StickyKeysTheme.colors.onSurfaceVariant,
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        when (val state = uiState) {
            is CutoutUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.md),
                    ) {
                        CircularProgressIndicator(color = StickyKeysTheme.colors.primary)
                        Text(
                            stringResource(R.string.text_isolating_subject),
                            style = StickyKeysTheme.typography.bodyMedium,
                            color = StickyKeysTheme.colors.onSurfaceVariant,
                        )
                    }
                }
            }

            is CutoutUiState.Error -> {
                ErrorScreen(
                    message = state.message,
                    onBack = { onManualCrop(uriString) },
                )
            }

            is CutoutUiState.Ready -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .padding(StickyKeysTheme.spacing.md),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Preview container with neutral surfaceVariant background
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(
                                StickyKeysTheme.colors.surfaceVariant,
                                StickyKeysTheme.shapes.large,
                            )
                            .padding(StickyKeysTheme.spacing.md),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            bitmap = state.displayBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.desc_preview),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    Spacer(modifier = Modifier.height(StickyKeysTheme.spacing.md))

                    // Controls row: Die-cut white border toggle & TouchUp refine button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = state.hasDieCutBorder,
                            onClick = { viewModel.setDieCutBorder(!state.hasDieCutBorder) },
                            label = { Text(stringResource(R.string.text_white_border)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = StickyKeysTheme.colors.primary,
                                selectedLabelColor = StickyKeysTheme.colors.onPrimary,
                            ),
                        )

                        OutlinedButton(
                            onClick = {
                                if (isPreparingTouchUp) return@OutlinedButton
                                isPreparingTouchUp = true
                                viewModel.prepareTouchUp(context) { orig, seg ->
                                    isPreparingTouchUp = false
                                    onTouchUp(orig, seg)
                                }
                            },
                            enabled = !isPreparingTouchUp,
                        ) {
                            if (isPreparingTouchUp) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = StickyKeysTheme.colors.primary,
                                )
                            } else {
                                Text(stringResource(R.string.text_touch_up))
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(StickyKeysTheme.spacing.md))

                    // Save Action
                    Button(
                        onClick = {
                            if (isSaving) return@Button
                            isSaving = true
                            viewModel.saveSticker(
                                bitmap = state.displayBitmap,
                                onComplete = {
                                    isSaving = false
                                    onSaveComplete()
                                },
                                onFailure = {
                                    isSaving = false
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.text_sticker_save_failed),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                },
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        enabled = !isSaving,
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = StickyKeysTheme.colors.onPrimary,
                            )
                        } else {
                            Text(
                                stringResource(R.string.text_save_to_library),
                                style = StickyKeysTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}
