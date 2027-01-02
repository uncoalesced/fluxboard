// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme

/** Height of the compact fallback bar carrying Reset, the grab handle and Done. */
internal val RESIZE_BAR_HEIGHT = 48.dp

/** Travel that changes the height by one percent. */
private val HEIGHT_STEP: Dp = 2.dp

private val CURVED_RESIZE_CORNER = 26.dp

/**
 * Curved resize overlay styled after rounded phone corners.
 *
 * When [oneHanded] is `true`, displays corner brackets and horizontal edge drag handles so
 * users can resize both width fraction and height directly in-place.
 */
@Composable
internal fun KeyboardResizeOverlay(
    oneHanded: Boolean,
    dockRight: Boolean,
    onHeightDelta: (Int) -> Unit,
    onWidthDeltaPx: (Float) -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentHeightDelta by rememberUpdatedState(onHeightDelta)
    val currentWidthDeltaPx by rememberUpdatedState(onWidthDeltaPx)
    val frameColor = StickyKeysTheme.colors.onSurface.copy(alpha = 0.88f)
    val handleColor = StickyKeysTheme.colors.onSurface
    val scrimColor = StickyKeysTheme.colors.background.copy(alpha = 0.56f)
    val pillBg = StickyKeysTheme.colors.surfaceVariant
    val pillFg = StickyKeysTheme.colors.onSurface
    val density = LocalDensity.current
    val stepPx = with(density) { HEIGHT_STEP.toPx() }

    Surface(
        shape = RoundedCornerShape(CURVED_RESIZE_CORNER),
        color = scrimColor,
        border = BorderStroke(2.dp, frameColor),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (oneHanded) {
                // Crisp corner brackets framing the resizable one-handed keyboard box.
                Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
                    val arm = 18.dp.toPx()
                    val stroke = 3.dp.toPx()
                    val w = size.width
                    val h = size.height
                    // Top-left
                    drawLine(handleColor, Offset(0f, arm), Offset(0f, 0f), stroke, StrokeCap.Round)
                    drawLine(handleColor, Offset(0f, 0f), Offset(arm, 0f), stroke, StrokeCap.Round)
                    // Top-right
                    drawLine(
                        handleColor,
                        Offset(w - arm, 0f),
                        Offset(w, 0f),
                        stroke,
                        StrokeCap.Round,
                    )
                    drawLine(handleColor, Offset(w, 0f), Offset(w, arm), stroke, StrokeCap.Round)
                    // Bottom-left
                    drawLine(
                        handleColor,
                        Offset(0f, h - arm),
                        Offset(0f, h),
                        stroke,
                        StrokeCap.Round,
                    )
                    drawLine(handleColor, Offset(0f, h), Offset(arm, h), stroke, StrokeCap.Round)
                    // Bottom-right
                    drawLine(handleColor, Offset(w - arm, h), Offset(w, h), stroke, StrokeCap.Round)
                    drawLine(handleColor, Offset(w, h - arm), Offset(w, h), stroke, StrokeCap.Round)
                }

                // Side edge drag handle to resize one-handed width.
                val sideAlign = if (dockRight) Alignment.CenterStart else Alignment.CenterEnd
                Box(
                    modifier =
                        Modifier
                            .align(sideAlign)
                            .width(28.dp)
                            .height(72.dp)
                            .semantics {
                                role = Role.Image
                                contentDescription = "Drag horizontally to resize keyboard width"
                            }.pointerInput(dockRight) {
                                detectDragGestures { change, drag ->
                                    change.consume()
                                    currentWidthDeltaPx(if (dockRight) -drag.x else drag.x)
                                }
                            },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .width(4.dp)
                                .height(40.dp)
                                .background(handleColor, RoundedCornerShape(50)),
                    )
                }
            }

            // Top centered horizontal pill handle (drag up = taller).
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .width(120.dp)
                        .height(28.dp)
                        .semantics {
                            role = Role.Image
                            contentDescription = "Drag up or down to change keyboard height"
                        }.pointerInput(Unit) {
                            var travel = 0f
                            detectDragGestures(
                                onDragStart = { travel = 0f },
                                onDragCancel = { travel = 0f },
                                onDragEnd = { travel = 0f },
                            ) { change, drag ->
                                change.consume()
                                if (stepPx <= 0f) return@detectDragGestures
                                travel -= drag.y
                                val steps = (travel / stepPx).toInt()
                                if (steps != 0) {
                                    travel -= steps * stepPx
                                    currentHeightDelta(steps)
                                }
                            }
                        },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier =
                        Modifier
                            .width(42.dp)
                            .height(4.dp)
                            .background(handleColor, RoundedCornerShape(50)),
                )
            }

            // Centered pill controls: stacked vertically in narrower one-handed mode, side-by-side
            // in full-width mode.
            if (oneHanded) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ResizePillButton(
                        label = RESET_LABEL,
                        icon = Icons.Default.Refresh,
                        containerColor = pillBg,
                        contentColor = pillFg,
                        description = "Reset keyboard size and position",
                        onClick = onReset,
                    )
                    ResizeCenterHandle(
                        onHeightDelta = currentHeightDelta,
                        stepPx = stepPx,
                        containerColor = StickyKeysTheme.colors.surface,
                        contentColor = pillFg,
                    )
                    ResizePillButton(
                        label = DONE_LABEL,
                        icon = Icons.Default.Check,
                        containerColor = pillBg,
                        contentColor = pillFg,
                        description = "Finish resizing the keyboard",
                        onClick = onDone,
                    )
                }
            } else {
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ResizePillButton(
                        label = RESET_LABEL,
                        icon = Icons.Default.Refresh,
                        containerColor = pillBg,
                        contentColor = pillFg,
                        description = "Reset keyboard size and position",
                        onClick = onReset,
                    )
                    ResizeCenterHandle(
                        onHeightDelta = currentHeightDelta,
                        stepPx = stepPx,
                        containerColor = StickyKeysTheme.colors.surface,
                        contentColor = pillFg,
                    )
                    ResizePillButton(
                        label = DONE_LABEL,
                        icon = Icons.Default.Check,
                        containerColor = pillBg,
                        contentColor = pillFg,
                        description = "Finish resizing the keyboard",
                        onClick = onDone,
                    )
                }
            }

            // Bottom centered decorative pill bar matching rounded resize chrome.
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                        .width(42.dp)
                        .height(4.dp)
                        .background(handleColor, RoundedCornerShape(50)),
            )
        }
    }
}

