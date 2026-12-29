// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.studio

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.stickercore.editor.CropAspectPreset
import com.uncoalesced.stickykeys.stickercore.editor.CropShapeMask
import com.uncoalesced.stickykeys.stickercore.editor.FilterAdjustments
import com.uncoalesced.stickykeys.stickercore.editor.NormalizedCropRect
import com.uncoalesced.stickykeys.stickercore.editor.OutlineShadowConfig
import com.uncoalesced.stickykeys.stickercore.editor.ResizeMode
import com.uncoalesced.stickykeys.stickercore.editor.StickerExportConfig
import com.uncoalesced.stickykeys.stickercore.editor.StickerFilterPreset
import com.uncoalesced.stickykeys.stickercore.editor.StickerFontStyle
import com.uncoalesced.stickykeys.stickercore.editor.StickerTextOverlay
import com.uncoalesced.stickykeys.stickercore.editor.applyOutlineAndShadow
import com.uncoalesced.stickykeys.stickercore.editor.buildColorMatrixValues
import com.uncoalesced.stickykeys.stickercore.editor.normalizeQuarterRotation
import com.uncoalesced.stickykeys.stickercore.editor.transformedDimensions
import com.uncoalesced.stickykeys.stickercore.segmentation.formatModelSizeMb
import com.uncoalesced.stickykeys.ui.components.brandSliderColors
import com.uncoalesced.stickykeys.ui.components.brandSwitchColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import android.graphics.Color as AndroidColor

private val SWATCH_COLORS =
    listOf(
        AndroidColor.WHITE,
        AndroidColor.BLACK,
        AndroidColor.parseColor("#EF2D56"),
        AndroidColor.parseColor("#FFBE0B"),
        AndroidColor.parseColor("#3A86FF"),
        AndroidColor.parseColor("#06D6A0"),
        AndroidColor.parseColor("#8338EC"),
        AndroidColor.parseColor("#FF7F50"),
    )

/**
 * Single unified mini sticker editor (post-pick creation and existing sticker edit).
 *
 * Exposes all 7 optional tool tabs (`Cutout`, `Erase`, `Crop`, `Outline`, `Text`, `Filters`,
 * `Export`) in any order with live preview, Undo/Redo, Save to Library, and Save to Gallery.
 */
