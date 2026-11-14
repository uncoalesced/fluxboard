// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.creation

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.di.IoDispatcher
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import com.uncoalesced.stickykeys.stickercore.ml.StickerSegmentationPipeline
import com.uncoalesced.stickykeys.ui.components.attempt
import com.uncoalesced.stickykeys.ui.components.decodeBitmap
import com.uncoalesced.stickykeys.ui.components.encodeStickerImage
import com.uncoalesced.stickykeys.ui.components.encodeStickerThumbnail
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject

sealed interface CutoutUiState {
    data object Loading : CutoutUiState
    data class Ready(
        val originalBitmap: Bitmap,
        val rawCutoutBitmap: Bitmap,
        val displayBitmap: Bitmap,
        val hasDieCutBorder: Boolean,
        val originalUriString: String,
    ) : CutoutUiState
    data class Error(val message: String) : CutoutUiState
}

@HiltViewModel
class CutoutPreviewViewModel
    @Inject
    constructor(
        private val pipeline: StickerSegmentationPipeline,
        private val repository: StickerRepository,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {

        private val _uiState = MutableStateFlow<CutoutUiState>(CutoutUiState.Loading)
        val uiState: StateFlow<CutoutUiState> = _uiState.asStateFlow()

        fun loadAndProcess(context: Context, uriString: String) {
            if (_uiState.value is CutoutUiState.Ready) return

            viewModelScope.launch {
                _uiState.value = CutoutUiState.Loading
                try {
                    val sourceBitmap = withContext(ioDispatcher) {
                        context.decodeBitmap(uriString, mutable = false)
                    } ?: run {
                        _uiState.value = CutoutUiState.Error("Could not decode selected image")
                        return@launch
                    }

                    val result = pipeline.processImage(sourceBitmap)
                    _uiState.value = CutoutUiState.Ready(
                        originalBitmap = result.originalBitmap,
                        rawCutoutBitmap = result.cutoutBitmap,
                        displayBitmap = result.cutoutBitmap,
                        hasDieCutBorder = false,
                        originalUriString = uriString,
                    )
                } catch (e: Exception) {
                    _uiState.value = CutoutUiState.Error(e.localizedMessage ?: "Segmentation failed")
                }
            }
        }

        fun setDieCutBorder(enabled: Boolean) {
            val state = _uiState.value as? CutoutUiState.Ready ?: return
            if (state.hasDieCutBorder == enabled) return

            viewModelScope.launch {
                val newDisplay = withContext(ioDispatcher) {
                    pipeline.applyDieCut(state.rawCutoutBitmap, enabled)
                }
                _uiState.value = state.copy(
                    displayBitmap = newDisplay,
                    hasDieCutBorder = enabled,
                )
            }
        }

        fun saveSticker(
            bitmap: Bitmap,
            onComplete: () -> Unit,
            onFailure: () -> Unit,
        ) {
            viewModelScope.launch {
                val saved = attempt {
                    withContext(ioDispatcher) {
                        val sticker = Sticker(
                            id = UUID.randomUUID().toString(),
                            packId = null,
                            categoryId = null,
                            isFavourite = false,
                            createdAt = System.currentTimeMillis(),
                            mimeType = "image/webp",
                            file = File(""),
                            thumbnailFile = File(""),
                        )
                        repository.saveSticker(
                            sticker,
                            encodeStickerImage(bitmap),
                            encodeStickerThumbnail(bitmap),
                        )
                    }
                }
                if (saved.isSuccess) {
                    onComplete()
                } else {
                    onFailure()
                }
            }
        }

        fun prepareTouchUp(
            context: Context,
            onReady: (origUri: String, segUri: String) -> Unit,
        ) {
            val state = _uiState.value as? CutoutUiState.Ready ?: return
            viewModelScope.launch {
                val (origUri, segUri) = withContext(ioDispatcher) {
                    val tempDir = File(context.cacheDir, "sticker_touchup").apply { if (!exists()) mkdirs() }
                    val origFile = File(tempDir, "orig_${UUID.randomUUID()}.png")
                    val segFile = File(tempDir, "seg_${UUID.randomUUID()}.png")

                    FileOutputStream(origFile).use { out ->
                        state.originalBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    FileOutputStream(segFile).use { out ->
                        state.rawCutoutBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }

                    Uri.fromFile(origFile).toString() to Uri.fromFile(segFile).toString()
                }
                onReady(origUri, segUri)
            }
        }
    }
