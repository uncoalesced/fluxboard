// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.edit

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.ui.components.DecodedImage
import com.uncoalesced.stickykeys.ui.components.ErrorScreen
import com.uncoalesced.stickykeys.ui.components.rememberDecodedImage
import com.uncoalesced.stickykeys.ui.screens.creation.CropScreen
import com.uncoalesced.stickykeys.ui.screens.creation.EraseScreen

enum class EditTool {
    Overview,
    Crop,
    Erase,
    Filter,
    Text,
}

@Composable
fun EditStickerScreen(
    stickerId: String,
    viewModel: EditStickerViewModel = hiltViewModel(),
    onComplete: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(stickerId) {
        viewModel.loadSticker(stickerId)
    }

    val saveFailedMessage = stringResource(R.string.text_sticker_save_failed)
    val showSaveFailed = {
        Toast.makeText(context, saveFailedMessage, Toast.LENGTH_LONG).show()
    }

    when (val state = uiState) {
        is EditStickerUiState.Loading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        is EditStickerUiState.Error -> {
            ErrorScreen(state.message, onBack = onCancel)
        }
        is EditStickerUiState.Success -> {
            var activeTool by remember { mutableStateOf(EditTool.Overview) }

            when (activeTool) {
                EditTool.Overview -> {
                    EditOverviewScreen(
                        currentUriString = state.currentUriString,
                        onSelectTool = { activeTool = it },
                        onOverwrite = {
                            viewModel.overwriteSticker(context, onComplete, showSaveFailed)
                        },
                        onSaveAsNew = {
                            viewModel.saveAsNewSticker(context, onComplete, showSaveFailed)
                        },
                        onCancel = onCancel,
                    )
                }
                EditTool.Crop -> {
                    CropScreen(
                        uriString = state.currentUriString,
                        onCropComplete = { croppedUri ->
                            viewModel.updateCurrentUri(croppedUri)
                            activeTool = EditTool.Overview
                        },
                        onCancel = { activeTool = EditTool.Overview },
                    )
                }
                EditTool.Erase -> {
                    EraseScreen(
                        uriString = state.currentUriString,
                        onEraseComplete = { newUri ->
                            viewModel.updateCurrentUri(newUri)
                            activeTool = EditTool.Overview
                        },
                        onCancel = { activeTool = EditTool.Overview },
                    )
                }
                EditTool.Filter -> {
                    FilterScreen(
                        uriString = state.currentUriString,
                        onApplyFilter = { newUri ->
                            viewModel.updateCurrentUri(newUri)
                            activeTool = EditTool.Overview
                        },
                        onCancel = { activeTool = EditTool.Overview },
                    )
                }
                EditTool.Text -> {
                    TextOverlayScreen(
                        uriString = state.currentUriString,
                        onApplyText = { newUri ->
                            viewModel.updateCurrentUri(newUri)
                            activeTool = EditTool.Overview
                        },
                        onCancel = { activeTool = EditTool.Overview },
                    )
                }
            }
        }
    }
}

@Composable
private fun EditOverviewScreen(
    currentUriString: String,
    onSelectTool: (EditTool) -> Unit,
    onOverwrite: () -> Unit,
    onSaveAsNew: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    // Off the main thread: decoding in composition stalled every return from a tool.
    val decoded = context.rememberDecodedImage(currentUriString)

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text(stringResource(R.string.text_edit_sticker)) },
                navigationIcon = {
                    TextButton(onClick = onCancel) {
                        Text(
                            stringResource(R.string.text_cancel),
                            color = StickyKeysTheme.colors.error,
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(StickyKeysTheme.spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.md),
        ) {
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(
                            StickyKeysTheme.colors.surfaceVariant,
                            StickyKeysTheme.shapes.medium,
                        ),
                contentAlignment = Alignment.Center,
            ) {
                when (decoded) {
                    is DecodedImage.Ready ->
                        Image(
                            bitmap = decoded.bitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.desc_edited_preview),
                            modifier = Modifier.fillMaxSize().padding(StickyKeysTheme.spacing.sm),
                        )
                    is DecodedImage.Failed ->
                        Text(
                            stringResource(R.string.text_image_load_failed),
                            color = StickyKeysTheme.colors.error,
                        )
                    is DecodedImage.Loading -> CircularProgressIndicator()
                }
            }

            // Tools options
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                OutlinedButton(onClick = {
                    onSelectTool(EditTool.Crop)
                }) { Text(stringResource(R.string.text_crop)) }
                OutlinedButton(onClick = {
                    onSelectTool(EditTool.Erase)
                }) { Text(stringResource(R.string.text_erase)) }
                OutlinedButton(onClick = {
                    onSelectTool(EditTool.Filter)
                }) { Text(stringResource(R.string.text_filter)) }
                OutlinedButton(onClick = {
                    onSelectTool(EditTool.Text)
                }) { Text(stringResource(R.string.text_text)) }
            }

            // Save choices
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.xs),
            ) {
                Button(
                    onClick = onOverwrite,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.text_overwrite_sticker))
                }
                OutlinedButton(
                    onClick = onSaveAsNew,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.text_save_as_new_sticker))
                }
            }
        }
    }
}
