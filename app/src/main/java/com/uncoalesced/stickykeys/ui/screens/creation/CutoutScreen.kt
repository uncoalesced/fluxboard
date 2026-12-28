// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.creation

import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.LocalAnimatorScale
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.Watermelon
import com.uncoalesced.stickykeys.keyboardcore.theme.isReducedMotion
import com.uncoalesced.stickykeys.stickercore.segmentation.OnnxSubjectSegmenter
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationDownloadBridge
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationDownloadProgress
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationManifest
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelSpec
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelStore
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationTier
import com.uncoalesced.stickykeys.stickercore.segmentation.formatModelSizeMb
import com.uncoalesced.stickykeys.ui.components.DecodedImage
import com.uncoalesced.stickykeys.ui.components.ErrorScreen
import com.uncoalesced.stickykeys.ui.components.LoadingScreen
import com.uncoalesced.stickykeys.ui.components.attempt
import com.uncoalesced.stickykeys.ui.components.decodeBitmap
import com.uncoalesced.stickykeys.ui.components.writeBitmapToCache
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

private val ScanCyanGlow = Color(0xFF4CE8FF)
private const val WIPE_REVEAL_MS = 650
private const val SCAN_SWEEP_MS = 1450

sealed interface CutoutStage {
    data object Loading : CutoutStage

    data object NoModelInstalled : CutoutStage

    data class Running(
        val modelSpec: SegmentationModelSpec,
        val phaseLabel: String,
    ) : CutoutStage

    data class Ready(
        val cutout: Bitmap,
        val modelSpec: SegmentationModelSpec,
        val inferenceMs: Long,
    ) : CutoutStage

    data class Failed(
        val message: String,
    ) : CutoutStage
}