@Composable
fun StickerStudioScreen(
    sourceUriString: String? = null,
    stickerId: String? = null,
    viewModel: StickerStudioViewModel = hiltViewModel(),
    onComplete: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val workingBitmap by viewModel.workingBitmap.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val loadError by viewModel.loadError.collectAsStateWithLifecycle()
    val isSaving by viewModel.isSaving.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val canRedo by viewModel.canRedo.collectAsStateWithLifecycle()
    val editingSticker by viewModel.editingSticker.collectAsStateWithLifecycle()
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val cutoutState by viewModel.cutoutState.collectAsStateWithLifecycle()
    val studioSpec by viewModel.studioSpec.collectAsStateWithLifecycle()
    val exportConfig by viewModel.exportConfig.collectAsStateWithLifecycle()
    val estimatedBytes by viewModel.estimatedBytes.collectAsStateWithLifecycle()

    LaunchedEffect(sourceUriString, stickerId) {
        when {
            !stickerId.isNullOrBlank() -> viewModel.loadFromStickerId(stickerId)
            !sourceUriString.isNullOrBlank() -> viewModel.loadFromUri(sourceUriString)
        }
    }

    // Per-tab working controls (committed onto bitmap via Apply button).
    var brushSizePx by remember { mutableFloatStateOf(42f) }
    var brushSoftness by remember { mutableFloatStateOf(0.25f) }
    var brushIsRestore by remember { mutableStateOf(false) }
    val activeBrushPath = remember { mutableStateListOf<Pair<Float, Float>>() }
    var isCommittingBrush by remember { mutableStateOf(false) }

    var cropRect by remember { mutableStateOf(NormalizedCropRect.FULL) }
    var cropAspect by remember { mutableStateOf(CropAspectPreset.FREEFORM) }
    var cropMask by remember { mutableStateOf(CropShapeMask.RECT) }
    var cropRotation by remember { mutableIntStateOf(0) }
    var cropFlipH by remember { mutableStateOf(false) }
    var cropFlipV by remember { mutableStateOf(false) }

    var outlineConfig by remember { mutableStateOf(OutlineShadowConfig(outlineRadiusPx = 10)) }
    var outlinePreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var textOverlay by remember { mutableStateOf(StickerTextOverlay()) }
    var filterAdj by remember { mutableStateOf(FilterAdjustments()) }

    DisposableEffect(Unit) {
        onDispose {
            val prev = outlinePreviewBitmap
            outlinePreviewBitmap = null
            if (prev != null && !prev.isRecycled) {
                prev.recycle()
            }
        }
    }

    LaunchedEffect(activeTab, workingBitmap, outlineConfig) {
        val source = workingBitmap
        if (activeTab != StudioToolTab.OUTLINE ||
            outlineConfig.isIdentity ||
            source == null ||
            source.isRecycled
        ) {
            val prev = outlinePreviewBitmap
            outlinePreviewBitmap = null
            if (prev != null && !prev.isRecycled) {
                withFrameNanos { }
                if (!prev.isRecycled) prev.recycle()
            }
            return@LaunchedEffect
        }
        delay(120L)
        val rendered =
            withContext(Dispatchers.Default) {
                if (source.isRecycled) return@withContext null
                val maxSourceSide = max(source.width, source.height)
                val previewMax = 384
                val previewBmp =
                    if (maxSourceSide > previewMax) {
                        val scale = previewMax.toFloat() / maxSourceSide.toFloat()
                        val targetW = max(1, (source.width * scale).roundToInt())
                        val targetH = max(1, (source.height * scale).roundToInt())
                        Bitmap.createScaledBitmap(source, targetW, targetH, true)
                    } else {
                        source
                    }
                val scaleFactor = previewBmp.width.toFloat() / max(1, source.width).toFloat()
                val scaledOutlineRadius =
                    if (outlineConfig.outlineRadiusPx > 0) {
                        max(1, (outlineConfig.outlineRadiusPx * scaleFactor).roundToInt())
                    } else {
                        0
                    }
                val scaledShadowBlur =
                    if (outlineConfig.shadowEnabled && outlineConfig.shadowBlurPx > 0) {
                        max(1, (outlineConfig.shadowBlurPx * scaleFactor).roundToInt())
                    } else {
                        0
                    }
                val scaledConfig =
                    outlineConfig.copy(
                        outlineRadiusPx = scaledOutlineRadius,
                        shadowOffsetX = (outlineConfig.shadowOffsetX * scaleFactor).roundToInt(),
                        shadowOffsetY = (outlineConfig.shadowOffsetY * scaleFactor).roundToInt(),
                        shadowBlurPx = scaledShadowBlur,
                    )
                val result = applyOutlineAndShadow(previewBmp, scaledConfig, maxSidePx = 448)
                if (previewBmp !== source && !previewBmp.isRecycled) {
                    previewBmp.recycle()
                }
                result
            }
        val prev = outlinePreviewBitmap
        outlinePreviewBitmap = rendered
        if (prev != null && prev !== rendered && !prev.isRecycled) {
            withFrameNanos { }
            if (!prev.isRecycled) prev.recycle()
        }
    }

    val galleryPermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                viewModel.saveToGallery(
                    onComplete = {
                        Toast
                            .makeText(
                                context,
                                "Saved to Pictures/FluxBoard",
                                Toast.LENGTH_SHORT,
                            ).show()
                    },
                    onFailure = { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() },
                )
            } else {
                Toast
                    .makeText(
                        context,
                        "Storage permission is required to save to Gallery",
                        Toast.LENGTH_SHORT,
                    ).show()
            }
        }

    val onRequestSaveToGallery = {
        val needsLegacyPerm =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ) != PackageManager.PERMISSION_GRANTED
        if (needsLegacyPerm) {
            galleryPermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            viewModel.saveToGallery(
                onComplete = {
                    Toast
                        .makeText(
                            context,
                            "Saved to Pictures/FluxBoard",
                            Toast.LENGTH_SHORT,
                        ).show()
                },
                onFailure = { msg -> Toast.makeText(context, msg, Toast.LENGTH_LONG).show() },
            )
        }
    }

    // Pinch-zoom & pan for preview canvas (ImageToolbox zoomable pattern).
    var canvasZoom by remember { mutableFloatStateOf(1f) }
    var canvasPanX by remember { mutableFloatStateOf(0f) }
    var canvasPanY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(activeTab) {
        if (activeTab == StudioToolTab.ERASE ||
            activeTab == StudioToolTab.CROP ||
            activeTab == StudioToolTab.TEXT
        ) {
            canvasZoom = 1f
            canvasPanX = 0f
            canvasPanY = 0f
        }
    }

    val liveColorFilter =
        remember(activeTab, filterAdj) {
            if (activeTab == StudioToolTab.FILTERS && !filterAdj.isIdentity) {
                ColorFilter.colorMatrix(ColorMatrix(buildColorMatrixValues(filterAdj)))
            } else {
                null
            }
        }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(StickyKeysTheme.colors.background),
    ) {
        // Top Action Bar
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(StickyKeysTheme.colors.surface)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel) {
                Text("Close", color = StickyKeysTheme.colors.onSurfaceVariant)
            }
            Spacer(modifier = Modifier.weight(1f))
            TextButton(enabled = canUndo && !isSaving, onClick = { viewModel.undo() }) {
                Text("Undo")
            }
            TextButton(enabled = canRedo && !isSaving, onClick = { viewModel.redo() }) {
                Text("Redo")
            }
            Spacer(modifier = Modifier.width(4.dp))
            Button(
                enabled = workingBitmap != null && !isSaving,
                onClick = {
                    viewModel.saveSticker(
                        overwrite = editingSticker != null,
                        onComplete = {
                            Toast.makeText(context, "Sticker saved", Toast.LENGTH_SHORT).show()
                            onComplete()
                        },
                        onFailure = { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        },
                    )
                },
            ) {
                Text(if (isSaving) "Saving..." else "Save")
            }
        }

        // Center Preview Canvas
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, StickyKeysTheme.colors.outline, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isLoading -> {
                    CircularProgressIndicator(color = StickyKeysTheme.colors.primary)
                }
                loadError != null -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = loadError ?: "Unable to load image",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(onClick = onCancel) {
                            Text("Go back")
                        }
                    }
                }
                workingBitmap != null -> {
                    val bmp = workingBitmap!!
                    var containerSize by remember { mutableStateOf(IntSize.Zero) }
                    val checkerLight = StickyKeysTheme.colors.surface
                    val checkerDark = StickyKeysTheme.colors.surfaceVariant
                    val latestBmp by rememberUpdatedState(bmp)
                    val latestIsSaving by rememberUpdatedState(isSaving)
                    val latestCropRotation by rememberUpdatedState(cropRotation)
                    val latestCropRect by rememberUpdatedState(cropRect)
                    val latestCropAspect by rememberUpdatedState(cropAspect)
                    val latestTextOverlay by rememberUpdatedState(textOverlay)

                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .onSizeChanged { containerSize = it }
                                .then(
                                    when (activeTab) {
                                        StudioToolTab.ERASE ->
                                            Modifier.pointerInput(
                                                bmp,
                                                brushSizePx,
                                                brushIsRestore,
                                                brushSoftness,
                                            ) {
                                                detectDragGestures(
                                                    onDragStart = { start ->
                                                        if (!isCommittingBrush &&
                                                            !latestIsSaving
                                                        ) {
                                                            activeBrushPath.clear()
                                                            mapToBitmap(
                                                                start,
                                                                containerSize,
                                                                bmp.width,
                                                                bmp.height,
                                                            )?.let { activeBrushPath.add(it) }
                                                        }
                                                    },
                                                    onDrag = { change, _ ->
                                                        change.consume()
                                                        if (!isCommittingBrush &&
                                                            !latestIsSaving
                                                        ) {
                                                            mapToBitmap(
                                                                change.position,
                                                                containerSize,
                                                                bmp.width,
                                                                bmp.height,
                                                            )?.let { activeBrushPath.add(it) }
                                                        }
                                                    },
                                                    onDragEnd = {
                                                        if (activeBrushPath.isNotEmpty() &&
                                                            !isCommittingBrush &&
                                                            !latestIsSaving
                                                        ) {
                                                            val stroke =
                                                                StudioBrushStroke(
                                                                    points =
                                                                        activeBrushPath
                                                                            .toList(),
                                                                    widthPx = brushSizePx,
                                                                    isRestore = brushIsRestore,
                                                                    softness = brushSoftness,
                                                                )
                                                            isCommittingBrush = true
                                                            viewModel.applyBrushStrokes(
                                                                listOf(stroke),
                                                            ) {
                                                                activeBrushPath.clear()
                                                                isCommittingBrush = false
                                                            }
                                                        }
                                                    },
                                                    onDragCancel = {
                                                        activeBrushPath.clear()
                                                        isCommittingBrush = false
                                                    },
                                                )
                                            }
                                        StudioToolTab.CROP ->
                                            Modifier.pointerInput(bmp, containerSize) {
                                                detectDragGestures { change, dragAmount ->
                                                    change.consume()
                                                    val curBmp = latestBmp
                                                    val (dw, dh) =
                                                        transformedDimensions(
                                                            curBmp.width,
                                                            curBmp.height,
                                                            latestCropRotation,
                                                        )
                                                    val fit =
                                                        computeFitRect(
                                                            containerSize.width.toFloat(),
                                                            containerSize.height.toFloat(),
                                                            dw,
                                                            dh,
                                                        )
                                                    if (fit.width <= 0f ||
                                                        fit.height <= 0f
                                                    ) {
                                                        return@detectDragGestures
                                                    }
                                                    val curRect = latestCropRect
                                                    val curAspect = latestCropAspect
                                                    val eff =
                                                        if (curAspect !=
                                                            CropAspectPreset.FREEFORM
                                                        ) {
                                                            curRect.fittedToAspect(
                                                                curAspect,
                                                                dw,
                                                                dh,
                                                            )
                                                        } else {
                                                            curRect
                                                        }
                                                    val nx =
                                                        (change.position.x - fit.left) / fit.width
                                                    val ny =
                                                        (change.position.y - fit.top) / fit.height
                                                    val dx = dragAmount.x / fit.width
                                                    val dy = dragAmount.y / fit.height
                                                    val midX = (eff.left + eff.right) * 0.5f
                                                    val midY = (eff.top + eff.bottom) * 0.5f
                                                    cropRect =
                                                        curRect
                                                            .copy(
                                                                left =
                                                                    if (nx <
                                                                        midX
                                                                    ) {
                                                                        curRect.left + dx
                                                                    } else {
                                                                        curRect.left
                                                                    },
                                                                right =
                                                                    if (nx >=
                                                                        midX
                                                                    ) {
                                                                        curRect.right + dx
                                                                    } else {
                                                                        curRect.right
                                                                    },
                                                                top =
                                                                    if (ny <
                                                                        midY
                                                                    ) {
                                                                        curRect.top + dy
                                                                    } else {
                                                                        curRect.top
                                                                    },
                                                                bottom =
                                                                    if (ny >=
                                                                        midY
                                                                    ) {
                                                                        curRect.bottom + dy
                                                                    } else {
                                                                        curRect.bottom
                                                                    },
                                                            ).clamped()
                                                }
                                            }
                                        StudioToolTab.TEXT ->
                                            Modifier.pointerInput(bmp, containerSize) {
                                                detectTransformGestures { _, pan, zoom, rotation ->
                                                    val curBmp = latestBmp
                                                    val fitForText =
                                                        computeFitRect(
                                                            containerSize.width.toFloat(),
                                                            containerSize.height.toFloat(),
                                                            curBmp.width,
                                                            curBmp.height,
                                                        )
                                                    val w = max(1f, fitForText.width)
                                                    val h = max(1f, fitForText.height)
                                                    val curOverlay = latestTextOverlay
                                                    textOverlay =
                                                        curOverlay.copy(
                                                            normX =
                                                                (curOverlay.normX + pan.x / w)
                                                                    .coerceIn(
                                                                        0.05f,
                                                                        0.95f,
                                                                    ),
                                                            normY =
                                                                (curOverlay.normY + pan.y / h)
                                                                    .coerceIn(
                                                                        0.05f,
                                                                        0.95f,
                                                                    ),
                                                            scale =
                                                                (curOverlay.scale * zoom)
                                                                    .coerceIn(
                                                                        0.4f,
                                                                        4f,
                                                                    ),
                                                            rotationDeg =
                                                                curOverlay.rotationDeg + rotation,
                                                        )
                                                }
                                            }
                                        else ->
                                            Modifier.pointerInput(Unit) {
                                                detectTransformGestures { _, pan, zoom, _ ->
                                                    val nextZoom =
                                                        (canvasZoom * zoom).coerceIn(
                                                            1f,
                                                            5f,
                                                        )
                                                    canvasZoom = nextZoom
                                                    if (nextZoom <= 1.01f) {
                                                        canvasPanX = 0f
                                                        canvasPanY = 0f
                                                    } else {
                                                        canvasPanX =
                                                            (canvasPanX + pan.x).coerceIn(
                                                                -600f,
                                                                600f,
                                                            )
                                                        canvasPanY =
                                                            (canvasPanY + pan.y).coerceIn(
                                                                -600f,
                                                                600f,
                                                            )
                                                    }
                                                }
                                            }
                                    },
                                ),
                    ) {
                        val displayBmp =
                            if (activeTab == StudioToolTab.OUTLINE) {
                                outlinePreviewBitmap?.takeUnless { it.isRecycled } ?: bmp
                            } else {
                                bmp
                            }
                        val imageBitmap = remember(displayBmp) { displayBmp.asImageBitmap() }
                        val primaryColor = StickyKeysTheme.colors.primary

                        Canvas(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = canvasZoom
                                        scaleY = canvasZoom
                                        translationX = canvasPanX
                                        translationY = canvasPanY
                                    },
                        ) {
                            // Checkerboard transparency backdrop
                            val cell = 24f
                            val cols = (size.width / cell).toInt() + 1
                            val rows = (size.height / cell).toInt() + 1
                            for (r in 0 until rows) {
                                for (c in 0 until cols) {
                                    drawRect(
                                        color = if ((r + c) % 2 == 0) checkerLight else checkerDark,
                                        topLeft = Offset(c * cell, r * cell),
                                        size = Size(cell, cell),
                                    )
                                }
                            }

                            val fit = computeFitRect(size.width, size.height, bmp.width, bmp.height)
                            val drawFit =
                                if (displayBmp !== bmp) {
                                    computeFitRect(
                                        size.width,
                                        size.height,
                                        displayBmp.width,
                                        displayBmp.height,
                                    )
                                } else {
                                    fit
                                }
                            if (activeTab == StudioToolTab.CROP && !displayBmp.isRecycled) {
                                val (displayW, displayH) =
                                    transformedDimensions(
                                        displayBmp.width,
                                        displayBmp.height,
                                        cropRotation,
                                    )
                                val displayFit =
                                    computeFitRect(
                                        size.width,
                                        size.height,
                                        displayW,
                                        displayH,
                                    )
                                val s =
                                    min(
                                        size.width / max(1f, displayW.toFloat()),
                                        size.height / max(1f, displayH.toFloat()),
                                    )
                                val pivot =
                                    Offset(
                                        displayFit.left + displayFit.width * 0.5f,
                                        displayFit.top + displayFit.height * 0.5f,
                                    )
                                val drawW = displayBmp.width * s
                                val drawH = displayBmp.height * s
                                val dstLeft = pivot.x - drawW * 0.5f
                                val dstTop = pivot.y - drawH * 0.5f
                                withTransform({
                                    scale(
                                        scaleX = if (cropFlipH) -1f else 1f,
                                        scaleY = if (cropFlipV) -1f else 1f,
                                        pivot = pivot,
                                    )
                                    rotate(degrees = cropRotation.toFloat(), pivot = pivot)
                                }) {
                                    drawImage(
                                        image = imageBitmap,
                                        srcOffset = IntOffset.Zero,
                                        srcSize = IntSize(displayBmp.width, displayBmp.height),
                                        dstOffset =
                                            IntOffset(
                                                dstLeft.roundToInt(),
                                                dstTop.roundToInt(),
                                            ),
                                        dstSize =
                                            IntSize(
                                                max(1, drawW.roundToInt()),
                                                max(1, drawH.roundToInt()),
                                            ),
                                        colorFilter = liveColorFilter,
                                    )
                                }
                            } else if (!displayBmp.isRecycled) {
                                drawImage(
                                    image = imageBitmap,
                                    srcOffset = IntOffset.Zero,
                                    srcSize = IntSize(displayBmp.width, displayBmp.height),
                                    dstOffset =
                                        IntOffset(
                                            drawFit.left.roundToInt(),
                                            drawFit.top.roundToInt(),
                                        ),
                                    dstSize =
                                        IntSize(
                                            max(1, drawFit.width.roundToInt()),
                                            max(1, drawFit.height.roundToInt()),
                                        ),
                                    colorFilter = liveColorFilter,
                                )
                            }

                            // Live brush stroke preview in Erase tab
                            if (activeTab == StudioToolTab.ERASE && activeBrushPath.isNotEmpty()) {
                                val scale = fit.width / max(1, bmp.width).toFloat()
                                val path = Path()
                                activeBrushPath.forEachIndexed { idx, (bx, by) ->
                                    val sx = fit.left + bx * scale
                                    val sy = fit.top + by * scale
                                    if (idx == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
                                }
                                drawPath(
                                    path = path,
                                    color =
                                        if (brushIsRestore) {
                                            Color(0x9906D6A0)
                                        } else {
                                            primaryColor.copy(alpha = 0.65f)
                                        },
                                    style =
                                        Stroke(
                                            width = (brushSizePx * scale).coerceAtLeast(3f),
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round,
                                        ),
                                )
                            }

                            // Crop overlay frame in Crop tab
                            if (activeTab == StudioToolTab.CROP) {
                                val (displayW, displayH) =
                                    transformedDimensions(
                                        bmp.width,
                                        bmp.height,
                                        cropRotation,
                                    )
                                val displayFit =
                                    computeFitRect(
                                        size.width,
                                        size.height,
                                        displayW,
                                        displayH,
                                    )
                                val eff =
                                    if (cropAspect != CropAspectPreset.FREEFORM) {
                                        cropRect.fittedToAspect(
                                            cropAspect,
                                            displayW,
                                            displayH,
                                        )
                                    } else {
                                        cropRect
                                    }
                                val cl = displayFit.left + eff.left * displayFit.width
                                val ct = displayFit.top + eff.top * displayFit.height
                                val cw = eff.width * displayFit.width
                                val ch = eff.height * displayFit.height

                                // Translucent outside scrim
                                val scrim = Color.Black.copy(alpha = 0.55f)
                                if (ct > 0f) {
                                    drawRect(
                                        color = scrim,
                                        topLeft = Offset.Zero,
                                        size = Size(size.width, ct),
                                    )
                                }
                                val bottomY = ct + ch
                                if (bottomY < size.height) {
                                    drawRect(
                                        color = scrim,
                                        topLeft = Offset(0f, bottomY),
                                        size = Size(size.width, size.height - bottomY),
                                    )
                                }
                                if (cl > 0f && ch > 0f) {
                                    drawRect(
                                        color = scrim,
                                        topLeft = Offset(0f, ct),
                                        size = Size(cl, ch),
                                    )
                                }
                                val rightX = cl + cw
                                if (rightX < size.width && ch > 0f) {
                                    drawRect(
                                        color = scrim,
                                        topLeft = Offset(rightX, ct),
                                        size = Size(size.width - rightX, ch),
                                    )
                                }

                                // Crop bounds border
                                drawRect(
                                    color = primaryColor,
                                    topLeft = Offset(cl, ct),
                                    size = Size(cw, ch),
                                    style = Stroke(width = 2.dp.toPx()),
                                )

                                // Shape mask guide
                                when (cropMask) {
                                    CropShapeMask.ROUNDED_SQUARE -> {
                                        val r = min(cw, ch) * 0.2f
                                        drawRoundRect(
                                            color = Color.White.copy(alpha = 0.85f),
                                            topLeft = Offset(cl, ct),
                                            size = Size(cw, ch),
                                            cornerRadius = CornerRadius(r, r),
                                            style = Stroke(width = 2.dp.toPx()),
                                        )
                                    }
                                    CropShapeMask.CIRCLE -> {
                                        drawOval(
                                            color = Color.White.copy(alpha = 0.85f),
                                            topLeft = Offset(cl, ct),
                                            size = Size(cw, ch),
                                            style = Stroke(width = 2.dp.toPx()),
                                        )
                                    }
                                    CropShapeMask.RECT -> Unit
                                }

                                // Crisp L-shaped corner drag handles
                                val arm = min(18.dp.toPx(), min(cw, ch) * 0.35f)
                                val handleBg =
                                    Stroke(
                                        width = 5.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round,
                                    )
                                val handleFg =
                                    Stroke(
                                        width = 3.5.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round,
                                    )
                                val corners =
                                    Path().apply {
                                        // Top-left
                                        moveTo(cl, ct + arm)
                                        lineTo(cl, ct)
                                        lineTo(cl + arm, ct)
                                        // Top-right
                                        moveTo(rightX - arm, ct)
                                        lineTo(rightX, ct)
                                        lineTo(rightX, ct + arm)
                                        // Bottom-left
                                        moveTo(cl, bottomY - arm)
                                        lineTo(cl, bottomY)
                                        lineTo(cl + arm, bottomY)
                                        // Bottom-right
                                        moveTo(rightX - arm, bottomY)
                                        lineTo(rightX, bottomY)
                                        lineTo(rightX, bottomY - arm)
                                    }
                                drawPath(
                                    path = corners,
                                    color = primaryColor.copy(alpha = 0.7f),
                                    style = handleBg,
                                )
                                drawPath(
                                    path = corners,
                                    color = Color.White,
                                    style = handleFg,
                                )
                            }
                        }

                        // Live draggable text preview overlay
                        if (activeTab == StudioToolTab.TEXT && textOverlay.text.isNotBlank()) {
                            val density = LocalDensity.current
                            val fitForText =
                                computeFitRect(
                                    containerSize.width.toFloat(),
                                    containerSize.height.toFloat(),
                                    bmp.width,
                                    bmp.height,
                                )
                            val fitRatio =
                                min(fitForText.width, fitForText.height) /
                                    max(1, min(bmp.width, bmp.height)).toFloat()
                            val previewFontSp =
                                with(density) {
                                    (max(24f, min(bmp.width, bmp.height) * 0.14f) * fitRatio).toSp()
                                }
                            val clampedScale = textOverlay.scale.coerceIn(0.4f, 4f)
                            val scaledStrokePx =
                                (textOverlay.strokeWidthPx.coerceIn(0f, 36f) * fitRatio) /
                                    clampedScale
                            val previewFontFamily =
                                when (textOverlay.fontStyle) {
                                    StickerFontStyle.SERIF -> FontFamily.Serif
                                    StickerFontStyle.MONO -> FontFamily.Monospace
                                    else -> FontFamily.SansSerif
                                }
                            val previewFontWeight =
                                when (textOverlay.fontStyle) {
                                    StickerFontStyle.BOLD,
                                    StickerFontStyle.CONDENSED,
                                    -> FontWeight.Bold
                                    else -> FontWeight.Normal
                                }
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            translationX =
                                                fitForText.left +
                                                textOverlay.normX * fitForText.width -
                                                containerSize.width * 0.5f
                                            translationY =
                                                fitForText.top +
                                                textOverlay.normY * fitForText.height -
                                                containerSize.height * 0.5f
                                            scaleX = textOverlay.scale
                                            scaleY = textOverlay.scale
                                            rotationZ = textOverlay.rotationDeg
                                        },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    if (textOverlay.strokeWidthPx > 0.5f && scaledStrokePx > 0f) {
                                        Text(
                                            text = textOverlay.text,
                                            fontSize = previewFontSp,
                                            fontFamily = previewFontFamily,
                                            fontWeight = previewFontWeight,
                                            textAlign = TextAlign.Center,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                            style =
                                                LocalTextStyle.current.copy(
                                                    color = Color(textOverlay.strokeColorArgb),
                                                    drawStyle =
                                                        Stroke(
                                                            width = scaledStrokePx,
                                                            join = StrokeJoin.Round,
                                                            cap = StrokeCap.Round,
                                                        ),
                                                ),
                                        )
                                    }
                                    Text(
                                        text = textOverlay.text,
                                        color = Color(textOverlay.fillColorArgb),
                                        fontSize = previewFontSp,
                                        fontFamily = previewFontFamily,
                                        fontWeight = previewFontWeight,
                                        textAlign = TextAlign.Center,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        if (canvasZoom > 1.05f && activeTab != StudioToolTab.ERASE) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = StickyKeysTheme.colors.surface.copy(alpha = 0.85f),
                                modifier =
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(8.dp)
                                        .clickable {
                                            canvasZoom = 1f
                                            canvasPanX = 0f
                                            canvasPanY = 0f
                                        },
                            ) {
                                Text(
                                    text = "Reset zoom",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier =
                                        Modifier.padding(
                                            horizontal = 10.dp,
                                            vertical = 4.dp,
                                        ),
                                )
                            }
                        }

                        // Busy overlay during cutout inference
                        if (cutoutState is StudioCutoutState.Running) {
                            val running = cutoutState as StudioCutoutState.Running
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.45f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator(
                                        color = StickyKeysTheme.colors.primary,
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(running.phaseLabel, color = Color.White)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Active Tool Controls Panel
        Surface(
            color = StickyKeysTheme.colors.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                when (activeTab) {
                    StudioToolTab.CUTOUT ->
                        CutoutControls(
                            cutoutState = cutoutState,
                            modelSizeLabel =
                                studioSpec?.let { formatModelSizeMb(it.diskBytes) } ?: "~94 MB",
                            hasAppliedCutout = viewModel.hasCutoutApplied,
                            isSaving = isSaving,
                            onRunOrDownload = {
                                viewModel.ensureModelOrRunCutout(
                                    allowMetered = false,
                                )
                            },
                            onDownloadMetered = {
                                viewModel.ensureModelOrRunCutout(
                                    allowMetered = true,
                                )
                            },
                            onCancelDownload = { viewModel.cancelCutoutDownload() },
                            onRevertOriginal = { viewModel.revertToOriginal() },
                        )

                    StudioToolTab.ERASE ->
                        EraseControls(
                            brushSizePx = brushSizePx,
                            onBrushSizeChange = { brushSizePx = it },
                            brushSoftness = brushSoftness,
                            onSoftnessChange = { brushSoftness = it },
                            isRestore = brushIsRestore,
                            onModeChange = { brushIsRestore = it },
                        )

                    StudioToolTab.CROP -> {
                        val isCropModified =
                            normalizeQuarterRotation(cropRotation) != 0 ||
                                cropFlipH ||
                                cropFlipV ||
                                cropRect != NormalizedCropRect.FULL ||
                                cropAspect != CropAspectPreset.FREEFORM ||
                                cropMask != CropShapeMask.RECT
                        CropControls(
                            aspect = cropAspect,
                            onAspectChange = { cropAspect = it },
                            mask = cropMask,
                            onMaskChange = { cropMask = it },
                            rotationDegrees = cropRotation,
                            flipHorizontal = cropFlipH,
                            flipVertical = cropFlipV,
                            isCropModified = isCropModified,
                            isSaving = isSaving,
                            onRotateLeft = {
                                cropRotation = normalizeQuarterRotation(cropRotation - 90)
                            },
                            onRotateRight = {
                                cropRotation = normalizeQuarterRotation(cropRotation + 90)
                            },
                            onFlipH = { cropFlipH = !cropFlipH },
                            onFlipV = { cropFlipV = !cropFlipV },
                            onReset = {
                                cropRect = NormalizedCropRect.FULL
                                cropAspect = CropAspectPreset.FREEFORM
                                cropMask = CropShapeMask.RECT
                                cropRotation = 0
                                cropFlipH = false
                                cropFlipV = false
                            },
                            onApply = {
                                viewModel.applyCrop(
                                    rect = cropRect,
                                    aspectPreset = cropAspect,
                                    shapeMask = cropMask,
                                    rotationDegrees = cropRotation,
                                    flipHorizontal = cropFlipH,
                                    flipVertical = cropFlipV,
                                )
                                cropRotation = 0
                                cropFlipH = false
                                cropFlipV = false
                                cropRect = NormalizedCropRect.FULL
                            },
                        )
                    }

                    StudioToolTab.OUTLINE ->
                        OutlineControls(
                            config = outlineConfig,
                            isSaving = isSaving,
                            onConfigChange = { outlineConfig = it },
                            onApply = { viewModel.applyOutlineShadow(outlineConfig) },
                        )

                    StudioToolTab.TEXT ->
                        TextControls(
                            overlay = textOverlay,
                            isSaving = isSaving,
                            onOverlayChange = { textOverlay = it },
                            onApply = {
                                viewModel.applyText(textOverlay)
                                textOverlay = textOverlay.copy(text = "")
                            },
                        )

                    StudioToolTab.FILTERS ->
                        FilterControls(
                            adjustments = filterAdj,
                            isSaving = isSaving,
                            onAdjustmentsChange = { filterAdj = it },
                            onApply = {
                                viewModel.applyFilter(filterAdj)
                                filterAdj = FilterAdjustments()
                            },
                        )

                    StudioToolTab.EXPORT ->
                        ExportControls(
                            config = exportConfig,
                            estimatedBytes = estimatedBytes,
                            isEditingExisting = editingSticker != null,
                            isSaving = isSaving,
                            onConfigChange = { transform ->
                                viewModel.updateExportConfig(transform)
                            },
                            onSaveNew = {
                                viewModel.saveSticker(
                                    overwrite = false,
                                    onComplete = {
                                        Toast
                                            .makeText(
                                                context,
                                                "Saved to Stickers",
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        onComplete()
                                    },
                                    onFailure = { msg ->
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    },
                                )
                            },
                            onSaveToGallery = onRequestSaveToGallery,
                        )
                }
            }
        }

        // Bottom 7 Optional Tool Tabs
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(StickyKeysTheme.colors.surfaceVariant)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StudioToolTab.entries.forEach { tab ->
                FilterChip(
                    selected = activeTab == tab,
                    enabled = !isSaving,
                    onClick = { viewModel.selectTab(tab) },
                    label = { Text(tab.label, maxLines = 1) },
                )
            }
        }
    }
}

