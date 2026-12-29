// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.studio

import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.theme.LocalAnimatorScale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Light and dark aurora palettes rendered over the Sticker Studio preview during background removal.
 */
@Immutable
internal data class CutoutAuroraPalette(
    val veilColor: Color,
    val pillBackground: Color,
    val pillContent: Color,
    val color0: Color,
    val color1: Color,
    val color2: Color,
    val color3: Color,
    val baseAlpha: Float,
) {
    companion object {
        val Dark =
            CutoutAuroraPalette(
                veilColor = Color(0xFF0A0612).copy(alpha = 0.42f),
                pillBackground = Color(0xCC140E1C),
                pillContent = Color.White,
                color0 = Color(0xFFEF2D56),
                color1 = Color(0xFFC724B1),
                color2 = Color(0xFF7B2CBF),
                color3 = Color(0xFF00D4FF),
                baseAlpha = 0.62f,
            )

        val Light =
            CutoutAuroraPalette(
                veilColor = Color(0xFFFDF8FA).copy(alpha = 0.56f),
                pillBackground = Color(0xE6FFFFFF),
                pillContent = Color(0xFF1F1620),
                color0 = Color(0xFFFF4D79),
                color1 = Color(0xFFFF8A7A),
                color2 = Color(0xFFB76CFF),
                color3 = Color(0xFF38BDF8),
                baseAlpha = 0.50f,
            )

        fun forTheme(isLight: Boolean): CutoutAuroraPalette = if (isLight) Light else Dark
    }
}

