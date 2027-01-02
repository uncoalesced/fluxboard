// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.di.IoDispatcher
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import com.uncoalesced.stickykeys.stickercore.editor.CropAspectPreset
import com.uncoalesced.stickykeys.stickercore.editor.CropShapeMask
import com.uncoalesced.stickykeys.stickercore.editor.FilterAdjustments
import com.uncoalesced.stickykeys.stickercore.editor.NormalizedCropRect
import com.uncoalesced.stickykeys.stickercore.editor.OutlineShadowConfig
import com.uncoalesced.stickykeys.stickercore.editor.StickerExportConfig
import com.uncoalesced.stickykeys.stickercore.editor.StickerGallerySaver
import com.uncoalesced.stickykeys.stickercore.editor.StickerTextOverlay
import com.uncoalesced.stickykeys.stickercore.editor.applyColorFilter
import com.uncoalesced.stickykeys.stickercore.editor.applyCropAndTransform
import com.uncoalesced.stickykeys.stickercore.editor.applyOutlineAndShadow
import com.uncoalesced.stickykeys.stickercore.editor.encodeStickerWithConfig
import com.uncoalesced.stickykeys.stickercore.editor.renderTextOverlay
import com.uncoalesced.stickykeys.stickercore.editor.transformedDimensions
import com.uncoalesced.stickykeys.stickercore.segmentation.OnnxSubjectSegmenter
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationDownloadBridge
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationDownloadProgress
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationManifest
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelSpec
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelStore
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationTier
import com.uncoalesced.stickykeys.ui.components.attempt
import com.uncoalesced.stickykeys.ui.components.decodeBitmap
import com.uncoalesced.stickykeys.ui.components.encodeStickerThumbnail
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject

/** Available tool tabs inside the single unified mini sticker editor. */
enum class StudioToolTab(
    val label: String,
) {
    CUTOUT("Cutout"),
    ERASE("Erase"),
    CROP("Crop"),
    OUTLINE("Outline"),
    TEXT("Text"),
    FILTERS("Filters"),
    EXPORT("Export"),
}

/** One erase or restore brush stroke in bitmap pixel space. */
data class StudioBrushStroke(
    val points: List<Pair<Float, Float>>,
    val widthPx: Float,
    val isRestore: Boolean,
    val softness: Float,
)

/** Cutout state scoped to the unified Studio editor. */
sealed interface StudioCutoutState {
    data object Idle : StudioCutoutState

    data object ModelMissing : StudioCutoutState

    data class Downloading(
        val progressPercent: Int,
        val statusLabel: String,
    ) : StudioCutoutState

    data class Running(
        val phaseLabel: String,
    ) : StudioCutoutState

    data class Done(
        val inferenceMs: Long,
    ) : StudioCutoutState

    data class Failed(
        val message: String,
    ) : StudioCutoutState
}

