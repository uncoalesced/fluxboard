// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme.decorations

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorationProvider
import kotlin.math.sin

internal object Batch4Decorations : ThemeDecorationProvider {
    const val PRISM_NEON = "prism_neon"
    const val VOLT_SPLIT = "volt_split"
    const val TANGERINE_MINT = "tangerine_mint"
    const val ORCHID_GLASS = "orchid_glass"

    private val PRISM_DARK_STOPS =
        listOf(
            Color(0xFFC8FF4D),
            Color(0xFF4DFF9A),
            Color(0xFF4DF4FF),
            Color(0xFF54A8FF),
            Color(0xFF8C7AFF),
            Color(0xFFE866FF),
            Color(0xFFFF5C8A),
            Color(0xFFFF5C5C),
        )

    private val PRISM_LIGHT_BORDER_STOPS =
        listOf(
            Color(0xFF5EA800),
            Color(0xFF009E5C),
            Color(0xFF008FA8),
            Color(0xFF1565D8),
            Color(0xFF6B35D9),
            Color(0xFFB81D84),
            Color(0xFFD12648),
            Color(0xFFD63232),
        )

    private val PRISM_LIGHT_TEXT_STOPS =
        listOf(
            Color(0xFF346E00),
            Color(0xFF006D3E),
            Color(0xFF00657A),
            Color(0xFF0D50A6),
            Color(0xFF5829A8),
            Color(0xFF9B1269),
            Color(0xFFAD172B),
            Color(0xFFA81C1C),
        )

    private val PRISM_LIGHT_HAZE_STOPS =
        listOf(
            Color(0xFF9BE043),
            Color(0xFF5CE0A4),
            Color(0xFF4FD6EB),
            Color(0xFF6BA8FF),
            Color(0xFF9D7EFF),
            Color(0xFFE574C8),
            Color(0xFFF26C8A),
            Color(0xFFF2726B),
        )

    private val TANGERINE_DARK_PRIMARY = Color(0xFFEF8540)
    private val TANGERINE_DARK_HIGHLIGHT = Color(0xFFF9AE58)
    private val MINT_DARK_PRIMARY = Color(0xFF56C3A3)
    private val MINT_DARK_HIGHLIGHT = Color(0xFF7CE0C2)

    private val TANGERINE_LIGHT_PRIMARY = Color(0xFFF5974D)
    private val TANGERINE_LIGHT_HIGHLIGHT = Color(0xFFFBB86E)
    private val MINT_LIGHT_PRIMARY = Color(0xFF66D1B1)
    private val MINT_LIGHT_HIGHLIGHT = Color(0xFF8BE8CC)

    private val TANGERINE_INK = Color(0xFF14181A)

    override fun supports(decorationId: String): Boolean =
        decorationId == PRISM_NEON ||
            decorationId == VOLT_SPLIT ||
            decorationId == TANGERINE_MINT ||
            decorationId == ORCHID_GLASS

    override fun keyFill(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        isLight: Boolean,
    ): Color? =
        when (decorationId) {
            TANGERINE_MINT -> {
                val mix = tangerineMintMix(keyOutput, rowIndex, rowCount, colIndex, colCount)
                val orange = if (isLight) TANGERINE_LIGHT_PRIMARY else TANGERINE_DARK_PRIMARY
                val mint = if (isLight) MINT_LIGHT_PRIMARY else MINT_DARK_PRIMARY
                lerp(orange, mint, mix)
            }
            else -> null
        }

    override fun keyText(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        isLight: Boolean,
    ): Color? =
        when (decorationId) {
            PRISM_NEON -> {
                val t = prismColumnFraction(keyOutput, colIndex, colCount) ?: return null
                val stops = if (isLight) PRISM_LIGHT_TEXT_STOPS else PRISM_DARK_STOPS
                sampleStops(stops, t)
            }
            TANGERINE_MINT -> TANGERINE_INK
            else -> null
        }

    override fun keyBorder(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        isLight: Boolean,
    ): Color? =
        when (decorationId) {
            PRISM_NEON -> {
                val t = prismColumnFraction(keyOutput, colIndex, colCount) ?: return null
                val stops = if (isLight) PRISM_LIGHT_BORDER_STOPS else PRISM_DARK_STOPS
                sampleStops(stops, t)
            }
            else -> null
        }