@Composable
private fun ResizeCenterHandle(
    onHeightDelta: (Int) -> Unit,
    stepPx: Float,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
) {
    val latestOnHeightDelta by rememberUpdatedState(onHeightDelta)
    val latestStepPx by rememberUpdatedState(stepPx)
    Surface(
        shape = CircleShape,
        color = containerColor,
        shadowElevation = 4.dp,
        modifier =
            Modifier
                .size(44.dp)
                .semantics {
                    role = Role.Image
                    contentDescription = "Drag to adjust keyboard height"
                }.pointerInput(Unit) {
                    var travel = 0f
                    detectDragGestures(
                        onDragStart = { travel = 0f },
                        onDragCancel = { travel = 0f },
                        onDragEnd = { travel = 0f },
                    ) { change, drag ->
                        change.consume()
                        val step = latestStepPx
                        if (step <= 0f) return@detectDragGestures
                        travel -= drag.y
                        val steps = (travel / step).toInt()
                        if (steps != 0) {
                            travel -= steps * step
                            latestOnHeightDelta(steps)
                        }
                    }
                },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(20.dp)) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val r = size.minDimension * 0.42f
                val tip = size.minDimension * 0.14f
                val stroke = 2.dp.toPx()
                // Cross axes
                drawLine(
                    contentColor,
                    Offset(cx, cy - r),
                    Offset(cx, cy + r),
                    stroke,
                    StrokeCap.Round,
                )
                drawLine(
                    contentColor,
                    Offset(cx - r, cy),
                    Offset(cx + r, cy),
                    stroke,
                    StrokeCap.Round,
                )
                // Arrowheads
                drawLine(
                    contentColor,
                    Offset(cx - tip, cy - r + tip),
                    Offset(cx, cy - r),
                    stroke,
                    StrokeCap.Round,
                )
                drawLine(
                    contentColor,
                    Offset(cx + tip, cy - r + tip),
                    Offset(cx, cy - r),
                    stroke,
                    StrokeCap.Round,
                )
                drawLine(
                    contentColor,
                    Offset(cx - tip, cy + r - tip),
                    Offset(cx, cy + r),
                    stroke,
                    StrokeCap.Round,
                )
                drawLine(
                    contentColor,
                    Offset(cx + tip, cy + r - tip),
                    Offset(cx, cy + r),
                    stroke,
                    StrokeCap.Round,
                )
                drawLine(
                    contentColor,
                    Offset(cx - r + tip, cy - tip),
                    Offset(cx - r, cy),
                    stroke,
                    StrokeCap.Round,
                )
                drawLine(
                    contentColor,
                    Offset(cx - r + tip, cy + tip),
                    Offset(cx - r, cy),
                    stroke,
                    StrokeCap.Round,
                )
                drawLine(
                    contentColor,
                    Offset(cx + r - tip, cy - tip),
                    Offset(cx + r, cy),
                    stroke,
                    StrokeCap.Round,
                )
                drawLine(
                    contentColor,
                    Offset(cx + r - tip, cy + tip),
                    Offset(cx + r, cy),
                    stroke,
                    StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun ResizePillButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    description: String,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = containerColor,
        shadowElevation = 4.dp,
        modifier =
            Modifier
                .height(42.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                color = contentColor,
                style = StickyKeysTheme.typography.labelLarge,
            )
        }
    }
}