@HiltViewModel
class CutoutViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val store: SegmentationModelStore,
        private val segmenter: OnnxSubjectSegmenter,
        private val downloadBridge: SegmentationDownloadBridge,
    ) : ViewModel() {
        private val _manifest = MutableStateFlow<SegmentationManifest?>(null)
        val manifest: StateFlow<SegmentationManifest?> = _manifest.asStateFlow()

        private val _installedIds = MutableStateFlow<Set<String>>(emptySet())
        val installedIds: StateFlow<Set<String>> = _installedIds.asStateFlow()

        private val _selectedTier = MutableStateFlow(store.getSelectedTier())
        val selectedTier: StateFlow<SegmentationTier> = _selectedTier.asStateFlow()

        private val _stage = MutableStateFlow<CutoutStage>(CutoutStage.Loading)
        val stage: StateFlow<CutoutStage> = _stage.asStateFlow()

        private val _downloads =
            MutableStateFlow<Map<String, SegmentationDownloadProgress>>(emptyMap())
        val downloads: StateFlow<Map<String, SegmentationDownloadProgress>> =
            _downloads.asStateFlow()

        private var activeInferenceJob: Job? = null
        private var downloadObserverJob: Job? = null
        private var sourceDecodeJob: Job? = null
        private var cachedSourceUri: String? = null
        private var lastSource: Bitmap? = null
        private var hasAutoStartedForSource = false

        private val _sourceState = MutableStateFlow<DecodedImage>(DecodedImage.Loading)
        val sourceState: StateFlow<DecodedImage> = _sourceState.asStateFlow()

        init {
            viewModelScope.launch {
                val loaded =
                    withContext(Dispatchers.IO) {
                        runCatching { segmenter.loadManifest() }.getOrNull()
                    }
                _manifest.value = loaded
                if (loaded == null) {
                    _stage.value = CutoutStage.NoModelInstalled
                    return@launch
                }
                val installed = withContext(Dispatchers.IO) { store.installedModelIds(loaded) }
                _installedIds.value = installed
                observeDownloads(loaded)
                if (installed.isEmpty()) {
                    _stage.value = CutoutStage.NoModelInstalled
                } else {
                    lastSource?.let { src ->
                        if (!hasAutoStartedForSource) {
                            hasAutoStartedForSource = true
                            runSegmentation(src, _selectedTier.value)
                        }
                    }
                }
            }
        }

        private fun observeDownloads(manifest: SegmentationManifest) {
            downloadObserverJob?.cancel()
            val perModelFlows = manifest.models.map { downloadBridge.observeDownload(it.id) }
            downloadObserverJob =
                viewModelScope.launch {
                    combine(perModelFlows) { arr -> arr.associateBy { it.modelId } }
                        .stateIn(
                            scope = viewModelScope,
                            started = SharingStarted.WhileSubscribed(5_000L),
                            initialValue = emptyMap(),
                        ).collect { map ->
                            val previous = _downloads.value
                            _downloads.value = map
                            val justFinished =
                                map.values.any { prog ->
                                    val prev = previous[prog.modelId]
                                    prev?.isRunning == true &&
                                        !prog.isRunning &&
                                        prog.progressPercent == 100
                                }
                            if (justFinished) {
                                val refreshed =
                                    withContext(Dispatchers.IO) {
                                        store.installedModelIds(manifest)
                                    }
                                _installedIds.value = refreshed
                                val completedSpec =
                                    map.values
                                        .firstOrNull { prevDone ->
                                            previous[prevDone.modelId]?.isRunning == true &&
                                                !prevDone.isRunning &&
                                                prevDone.progressPercent == 100
                                        }?.let { manifest.findModel(it.modelId) }
                                if (completedSpec != null) {
                                    _selectedTier.value = completedSpec.tier
                                    store.setSelectedTier(completedSpec.tier)
                                }
                                val src = lastSource
                                if (src != null &&
                                    _stage.value is CutoutStage.NoModelInstalled &&
                                    refreshed.isNotEmpty()
                                ) {
                                    runSegmentation(src, _selectedTier.value)
                                }
                            }
                        }
                }
        }

        fun loadSourceIfNeeded(uriString: String) {
            if (cachedSourceUri == uriString && _sourceState.value is DecodedImage.Ready) return
            if (cachedSourceUri != uriString) {
                sourceDecodeJob?.cancel()
                cachedSourceUri = uriString
                hasAutoStartedForSource = false
                lastSource = null
            }
            if (sourceDecodeJob?.isActive == true) return
            sourceDecodeJob =
                viewModelScope.launch {
                    _sourceState.value = DecodedImage.Loading
                    val bmp = withContext(Dispatchers.IO) { context.decodeBitmap(uriString) }
                    if (cachedSourceUri != uriString) return@launch
                    if (bmp == null) {
                        _sourceState.value = DecodedImage.Failed
                    } else {
                        _sourceState.value = DecodedImage.Ready(bmp)
                        onSourceReady(bmp)
                    }
                }
        }

        fun onSourceReady(source: Bitmap) {
            if (lastSource === source && hasAutoStartedForSource) return
            lastSource = source
            val loaded = _manifest.value ?: return
            if (_installedIds.value.isEmpty()) {
                _stage.value = CutoutStage.NoModelInstalled
                return
            }
            if (!hasAutoStartedForSource) {
                hasAutoStartedForSource = true
                runSegmentation(source, _selectedTier.value)
            }
        }

        fun selectAndRunTier(
            source: Bitmap,
            tier: SegmentationTier,
        ) {
            _selectedTier.value = tier
            store.setSelectedTier(tier)
            val loaded = _manifest.value ?: return
            val spec = loaded.findByTier(tier)
            if (spec != null && spec.id in _installedIds.value) {
                runSegmentation(source, tier)
            }
        }

        fun runSegmentation(
            source: Bitmap,
            preferredTier: SegmentationTier = _selectedTier.value,
        ) {
            val loaded = _manifest.value ?: return
            val spec = store.resolveInstalledModel(loaded, preferredTier)
            if (spec == null) {
                _stage.value = CutoutStage.NoModelInstalled
                return
            }
            activeInferenceJob?.cancel()
            activeInferenceJob =
                viewModelScope.launch {
                    _stage.value = CutoutStage.Running(spec, "Isolating subject…")
                    try {
                        val result =
                            segmenter.segmentWithModel(
                                source = source,
                                spec = spec,
                                onPhaseChange = { phase ->
                                    val cur = _stage.value
                                    if (cur is CutoutStage.Running && cur.modelSpec.id == spec.id) {
                                        _stage.value = cur.copy(phaseLabel = phase)
                                    }
                                },
                            )
                        if (result == null) {
                            _stage.value = CutoutStage.NoModelInstalled
                        } else {
                            _stage.value =
                                CutoutStage.Ready(
                                    cutout = result.cutout,
                                    modelSpec = result.modelSpec,
                                    inferenceMs = result.inferenceMs,
                                )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (t: Throwable) {
                        _stage.value =
                            CutoutStage.Failed(t.message ?: "Cutout failed on this device")
                    }
                }
        }

        fun startDownload(
            modelId: String,
            allowMetered: Boolean = false,
        ) {
            downloadBridge.enqueueDownload(modelId, allowMetered)
        }

        fun cancelDownload(modelId: String) {
            downloadBridge.cancelDownload(modelId)
        }

        fun cancelInference() {
            activeInferenceJob?.cancel()
            activeInferenceJob = null
        }

        suspend fun exportCutoutToCache(bitmap: Bitmap): String? =
            attempt {
                withContext(Dispatchers.IO) {
                    writeBitmapToCache(context.cacheDir, "cutout", bitmap)
                }
            }.getOrNull()

        override fun onCleared() {
            sourceDecodeJob?.cancel()
            activeInferenceJob?.cancel()
            downloadObserverJob?.cancel()
            lastSource = null
            cachedSourceUri = null
            _sourceState.value = DecodedImage.Loading
            super.onCleared()
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CutoutScreen(
    uriString: String,
    onUseSticker: (String) -> Unit,
    onRefineEdges: (String) -> Unit,
    onSkipToEraser: (String) -> Unit,
    onCancel: () -> Unit,
    viewModel: CutoutViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    // Cached inside CutoutViewModel keyed by uriString so rotation never re-decodes 2048px.
    val decoded by viewModel.sourceState.collectAsStateWithLifecycle()
    LaunchedEffect(uriString) {
        viewModel.loadSourceIfNeeded(uriString)
    }
    val stage by viewModel.stage.collectAsStateWithLifecycle()
    val manifest by viewModel.manifest.collectAsStateWithLifecycle()
    val installedIds by viewModel.installedIds.collectAsStateWithLifecycle()
    val selectedTier by viewModel.selectedTier.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val saveFailedMessage = stringResource(R.string.text_sticker_save_failed)
    var isExporting by remember { mutableStateOf(false) }

    val currentDecoded = decoded
    if (currentDecoded is DecodedImage.Failed) {
        ErrorScreen(stringResource(R.string.text_image_load_failed), onBack = onCancel)
        return
    }
    if (currentDecoded !is DecodedImage.Ready) {
        LoadingScreen()
        return
    }
    val source = currentDecoded.bitmap

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.cutout_title)) },
                navigationIcon = {
                    TextButton(
                        onClick = {
                            viewModel.cancelInference()
                            onCancel()
                        },
                    ) {
                        Text(
                            stringResource(R.string.text_cancel),
                            color = StickyKeysTheme.colors.error,
                        )
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            viewModel.cancelInference()
                            onSkipToEraser(uriString)
                        },
                    ) {
                        Text(stringResource(R.string.cutout_manual_short))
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
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (val current = stage) {
                CutoutStage.Loading -> {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(StickyKeysTheme.shapes.large)
                                .background(StickyKeysTheme.colors.surface),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.cutout_preparing),
                            style = StickyKeysTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                CutoutStage.NoModelInstalled -> {
                    NoModelCutoutContent(
                        source = source,
                        manifest = manifest,
                        downloads = downloads,
                        onDownload = { id, allowMetered ->
                            viewModel.startDownload(id, allowMetered)
                        },
                        onCancelDownload = viewModel::cancelDownload,
                        onSkipToEraser = { onSkipToEraser(uriString) },
                    )
                }

                is CutoutStage.Running -> {
                    ScanningCutoutContent(
                        source = source,
                        modelSpec = current.modelSpec,
                        phaseLabel = current.phaseLabel,
                        onSkipToEraser = {
                            viewModel.cancelInference()
                            onSkipToEraser(uriString)
                        },
                    )
                }

                is CutoutStage.Ready -> {
                    val installedSpecs =
                        manifest
                            ?.models
                            ?.filter { it.id in installedIds }
                            .orEmpty()
                    ReadyCutoutContent(
                        source = source,
                        cutout = current.cutout,
                        modelSpec = current.modelSpec,
                        inferenceMs = current.inferenceMs,
                        installedSpecs = installedSpecs,
                        selectedTier = selectedTier,
                        isExporting = isExporting,
                        onSwitchTier = { tier -> viewModel.selectAndRunTier(source, tier) },
                        onUseSticker = {
                            if (isExporting) return@ReadyCutoutContent
                            isExporting = true
                            coroutineScope.launch {
                                val uri = viewModel.exportCutoutToCache(current.cutout)
                                isExporting = false
                                if (uri != null) {
                                    onUseSticker(uri)
                                } else {
                                    Toast
                                        .makeText(context, saveFailedMessage, Toast.LENGTH_LONG)
                                        .show()
                                }
                            }
                        },
                        onRefineEdges = {
                            if (isExporting) return@ReadyCutoutContent
                            isExporting = true
                            coroutineScope.launch {
                                val uri = viewModel.exportCutoutToCache(current.cutout)
                                isExporting = false
                                if (uri != null) {
                                    onRefineEdges(uri)
                                } else {
                                    Toast
                                        .makeText(context, saveFailedMessage, Toast.LENGTH_LONG)
                                        .show()
                                }
                            }
                        },
                    )
                }

                is CutoutStage.Failed -> {
                    FailedCutoutContent(
                        source = source,
                        message = current.message,
                        onRetry = { viewModel.runSegmentation(source, selectedTier) },
                        onSkipToEraser = { onSkipToEraser(uriString) },
                    )
                }
            }
        }
    }
}

