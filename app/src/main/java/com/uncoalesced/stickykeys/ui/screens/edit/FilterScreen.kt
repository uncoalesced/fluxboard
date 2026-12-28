// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.edit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.ui.components.ErrorScreen
import com.uncoalesced.stickykeys.ui.components.LoadingScreen
import com.uncoalesced.stickykeys.ui.components.attempt
import com.uncoalesced.stickykeys.ui.components.decodeBitmap
import com.uncoalesced.stickykeys.ui.components.writeBitmapToCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.ColorMatrix as ComposeColorMatrix

@Composable
fun FilterScreen(
    uriString: String,
    onApplyFilter: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var originalBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    val saveFailedMessage = stringResource(R.string.text_sticker_save_failed)

    var brightness by remember { mutableFloatStateOf(0f) } // -100 to 100
    var contrast by remember { mutableFloatStateOf(1f) } // 0 to 2
    var saturation by remember { mutableFloatStateOf(1f) } // 0 to 2

    LaunchedEffect(uriString) {
        withContext(Dispatchers.IO) {
            originalBitmap = context.decodeBitmap(uriString)
            loadFailed = originalBitmap == null
        }
    }

    if (originalBitmap == null) {
        if (loadFailed) {
            ErrorScreen(stringResource(R.string.text_image_load_failed), onBack = onCancel)
        } else {
            LoadingScreen()
        }
        return
    }

    // Build Compose ColorMatrix for real-time rendering
    val composeColorMatrix =
        remember(brightness, contrast, saturation) {
            val cm = ColorMatrix()
            // Saturation
            val satCm = ColorMatrix()
            satCm.setSaturation(saturation)
            cm.postConcat(satCm)

            // Contrast
            val scale = contrast
            val translate = (-0.5f * scale + 0.5f) * 255f
            val conCm =
                ColorMatrix(
                    floatArrayOf(
                        scale,
                        0f,
                        0f,
                        0f,
                        translate,
                        0f,
                        scale,
                        0f,
                        0f,
                        translate,
                        0f,
                        0f,
                        scale,
                        0f,
                        translate,
                        0f,
                        0f,
                        0f,
                        1f,
                        0f,
                    ),
                )
            cm.postConcat(conCm)

            // Brightness
            val brightCm =
                ColorMatrix(
                    floatArrayOf(
                        1f,
                        0f,
                        0f,
                        0f,
                        brightness,
                        0f,
                        1f,
                        0f,
                        0f,
                        brightness,
                        0f,
                        0f,
                        1f,
                        0f,
                        brightness,
                        0f,
                        0f,
                        0f,
                        1f,
                        0f,
                    ),
                )
            cm.postConcat(brightCm)

            ComposeColorMatrix(cm.array)
        }

    Scaffold(
        topBar = {
            @OptIn(ExperimentalMaterial3Api::class)
            TopAppBar(
                title = { Text(stringResource(R.string.text_adjust_filters)) },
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
                        coroutineScope.launch {
                            val cachedUri =
                                attempt {
                                    withContext(Dispatchers.IO) {
                                        val bmp = originalBitmap!!
                                        val resultBmp =
                                            Bitmap.createBitmap(
                                                bmp.width,
                                                bmp.height,
                                                Bitmap.Config.ARGB_8888,
                                            )
                                        try {
                                            val paint = Paint()
                                            paint.colorFilter =
                                                ColorMatrixColorFilter(composeColorMatrix.values)
                                            Canvas(resultBmp).drawBitmap(bmp, 0f, 0f, paint)
                                            writeBitmapToCache(
                                                context.cacheDir,
                                                "filter",
                                                resultBmp,
                                            )
                                        } finally {
                                            resultBmp.recycle()
                                        }
                                    }
                                }.getOrNull()
                            if (cachedUri != null) {
                                onApplyFilter(cachedUri)
                            } else {
                                Toast
                                    .makeText(context, saveFailedMessage, Toast.LENGTH_LONG)
                                    .show()
                            }
                        }
                    }) {
                        Text(
                            stringResource(R.string.text_apply),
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
                    .padding(StickyKeysTheme.spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black, StickyKeysTheme.shapes.medium),
                contentAlignment = Alignment.Center,
            ) {
                val previewImageBitmap =
                    remember(originalBitmap) { originalBitmap!!.asImageBitmap() }
                Image(
                    bitmap = previewImageBitmap,
                    contentDescription = stringResource(R.string.desc_filter_preview),
                    colorFilter = ColorFilter.colorMatrix(composeColorMatrix),
                    modifier = Modifier.fillMaxSize().padding(StickyKeysTheme.spacing.sm),
                )
            }

            Spacer(modifier = Modifier.height(StickyKeysTheme.spacing.md))

            // Sliders Controls
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors =
                    CardDefaults.cardColors(
                        containerColor = StickyKeysTheme.colors.surfaceVariant,
                    ),
            ) {
                Column(
                    modifier = Modifier.padding(StickyKeysTheme.spacing.md),
                    verticalArrangement = Arrangement.spacedBy(StickyKeysTheme.spacing.sm),
                ) {
                    Text(
                        "Brightness (${brightness.toInt()})",
                        style = StickyKeysTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = brightness,
                        onValueChange = { brightness = it },
                        valueRange = -100f..100f,
                    )

                    Text(
                        "Contrast (${String.format("%.2f", contrast)})",
                        style = StickyKeysTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = contrast,
                        onValueChange = { contrast = it },
                        valueRange = 0f..2f,
                    )

                    Text(
                        "Saturation (${String.format("%.2f", saturation)})",
                        style = StickyKeysTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = saturation,
                        onValueChange = { saturation = it },
                        valueRange = 0f..2f,
                    )
                }
            }
        }
    }
}
