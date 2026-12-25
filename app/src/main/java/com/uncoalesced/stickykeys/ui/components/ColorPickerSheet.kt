// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import android.graphics.Color as AndroidColor

private val CURATED_SWATCHES =
    listOf(
        Color(0xFFEF2D56),
        Color(0xFF333333),
        Color(0xFFFDFFFC),
        Color(0xFF748E54),
        Color(0xFFF19143),
        Color(0xFF00E5FF),
        Color(0xFFFF2E97),
        Color(0xFF7C4DFF),
        Color(0xFF00FF66),
        Color(0xFF5B8DEF),
        Color(0xFFFFB000),
        Color(0xFF141414),
    )

/**
 * Interactive HSV color picker bottom sheet with saturation/value canvas, hue bar,
 * hex code field (`#RRGGBB` or `#AARRGGBB`), curated swatches, and detent haptics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColorPickerSheet(
    title: String,
    initialColor: Color,
    onColorSelected: (Color) -> Unit,
    onDismiss: () -> Unit,
    onResetToDefault: (() -> Unit)? = null,
) {
    val haptics = LocalHapticsManager.current
    val initialHsv =
        remember(initialColor) {
            FloatArray(3).also { AndroidColor.colorToHSV(initialColor.toArgb(), it) }
        }
    var hue by remember(initialColor) { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember(initialColor) { mutableFloatStateOf(initialHsv[1]) }
    var value by remember(initialColor) { mutableFloatStateOf(initialHsv[2]) }
    val currentColor =
        Color.hsv(
            hue = hue.coerceIn(0f, 360f),
            saturation = sat.coerceIn(0f, 1f),
            value = value.coerceIn(0f, 1f),
        )
    var hexText by remember(currentColor) {
        mutableStateOf(String.format("#%06X", 0xFFFFFF and currentColor.toArgb()))
    }
    var hexError by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Half-expanded would hide Apply and Cancel below the screen, losing the picked colour.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = StickyKeysTheme.colors.surface,
        contentColor = StickyKeysTheme.colors.onSurface,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier =
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(currentColor)
                                .border(1.5.dp, StickyKeysTheme.colors.outline, CircleShape),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (onResetToDefault != null) {
                    TextButton(
                        onClick = {
                            haptics?.performDetentTick()
                            onResetToDefault()
                            onDismiss()
                        },
                    ) {
                        Text("Reset")
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 2D Saturation/Value square
            val pureHueColor = Color.hsv(hue.coerceIn(0f, 360f), 1f, 1f)
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(StickyKeysTheme.shapes.medium)
                        .border(
                            width = 1.dp,
                            color = StickyKeysTheme.colors.outline,
                            shape = StickyKeysTheme.shapes.medium,
                        ),
            ) {
                Canvas(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    sat = (offset.x / size.width).coerceIn(0f, 1f)
                                    value = 1f - (offset.y / size.height).coerceIn(0f, 1f)
                                    haptics?.performDetentTick()
                                }
                            }.pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { haptics?.performDetentTick() },
                                    onDragEnd = { haptics?.performDetentTick() },
                                ) { change, _ ->
                                    change.consume()
                                    sat = (change.position.x / size.width).coerceIn(0f, 1f)
                                    value = 1f - (change.position.y / size.height).coerceIn(0f, 1f)
                                }
                            },
                ) {
                    drawRect(
                        brush = Brush.horizontalGradient(listOf(Color.White, pureHueColor)),
                    )
                    drawRect(
                        brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)),
                    )
                    val cx = sat * size.width
                    val cy = (1f - value) * size.height
                    drawCircle(
                        color = Color.White,
                        radius = 10.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.5.dp.toPx()),
                    )
                    drawCircle(
                        color = Color.Black,
                        radius = 11.dp.toPx(),
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Hue spectrum strip
            val hueStops =
                remember {
                    listOf(
                        Color(0xFFFF0000),
                        Color(0xFFFFFF00),
                        Color(0xFF00FF00),
                        Color(0xFF00FFFF),
                        Color(0xFF0000FF),
                        Color(0xFFFF00FF),
                        Color(0xFFFF0000),
                    )
                }
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(28.dp)
                        .clip(CircleShape)
                        .border(1.dp, StickyKeysTheme.colors.outline, CircleShape),
            ) {
                Canvas(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures { offset ->
                                    hue = ((offset.x / size.width).coerceIn(0f, 1f) * 360f)
                                    haptics?.performDetentTick()
                                }
                            }.pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { haptics?.performDetentTick() },
                                    onDragEnd = { haptics?.performDetentTick() },
                                ) { change, _ ->
                                    change.consume()
                                    hue = ((change.position.x / size.width).coerceIn(0f, 1f) * 360f)
                                }
                            },
                ) {
                    drawRect(brush = Brush.horizontalGradient(hueStops))
                    val hx = (hue / 360f).coerceIn(0f, 1f) * size.width
                    drawCircle(
                        color = Color.White,
                        radius = size.height * 0.44f,
                        center = Offset(hx, size.height * 0.5f),
                        style = Stroke(width = 2.5.dp.toPx()),
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Hex input + curated swatches
            OutlinedTextField(
                value = hexText,
                onValueChange = { input ->
                    hexText = input.uppercase().take(9)
                    val clean = input.trim()
                    val parsed =
                        runCatching {
                            val normalized = if (clean.startsWith("#")) clean else "#$clean"
                            if (normalized.length == 7 || normalized.length == 9) {
                                AndroidColor.parseColor(normalized)
                            } else {
                                null
                            }
                        }.getOrNull()
                    if (parsed != null) {
                        val hsv = FloatArray(3)
                        AndroidColor.colorToHSV(parsed, hsv)
                        hue = hsv[0]
                        sat = hsv[1]
                        value = hsv[2]
                        hexError = false
                    } else {
                        hexError = true
                    }
                },
                isError = hexError,
                singleLine = true,
                label = { Text("Hex color (#RRGGBB)") },
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(12.dp))

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(CURATED_SWATCHES) { swatch ->
                    Box(
                        modifier =
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(swatch)
                                .border(
                                    width = if (swatch == currentColor) 2.5.dp else 1.dp,
                                    color =
                                        if (swatch == currentColor) {
                                            StickyKeysTheme.colors.primary
                                        } else {
                                            StickyKeysTheme.colors.outline
                                        },
                                    shape = CircleShape,
                                ).clickable {
                                    haptics?.performDetentTick()
                                    val hsv = FloatArray(3)
                                    AndroidColor.colorToHSV(swatch.toArgb(), hsv)
                                    hue = hsv[0]
                                    sat = hsv[1]
                                    value = hsv[2]
                                    hexError = false
                                },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        haptics?.performKeyPressHaptic()
                        onColorSelected(currentColor)
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Apply")
                }
            }
        }
    }
}