@Composable
private fun NoModelCutoutContent(
    source: Bitmap,
    manifest: SegmentationManifest?,
    downloads: Map<String, SegmentationDownloadProgress>,
    onDownload: (String, Boolean) -> Unit,
    onCancelDownload: (String) -> Unit,
    onSkipToEraser: () -> Unit,
) {
    val imgBitmap = remember(source) { source.asImageBitmap() }
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.15f)
                .clip(StickyKeysTheme.shapes.large)
                .background(StickyKeysTheme.colors.surface),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = imgBitmap,
            contentDescription = stringResource(R.string.desc_preview),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(12.dp),
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.cutout_eyebrow).uppercase(),
            fontFamily = FluxMono,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            letterSpacing = 0.08.em,
            color = StickyKeysTheme.colors.primary,
        )
        Text(
            text = stringResource(R.string.cutout_no_model_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(R.string.cutout_no_model_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        manifest?.models?.forEach { spec ->
            val progress = downloads[spec.id]
            CutoutTierDownloadCard(
                spec = spec,
                progress = progress,
                onDownload = { allowMetered -> onDownload(spec.id, allowMetered) },
                onCancel = { onCancelDownload(spec.id) },
            )
        }
    }

    OutlinedButton(
        onClick = onSkipToEraser,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.cutout_skip_to_eraser))
    }
}

