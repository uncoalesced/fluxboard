// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.video

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.ui.components.ErrorScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_TRIM_DURATION_MS = 10_000L // 10 seconds ceiling

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoTrimScreen(
    videoUriString: String,
    onTrimComplete: (videoUriString: String, startMs: Long, endMs: Long) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val videoUri = remember(videoUriString) { Uri.parse(videoUriString) }

    var totalDurationMs by remember { mutableLongStateOf(0L) }
    var loadFailed by remember { mutableStateOf(false) }
    var keyframes by remember { mutableStateOf<List<Bitmap>>(emptyList()) }

    var rangeValues by remember { mutableStateOf(0f..10000f) }
    var currentPreviewFrame by remember { mutableStateOf<Bitmap?>(null) }
    val scrubRetriever = remember(videoUriString) { MediaMetadataRetriever() }
    var scrubSourceReady by remember(videoUriString) { mutableStateOf(false) }

    DisposableEffect(scrubRetriever) {
        onDispose {
            runCatching { scrubRetriever.release() }
        }
    }

    LaunchedEffect(videoUriString) {
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, videoUri)
                runCatching { scrubRetriever.setDataSource(context, videoUri) }.onSuccess {
                    scrubSourceReady = true
                }
                val durationStr =
                    retriever.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION,
                    )
                val duration = durationStr?.toLongOrNull() ?: 0L
                if (duration <= 0L) {
                    loadFailed = true
                    return@withContext
                }
                totalDurationMs = duration

                val initialMax = minOf(duration, MAX_TRIM_DURATION_MS)
                rangeValues = 0f..initialMax.toFloat()

                // Extract 5 thumbnail keyframes across video timeline
                val frameList = mutableListOf<Bitmap>()
                val stepUs = (duration * 1000L) / 5
                for (i in 0 until 5) {
                    val frameTimeUs = i * stepUs
                    val bmp =
                        retriever.getFrameAtTime(
                            frameTimeUs,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        )
                    if (bmp != null) {
                        val scaled = Bitmap.createScaledBitmap(bmp, 120, 120, true)
                        if (scaled !== bmp) bmp.recycle()
                        frameList.add(scaled)
                    }
                }
                keyframes = frameList

                // Initial preview frame
                val firstFrame =
                    retriever.getFrameAtTime(
                        0,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    )
                currentPreviewFrame = firstFrame
            } catch (e: Exception) {
                e.printStackTrace()
                loadFailed = totalDurationMs == 0L
            } catch (e: OutOfMemoryError) {
                e.printStackTrace()
                loadFailed = totalDurationMs == 0L
            } finally {
                retriever.release()
            }
        }
    }

    // Update preview frame when scrub position changes
    LaunchedEffect(rangeValues.start, scrubSourceReady) {
        if (!scrubSourceReady || totalDurationMs <= 0L) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            try {
                val frameUs = (rangeValues.start * 1000f).toLong()
                val frame =
                    scrubRetriever.getFrameAtTime(
                        frameUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    )
                if (frame != null) {
                    currentPreviewFrame = frame
                }
            } catch (e: Exception) {
                e.printStackTrace()
            } catch (e: OutOfMemoryError) {
                e.printStackTrace()
            }
        }
    }

    if (loadFailed) {
        ErrorScreen(stringResource(R.string.text_video_load_failed), onBack = onCancel)
        return
    }

    if (totalDurationMs == 0L) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val startMs = rangeValues.start.toLong()
    val endMs = rangeValues.endInclusive.toLong()
    val selectedDurationMs = endMs - startMs

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.text_trim_video_max_10s)) },
                navigationIcon = {
                    TextButton(onClick = onCancel) {
                        Text(
                            stringResource(R.string.text_cancel),
                            color = StickyKeysTheme.colors.error,
                        )
                    }
                },
                actions = {
                    TextButton(onClick = {
                        onTrimComplete(videoUriString, startMs, endMs)
                    }) {
                        Text(
                            stringResource(R.string.text_next),
                            color = StickyKeysTheme.colors.accentText,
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
                    .background(Color.Black)
                    .padding(StickyKeysTheme.spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.md),
        ) {
            // Live Frame Preview
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (currentPreviewFrame != null) {
                    Image(
                        bitmap = currentPreviewFrame!!.asImageBitmap(),
                        contentDescription = stringResource(R.string.desc_trim_preview_frame),
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CircularProgressIndicator()
                }
            }

            // Keyframe strip preview
            if (keyframes.isNotEmpty()) {
                LazyRow(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(60.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    items(keyframes) { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = stringResource(R.string.desc_keyframe),
                            modifier =
                                Modifier
                                    .width(60.dp)
                                    .fillMaxHeight(),
                        )
                    }
                }
            }

            // Duration Details
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Start: ${startMs / 1000f}s",
                    style = StickyKeysTheme.typography.bodyMedium,
                    color = Color.White,
                )
                Text(
                    "Length: ${selectedDurationMs / 1000f}s / 10s max",
                    style = StickyKeysTheme.typography.bodyMedium,
                    color =
                        if (selectedDurationMs >
                            MAX_TRIM_DURATION_MS
                        ) {
                            StickyKeysTheme.colors.error
                        } else {
                            Color.LightGray
                        },
                )
                Text(
                    "End: ${endMs / 1000f}s",
                    style = StickyKeysTheme.typography.bodyMedium,
                    color = Color.White,
                )
            }

            // Scrubber RangeSlider
            RangeSlider(
                value = rangeValues,
                onValueChange = { newRange ->
                    var start = newRange.start
                    var end = newRange.endInclusive
                    if (end - start > MAX_TRIM_DURATION_MS) {
                        // Enforce 10-second max duration ceiling
                        if (start != rangeValues.start) {
                            end = start + MAX_TRIM_DURATION_MS
                        } else {
                            start = end - MAX_TRIM_DURATION_MS
                        }
                    }
                    rangeValues = start..end
                },
                valueRange = 0f..totalDurationMs.toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
