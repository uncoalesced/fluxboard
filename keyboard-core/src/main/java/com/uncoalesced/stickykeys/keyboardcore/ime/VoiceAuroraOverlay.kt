// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.theme.LocalAnimatorScale
import com.uncoalesced.stickykeys.keyboardcore.theme.MotionEaseOut
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceSessionState
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * U-shaped Mosaic aurora + ever-changing reactive dot matrix framing the left, bottom, and right
 * edges of the keyboard during voice input.
 *
 * Collects [voiceStateFlow] internally so 30 Hz RMS updates repaint only this overlay without
 * recomposing the key grid.
 */
@Composable
internal fun VoiceAuroraOverlay(
    voiceStateFlow: StateFlow<VoiceSessionState>,
    modifier: Modifier = Modifier,
) {
    val activeVoice by voiceStateFlow.collectAsState()
    val isActive =
        activeVoice is VoiceSessionState.Listening ||
            activeVoice is VoiceSessionState.Processing
    val rawRms = (activeVoice as? VoiceSessionState.Listening)?.rmsLevel ?: 0f
    val isProcessing = activeVoice is VoiceSessionState.Processing
    val reducedMotion = LocalAnimatorScale.current <= 0f

    val visibility by animateFloatAsState(
        targetValue = if (isActive) 1f else 0f,
        animationSpec = tween(durationMillis = if (isActive) 220 else 280, easing = MotionEaseOut),
        label = "aurora-visibility",
    )
    val smoothRms by animateFloatAsState(
        targetValue = if (isProcessing) 0.35f else rawRms.coerceIn(0f, 1f),
        animationSpec =
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow,
            ),
        label = "aurora-rms",
    )

    if (visibility <= 0.01f) return

    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isActive, reducedMotion) {
        if (!isActive || reducedMotion) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            withFrameNanos { nowNs ->
                if (lastNs != 0L) {
                    val dtSec = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val speedBoost = 1f + smoothRms * 2.4f
                    phase = (phase + dtSec * 0.55f * speedBoost) % 1000f
                }
                lastNs = nowNs
            }
        }
    }

    val particles = remember { buildMosaicMatrixParticles() }
    val uPath = remember { Path() }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        val energy = (0.28f + smoothRms * 0.72f).coerceIn(0.28f, 1f)
        val bandDepth = (18.dp.toPx() + smoothRms * 22.dp.toPx()) * visibility
        val shift = (phase * 0.35f) % 1f
        val auroraColors = rotatedMosaicStops(shift, alpha = visibility * (0.48f + 0.38f * energy))

        // Bottom horizontal aurora glow (fading upward)
        drawRect(
            brush =
                Brush.verticalGradient(
                    colors =
                        listOf(
                            Color.Transparent,
                            auroraColors[0].copy(alpha = visibility * 0.16f * energy),
                            auroraColors[1].copy(alpha = visibility * 0.42f * energy),
                        ),
                    startY = (h - bandDepth * 2.1f).coerceAtLeast(0f),
                    endY = h,
                ),
            topLeft = Offset(0f, (h - bandDepth * 2.1f).coerceAtLeast(0f)),
            size = Size(w, (bandDepth * 2.1f).coerceAtMost(h)),
        )

        // Left vertical aurora glow (fading inward)
        drawRect(
            brush =
                Brush.horizontalGradient(
                    colors =
                        listOf(
                            auroraColors[2].copy(alpha = visibility * 0.38f * energy),
                            auroraColors[3].copy(alpha = visibility * 0.14f * energy),
                            Color.Transparent,
                        ),
                    startX = 0f,
                    endX = (bandDepth * 1.75f).coerceAtMost(w * 0.35f),
                ),
            topLeft = Offset.Zero,
            size = Size((bandDepth * 1.75f).coerceAtMost(w * 0.35f), h),
        )

        // Right vertical aurora glow (fading inward)
        val rightWidth = (bandDepth * 1.75f).coerceAtMost(w * 0.35f)
        drawRect(
            brush =
                Brush.horizontalGradient(
                    colors =
                        listOf(
                            Color.Transparent,
                            auroraColors[4].copy(alpha = visibility * 0.14f * energy),
                            auroraColors[0].copy(alpha = visibility * 0.38f * energy),
                        ),
                    startX = w - rightWidth,
                    endX = w,
                ),
            topLeft = Offset(w - rightWidth, 0f),
            size = Size(rightWidth, h),
        )

        // Crisp luminous U-shaped perimeter ribbon hugging left, bottom, and right edges
        val inset = 2.dp.toPx()
        val cornerR = 14.dp.toPx()
        uPath.reset()
        uPath.moveTo(inset, 0f)
        uPath.lineTo(inset, h - inset - cornerR)
        uPath.quadraticTo(inset, h - inset, inset + cornerR, h - inset)
        uPath.lineTo(w - inset - cornerR, h - inset)
        uPath.quadraticTo(w - inset, h - inset, w - inset, h - inset - cornerR)
        uPath.lineTo(w - inset, 0f)

        val sweepBrush =
            Brush.linearGradient(
                colors = auroraColors,
                start = Offset(w * (0.5f + 0.5f * cos(phase * 2.1f)), h * 0.15f),
                end = Offset(w * (0.5f - 0.5f * cos(phase * 2.1f)), h),
            )

        // Soft outer halo along the U
        drawPath(
            path = uPath,
            brush = sweepBrush,
            alpha = visibility * (0.30f + 0.35f * energy),
            style =
                Stroke(
                    width = 7.dp.toPx() + smoothRms * 6.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
        )
        // Bright inner U core line
        drawPath(
            path = uPath,
            brush = sweepBrush,
            alpha = visibility * (0.72f + 0.28f * energy),
            style =
                Stroke(
                    width = 2.4.dp.toPx() + smoothRms * 1.4.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
        )

        // Ever-changing, well-spaced moving Mosaic dot matrix (circles & rounded squares)
        val dotBaseSize = 2.6.dp.toPx()
        val edgeMargin = 8.dp.toPx()
        val bandThickness = 22.dp.toPx() + smoothRms * 10.dp.toPx()
        for (p in particles) {
            val driftT = (p.baseT + phase * p.speed) % 1.0f
            val wave = sin((phase * 2.5f + p.phaseOffset) * 2f * PI.toFloat())
            val voicePulse = 1f + smoothRms * (0.85f + 0.45f * wave)
            val cellSize = dotBaseSize * p.sizeScale * voicePulse

            val pos =
                positionAlongU(
                    t = driftT,
                    lane = p.laneOffset,
                    wave = wave,
                    width = w,
                    height = h,
                    edgeMargin = edgeMargin,
                    bandThickness = bandThickness,
                    smoothRms = smoothRms,
                )

            val particleAlpha =
                (visibility * (0.35f + 0.45f * (0.5f + 0.5f * wave)) * (0.75f + 0.25f * energy))
                    .coerceIn(0f, 0.92f)
            val color = MOSAIC_PALETTE[p.colorIndex].copy(alpha = particleAlpha)

            if (p.isSquare) {
                val r = cellSize * 0.18f
                drawRoundRect(
                    color = color,
                    topLeft = Offset(pos.x - cellSize * 0.5f, pos.y - cellSize * 0.5f),
                    size = Size(cellSize, cellSize),
                    cornerRadius = CornerRadius(r, r),
                )
            } else {
                drawCircle(
                    color = color,
                    radius = cellSize * 0.48f,
                    center = pos,
                )
            }
        }
    }
}

