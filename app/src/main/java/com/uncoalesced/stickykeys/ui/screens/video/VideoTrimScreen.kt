// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.video

import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.stickercore.animation.AnimatedStickerConverter
import com.uncoalesced.stickykeys.ui.components.ErrorScreen
import kotlinx.coroutines.delay
import java.util.Locale

private const val PLAYBACK_POLL_MS = 80L
private const val LARGE_GIF_WARNING_BYTES = 8L * 1024L * 1024L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoTrimScreen(
    videoUriString: String,
    onGifSaved: () -> Unit = {},
    onCancel: () -> Unit,
    viewModel: GifMakerViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val videoUri = remember(videoUriString) { Uri.parse(videoUriString) }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isWebP = uiState.targetFormat == AnimatedStickerConverter.FORMAT_WEBP

    LaunchedEffect(videoUriString) {
        viewModel.loadVideo(context, videoUriString)
    }

    LaunchedEffect(uiState.isSaved) {
        if (uiState.isSaved) {
            onGifSaved()
        }
    }

    val canSave =
        !uiState.isLoading &&
            uiState.loadError == null &&
            uiState.totalDurationMs > 0L &&
            !uiState.isEncoding &&
            !uiState.isSaved

    Scaffold(
        containerColor = StickyKeysTheme.colors.background,
        topBar = {
            TopAppBar(
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = StickyKeysTheme.colors.background,
                        titleContentColor = StickyKeysTheme.colors.onBackground,
                    ),
                navigationIcon = {
                    TextButton(
                        onClick = onCancel,
                        enabled = !uiState.isEncoding,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.text_cancel),
                            color =
                                if (uiState.isEncoding) {
                                    StickyKeysTheme.colors.onSurfaceVariant.copy(alpha = 0.5f)
                                } else {
                                    StickyKeysTheme.colors.onSurfaceVariant
                                },
                        )
                    }
                },
                title = {
                    Text(
                        text = if (isWebP) "Create WebP" else "Create GIF",
                        style = StickyKeysTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    Button(
                        onClick = { viewModel.saveGif(context, videoUriString) },
                        enabled = canSave,
                        shape = RoundedCornerShape(999.dp),
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = StickyKeysTheme.colors.primary,
                                contentColor = StickyKeysTheme.colors.onPrimary,
                                disabledContainerColor = StickyKeysTheme.colors.surfaceVariant,
                                disabledContentColor =
                                    StickyKeysTheme.colors.onSurfaceVariant.copy(alpha = 0.6f),
                            ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier =
                            Modifier
                                .padding(end = 8.dp)
                                .heightIn(min = 40.dp),
                    ) {
                        Text(
                            text = if (isWebP) "Save WebP" else "Save GIF",
                            fontFamily = FluxMono,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            maxLines = 1,
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        when {
            uiState.loadError != null -> {
                ErrorScreen(
                    uiState.loadError ?: stringResource(R.string.text_video_load_failed),
                    onBack = onCancel,
                )
            }

            uiState.isLoading || uiState.totalDurationMs <= 0L -> {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = StickyKeysTheme.colors.primary)
                }
            }

            else -> {
                GifMakerContent(
                    videoUri = videoUri,
                    uiState = uiState,
                    onRangeChange = viewModel::updateRange,
                    onSelectSize = viewModel::selectSize,
                    onSelectFps = viewModel::selectFps,
                    onSetLoopForever = viewModel::setLoopForever,
                    onRetry = { viewModel.saveGif(context, videoUriString) },
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                            .padding(horizontal = StickyKeysTheme.spacing.md)
                            .padding(bottom = StickyKeysTheme.spacing.md),
                )
            }
        }
    }
}

@Composable
private fun GifMakerContent(
    videoUri: Uri,
    uiState: GifMakerUiState,
    onRangeChange: (Long, Long) -> Unit,
    onSelectSize: (Int) -> Unit,
    onSelectFps: (Int) -> Unit,
    onSetLoopForever: (Boolean) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (outW, outH) = uiState.outputDimensions
    val durationSec = formatSeconds(uiState.selectedDurationMs)
    val badgeText =
        if (outW > 0 && outH > 0) {
            "${outW}x$outH · ${durationSec}s"
        } else {
            "${durationSec}s"
        }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.sm),
    ) {
        LoopingVideoPreview(
            videoUri = videoUri,
            startMs = uiState.startMs,
            endMs = uiState.endMs,
            fallbackFrame = uiState.fallbackPreviewFrame,
            badgeText = badgeText,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .heightIn(min = 160.dp),
        )

        FilmstripTrimmer(
            keyframes = uiState.keyframes,
            startMs = uiState.startMs,
            endMs = uiState.endMs,
            totalDurationMs = uiState.totalDurationMs,
            enabled = !uiState.isEncoding,
            onRangeChange = onRangeChange,
        )

        GifSettingsPanel(
            uiState = uiState,
            onSelectSize = onSelectSize,
            onSelectFps = onSelectFps,
            onSetLoopForever = onSetLoopForever,
            onRetry = onRetry,
        )
    }
}

