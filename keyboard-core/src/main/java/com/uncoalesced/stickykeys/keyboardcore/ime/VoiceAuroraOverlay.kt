// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import com.uncoalesced.stickykeys.keyboardcore.theme.LocalAnimatorScale
import com.uncoalesced.stickykeys.keyboardcore.theme.MotionEaseOut
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceSessionState
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Color palette driving [VoiceAuroraOverlay]. Defaults to uncoalesced / FluxBoard brand hues
 * and is structured as a standalone parameter so themes can supply custom palettes automatically.
 */
@Immutable
data class VoiceAuroraPalette(
    val primary: Color = Color(0xFFEF2D56),
    val coral: Color = Color(0xFFFF6B6B),
    val crimson: Color = Color(0xFF9B1B3B),
    val plum: Color = Color(0xFFB5179E),
    val deepViolet: Color = Color(0xFF7B2CBF),
) {
    companion object {
        val BrandDefault = VoiceAuroraPalette()
    }
}

internal const val AURORA_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float uRms;
uniform float uAlpha;
layout(color) uniform half4 uColor0;
layout(color) uniform half4 uColor1;
layout(color) uniform half4 uColor2;
layout(color) uniform half4 uColor3;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uResolution, float2(1.0, 1.0));
    float t = uTime * 0.42;

    // Soft multi-blob liquid drift inspired by ambient aurora gradients.
    float2 c0 = float2(0.22 + 0.18 * sin(t * 0.90), 0.78 + 0.14 * cos(t * 0.70));
    float2 c1 = float2(0.55 + 0.22 * cos(t * 0.63 + 1.1), 0.84 + 0.12 * sin(t * 0.85));
    float2 c2 = float2(0.80 + 0.16 * sin(t * 0.77 + 2.4), 0.72 + 0.18 * cos(t * 0.68));
    float2 c3 = float2(0.45 + 0.28 * cos(t * 0.51 + 3.6), 0.45 + 0.20 * sin(t * 0.59));

    float energy = 0.36 + 0.64 * clamp(uRms, 0.0, 1.0);
    float spread = 0.42 + 0.14 * energy;

    float d0 = exp(-dot(uv - c0, uv - c0) / (spread * spread));
    float d1 = exp(-dot(uv - c1, uv - c1) / (spread * spread * 1.15));
    float d2 = exp(-dot(uv - c2, uv - c2) / (spread * spread * 0.95));
    float d3 = exp(-dot(uv - c3, uv - c3) / (spread * spread * 1.30));

    // Gentle liquid warp so color bands breathe softly upward from the bottom edge.
    float edgeMask = smoothstep(0.0, 0.92, uv.y) * 0.78 + 0.22;
    float weight = clamp((d0 + d1 + d2 + d3) * 0.55, 0.0, 1.0);

    half3 rgb =
        uColor0.rgb * half(d0) +
        uColor1.rgb * half(d1) +
        uColor2.rgb * half(d2) +
        uColor3.rgb * half(d3);
    rgb /= half(max(d0 + d1 + d2 + d3, 0.001));

    half a = half(weight * edgeMask * energy * uAlpha * 0.52);
    return half4(rgb * a, a);
}
"""

/**
 * Smooth ambient aurora animation rendered over the keyboard panel during active voice input.
 *
 * Uses an AGSL [RuntimeShader] on API 33+ for liquid multi-blob color blending modulated by live
 * microphone RMS amplitude, and falls back to a multi-stop Compose [Canvas] radial-gradient mesh
 * on API 26-32. Respects reduced motion by rendering a calm static brand glow.
 */
@Composable
internal fun VoiceAuroraOverlay(
    voiceStateFlow: StateFlow<VoiceSessionState>,
    palette: VoiceAuroraPalette = VoiceAuroraPalette.BrandDefault,
    modifier: Modifier = Modifier,
) {
    val activeVoice by voiceStateFlow.collectAsState()
    val isActive =
        activeVoice is VoiceSessionState.Listening ||
            activeVoice is VoiceSessionState.Processing
    val rawRms = (activeVoice as? VoiceSessionState.Listening)?.rmsLevel ?: 0f
    val isProcessing = activeVoice is VoiceSessionState.Processing
    val reducedMotion = LocalAnimatorScale.current <= 0f

    val visibilityState =
        animateFloatAsState(
            targetValue = if (isActive) 1f else 0f,
            animationSpec =
                tween(
                    durationMillis = if (isActive) 260 else 320,
                    easing = MotionEaseOut,
                ),
            label = "aurora-visibility",
        )
    val smoothRmsState =
        animateFloatAsState(
            targetValue = if (isProcessing) 0.40f else rawRms.coerceIn(0f, 1f),
            animationSpec =
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            label = "aurora-rms",
        )

    val shouldDraw by remember {
        androidx.compose.runtime.derivedStateOf { visibilityState.value > 0.01f }
    }
    if (!shouldDraw) return

    val phaseState = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isActive, reducedMotion) {
        if (!isActive || reducedMotion) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            withFrameNanos { nowNs ->
                if (lastNs != 0L) {
                    val dtSec = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val speedBoost = 1f + smoothRmsState.value * 1.4f
                    phaseState.floatValue =
                        (phaseState.floatValue + dtSec * 0.65f * speedBoost) % 1000f
                }
                lastNs = nowNs
            }
        }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        AgslAuroraCanvas(
            phaseProvider = { phaseState.floatValue },
            rmsProvider = { smoothRmsState.value },
            visibilityProvider = { visibilityState.value },
            palette = palette,
            modifier = modifier,
        )
    } else {
        FallbackAuroraCanvas(
            phaseProvider = { phaseState.floatValue },
            rmsProvider = { smoothRmsState.value },
            visibilityProvider = { visibilityState.value },
            palette = palette,
            modifier = modifier,
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AgslAuroraCanvas(
    phaseProvider: () -> Float,
    rmsProvider: () -> Float,
    visibilityProvider: () -> Float,
    palette: VoiceAuroraPalette,
    modifier: Modifier = Modifier,
) {
    var shaderFailed by remember { mutableStateOf(false) }
    val shader =
        remember {
            runCatching { RuntimeShader(AURORA_AGSL) }
                .onFailure {
                    android.util.Log.w(
                        "FluxBoardVoice",
                        "AGSL aurora compile failed; falling back",
                        it,
                    )
                    shaderFailed = true
                }.getOrNull()
        }
    if (shaderFailed || shader == null) {
        FallbackAuroraCanvas(
            phaseProvider = phaseProvider,
            rmsProvider = rmsProvider,
            visibilityProvider = visibilityProvider,
            palette = palette,
            modifier = modifier,
        )
        return
    }
    val brush = remember(shader) { ShaderBrush(shader) }
    val color0 = remember(palette) { palette.primary.toArgbInt() }
    val color1 = remember(palette) { palette.coral.toArgbInt() }
    val color2 = remember(palette) { palette.plum.toArgbInt() }
    val color3 = remember(palette) { palette.deepViolet.toArgbInt() }

    Canvas(modifier = modifier.fillMaxSize()) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        runShaderSafely(
            onFailure = { error ->
                android.util.Log.w("FluxBoardVoice", "AGSL aurora draw failed; falling back", error)
                shaderFailed = true
            },
        ) {
            shader.setFloatUniform("uResolution", size.width, size.height)
            shader.setFloatUniform("uTime", phaseProvider())
            shader.setFloatUniform("uRms", rmsProvider())
            shader.setFloatUniform("uAlpha", visibilityProvider())
            shader.setColorUniform("uColor0", color0)
            shader.setColorUniform("uColor1", color1)
            shader.setColorUniform("uColor2", color2)
            shader.setColorUniform("uColor3", color3)
            drawRect(brush = brush)
        }
    }
}

internal inline fun runShaderSafely(
    onFailure: (Throwable) -> Unit,
    block: () -> Unit,
): Boolean =
    try {
        block()
        true
    } catch (t: Throwable) {
        onFailure(t)
        false
    }

@Composable
private fun FallbackAuroraCanvas(
    phaseProvider: () -> Float,
    rmsProvider: () -> Float,
    visibilityProvider: () -> Float,
    palette: VoiceAuroraPalette,
    modifier: Modifier = Modifier,
) {
    val stops = remember { arrayOf(Color.Transparent, Color.Transparent) }
    val colorList = remember(stops) { stops.asList() }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        val t = phaseProvider() * 0.45f
        val rms = rmsProvider()
        val visibility = visibilityProvider()
        val energy = (0.34f + rms * 0.66f).coerceIn(0.34f, 1f)
        val baseAlpha = visibility * energy * 0.42f
        val radius = maxOf(w, h) * (0.58f + rms * 0.16f)

        fun drawBlob(
            cx: Float,
            cy: Float,
            color: Color,
            alpha: Float,
        ) {
            stops[0] = color.copy(alpha = alpha)
            val center = Offset(cx, cy)
            drawCircle(
                brush = Brush.radialGradient(colors = colorList, center = center, radius = radius),
                radius = radius,
                center = center,
            )
        }

        drawBlob(
            w * (0.22f + 0.16f * sin(t * 1.1f)),
            h * (0.82f + 0.12f * cos(t * 0.8f)),
            palette.primary,
            baseAlpha,
        )
        drawBlob(
            w * (0.54f + 0.20f * cos(t * 0.7f + 1.2f)),
            h * (0.86f + 0.10f * sin(t * 0.9f)),
            palette.coral,
            baseAlpha * 0.85f,
        )
        drawBlob(
            w * (0.82f + 0.14f * sin(t * 0.8f + 2.3f)),
            h * (0.76f + 0.14f * cos(t * 0.6f)),
            palette.plum,
            baseAlpha * 0.90f,
        )
        drawBlob(
            w * (0.48f + 0.24f * cos(t * 0.5f + PI.toFloat())),
            h * (0.50f + 0.18f * sin(t * 0.6f)),
            palette.crimson,
            baseAlpha * 0.60f,
        )
    }
}

internal fun Color.toArgbInt(): Int {
    val a = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
    val r = (red * 255f + 0.5f).toInt().coerceIn(0, 255)
    val g = (green * 255f + 0.5f).toInt().coerceIn(0, 255)
    val b = (blue * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}