    override fun keyHaze(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        isLight: Boolean,
    ): Color? =
        when (decorationId) {
            PRISM_NEON -> {
                val t = prismColumnFraction(keyOutput, colIndex, colCount) ?: return null
                val stops = if (isLight) PRISM_LIGHT_HAZE_STOPS else PRISM_DARK_STOPS
                sampleStops(stops, t)
            }
            else -> null
        }

    override fun keyGradientBrush(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        size: Size,
        isLight: Boolean,
    ): Brush? {
        if (decorationId != TANGERINE_MINT) return null
        val mix = tangerineMintMix(keyOutput, rowIndex, rowCount, colIndex, colCount)
        val mixStart = (mix - 0.14f).coerceIn(0f, 1f)
        val mixEnd = (mix + 0.14f).coerceIn(0f, 1f)
        val orange = if (isLight) TANGERINE_LIGHT_PRIMARY else TANGERINE_DARK_PRIMARY
        val orangeHi = if (isLight) TANGERINE_LIGHT_HIGHLIGHT else TANGERINE_DARK_HIGHLIGHT
        val mint = if (isLight) MINT_LIGHT_PRIMARY else MINT_DARK_PRIMARY
        val mintHi = if (isLight) MINT_LIGHT_HIGHLIGHT else MINT_DARK_HIGHLIGHT
        val startColor = lerp(orange, mint, mixStart)
        val midColor = lerp(orangeHi, mintHi, mix)
        val endColor = lerp(orange, mint, mixEnd)
        return Brush.linearGradient(
            colors = listOf(startColor, midColor, endColor),
            start = Offset.Zero,
            end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f)),
        )
    }

    override fun drawKeyOverlay(
        scope: DrawScope,
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        cornerPx: Float,
        isPressed: Boolean,
        isLight: Boolean,
    ) {
        when (decorationId) {
            TANGERINE_MINT -> {
                val w = scope.size.width
                val h = scope.size.height
                if (w <= 2f || h <= 2f) return
                val sheenAlpha =
                    if (isPressed) {
                        0.12f
                    } else if (isLight) {
                        0.28f
                    } else {
                        0.22f
                    }
                val glintW = (w * 0.56f).coerceAtLeast(2f)
                val glintH = (h * 0.16f).coerceAtLeast(1.5f)
                scope.drawRoundRect(
                    color = Color.White.copy(alpha = sheenAlpha),
                    topLeft = Offset(w * 0.14f, h * 0.10f),
                    size = Size(glintW, glintH),
                    cornerRadius = CornerRadius(glintH * 0.5f, glintH * 0.5f),
                )
            }
            VOLT_SPLIT -> {
                if (keyOutput == "ENTER") {
                    val w = scope.size.width
                    val h = scope.size.height
                    if (w <= 4f || h <= 4f) return
                    val dotR = (minOf(w, h) * 0.09f).coerceIn(1.5f, 3.2f)
                    scope.drawCircle(
                        color = Color(0xFFE53935).copy(alpha = if (isPressed) 0.65f else 0.92f),
                        radius = dotR,
                        center = Offset(w - dotR * 2.2f, dotR * 2.2f),
                    )
                }
            }
        }
    }

    override fun drawPanelBackground(
        scope: DrawScope,
        decorationId: String,
        isLight: Boolean,
    ) {
        val w = scope.size.width
        val h = scope.size.height
        if (w <= 0f || h <= 0f) return
        when (decorationId) {
            VOLT_SPLIT -> {
                val halfW = w * 0.5f
                val leftColor = if (isLight) Color(0xFFFAF6E3) else Color(0xFF1A1A1D)
                val rightColor = if (isLight) Color(0xFFFFF0A8) else Color(0xFF3E3409)
                val glowColor = if (isLight) Color(0xFFFFE04A) else Color(0xFFFFD900)
                val seamColor = if (isLight) Color(0xFFD6BE48) else Color(0xFF0B0B0D)
                scope.drawRect(color = leftColor, size = Size(halfW, h))
                scope.drawRect(
                    color = rightColor,
                    topLeft = Offset(halfW, 0f),
                    size = Size(w - halfW, h),
                )
                scope.drawCircle(
                    color = glowColor.copy(alpha = if (isLight) 0.28f else 0.16f),
                    radius = maxOf(w, h) * 0.38f,
                    center = Offset(w * 0.78f, h * 0.48f),
                )
                scope.drawCircle(
                    color = Color(0xFFE53935).copy(alpha = if (isLight) 0.18f else 0.22f),
                    radius = minOf(w, h) * 0.08f,
                    center = Offset(w * 0.82f, h * 0.72f),
                )
                scope.drawLine(
                    color = seamColor.copy(alpha = 0.75f),
                    start = Offset(halfW, 0f),
                    end = Offset(halfW, h),
                    strokeWidth = 2f,
                )
            }
            ORCHID_GLASS -> {
                val bloomMain = if (isLight) Color(0xFFE09AF6) else Color(0xFFC850EB)
                val bloomSoft = if (isLight) Color(0xFFF6D6FF) else Color(0xFF8432C4)
                scope.drawCircle(
                    color = bloomMain.copy(alpha = if (isLight) 0.24f else 0.22f),
                    radius = maxOf(w, h) * 0.48f,
                    center = Offset(w * 0.28f, h * 0.14f),
                )
                scope.drawCircle(
                    color = bloomSoft.copy(alpha = if (isLight) 0.20f else 0.18f),
                    radius = maxOf(w, h) * 0.38f,
                    center = Offset(w * 0.68f, h * 0.28f),
                )
            }
        }
    }

    private fun prismColumnFraction(
        keyOutput: String,
        colIndex: Int,
        colCount: Int,
    ): Float? {
        if (colCount > 0 && colIndex in 0 until colCount) {
            return if (colCount == 1) 0.5f else colIndex.toFloat() / (colCount - 1).toFloat()
        }
        return when (keyOutput) {
            "SHIFT" -> 0.06f
            "SYMBOLS", "SYM", "ABC", "NUMPAD", "EMOJI" -> 0.10f
            "," -> 0.24f
            "SPACE" -> 0.48f
            "." -> 0.72f
            "ENTER" -> 0.80f
            "DEL" -> 0.92f
            "NAV_UP" -> 0.18f
            "NAV_DOWN" -> 0.40f
            "NAV_LEFT" -> 0.64f
            "NAV_RIGHT" -> 0.88f
            else -> null
        }
    }

    private fun tangerineMintMix(
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
    ): Float {
        val nx =
            if (colCount > 0 && colIndex in 0 until colCount) {
                if (colCount == 1) 0.5f else colIndex.toFloat() / (colCount - 1).toFloat()
            } else {
                when (keyOutput) {
                    "SHIFT", "SYMBOLS", "SYM", "ABC", "NUMPAD", "EMOJI" -> 0.06f
                    "," -> 0.22f
                    "SPACE" -> 0.48f
                    "." -> 0.76f
                    "ENTER", "DEL" -> 0.92f
                    "NAV_UP" -> 0.14f
                    "NAV_DOWN" -> 0.38f
                    "NAV_LEFT" -> 0.62f
                    "NAV_RIGHT" -> 0.86f
                    else -> 0.5f
                }
            }
        val ny =
            if (rowCount > 1) {
                (rowIndex.toFloat() / (rowCount - 1).toFloat()).coerceIn(0f, 1f)
            } else {
                0.5f
            }
        val wave = 0.20f * sin((nx * 3.1f + 0.4f).toDouble()).toFloat()
        val raw = (ny * 0.95f - nx * 0.22f + wave).coerceIn(0f, 1f)
        return when (keyOutput) {
            "SPACE" -> 0.92f
            "ENTER" -> 0.48f
            "NAV_UP" -> 0.85f
            "NAV_DOWN" -> 0.95f
            "NAV_LEFT" -> 0.72f
            "NAV_RIGHT" -> 0.52f
            else -> raw
        }
    }

    private fun sampleStops(
        stops: List<Color>,
        fraction: Float,
    ): Color {
        val t = fraction.coerceIn(0f, 1f)
        val scaled = t * (stops.size - 1)
        val idx = scaled.toInt().coerceIn(0, stops.lastIndex)
        val next = (idx + 1).coerceAtMost(stops.lastIndex)
        val local = scaled - idx
        return lerp(stops[idx], stops[next], local)
    }
}