@Composable
private fun LoopingVideoPreview(
    videoUri: Uri,
    startMs: Long,
    endMs: Long,
    fallbackFrame: android.graphics.Bitmap?,
    badgeText: String,
    modifier: Modifier = Modifier,
) {
    var isPlaying by remember(videoUri) { mutableStateOf(true) }
    var videoPrepared by remember(videoUri) { mutableStateOf(false) }
    var videoFailed by remember(videoUri) { mutableStateOf(false) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }

    val latestStartMs by rememberUpdatedState(startMs)
    val latestEndMs by rememberUpdatedState(endMs)
    val latestIsPlaying by rememberUpdatedState(isPlaying)

    // Keep playback bounded within [startMs, endMs]
    LaunchedEffect(isPlaying, videoPrepared, videoFailed, startMs, endMs) {
        val view = videoViewRef ?: return@LaunchedEffect
        if (!videoPrepared || videoFailed) return@LaunchedEffect

        if (!isPlaying) {
            runCatching { view.seekTo(startMs.toInt()) }
            return@LaunchedEffect
        }

        while (true) {
            val pos = runCatching { view.currentPosition.toLong() }.getOrDefault(startMs)
            if (pos >= endMs || pos < startMs) {
                runCatching { view.seekTo(startMs.toInt()) }
            }
            if (!view.isPlaying && latestIsPlaying) {
                runCatching { view.start() }
            }
            delay(PLAYBACK_POLL_MS)
        }
    }

    val previewImageBitmap =
        remember(fallbackFrame) {
            fallbackFrame?.takeIf { !it.isRecycled }?.asImageBitmap()
        }

    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(16.dp))
                .background(Color.Black)
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (isPlaying) "Pause preview" else "Play preview",
                ) {
                    val next = !isPlaying
                    isPlaying = next
                    val view = videoViewRef
                    if (view != null && videoPrepared && !videoFailed) {
                        runCatching {
                            if (next) view.start() else view.pause()
                        }
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        if (!videoFailed) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        videoViewRef = this
                        setOnPreparedListener { mp ->
                            mp.setVolume(0f, 0f)
                            mp.isLooping = true
                            videoPrepared = true
                            videoFailed = false
                            runCatching { seekTo(latestStartMs.toInt()) }
                            if (latestIsPlaying) {
                                runCatching { start() }
                            }
                        }
                        setOnErrorListener { _, _, _ ->
                            videoFailed = true
                            videoPrepared = false
                            true
                        }
                        tag = videoUri.toString()
                        setVideoURI(videoUri)
                    }
                },
                update = { view ->
                    videoViewRef = view
                    val uriKey = videoUri.toString()
                    if (view.tag != uriKey) {
                        view.tag = uriKey
                        videoPrepared = false
                        videoFailed = false
                        view.setVideoURI(videoUri)
                    }
                },
                onRelease = { view ->
                    runCatching { view.stopPlayback() }
                    if (videoViewRef === view) {
                        videoViewRef = null
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        if ((!videoPrepared || videoFailed) && previewImageBitmap != null) {
            Image(
                bitmap = previewImageBitmap,
                contentDescription = stringResource(R.string.desc_trim_preview_frame),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (!isPlaying && !videoFailed) {
            Box(
                modifier =
                    Modifier
                        .size(56.dp)
                        .background(Color(0x99000000), CircleShape)
                        .semantics { contentDescription = "Paused" },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(22.dp)) {
                    val path =
                        Path().apply {
                            moveTo(size.width * 0.22f, size.height * 0.12f)
                            lineTo(size.width * 0.88f, size.height * 0.5f)
                            lineTo(size.width * 0.22f, size.height * 0.88f)
                            close()
                        }
                    drawPath(path = path, color = Color.White)
                }
            }
        }

        Box(
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = badgeText,
                fontFamily = FluxMono,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun FilmstripTrimmer(
    keyframes: List<android.graphics.Bitmap>,
    startMs: Long,
    endMs: Long,
    totalDurationMs: Long,
    enabled: Boolean,
    onRangeChange: (Long, Long) -> Unit,
) {
    val accentColor = StickyKeysTheme.colors.primary
    val startFrac = (startMs.toFloat() / totalDurationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
    val endFrac = (endMs.toFloat() / totalDurationMs.coerceAtLeast(1L)).coerceIn(startFrac, 1f)

    val keyframeImages =
        remember(keyframes) {
            keyframes.filter { !it.isRecycled }.map { it.asImageBitmap() }
        }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(StickyKeysTheme.colors.surfaceVariant),
        ) {
            if (keyframeImages.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxSize()) {
                    keyframeImages.forEach { imageBitmap ->
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = stringResource(R.string.desc_keyframe),
                            contentScale = ContentScale.Crop,
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                        )
                    }
                }
            }

            Canvas(modifier = Modifier.fillMaxSize()) {
                val startX = startFrac * size.width
                val endX = endFrac * size.width
                val scrimColor = Color(0xAA000000)

                if (startX > 0f) {
                    drawRect(
                        color = scrimColor,
                        topLeft = Offset.Zero,
                        size = Size(startX, size.height),
                    )
                }
                if (endX < size.width) {
                    drawRect(
                        color = scrimColor,
                        topLeft = Offset(endX, 0f),
                        size = Size(size.width - endX, size.height),
                    )
                }

                val strokePx = 2.5.dp.toPx()
                val handleWidthPx = 6.dp.toPx()
                val selectedWidth = (endX - startX).coerceAtLeast(handleWidthPx)

                // Top and bottom Watermelon borders
                drawRect(
                    color = accentColor,
                    topLeft = Offset(startX, 0f),
                    size = Size(selectedWidth, strokePx),
                )
                drawRect(
                    color = accentColor,
                    topLeft = Offset(startX, size.height - strokePx),
                    size = Size(selectedWidth, strokePx),
                )

                // Left handle bar
                val maxHandleX = (size.width - handleWidthPx).coerceAtLeast(0f)
                val leftHandleX = startX.coerceIn(0f, maxHandleX)
                drawRoundRect(
                    color = accentColor,
                    topLeft = Offset(leftHandleX, 0f),
                    size = Size(handleWidthPx, size.height),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                )

                // Right handle bar
                val rightHandleX = (endX - handleWidthPx).coerceIn(0f, maxHandleX)
                drawRoundRect(
                    color = accentColor,
                    topLeft = Offset(rightHandleX, 0f),
                    size = Size(handleWidthPx, size.height),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                )
            }
        }

        RangeSlider(
            value = startMs.toFloat()..endMs.toFloat(),
            onValueChange = { range ->
                onRangeChange(range.start.toLong(), range.endInclusive.toLong())
            },
            valueRange = 0f..totalDurationMs.toFloat(),
            enabled = enabled,
            colors =
                SliderDefaults.colors(
                    thumbColor = StickyKeysTheme.colors.primary,
                    activeTrackColor = StickyKeysTheme.colors.primary,
                    inactiveTrackColor = StickyKeysTheme.colors.outline,
                ),
            modifier = Modifier.fillMaxWidth(),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${formatSeconds(startMs)}s",
                fontFamily = FluxMono,
                fontSize = 11.sp,
                color = StickyKeysTheme.colors.onSurface,
            )
            Text(
                text = "${formatSeconds(endMs - startMs)}s / 10.0s",
                fontFamily = FluxMono,
                fontSize = 11.sp,
                color =
                    if (endMs - startMs > GifMakerViewModel.MAX_TRIM_DURATION_MS) {
                        StickyKeysTheme.colors.error
                    } else {
                        StickyKeysTheme.colors.onSurfaceVariant
                    },
            )
            Text(
                text = "${formatSeconds(endMs)}s",
                fontFamily = FluxMono,
                fontSize = 11.sp,
                color = StickyKeysTheme.colors.onSurface,
            )
        }
    }
}