@Composable
private fun CutoutTierDownloadCard(
    spec: SegmentationModelSpec,
    progress: SegmentationDownloadProgress?,
    onDownload: (Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val isRunning = progress?.isRunning == true
    val error = progress?.errorMessage
    val needsMeteredConfirm = error?.contains("mobile data", ignoreCase = true) == true

    Surface(
        shape = StickyKeysTheme.shapes.medium,
        color = StickyKeysTheme.colors.surface,
        border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = spec.tier.displayLabel,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        TierBadge(label = spec.tier.qualityBadge)
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text =
                            "${formatModelSizeMb(spec.diskBytes)} · ${spec.license} · " +
                                "${spec.tensor.inputWidth}px",
                        fontFamily = FluxMono,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isRunning) {
                    TextButton(onClick = onCancel) {
                        Text(stringResource(R.string.text_cancel))
                    }
                } else {
                    Button(
                        onClick = { onDownload(needsMeteredConfirm) },
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = StickyKeysTheme.colors.primary,
                                contentColor = StickyKeysTheme.colors.onPrimary,
                            ),
                    ) {
                        Text(
                            if (needsMeteredConfirm) {
                                stringResource(R.string.cutout_download_anyway)
                            } else {
                                stringResource(R.string.cutout_download)
                            },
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

@Composable
private fun ScanningCutoutContent(
    source: Bitmap,
    modelSpec: SegmentationModelSpec,
    phaseLabel: String,
    onSkipToEraser: () -> Unit,
) {
    val reducedMotion = isReducedMotion(LocalAnimatorScale.current)
    val imgBitmap = remember(source) { source.asImageBitmap() }

    val sweepProgress =
        if (reducedMotion) {
            0.5f
        } else {
            val transition = rememberInfiniteTransition(label = "cutout-scan")
            transition
                .animateFloat(
                    initialValue = -0.35f,
                    targetValue = 1.35f,
                    animationSpec =
                        infiniteRepeatable(
                            animation = tween(SCAN_SWEEP_MS, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                    label = "scan-sweep",
                ).value
        }

    val calmPulseAlpha =
        if (reducedMotion) {
            0.22f
        } else {
            val transition = rememberInfiniteTransition(label = "cutout-pulse")
            transition
                .animateFloat(
                    initialValue = 0.35f,
                    targetValue = 0.85f,
                    animationSpec =
                        infiniteRepeatable(
                            animation = tween(900, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                    label = "scan-pulse",
                ).value
        }

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(StickyKeysTheme.shapes.large)
                .background(StickyKeysTheme.colors.surface)
                .drawWithContent {
                    drawContent()
                    if (reducedMotion) {
                        drawRect(color = Watermelon.copy(alpha = calmPulseAlpha * 0.45f))
                    } else {
                        val w = size.width
                        val h = size.height
                        val band = w * 0.36f
                        val center = sweepProgress * (w + h * 0.45f)
                        val start = Offset(center - band, 0f)
                        val end = Offset(center + band, h * 0.55f)
                        drawRect(
                            brush =
                                Brush.linearGradient(
                                    colors =
                                        listOf(
                                            Color.Transparent,
                                            ScanCyanGlow.copy(alpha = 0.24f),
                                            Watermelon.copy(alpha = 0.42f),
                                            Color.White.copy(alpha = 0.45f),
                                            Watermelon.copy(alpha = 0.26f),
                                            Color.Transparent,
                                        ),
                                    start = start,
                                    end = end,
                                ),
                        )
                        val lineX = sweepProgress * w
                        drawLine(
                            color = Color.White.copy(alpha = 0.72f),
                            start = Offset(lineX + band * 0.14f, 0f),
                            end = Offset(lineX - band * 0.28f, h),
                            strokeWidth = 2.dp.toPx(),
                        )
                    }
                    // Subtle corner reticle brackets
                    val len = 20.dp.toPx()
                    val stroke = 2.5.dp.toPx()
                    val inset = 12.dp.toPx()
                    val bracketColor = Watermelon.copy(alpha = calmPulseAlpha)
                    // Top-left
                    drawLine(bracketColor, Offset(inset, inset), Offset(inset + len, inset), stroke)
                    drawLine(bracketColor, Offset(inset, inset), Offset(inset, inset + len), stroke)
                    // Top-right
                    drawLine(
                        bracketColor,
                        Offset(size.width - inset, inset),
                        Offset(size.width - inset - len, inset),
                        stroke,
                    )
                    drawLine(
                        bracketColor,
                        Offset(size.width - inset, inset),
                        Offset(size.width - inset, inset + len),
                        stroke,
                    )
                    // Bottom-left
                    drawLine(
                        bracketColor,
                        Offset(inset, size.height - inset),
                        Offset(inset + len, size.height - inset),
                        stroke,
                    )
                    drawLine(
                        bracketColor,
                        Offset(inset, size.height - inset),
                        Offset(inset, size.height - inset - len),
                        stroke,
                    )
                    // Bottom-right
                    drawLine(
                        bracketColor,
                        Offset(size.width - inset, size.height - inset),
                        Offset(size.width - inset - len, size.height - inset),
                        stroke,
                    )
                    drawLine(
                        bracketColor,
                        Offset(size.width - inset, size.height - inset),
                        Offset(size.width - inset, size.height - inset - len),
                        stroke,
                    )
                },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = imgBitmap,
            contentDescription = stringResource(R.string.desc_preview),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(8.dp),
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = phaseLabel,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = stringResource(R.string.cutout_on_device_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TierBadge(label = modelSpec.tier.displayLabel.uppercase())
    }

    LinearProgressIndicator(
        modifier = Modifier.fillMaxWidth(),
        color = StickyKeysTheme.colors.primary,
    )

    OutlinedButton(
        onClick = onSkipToEraser,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.cutout_skip_to_eraser))
    }
}

@Composable
private fun ReadyCutoutContent(
    source: Bitmap,
    cutout: Bitmap,
    modelSpec: SegmentationModelSpec,
    inferenceMs: Long,
    installedSpecs: List<SegmentationModelSpec>,
    selectedTier: SegmentationTier,
    isExporting: Boolean,
    onSwitchTier: (SegmentationTier) -> Unit,
    onUseSticker: () -> Unit,
    onRefineEdges: () -> Unit,
) {
    val reducedMotion = isReducedMotion(LocalAnimatorScale.current)
    val sourceImg = remember(source) { source.asImageBitmap() }
    val cutoutImg = remember(cutout) { cutout.asImageBitmap() }

    var showOriginalToggle by remember { mutableStateOf(false) }
    var isHoldingOriginal by remember { mutableStateOf(false) }
    val showOriginal = showOriginalToggle || isHoldingOriginal

    val wipeProgress = remember(cutout) { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(cutout, reducedMotion) {
        if (reducedMotion) {
            wipeProgress.snapTo(1f)
        } else {
            wipeProgress.snapTo(0f)
            wipeProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(WIPE_REVEAL_MS, easing = FastOutSlowInEasing),
            )
        }
    }

    val liftedScale by animateFloatAsState(
        targetValue = if (showOriginal || reducedMotion) 1f else 1.04f,
        animationSpec =
            if (reducedMotion) {
                snap()
            } else {
                spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow,
                )
            },
        label = "cutout-spring-lift",
    )

    val liftShadow by animateDpAsState(
        targetValue = if (showOriginal || reducedMotion) 0.dp else 14.dp,
        animationSpec =
            if (reducedMotion) {
                snap()
            } else {
                spring(
                    dampingRatio = 0.72f,
                    stiffness = Spring.StiffnessMediumLow,
                )
            },
        label = "cutout-lift-shadow",
    )

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .shadow(liftShadow, StickyKeysTheme.shapes.large, clip = false)
                .clip(StickyKeysTheme.shapes.large)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            isHoldingOriginal = true
                            tryAwaitRelease()
                            isHoldingOriginal = false
                        },
                    )
                },
        contentAlignment = Alignment.Center,
    ) {
        CheckerboardBackground(modifier = Modifier.fillMaxSize())

        // Original photo underneath during wipe reveal or peek
        if (showOriginal || wipeProgress.value < 1f) {
            Image(
                bitmap = sourceImg,
                contentDescription = stringResource(R.string.cutout_original),
                contentScale = ContentScale.Fit,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(12.dp)
                        .graphicsLayer {
                            alpha = if (showOriginal) 1f else (1f - wipeProgress.value) * 0.85f
                        },
            )
        }

        AnimatedVisibility(
            visible = !showOriginal,
            enter = fadeIn(if (reducedMotion) snap() else tween(120)),
            exit = fadeOut(if (reducedMotion) snap() else tween(120)),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            val fraction = wipeProgress.value.coerceIn(0f, 1f)
                            val revealX = size.width * fraction
                            clipRect(right = revealX) {
                                this@drawWithContent.drawContent()
                            }
                            if (fraction > 0.01f && fraction < 0.99f) {
                                drawLine(
                                    color = Watermelon,
                                    start = Offset(revealX, 0f),
                                    end = Offset(revealX, size.height),
                                    strokeWidth = 2.dp.toPx(),
                                )
                            }
                        },
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = cutoutImg,
                    contentDescription = stringResource(R.string.desc_preview),
                    contentScale = ContentScale.Fit,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(12.dp)
                            .graphicsLayer {
                                scaleX = liftedScale
                                scaleY = liftedScale
                            },
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val elapsedSec = "%.1fs".format(inferenceMs / 1000.0)
        Text(
            text = "${modelSpec.tier.displayLabel} · $elapsedSec",
            fontFamily = FluxMono,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            shape = RoundedCornerShape(999.dp),
            color =
                if (showOriginal) {
                    StickyKeysTheme.colors.primary
                } else {
                    StickyKeysTheme.colors.surface
                },
            border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
            modifier =
                Modifier.clickable(role = Role.Switch) {
                    showOriginalToggle = !showOriginalToggle
                },
        ) {
            Text(
                text = stringResource(R.string.cutout_original),
                style = MaterialTheme.typography.labelMedium,
                color =
                    if (showOriginal) {
                        StickyKeysTheme.colors.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }

    if (installedSpecs.size > 1) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            installedSpecs.forEach { spec ->
                val active = spec.tier == selectedTier
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color =
                        if (active) {
                            StickyKeysTheme.colors.primary.copy(alpha = 0.16f)
                        } else {
                            StickyKeysTheme.colors.surface
                        },
                    border =
                        BorderStroke(
                            1.dp,
                            if (active) {
                                StickyKeysTheme.colors.primary
                            } else {
                                StickyKeysTheme.colors.outline
                            },
                        ),
                    modifier =
                        Modifier
                            .weight(1f)
                            .clickable(role = Role.RadioButton) {
                                if (!active && !isExporting) onSwitchTier(spec.tier)
                            },
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = spec.tier.displayLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color =
                                if (active) {
                                    StickyKeysTheme.colors.accentText
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                        )
                    }
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = onUseSticker,
            enabled = !isExporting,
            modifier = Modifier.fillMaxWidth(),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = StickyKeysTheme.colors.primary,
                    contentColor = StickyKeysTheme.colors.onPrimary,
                ),
        ) {
            Text(stringResource(R.string.cutout_use_sticker))
        }
        OutlinedButton(
            onClick = onRefineEdges,
            enabled = !isExporting,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.cutout_refine_edges))
        }
    }
}

