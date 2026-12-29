// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme.decorations

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorationProvider

internal object Batch2Decorations : ThemeDecorationProvider {
    const val INDIGO_WASD = "indigo_wasd"
    const val NOCTURNE_IVORY = "nocturne_ivory"

    private val INDIGO_GOLD_LIGHT = Color(0xFFF2C94C)
    private val INDIGO_GOLD_DARK = Color(0xFFE5B83B)
    private val INDIGO_GOLD_INK = Color(0xFF1A1608)
    private val INDIGO_COBALT_LIGHT = Color(0xFF2644A8)
    private val INDIGO_COBALT_DARK = Color(0xFF294AB8)

    private val NOCTURNE_SLATE_DARK = Color(0xFF5D6E87)
    private val NOCTURNE_SLATE_LIGHT = Color(0xFF4E6280)
    private val NOCTURNE_DEEP_SLATE_DARK = Color(0xFF4A5973)
    private val NOCTURNE_DEEP_SLATE_LIGHT = Color(0xFF435572)
    private val NOCTURNE_PERIWINKLE_DARK = Color(0xFF8BA2BE)
    private val NOCTURNE_PERIWINKLE_LIGHT = Color(0xFFA2B7D2)
    private val NOCTURNE_MIST_TEAL_DARK = Color(0xFF7A9BAE)
    private val NOCTURNE_MIST_TEAL_LIGHT = Color(0xFF92B2C4)
    private val NOCTURNE_PERIOD_DARK = Color(0xFFFAF8F2)
    private val NOCTURNE_PERIOD_LIGHT = Color(0xFFFFFFFF)
    private val NOCTURNE_LIGHT_INK = Color(0xFFF8FAFF)
    private val NOCTURNE_DARK_INK = Color(0xFF101624)
    private val WING_OUTER_STROKE = Stroke(width = 2.2f, cap = StrokeCap.Round)
    private val WING_INNER_STROKE = Stroke(width = 1.4f, cap = StrokeCap.Round)

    override fun supports(decorationId: String): Boolean =
        decorationId == INDIGO_WASD || decorationId == NOCTURNE_IVORY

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
            INDIGO_WASD -> indigoWasdFill(keyOutput, isLight)
            NOCTURNE_IVORY -> nocturneIvoryFill(keyOutput, isLight)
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
            INDIGO_WASD -> indigoWasdText(keyOutput)
            NOCTURNE_IVORY -> nocturneIvoryText(keyOutput)
            else -> null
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
        if (decorationId != NOCTURNE_IVORY || keyOutput != "SPACE") return
        drawCelestialWingArc(scope, isPressed = isPressed, isLight = isLight)
    }

    private fun indigoWasdFill(
        keyOutput: String,
        isLight: Boolean,
    ): Color? =
        when {
            isWasdKey(keyOutput) -> if (isLight) INDIGO_GOLD_LIGHT else INDIGO_GOLD_DARK
            keyOutput == "SYMBOLS" || keyOutput == "ABC" || keyOutput == "SYMBOLS_SHIFT" ->
                if (isLight) INDIGO_COBALT_LIGHT else INDIGO_COBALT_DARK
            else -> null
        }

    private fun indigoWasdText(keyOutput: String): Color? =
        when {
            isWasdKey(keyOutput) -> INDIGO_GOLD_INK
            keyOutput == "SYMBOLS" || keyOutput == "ABC" || keyOutput == "SYMBOLS_SHIFT" ->
                Color.White
            else -> null
        }

    private fun isWasdKey(keyOutput: String): Boolean =
        keyOutput.length == 1 &&
            when (keyOutput[0].lowercaseChar()) {
                'w', 'a', 's', 'd' -> true
                else -> false
            }

    private fun nocturneIvoryFill(
        keyOutput: String,
        isLight: Boolean,
    ): Color? {
        if (keyOutput == ".") {
            return if (isLight) NOCTURNE_PERIOD_LIGHT else NOCTURNE_PERIOD_DARK
        }
        if (keyOutput.length != 1) return null
        return when (keyOutput[0].lowercaseChar()) {
            'y' -> if (isLight) NOCTURNE_SLATE_LIGHT else NOCTURNE_SLATE_DARK
            'a' -> if (isLight) NOCTURNE_DEEP_SLATE_LIGHT else NOCTURNE_DEEP_SLATE_DARK
            'l' -> if (isLight) NOCTURNE_PERIWINKLE_LIGHT else NOCTURNE_PERIWINKLE_DARK
            'n' -> if (isLight) NOCTURNE_MIST_TEAL_LIGHT else NOCTURNE_MIST_TEAL_DARK
            else -> null
        }
    }

    private fun nocturneIvoryText(keyOutput: String): Color? {
        if (keyOutput == ".") return NOCTURNE_DARK_INK
        if (keyOutput.length != 1) return null
        return when (keyOutput[0].lowercaseChar()) {
            'y', 'a' -> NOCTURNE_LIGHT_INK
            'l', 'n' -> NOCTURNE_DARK_INK
            else -> null
        }
    }

    private fun drawCelestialWingArc(
        scope: DrawScope,
        isPressed: Boolean,
        isLight: Boolean,
    ) {
        val w = scope.size.width
        val h = scope.size.height
        if (w <= 2f || h <= 2f) return

        val outerAlpha =
            when {
                isPressed -> 0.16f
                isLight -> 0.44f
                else -> 0.34f
            }
        val innerAlpha = outerAlpha * 0.68f
        val wingColor = if (isLight) Color(0xFFFFFFFF) else Color(0xFFEAF0FF)

        val wingSpanW = (w * 0.40f).coerceAtLeast(6f)
        val wingSpanH = (h * 0.92f).coerceAtLeast(4f)
        val centerX = w * 0.5f
        val arcTop = h * 0.24f

        // Left celestial wing sweep
        scope.drawArc(
            color = wingColor.copy(alpha = outerAlpha),
            startAngle = 195f,
            sweepAngle = 78f,
            useCenter = false,
            topLeft = Offset(centerX - wingSpanW, arcTop),
            size = Size(wingSpanW, wingSpanH),
            style = WING_OUTER_STROKE,
        )
        scope.drawArc(
            color = wingColor.copy(alpha = innerAlpha),
            startAngle = 202f,
            sweepAngle = 66f,
            useCenter = false,
            topLeft = Offset(centerX - wingSpanW * 0.72f, arcTop + h * 0.16f),
            size = Size(wingSpanW * 0.72f, wingSpanH * 0.74f),
            style = WING_INNER_STROKE,
        )

        // Right celestial wing sweep
        scope.drawArc(
            color = wingColor.copy(alpha = outerAlpha),
            startAngle = 267f,
            sweepAngle = 78f,
            useCenter = false,
            topLeft = Offset(centerX, arcTop),
            size = Size(wingSpanW, wingSpanH),
            style = WING_OUTER_STROKE,
        )
        scope.drawArc(
            color = wingColor.copy(alpha = innerAlpha),
            startAngle = 272f,
            sweepAngle = 66f,
            useCenter = false,
            topLeft = Offset(centerX, arcTop + h * 0.16f),
            size = Size(wingSpanW * 0.72f, wingSpanH * 0.74f),
            style = WING_INNER_STROKE,
        )

        // Luminous apex star pip between the wings
        val pipRadius = (h * 0.065f).coerceIn(1.2f, 2.8f)
        scope.drawCircle(
            color = wingColor.copy(alpha = outerAlpha),
            radius = pipRadius,
            center = Offset(centerX, h * 0.34f),
        )
    }
}