/**
 * Legacy top-bar entry point retained for callers/tests referencing [KeyboardResizeBar].
 */
@Composable
internal fun KeyboardResizeBar(
    onHeightDelta: (Int) -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentHeightDelta by rememberUpdatedState(onHeightDelta)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(RESIZE_BAR_HEIGHT)
                .background(StickyKeysTheme.colors.surface),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ResizeTextButton(
            label = RESET_LABEL,
            description = "Reset keyboard size and position",
            onClick = onReset,
        )
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .semantics {
                        role = Role.Image
                        contentDescription = "Drag up or down to change the keyboard height"
                    }.pointerInput(Unit) {
                        val stepPx = HEIGHT_STEP.toPx()
                        var travel = 0f
                        detectDragGestures(
                            onDragStart = { travel = 0f },
                            onDragCancel = { travel = 0f },
                            onDragEnd = { travel = 0f },
                        ) { change, drag ->
                            change.consume()
                            if (stepPx <= 0f) return@detectDragGestures
                            travel -= drag.y
                            val steps = (travel / stepPx).toInt()
                            if (steps != 0) {
                                travel -= steps * stepPx
                                currentHeightDelta(steps)
                            }
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier
                        .width(64.dp)
                        .height(4.dp)
                        .background(
                            StickyKeysTheme.colors.onSurfaceVariant,
                            StickyKeysTheme.shapes.small,
                        ),
            )
        }
        ResizeTextButton(
            label = DONE_LABEL,
            description = "Finish resizing the keyboard",
            onClick = onDone,
        )
    }
}

@Composable
private fun ResizeTextButton(
    label: String,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .padding(horizontal = 8.dp)
                .width(88.dp)
                .height(36.dp)
                .background(
                    StickyKeysTheme.colors.surfaceVariant,
                    RoundedCornerShape(50),
                ).clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = StickyKeysTheme.colors.onSurfaceVariant,
            style = StickyKeysTheme.typography.labelMedium,
        )
    }
}

internal const val RESET_LABEL = "Reset"

internal const val DONE_LABEL = "Done"