@Composable
private fun CutoutControls(
    cutoutState: StudioCutoutState,
    modelSizeLabel: String,
    hasAppliedCutout: Boolean,
    isSaving: Boolean,
    onRunOrDownload: () -> Unit,
    onDownloadMetered: () -> Unit,
    onCancelDownload: () -> Unit,
    onRevertOriginal: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Studio BiRefNet cutout ($modelSizeLabel, on-device)",
            style = MaterialTheme.typography.titleSmall,
        )
        when (cutoutState) {
            is StudioCutoutState.Downloading -> {
                LinearProgressIndicator(
                    progress = { cutoutState.progressPercent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${cutoutState.statusLabel} (${cutoutState.progressPercent}%)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(onClick = onCancelDownload) { Text("Cancel") }
                }
            }
            is StudioCutoutState.ModelMissing -> {
                Text(
                    "Studio model downloads once on first cutout use.",
                    style = MaterialTheme.typography.bodySmall,
                    color = StickyKeysTheme.colors.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !isSaving, onClick = onRunOrDownload) {
                        Text("Download & Cutout")
                    }
                    OutlinedButton(enabled = !isSaving, onClick = onDownloadMetered) {
                        Text("Use Mobile Data")
                    }
                }
            }
            is StudioCutoutState.Failed -> {
                Text(
                    cutoutState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Button(enabled = !isSaving, onClick = onRunOrDownload) { Text("Retry Cutout") }
            }
            is StudioCutoutState.Running -> {
                Text(cutoutState.phaseLabel, style = MaterialTheme.typography.bodySmall)
            }
            is StudioCutoutState.Done -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !isSaving, onClick = onRunOrDownload) {
                        Text("Re-run Cutout")
                    }
                    OutlinedButton(enabled = !isSaving, onClick = onRevertOriginal) {
                        Text("Revert Original")
                    }
                }
                Text(
                    "Done in ${cutoutState.inferenceMs} ms",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FluxMono,
                    color = StickyKeysTheme.colors.onSurfaceVariant,
                )
            }
            StudioCutoutState.Idle -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !isSaving, onClick = onRunOrDownload) {
                        Text("Remove Background")
                    }
                    if (hasAppliedCutout) {
                        OutlinedButton(enabled = !isSaving, onClick = onRevertOriginal) {
                            Text("Revert Original")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EraseControls(
    brushSizePx: Float,
    onBrushSizeChange: (Float) -> Unit,
    brushSoftness: Float,
    onSoftnessChange: (Float) -> Unit,
    isRestore: Boolean,
    onModeChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !isRestore,
                onClick = { onModeChange(false) },
                label = { Text("Erase") },
            )
            FilterChip(
                selected = isRestore,
                onClick = { onModeChange(true) },
                label = { Text("Restore") },
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Size",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(64.dp),
            )
            Slider(
                value = brushSizePx,
                onValueChange = onBrushSizeChange,
                valueRange = 8f..120f,
                colors = brandSliderColors(),
                modifier = Modifier.weight(1f),
            )
            Text(
                "${brushSizePx.roundToInt()}px",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FluxMono,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Softness",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(64.dp),
            )
            Slider(
                value = brushSoftness,
                onValueChange = onSoftnessChange,
                valueRange = 0f..1f,
                colors = brandSliderColors(),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CropControls(
    aspect: CropAspectPreset,
    onAspectChange: (CropAspectPreset) -> Unit,
    mask: CropShapeMask,
    onMaskChange: (CropShapeMask) -> Unit,
    rotationDegrees: Int,
    flipHorizontal: Boolean,
    flipVertical: Boolean,
    isCropModified: Boolean,
    isSaving: Boolean,
    onRotateLeft: () -> Unit,
    onRotateRight: () -> Unit,
    onFlipH: () -> Unit,
    onFlipV: () -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
) {
    val compactBtnPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
    val normalizedRotation = normalizeQuarterRotation(rotationDegrees)
    val primaryColor = StickyKeysTheme.colors.primary
    val activeBtnColors =
        ButtonDefaults.outlinedButtonColors(
            containerColor = primaryColor.copy(alpha = 0.16f),
            contentColor = primaryColor,
        )
    val defaultBtnColors = ButtonDefaults.outlinedButtonColors()
    val activeBorder = BorderStroke(1.5.dp, primaryColor)
    val defaultBorder = ButtonDefaults.outlinedButtonBorder(enabled = !isSaving)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Row 1: Aspect ratios
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CropAspectPreset.entries.forEach { preset ->
                FilterChip(
                    selected = aspect == preset,
                    onClick = { onAspectChange(preset) },
                    label = { Text(preset.label, maxLines = 1) },
                )
            }
        }
        // Row 2: Shape masks (Rect, Rounded, Circle)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CropShapeMask.entries.forEach { m ->
                FilterChip(
                    selected = mask == m,
                    onClick = { onMaskChange(m) },
                    label = { Text(m.label, maxLines = 1) },
                )
            }
        }
        // Row 3: Transform controls (with Reset inside scrollable row) + pinned Apply
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onRotateLeft,
                    enabled = !isSaving,
                    contentPadding = compactBtnPadding,
                    colors = if (normalizedRotation != 0) activeBtnColors else defaultBtnColors,
                    border = if (normalizedRotation != 0) activeBorder else defaultBorder,
                ) {
                    Text("-90", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onRotateRight,
                    enabled = !isSaving,
                    contentPadding = compactBtnPadding,
                    colors = if (normalizedRotation != 0) activeBtnColors else defaultBtnColors,
                    border = if (normalizedRotation != 0) activeBorder else defaultBorder,
                ) {
                    Text("+90", maxLines = 1)
                }
                if (normalizedRotation != 0) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = primaryColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.5f)),
                    ) {
                        Text(
                            text = "$normalizedRotation\u00B0",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FluxMono,
                            color = primaryColor,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
                OutlinedButton(
                    onClick = onFlipH,
                    enabled = !isSaving,
                    contentPadding = compactBtnPadding,
                    colors = if (flipHorizontal) activeBtnColors else defaultBtnColors,
                    border = if (flipHorizontal) activeBorder else defaultBorder,
                    modifier = Modifier.semantics { selected = flipHorizontal },
                ) {
                    Text("Flip H", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onFlipV,
                    enabled = !isSaving,
                    contentPadding = compactBtnPadding,
                    colors = if (flipVertical) activeBtnColors else defaultBtnColors,
                    border = if (flipVertical) activeBorder else defaultBorder,
                    modifier = Modifier.semantics { selected = flipVertical },
                ) {
                    Text("Flip V", maxLines = 1)
                }
                TextButton(
                    onClick = onReset,
                    enabled = isCropModified && !isSaving,
                    contentPadding = compactBtnPadding,
                ) {
                    Text("Reset", maxLines = 1)
                }
            }
            Button(
                onClick = onApply,
                enabled = !isSaving,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Text("Apply", maxLines = 1)
            }
        }
    }
}