@Composable
private fun GifSettingsPanel(
    uiState: GifMakerUiState,
    onSelectSize: (Int) -> Unit,
    onSelectFps: (Int) -> Unit,
    onSetLoopForever: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    val isLargeGif = uiState.estimatedBytes > LARGE_GIF_WARNING_BYTES

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = StickyKeysTheme.colors.surface,
        border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingChipRow(label = "Size") {
                GifMakerViewModel.SIZE_OPTIONS.forEach { sizePx ->
                    GifOptionChip(
                        label = "$sizePx px",
                        selected = uiState.selectedSizePx == sizePx,
                        enabled = !uiState.isEncoding,
                        onClick = { onSelectSize(sizePx) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            SettingChipRow(label = "FPS") {
                GifMakerViewModel.FPS_OPTIONS.forEach { fps ->
                    GifOptionChip(
                        label = "$fps fps",
                        selected = uiState.selectedFps == fps,
                        enabled = !uiState.isEncoding,
                        onClick = { onSelectFps(fps) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            SettingChipRow(label = "Loop") {
                GifOptionChip(
                    label = "Loop forever",
                    selected = uiState.loopForever,
                    enabled = !uiState.isEncoding,
                    onClick = { onSetLoopForever(true) },
                    modifier = Modifier.weight(1f),
                )
                GifOptionChip(
                    label = "Play once",
                    selected = !uiState.loopForever,
                    enabled = !uiState.isEncoding,
                    onClick = { onSetLoopForever(false) },
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text =
                        "Est. ~${formatMb(uiState.estimatedBytes)} · " +
                            "${uiState.estimatedFrameCount} frames",
                    fontFamily = FluxMono,
                    fontSize = 12.sp,
                    color =
                        if (isLargeGif) {
                            StickyKeysTheme.colors.error
                        } else {
                            StickyKeysTheme.colors.onSurfaceVariant
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isLargeGif) {
                    Text(
                        text = "> 8 MB",
                        fontFamily = FluxMono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = StickyKeysTheme.colors.error,
                    )
                }
            }

            if (uiState.isEncoding) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { uiState.encodingProgress },
                        color = StickyKeysTheme.colors.primary,
                        trackColor = StickyKeysTheme.colors.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = "Encoding... ${(uiState.encodingProgress * 100).toInt()}%",
                        fontFamily = FluxMono,
                        fontSize = 11.sp,
                        color = StickyKeysTheme.colors.onSurfaceVariant,
                    )
                }
            } else if (uiState.encodingError != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = StickyKeysTheme.colors.surfaceVariant,
                    border = BorderStroke(1.dp, StickyKeysTheme.colors.error),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = uiState.encodingError,
                            style = StickyKeysTheme.typography.bodyMedium,
                            color = StickyKeysTheme.colors.error,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = "Retry",
                                fontFamily = FluxMono,
                                color = StickyKeysTheme.colors.accentText,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingChipRow(
    label: String,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            fontFamily = FluxMono,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = StickyKeysTheme.colors.onSurfaceVariant,
            modifier = Modifier.width(36.dp),
            maxLines = 1,
        )
        content()
    }
}

@Composable
private fun GifOptionChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor =
        if (selected) {
            StickyKeysTheme.colors.primary
        } else {
            StickyKeysTheme.colors.background
        }
    val contentColor =
        if (selected) {
            StickyKeysTheme.colors.onPrimary
        } else {
            StickyKeysTheme.colors.onSurface
        }
    val borderColor =
        if (selected) {
            StickyKeysTheme.colors.primary
        } else {
            StickyKeysTheme.colors.outline
        }
    val isOptionSelected = selected
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (enabled) containerColor else containerColor.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, if (enabled) borderColor else borderColor.copy(alpha = 0.5f)),
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .semantics { this.selected = isOptionSelected }
                .clickable(
                    enabled = enabled,
                    role = Role.RadioButton,
                    onClick = onClick,
                ),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
        ) {
            Text(
                text = label,
                fontFamily = FluxMono,
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (enabled) contentColor else contentColor.copy(alpha = 0.5f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun formatSeconds(ms: Long): String =
    String.format(Locale.US, "%.1f", (ms.coerceAtLeast(0L) / 1000.0))

private fun formatMb(bytes: Long): String {
    val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