internal const val CUTOUT_AURORA_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float uAlpha;
uniform float uBaseAlpha;
layout(color) uniform half4 uColor0;
layout(color) uniform half4 uColor1;
layout(color) uniform half4 uColor2;
layout(color) uniform half4 uColor3;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(uResolution, float2(1.0, 1.0));
    float t = uTime * 0.55;

    float2 c0 = float2(0.24 + 0.20 * sin(t * 0.90), 0.30 + 0.18 * cos(t * 0.72));
    float2 c1 = float2(0.76 + 0.18 * cos(t * 0.68 + 1.2), 0.38 + 0.20 * sin(t * 0.84));
    float2 c2 = float2(0.32 + 0.22 * sin(t * 0.75 + 2.4), 0.74 + 0.16 * cos(t * 0.64));
    float2 c3 = float2(0.68 + 0.20 * cos(t * 0.58 + 3.6), 0.70 + 0.18 * sin(t * 0.79));

    float spread = 0.44;
    float d0 = exp(-dot(uv - c0, uv - c0) / (spread * spread));
    float d1 = exp(-dot(uv - c1, uv - c1) / (spread * spread * 1.12));
    float d2 = exp(-dot(uv - c2, uv - c2) / (spread * spread * 0.95));
    float d3 = exp(-dot(uv - c3, uv - c3) / (spread * spread * 1.18));

    float weight = clamp((d0 + d1 + d2 + d3) * 0.52, 0.0, 1.0);
    float sweepPos = fract(uTime * 0.22) * 2.2 - 0.6;
    float diag = uv.x * 0.72 + uv.y * 0.28;
    float shimmer = exp(-pow((diag - sweepPos) * 4.2, 2.0)) * 0.28;

    half3 rgb =
        uColor0.rgb * half(d0) +
        uColor1.rgb * half(d1) +
        uColor2.rgb * half(d2) +
        uColor3.rgb * half(d3);
    rgb /= half(max(d0 + d1 + d2 + d3, 0.001));
    rgb = clamp(rgb + half3(shimmer * 0.45), half3(0.0), half3(1.0));

    half a = half(clamp(weight * uBaseAlpha + shimmer * 0.35, 0.0, 0.85) * uAlpha);
    return half4(rgb * a, a);
}
"""

/**
 * Formats background-removal elapsed time in truncated tenths of a second.
 * Example: `19_987L` -> `"19.9s to remove background"`.
 */
internal fun formatCutoutDuration(inferenceMs: Long): String {
    val tenths = inferenceMs.coerceAtLeast(0L) / 100L
    return "${tenths / 10}.${tenths % 10}s to remove background"
}

/**
 * Animated light/dark aurora overlay rendered over the Studio canvas while cutout inference runs.
 */
@Composable
internal fun CutoutAuroraOverlay(
    phaseLabel: String,
    isLightTheme: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = remember(isLightTheme) { CutoutAuroraPalette.forTheme(isLightTheme) }
    val reducedMotion = LocalAnimatorScale.current <= 0f
    var phase by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            withFrameNanos { nowNs ->
                if (lastNs != 0L) {
                    val dtSec = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    phase = (phase + dtSec * 0.85f) % 1000f
                }
                lastNs = nowNs
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize().background(palette.veilColor),
        contentAlignment = Alignment.Center,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            AgslCutoutAuroraCanvas(
                phase = phase,
                palette = palette,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            FallbackCutoutAuroraCanvas(
                phase = phase,
                palette = palette,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Surface(
            color = palette.pillBackground,
            shape = RoundedCornerShape(999.dp),
            shadowElevation = 6.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    color = palette.color0,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = phaseLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.pillContent,
                    maxLines = 1,
                )
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AgslCutoutAuroraCanvas(
    phase: Float,
    palette: CutoutAuroraPalette,
    modifier: Modifier = Modifier,
) {
    var shaderFailed by remember { mutableStateOf(false) }
    val shader =
        remember {
            runCatching { RuntimeShader(CUTOUT_AURORA_AGSL) }
                .onFailure {
                    Log.w("FluxBoardCutout", "AGSL cutout aurora compile failed; falling back", it)
                    shaderFailed = true
                }.getOrNull()
        }
    if (shaderFailed || shader == null) {
        FallbackCutoutAuroraCanvas(phase = phase, palette = palette, modifier = modifier)
        return
    }
    val brush = remember(shader) { ShaderBrush(shader) }

    Canvas(modifier = modifier.fillMaxSize()) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        try {
            shader.setFloatUniform("uResolution", size.width, size.height)
            shader.setFloatUniform("uTime", phase)
            shader.setFloatUniform("uAlpha", 1f)
            shader.setFloatUniform("uBaseAlpha", palette.baseAlpha)
            shader.setColorUniform("uColor0", palette.color0.toArgbInt())
            shader.setColorUniform("uColor1", palette.color1.toArgbInt())
            shader.setColorUniform("uColor2", palette.color2.toArgbInt())
            shader.setColorUniform("uColor3", palette.color3.toArgbInt())
            drawRect(brush = brush)
        } catch (t: Throwable) {
            Log.w("FluxBoardCutout", "AGSL cutout aurora draw failed; falling back", t)
            shaderFailed = true
        }
    }
}

@Composable
private fun FallbackCutoutAuroraCanvas(
    phase: Float,
    palette: CutoutAuroraPalette,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        val t = phase * 0.65f
        val radius = maxOf(w, h) * 0.62f
        val blobAlpha = palette.baseAlpha * 0.72f
        val blobs =
            listOf(
                Triple(
                    Offset(
                        w * (0.24f + 0.18f * sin(t * 0.9f)),
                        h * (0.30f + 0.16f * cos(t * 0.7f)),
                    ),
                    palette.color0,
                    blobAlpha,
                ),
                Triple(
                    Offset(
                        w * (0.76f + 0.16f * cos(t * 0.65f + 1.2f)),
                        h * (0.38f + 0.18f * sin(t * 0.85f)),
                    ),
                    palette.color1,
                    blobAlpha * 0.9f,
                ),
                Triple(
                    Offset(
                        w * (0.32f + 0.20f * sin(t * 0.75f + 2.4f)),
                        h * (0.74f + 0.14f * cos(t * 0.6f)),
                    ),
                    palette.color2,
                    blobAlpha * 0.92f,
                ),
                Triple(
                    Offset(
                        w * (0.68f + 0.18f * cos(t * 0.55f + PI.toFloat())),
                        h * (0.70f + 0.16f * sin(t * 0.75f)),
                    ),
                    palette.color3,
                    blobAlpha * 0.78f,
                ),
            )
        for ((center, color, alpha) in blobs) {
            drawCircle(
                brush =
                    Brush.radialGradient(
                        colors = listOf(color.copy(alpha = alpha), Color.Transparent),
                        center = center,
                        radius = radius,
                    ),
                radius = radius,
                center = center,
            )
        }
        val sweepOffset = ((phase * 0.24f) % 1f) * 2.2f - 0.6f
        val startX = w * sweepOffset
        val shimmerAlpha = if (palette === CutoutAuroraPalette.Light) 0.28f else 0.16f
        drawRect(
            brush =
                Brush.linearGradient(
                    colors =
                        listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = shimmerAlpha),
                            Color.Transparent,
                        ),
                    start = Offset(startX - w * 0.35f, 0f),
                    end = Offset(startX + w * 0.35f, h),
                ),
        )
    }
}

private fun Color.toArgbInt(): Int {
    val a = (alpha * 255f + 0.5f).toInt().coerceIn(0, 255)
    val r = (red * 255f + 0.5f).toInt().coerceIn(0, 255)
    val g = (green * 255f + 0.5f).toInt().coerceIn(0, 255)
    val b = (blue * 255f + 0.5f).toInt().coerceIn(0, 255)
    return (a shl 24) or (r shl 16) or (g shl 8) or b
}