@Composable
private fun OutlineControls(
    config: OutlineShadowConfig,
    isSaving: Boolean,
    onConfigChange: (OutlineShadowConfig) -> Unit,
    onApply: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Outline",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(64.dp),
            )
            Slider(
                value = config.outlineRadiusPx.toFloat(),
                onValueChange = { onConfigChange(config.copy(outlineRadiusPx = it.roundToInt())) },
                valueRange = 0f..32f,
                colors = brandSliderColors(),
                modifier = Modifier.weight(1f),
            )
            Text(
                "${config.outlineRadiusPx}px",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FluxMono,
            )
        }
        ColorSwatchRow(
            selectedArgb = config.outlineArgb,
            onSelect = { onConfigChange(config.copy(outlineArgb = it)) },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Soft shadow", style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = config.shadowEnabled,
                    onCheckedChange = { onConfigChange(config.copy(shadowEnabled = it)) },
                    colors = brandSwitchColors(),
                )
            }
            Button(enabled = !isSaving, onClick = onApply) { Text("Apply") }
        }
    }
}

@Composable
private fun TextControls(
    overlay: StickerTextOverlay,
    isSaving: Boolean,
    onOverlayChange: (StickerTextOverlay) -> Unit,
    onApply: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = overlay.text,
            onValueChange = { onOverlayChange(overlay.copy(text = it)) },
            placeholder = { Text("Sticker text (drag/pinch on preview)") },
            singleLine = false,
            maxLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StickerFontStyle.entries.forEach { style ->
                FilterChip(
                    selected = overlay.fontStyle == style,
                    onClick = { onOverlayChange(overlay.copy(fontStyle = style)) },
                    label = { Text(style.label) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ColorSwatchRow(
                selectedArgb = overlay.fillColorArgb,
                onSelect = { onOverlayChange(overlay.copy(fillColorArgb = it)) },
            )
            Button(enabled = overlay.text.isNotBlank() && !isSaving, onClick = onApply) {
                Text("Stamp")
            }
        }
    }
}

@Composable
private fun FilterControls(
    adjustments: FilterAdjustments,
    isSaving: Boolean,
    onAdjustmentsChange: (FilterAdjustments) -> Unit,
    onApply: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StickerFilterPreset.entries.forEach { preset ->
                FilterChip(
                    selected = adjustments.preset == preset,
                    onClick = { onAdjustmentsChange(adjustments.copy(preset = preset)) },
                    label = { Text(preset.label) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Bright",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(56.dp),
            )
            Slider(
                value = adjustments.brightness,
                onValueChange = { onAdjustmentsChange(adjustments.copy(brightness = it)) },
                valueRange = -0.6f..0.6f,
                colors = brandSliderColors(),
                modifier = Modifier.weight(1f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Contrast",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(56.dp),
            )
            Slider(
                value = adjustments.contrast,
                onValueChange = { onAdjustmentsChange(adjustments.copy(contrast = it)) },
                valueRange = 0.5f..1.8f,
                colors = brandSliderColors(),
                modifier = Modifier.weight(1f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Sat",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(56.dp),
            )
            Slider(
                value = adjustments.saturation,
                onValueChange = { onAdjustmentsChange(adjustments.copy(saturation = it)) },
                valueRange = 0f..2f,
                colors = brandSliderColors(),
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Button(enabled = !adjustments.isIdentity && !isSaving, onClick = onApply) {
                Text("Apply")
            }
        }
    }
}

@Composable
private fun ExportControls(
    config: StickerExportConfig,
    estimatedBytes: Int?,
    isEditingExisting: Boolean,
    isSaving: Boolean,
    onConfigChange: ((StickerExportConfig) -> StickerExportConfig) -> Unit,
    onSaveNew: () -> Unit,
    onSaveToGallery: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StickerExportConfig.PRESET_SIDES.forEach { side ->
                FilterChip(
                    selected = config.maxSidePx == side,
                    onClick = { onConfigChange { it.copy(maxSidePx = side) } },
                    label = { Text("${side}px") },
                )
            }
            ResizeMode.entries.forEach { mode ->
                FilterChip(
                    selected = config.resizeMode == mode,
                    onClick = { onConfigChange { it.copy(resizeMode = mode) } },
                    label = { Text(mode.label) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Quality",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.width(56.dp),
            )
            Slider(
                value = config.quality.toFloat(),
                onValueChange = { q -> onConfigChange { it.copy(quality = q.roundToInt()) } },
                valueRange = 30f..100f,
                colors = brandSliderColors(),
                modifier = Modifier.weight(1f),
            )
            Text(
                estimatedBytes?.let { "${max(1, it / 1024)} KB" } ?: "...",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FluxMono,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                enabled = !isSaving,
                onClick = onSaveToGallery,
                modifier = Modifier.weight(1f),
            ) {
                Text("Save to Gallery")
            }
            if (isEditingExisting) {
                Button(
                    enabled = !isSaving,
                    onClick = onSaveNew,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Save Copy")
                }
            }
        }
    }
}

@Composable
private fun ColorSwatchRow(
    selectedArgb: Int,
    onSelect: (Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SWATCH_COLORS.forEach { argb ->
            val selected = argb == selectedArgb
            val swatchColor = Color(argb)
            val lum = swatchColor.luminance()
            val borderStroke =
                when {
                    selected -> BorderStroke(2.5.dp, StickyKeysTheme.colors.primary)
                    lum < 0.15f -> BorderStroke(1.5.dp, Color.White.copy(alpha = 0.5f))
                    lum > 0.85f -> BorderStroke(1.5.dp, Color.Black.copy(alpha = 0.25f))
                    else -> BorderStroke(1.dp, StickyKeysTheme.colors.outline)
                }
            Box(
                modifier =
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(swatchColor)
                        .border(
                            border = borderStroke,
                            shape = CircleShape,
                        ).clickable(role = Role.RadioButton) { onSelect(argb) },
            )
        }
    }
}

private data class FitBox(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

private fun computeFitRect(
    viewW: Float,
    viewH: Float,
    bmpW: Int,
    bmpH: Int,
): FitBox {
    if (viewW <= 0f || viewH <= 0f || bmpW <= 0 || bmpH <= 0) {
        return FitBox(0f, 0f, viewW, viewH)
    }
    val scale = min(viewW / bmpW.toFloat(), viewH / bmpH.toFloat())
    val w = bmpW * scale
    val h = bmpH * scale
    return FitBox(
        left = (viewW - w) * 0.5f,
        top = (viewH - h) * 0.5f,
        width = w,
        height = h,
    )
}

private fun mapToBitmap(
    point: Offset,
    container: IntSize,
    bmpW: Int,
    bmpH: Int,
): Pair<Float, Float>? {
    if (container.width <= 0 || container.height <= 0 || bmpW <= 0 || bmpH <= 0) return null
    val fit = computeFitRect(container.width.toFloat(), container.height.toFloat(), bmpW, bmpH)
    val scale = fit.width / bmpW.toFloat()
    if (scale <= 0f) return null
    val bx = ((point.x - fit.left) / scale).coerceIn(0f, bmpW.toFloat())
    val by = ((point.y - fit.top) / scale).coerceIn(0f, bmpH.toFloat())
    return bx to by
}