@Composable
private fun FailedCutoutContent(
    source: Bitmap,
    message: String,
    onRetry: () -> Unit,
    onSkipToEraser: () -> Unit,
) {
    val imgBitmap = remember(source) { source.asImageBitmap() }
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .aspectRatio(1.1f)
                .clip(StickyKeysTheme.shapes.large)
                .background(StickyKeysTheme.colors.surface),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = imgBitmap,
            contentDescription = stringResource(R.string.desc_preview),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(12.dp),
        )
    }
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = StickyKeysTheme.colors.error,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(
            onClick = onSkipToEraser,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.cutout_manual_short))
        }
        Button(
            onClick = onRetry,
            modifier = Modifier.weight(1f),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = StickyKeysTheme.colors.primary,
                    contentColor = StickyKeysTheme.colors.onPrimary,
                ),
        ) {
            Text(stringResource(R.string.cutout_retry))
        }
    }
}

@Composable
private fun CheckerboardBackground(modifier: Modifier = Modifier) {
    val cellA = Color(0xFF2B2E36)
    val cellB = Color(0xFF3A3E48)
    Canvas(modifier = modifier) {
        val tile = 10.dp.toPx()
        val cols = (size.width / tile).toInt() + 1
        val rows = (size.height / tile).toInt() + 1
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                drawRect(
                    color = if ((r + c) % 2 == 0) cellA else cellB,
                    topLeft = Offset(c * tile, r * tile),
                    size = Size(tile, tile),
                )
            }
        }
    }
}

@Composable
private fun TierBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = StickyKeysTheme.colors.primary.copy(alpha = 0.14f),
    ) {
        Text(
            text = label,
            fontFamily = FluxMono,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            color = StickyKeysTheme.colors.accentText,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