private fun positionAlongU(
    t: Float,
    lane: Float,
    wave: Float,
    width: Float,
    height: Float,
    edgeMargin: Float,
    bandThickness: Float,
    smoothRms: Float,
): Offset {
    // Perimeter split: 0..0.24 left edge down, 0.24..0.76 bottom edge across, 0.76..1.0 right edge up
    val depth = edgeMargin + lane * bandThickness + wave * (2.5f + smoothRms * 5f)
    return when {
        t < 0.24f -> {
            val f = t / 0.24f
            Offset(
                x = depth.coerceIn(4f, width * 0.16f),
                y = f * (height - edgeMargin),
            )
        }
        t < 0.76f -> {
            val f = (t - 0.24f) / 0.52f
            Offset(
                x = edgeMargin + f * (width - edgeMargin * 2f).coerceAtLeast(1f),
                y = (height - depth).coerceIn(height * 0.65f, height - 4f),
            )
        }
        else -> {
            val f = (t - 0.76f) / 0.24f
            Offset(
                x = (width - depth).coerceIn(width * 0.84f, width - 4f),
                y = (1f - f) * (height - edgeMargin),
            )
        }
    }
}

private fun rotatedMosaicStops(
    shift: Float,
    alpha: Float,
): List<Color> {
    val count = MOSAIC_PALETTE.size
    val offset = ((shift * count).toInt()) % count
    return List(count + 1) { idx ->
        MOSAIC_PALETTE[(idx + offset) % count].copy(alpha = alpha)
    }
}

private data class MosaicParticle(
    val baseT: Float,
    val laneOffset: Float,
    val speed: Float,
    val sizeScale: Float,
    val phaseOffset: Float,
    val colorIndex: Int,
    val isSquare: Boolean,
)

private fun buildMosaicMatrixParticles(): List<MosaicParticle> {
    val total = 40
    return List(total) { i ->
        // Well-spaced golden-ratio distribution around the U perimeter so dots never clump
        val baseT = (i.toFloat() / total + (i % 3) * 0.008f) % 1.0f
        val laneOffset = ((i * 37) % 100) / 100f
        val speed = 0.055f + ((i * 19) % 7) * 0.014f
        val sizeScale = 0.75f + ((i * 29) % 6) * 0.14f
        val phaseOffset = (i * 0.618f) % 1f
        val colorIndex = i % MOSAIC_PALETTE.size
        // Uncoalesced Mosaic proportion: ~63% circles, ~37% rounded squares
        val isSquare = (i % 8) in setOf(2, 5, 7)
        MosaicParticle(
            baseT = baseT,
            laneOffset = laneOffset,
            speed = speed,
            sizeScale = sizeScale,
            phaseOffset = phaseOffset,
            colorIndex = colorIndex,
            isSquare = isSquare,
        )
    }
}

private val MOSAIC_PALETTE =
    listOf(
        Color(0xFFEF2D56), // FluxBoard Watermelon
        Color(0xFFF47790), // Watermelon Tint
        Color(0xFFF19143), // Sandy Brown
        Color(0xFFB28F4B), // Moss
        Color(0xFF748E54), // Palm Leaf
    )