@HiltViewModel
class StickerStudioViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val repository: StickerRepository,
        private val store: SegmentationModelStore,
        private val segmenter: OnnxSubjectSegmenter,
        private val downloadBridge: SegmentationDownloadBridge,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        private val undoHistory =
            StickerStudioUndoStack<Bitmap>(
                maxEntries = StickerStudioUndoStack.DEFAULT_MAX_ENTRIES,
                // Rely on Android 8+ NativeAllocationRegistry rather than manual Bitmap.recycle()
                // so evicting undo frames never races concurrent background outline preview renders.
                onEvict = {},
            )

        private val _workingBitmap = MutableStateFlow<Bitmap?>(null)
        val workingBitmap: StateFlow<Bitmap?> = _workingBitmap.asStateFlow()

        private val _originalBitmap = MutableStateFlow<Bitmap?>(null)
        val originalBitmap: StateFlow<Bitmap?> = _originalBitmap.asStateFlow()

        private val _isLoading = MutableStateFlow(true)
        val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

        private val _loadError = MutableStateFlow<String?>(null)
        val loadError: StateFlow<String?> = _loadError.asStateFlow()

        private val _isSaving = MutableStateFlow(false)
        val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

        private val _canUndo = MutableStateFlow(false)
        val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

        private val _canRedo = MutableStateFlow(false)
        val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

        private val _editingSticker = MutableStateFlow<Sticker?>(null)
        val editingSticker: StateFlow<Sticker?> = _editingSticker.asStateFlow()

        private val _activeTab = MutableStateFlow(StudioToolTab.CUTOUT)
        val activeTab: StateFlow<StudioToolTab> = _activeTab.asStateFlow()

        private val _cutoutState = MutableStateFlow<StudioCutoutState>(StudioCutoutState.Idle)
        val cutoutState: StateFlow<StudioCutoutState> = _cutoutState.asStateFlow()

        private val _studioSpec = MutableStateFlow<SegmentationModelSpec?>(null)
        val studioSpec: StateFlow<SegmentationModelSpec?> = _studioSpec.asStateFlow()

        private val _exportConfig = MutableStateFlow(StickerExportConfig())
        val exportConfig: StateFlow<StickerExportConfig> = _exportConfig.asStateFlow()

        private val _estimatedBytes = MutableStateFlow<Int?>(null)
        val estimatedBytes: StateFlow<Int?> = _estimatedBytes.asStateFlow()

        private val bitmapMutex = Mutex()
        private var manifest: SegmentationManifest? = null
        private var installedIds: Set<String> = emptySet()
        private var activeInferenceJob: Job? = null
        private var activeEditJob: Job? = null
        private var downloadObserverJob: Job? = null
        private var previewEstimateJob: Job? = null
        private var loadedKey: String? = null
        private var hasAutoStartedDownload = false
        private var hasAppliedCutout = false

        val hasCutoutApplied: Boolean get() = hasAppliedCutout

        init {
            viewModelScope.launch {
                val loaded =
                    withContext(ioDispatcher) {
                        runCatching { segmenter.loadManifest() }.getOrNull()
                    }
                manifest = loaded
                val spec = loaded?.findByTier(SegmentationTier.STUDIO)
                _studioSpec.value = spec
                if (loaded != null) {
                    store.setSelectedTier(SegmentationTier.STUDIO)
                    installedIds = withContext(ioDispatcher) { store.installedModelIds(loaded) }
                    observeDownloads(loaded)
                    if (spec != null && spec.id !in installedIds) {
                        _cutoutState.value = StudioCutoutState.ModelMissing
                    }
                }
            }
        }

        private fun observeDownloads(loaded: SegmentationManifest) {
            downloadObserverJob?.cancel()
            val perModelFlows = loaded.models.map { downloadBridge.observeDownload(it.id) }
            downloadObserverJob =
                viewModelScope.launch {
                    combine(perModelFlows) { arr -> arr.associateBy { it.modelId } }
                        .collect { map: Map<String, SegmentationDownloadProgress> ->
                            val spec = _studioSpec.value ?: return@collect
                            val prog = map[spec.id] ?: return@collect
                            if (prog.isRunning) {
                                _cutoutState.value =
                                    StudioCutoutState.Downloading(
                                        progressPercent = prog.progressPercent.coerceIn(0, 100),
                                        statusLabel = "Downloading Studio model...",
                                    )
                            } else if (prog.progressPercent == 100) {
                                val refreshed =
                                    withContext(ioDispatcher) {
                                        store.installedModelIds(loaded)
                                    }
                                installedIds = refreshed
                                if (spec.id in refreshed &&
                                    _cutoutState.value is StudioCutoutState.Downloading
                                ) {
                                    _cutoutState.value = StudioCutoutState.Idle
                                    runCutout()
                                }
                            } else if (!prog.errorMessage.isNullOrBlank()) {
                                _cutoutState.value =
                                    StudioCutoutState.Failed(
                                        prog.errorMessage ?: "Download failed",
                                    )
                            }
                        }
                }
        }

        fun loadFromUri(uriString: String) {
            val key = "uri:$uriString"
            if (loadedKey == key) return
            loadedKey = key
            _isLoading.value = true
            _loadError.value = null
            _editingSticker.value = null
            viewModelScope.launch {
                val decoded =
                    attempt {
                        withContext(ioDispatcher) {
                            context.decodeBitmap(uriString)
                        }
                    }.getOrNull()
                if (decoded == null) {
                    loadedKey = null
                    _loadError.value = "Could not open image"
                    _isLoading.value = false
                    return@launch
                }
                val installed = installLoadedBitmap(decoded, sticker = null)
                if (!installed) {
                    loadedKey = null
                    _loadError.value = "Not enough memory to open image"
                }
                _isLoading.value = false
            }
        }

        fun loadFromStickerId(stickerId: String) {
            val key = "sticker:$stickerId"
            if (loadedKey == key) return
            loadedKey = key
            _isLoading.value = true
            _loadError.value = null
            viewModelScope.launch {
                val sticker =
                    attempt {
                        withContext(ioDispatcher) {
                            repository.getStickerById(stickerId)?.takeIf { it.file.exists() }
                        }
                    }.getOrNull()
                if (sticker == null) {
                    loadedKey = null
                    _loadError.value = "Sticker not found"
                    _isLoading.value = false
                    return@launch
                }
                val decoded =
                    attempt {
                        withContext(ioDispatcher) {
                            context.decodeBitmap(Uri.fromFile(sticker.file).toString())
                        }
                    }.getOrNull()
                if (decoded == null) {
                    loadedKey = null
                    _loadError.value = "Could not decode sticker"
                    _isLoading.value = false
                    return@launch
                }
                val installed = installLoadedBitmap(decoded, sticker = sticker)
                if (!installed) {
                    loadedKey = null
                    _loadError.value = "Not enough memory to open sticker"
                }
                _isLoading.value = false
            }
        }

        private suspend fun installLoadedBitmap(
            decoded: Bitmap,
            sticker: Sticker?,
        ): Boolean {
            previewEstimateJob?.cancel()
            activeEditJob?.cancel()
            activeInferenceJob?.cancel()
            return bitmapMutex.withLock {
                clearAllBitmaps()
                val result =
                    attempt {
                        val mutable =
                            checkNotNull(decoded.copy(Bitmap.Config.ARGB_8888, true)) {
                                "Bitmap copy returned null"
                            }.apply { setHasAlpha(true) }
                        if (mutable !== decoded && !decoded.isRecycled) decoded.recycle()
                        val originalCopy =
                            checkNotNull(mutable.copy(Bitmap.Config.ARGB_8888, true)) {
                                "Original bitmap copy returned null"
                            }.apply { setHasAlpha(true) }
                        _editingSticker.value = sticker
                        _originalBitmap.value = originalCopy
                        _workingBitmap.value = mutable
                        hasAppliedCutout = false
                    }
                if (result.isFailure && !decoded.isRecycled) {
                    decoded.recycle()
                }
                refreshUndoFlags()
                scheduleExportEstimate()
                result.isSuccess
            }
        }

        fun selectTab(tab: StudioToolTab) {
            if (_isSaving.value) return
            _activeTab.value = tab
            if (tab == StudioToolTab.EXPORT) {
                scheduleExportEstimate(immediate = true)
            }
        }

        fun ensureModelOrRunCutout(allowMetered: Boolean = false) {
            if (_isSaving.value) return
            val loaded = manifest ?: return
            val spec = _studioSpec.value ?: loaded.findByTier(SegmentationTier.STUDIO) ?: return
            viewModelScope.launch {
                if (_isSaving.value) return@launch
                val installed = withContext(ioDispatcher) { store.installedModelIds(loaded) }
                installedIds = installed
                if (spec.id !in installed) {
                    hasAutoStartedDownload = true
                    _cutoutState.value = StudioCutoutState.Downloading(0, "Starting download...")
                    downloadBridge.enqueueDownload(spec.id, allowMetered)
                } else {
                    runCutout()
                }
            }
        }

        fun cancelCutoutDownload() {
            val spec = _studioSpec.value ?: return
            downloadBridge.cancelDownload(spec.id)
            _cutoutState.value = StudioCutoutState.ModelMissing
        }

        fun runCutout() {
            if (_isSaving.value) return
            val loaded = manifest ?: return
            val src = _originalBitmap.value ?: _workingBitmap.value ?: return
            val spec = store.resolveInstalledModel(loaded, SegmentationTier.STUDIO)
            if (spec == null) {
                _cutoutState.value = StudioCutoutState.ModelMissing
                if (!hasAutoStartedDownload) {
                    ensureModelOrRunCutout(allowMetered = false)
                }
                return
            }
            activeInferenceJob?.cancel()
            activeInferenceJob =
                viewModelScope.launch {
                    _cutoutState.value = StudioCutoutState.Running("Isolating subject...")
                    try {
                        val result =
                            segmenter.segmentWithModel(
                                source = src,
                                spec = spec,
                                onPhaseChange = { phase ->
                                    if (_cutoutState.value is StudioCutoutState.Running) {
                                        _cutoutState.value = StudioCutoutState.Running(phase)
                                    }
                                },
                            )
                        if (result == null) {
                            _cutoutState.value = StudioCutoutState.ModelMissing
                        } else if (_isSaving.value) {
                            if (!result.cutout.isRecycled &&
                                result.cutout !== _originalBitmap.value
                            ) {
                                result.cutout.recycle()
                            }
                            _cutoutState.value = StudioCutoutState.Idle
                        } else {
                            commitBitmapEdit(result.cutout)
                            hasAppliedCutout = true
                            _cutoutState.value = StudioCutoutState.Done(result.inferenceMs)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (t: Throwable) {
                        _cutoutState.value =
                            StudioCutoutState.Failed(t.message ?: "Cutout failed on this device")
                    }
                }
        }

        fun revertToOriginal() {
            if (_isSaving.value) return
            viewModelScope.launch {
                bitmapMutex.withLock {
                    if (_isSaving.value) return@withLock
                    val orig = _originalBitmap.value?.takeIf { !it.isRecycled } ?: return@withLock
                    val copy =
                        attempt {
                            checkNotNull(orig.copy(Bitmap.Config.ARGB_8888, true)) {
                                "Failed to copy original bitmap"
                            }.apply { setHasAlpha(true) }
                        }.getOrNull() ?: return@withLock
                    commitBitmapEditLocked(copy)
                    hasAppliedCutout = false
                    _cutoutState.value = StudioCutoutState.Idle
                }
            }
        }

        fun applyBrushStrokes(
            strokes: List<StudioBrushStroke>,
            onCommitted: () -> Unit = {},
        ) {
            if (strokes.isEmpty() || _isSaving.value) {
                onCommitted()
                return
            }
            activeEditJob =
                viewModelScope.launch {
                    bitmapMutex.withLock {
                        if (_isSaving.value) return@withLock
                        val current =
                            _workingBitmap.value?.takeIf { !it.isRecycled }
                                ?: return@withLock
                        val original = _originalBitmap.value?.takeIf { !it.isRecycled }
                        val updated =
                            attempt {
                                withContext(ioDispatcher) {
                                    val result =
                                        checkNotNull(
                                            current.copy(Bitmap.Config.ARGB_8888, true),
                                        ) { "Failed to copy bitmap for brush" }.apply {
                                            setHasAlpha(true)
                                        }
                                    val canvas = Canvas(result)
                                    val paint =
                                        Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                            style = Paint.Style.STROKE
                                            strokeJoin = Paint.Join.ROUND
                                            strokeCap = Paint.Cap.ROUND
                                        }
                                    for (stroke in strokes) {
                                        if (stroke.points.isEmpty()) continue
                                        val path =
                                            Path().apply {
                                                val first = stroke.points.first()
                                                moveTo(first.first, first.second)
                                                if (stroke.points.size == 1) {
                                                    lineTo(first.first, first.second + 0.01f)
                                                } else {
                                                    stroke.points.drop(1).forEach { (x, y) ->
                                                        lineTo(x, y)
                                                    }
                                                }
                                            }
                                        paint.strokeWidth = stroke.widthPx.coerceIn(4f, 160f)
                                        paint.maskFilter =
                                            if (stroke.softness > 0.05f) {
                                                BlurMaskFilter(
                                                    (stroke.widthPx * 0.4f * stroke.softness)
                                                        .coerceAtLeast(1f),
                                                    BlurMaskFilter.Blur.NORMAL,
                                                )
                                            } else {
                                                null
                                            }
                                        if (stroke.isRestore &&
                                            original != null &&
                                            !original.isRecycled
                                        ) {
                                            paint.xfermode = null
                                            paint.shader =
                                                BitmapShader(
                                                    original,
                                                    Shader.TileMode.CLAMP,
                                                    Shader.TileMode.CLAMP,
                                                )
                                        } else {
                                            paint.shader = null
                                            paint.xfermode =
                                                PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                                        }
                                        canvas.drawPath(path, paint)
                                    }
                                    result
                                }
                            }.getOrNull()
                        if (updated != null) {
                            commitBitmapEditLocked(updated)
                        }
                    }
                    onCommitted()
                }
        }

        fun applyCrop(
            rect: NormalizedCropRect,
            aspectPreset: CropAspectPreset,
            shapeMask: CropShapeMask,
            rotationDegrees: Int,
            flipHorizontal: Boolean,
            flipVertical: Boolean,
        ) {
            if (_isSaving.value) return
            activeEditJob =
                viewModelScope.launch {
                    bitmapMutex.withLock {
                        if (_isSaving.value) return@withLock
                        val current =
                            _workingBitmap.value?.takeIf { !it.isRecycled }
                                ?: return@withLock
                        val (displayW, displayH) =
                            transformedDimensions(
                                current.width,
                                current.height,
                                rotationDegrees,
                            )
                        val effectiveRect =
                            if (aspectPreset != CropAspectPreset.FREEFORM) {
                                rect.fittedToAspect(aspectPreset, displayW, displayH)
                            } else {
                                rect
                            }
                        val result =
                            attempt {
                                withContext(ioDispatcher) {
                                    applyCropAndTransform(
                                        source = current,
                                        rect = effectiveRect,
                                        shapeMask = shapeMask,
                                        rotationDegrees = rotationDegrees,
                                        flipHorizontal = flipHorizontal,
                                        flipVertical = flipVertical,
                                    )
                                }
                            }.getOrNull()
                        if (result != null) {
                            commitBitmapEditLocked(result)
                        }
                    }
                }
        }

        fun applyOutlineShadow(config: OutlineShadowConfig) {
            if (config.isIdentity || _isSaving.value) return
            activeEditJob =
                viewModelScope.launch {
                    bitmapMutex.withLock {
                        if (_isSaving.value) return@withLock
                        val current =
                            _workingBitmap.value?.takeIf { !it.isRecycled }
                                ?: return@withLock
                        val result =
                            attempt {
                                withContext(ioDispatcher) {
                                    applyOutlineAndShadow(current, config)
                                }
                            }.getOrNull()
                        if (result != null) {
                            commitBitmapEditLocked(result)
                        }
                    }
                }
        }

        fun applyText(overlay: StickerTextOverlay) {
            if (overlay.text.isBlank() || _isSaving.value) return
            activeEditJob =
                viewModelScope.launch {
                    bitmapMutex.withLock {
                        if (_isSaving.value) return@withLock
                        val current =
                            _workingBitmap.value?.takeIf { !it.isRecycled }
                                ?: return@withLock
                        val result =
                            attempt {
                                withContext(ioDispatcher) {
                                    renderTextOverlay(current, overlay)
                                }
                            }.getOrNull()
                        if (result != null) {
                            commitBitmapEditLocked(result)
                        }
                    }
                }
        }

        fun applyFilter(adjustments: FilterAdjustments) {
            if (adjustments.isIdentity || _isSaving.value) return
            activeEditJob =
                viewModelScope.launch {
                    bitmapMutex.withLock {
                        if (_isSaving.value) return@withLock
                        val current =
                            _workingBitmap.value?.takeIf { !it.isRecycled }
                                ?: return@withLock
                        val result =
                            attempt {
                                withContext(ioDispatcher) {
                                    applyColorFilter(current, adjustments)
                                }
                            }.getOrNull()
                        if (result != null) {
                            commitBitmapEditLocked(result)
                        }
                    }
                }
        }

        fun updateExportConfig(transform: (StickerExportConfig) -> StickerExportConfig) {
            _exportConfig.value = transform(_exportConfig.value)
            scheduleExportEstimate()
        }

        fun undo() {
            if (_isSaving.value) return
            previewEstimateJob?.cancel()
            viewModelScope.launch {
                bitmapMutex.withLock {
                    if (_isSaving.value) return@withLock
                    val current = _workingBitmap.value ?: return@withLock
                    val restored = undoHistory.undo(current) ?: return@withLock
                    _workingBitmap.value = restored
                    refreshUndoFlags()
                    scheduleExportEstimate()
                }
            }
        }

        fun redo() {
            if (_isSaving.value) return
            previewEstimateJob?.cancel()
            viewModelScope.launch {
                bitmapMutex.withLock {
                    if (_isSaving.value) return@withLock
                    val current = _workingBitmap.value ?: return@withLock
                    val restored = undoHistory.redo(current) ?: return@withLock
                    _workingBitmap.value = restored
                    refreshUndoFlags()
                    scheduleExportEstimate()
                }
            }
        }

        fun saveSticker(
            overwrite: Boolean,
            onComplete: () -> Unit,
            onFailure: (String) -> Unit,
        ) {
            if (_workingBitmap.value == null || _isSaving.value) return
            _isSaving.value = true
            viewModelScope.launch {
                var snapshot: Bitmap? = null
                var res: Result<Unit> = Result.failure(IllegalStateException("Save aborted"))
                try {
                    snapshot =
                        bitmapMutex.withLock {
                            _workingBitmap.value
                                ?.takeIf { !it.isRecycled }
                                ?.copy(Bitmap.Config.ARGB_8888, false)
                        }
                    val bmp = snapshot
                    if (bmp == null) {
                        res = Result.failure(IllegalStateException("Could not read sticker bitmap"))
                    } else {
                        val config = _exportConfig.value
                        val existing = _editingSticker.value
                        res =
                            attempt {
                                withContext(ioDispatcher) {
                                    val encoded = encodeStickerWithConfig(bmp, config)
                                    val thumb = encodeStickerThumbnail(bmp)
                                    if (overwrite && existing != null) {
                                        // Mint a fresh UUID on overwrite so any previously
                                        // granted URI permission to the old sticker file cannot
                                        // read the newly edited sticker contents.
                                        val replacement =
                                            existing.copy(
                                                id = UUID.randomUUID().toString(),
                                                mimeType = "image/webp",
                                                file = File(""),
                                                thumbnailFile = File(""),
                                            )
                                        repository.saveSticker(replacement, encoded, thumb)
                                        repository.deleteSticker(existing.id)
                                    } else {
                                        repository.saveSticker(
                                            Sticker(
                                                id = UUID.randomUUID().toString(),
                                                packId = existing?.packId,
                                                categoryId = existing?.categoryId,
                                                isFavourite = false,
                                                createdAt = System.currentTimeMillis(),
                                                mimeType = "image/webp",
                                                file = File(""),
                                                thumbnailFile = File(""),
                                            ),
                                            encoded,
                                            thumb,
                                        )
                                    }
                                    Unit
                                }
                            }
                    }
                } finally {
                    if (snapshot != null && !snapshot.isRecycled) {
                        snapshot.recycle()
                    }
                    _isSaving.value = false
                }
                if (res.isSuccess) {
                    onComplete()
                } else {
                    onFailure(res.exceptionOrNull()?.message ?: "Could not save sticker")
                }
            }
        }

        fun saveToGallery(
            onComplete: () -> Unit,
            onFailure: (String) -> Unit,
        ) {
            if (_workingBitmap.value == null || _isSaving.value) return
            _isSaving.value = true
            viewModelScope.launch {
                var snapshot: Bitmap? = null
                var res: Result<Unit> = Result.failure(IllegalStateException("Save aborted"))
                try {
                    snapshot =
                        bitmapMutex.withLock {
                            _workingBitmap.value
                                ?.takeIf { !it.isRecycled }
                                ?.copy(Bitmap.Config.ARGB_8888, false)
                        }
                    val bmp = snapshot
                    if (bmp == null) {
                        res = Result.failure(IllegalStateException("Could not read sticker bitmap"))
                    } else {
                        val config = _exportConfig.value
                        res =
                            withContext(ioDispatcher) {
                                attempt {
                                    encodeStickerWithConfig(bmp, config)
                                }.fold(
                                    onSuccess = { bytes ->
                                        StickerGallerySaver
                                            .saveToGallery(
                                                context = context,
                                                bytes = bytes,
                                                mimeType = "image/webp",
                                                extension = "webp",
                                            ).map { Unit }
                                    },
                                    onFailure = { Result.failure(it) },
                                )
                            }
                    }
                } finally {
                    if (snapshot != null && !snapshot.isRecycled) {
                        snapshot.recycle()
                    }
                    _isSaving.value = false
                }
                if (res.isSuccess) {
                    onComplete()
                } else {
                    onFailure(res.exceptionOrNull()?.message ?: "Could not save to Gallery")
                }
            }
        }

        private fun commitBitmapEdit(newBitmap: Bitmap) {
            viewModelScope.launch {
                bitmapMutex.withLock {
                    commitBitmapEditLocked(newBitmap)
                }
            }
        }

        private fun commitBitmapEditLocked(newBitmap: Bitmap) {
            val previous = _workingBitmap.value
            if (previous != null && previous !== newBitmap && !previous.isRecycled) {
                undoHistory.pushUndo(previous)
            }
            _workingBitmap.value = newBitmap
            refreshUndoFlags()
            scheduleExportEstimate()
        }

        private fun refreshUndoFlags() {
            _canUndo.value = undoHistory.canUndo
            _canRedo.value = undoHistory.canRedo
        }

        private fun scheduleExportEstimate(immediate: Boolean = false) {
            if (_activeTab.value != StudioToolTab.EXPORT) return
            val config = _exportConfig.value
            previewEstimateJob?.cancel()
            previewEstimateJob =
                viewModelScope.launch {
                    if (!immediate) delay(250L)
                    val size =
                        bitmapMutex.withLock {
                            val current =
                                _workingBitmap.value?.takeIf { !it.isRecycled }
                                    ?: return@withLock null
                            attempt {
                                withContext(ioDispatcher) {
                                    encodeStickerWithConfig(current, config).size
                                }
                            }.getOrNull()
                        }
                    _estimatedBytes.value = size
                }
        }

        private fun clearAllBitmaps() {
            undoHistory.clear()
            // Clear references without manual recycle(): background ONNX inference or outline
            // renders may still hold a snapshot reference until cancellation winds down.
            _workingBitmap.value = null
            _originalBitmap.value = null
        }

        override fun onCleared() {
            activeInferenceJob?.cancel()
            activeEditJob?.cancel()
            downloadObserverJob?.cancel()
            previewEstimateJob?.cancel()
            clearAllBitmaps()
            segmenter.releaseIfIdle()
            super.onCleared()
        }
    }
