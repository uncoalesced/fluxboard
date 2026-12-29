// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme.decorations

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorationProvider
import kotlin.math.cos
import kotlin.math.sin

internal object Batch1Decorations : ThemeDecorationProvider {
    const val OXBLOOD_CHARCOAL = "oxblood_charcoal"
    const val ONYX_MINIMAL = "onyx_minimal"
    const val ARACHNID_WEB = "arachnid_web"

    private val SUPPORTED_IDS = setOf(OXBLOOD_CHARCOAL, ONYX_MINIMAL, ARACHNID_WEB)

    private val OXBLOOD_BONE_PIP = Color(0xFFF4EFEA)
    private val OXBLOOD_DARK_PIP = Color(0xFF4A1215)

    private val ONYX_DARK_SHEEN =
        listOf(
            Color(0xFF282B34).copy(alpha = 0.60f),
            Color(0xFF16181E).copy(alpha = 0.25f),
            Color.Transparent,
        )
    private val ONYX_LIGHT_SHEEN =
        listOf(
            Color(0xFFE0E4EE).copy(alpha = 0.72f),
            Color(0xFFEEF1F7).copy(alpha = 0.30f),
            Color.Transparent,
        )

    private val WEB_CRIMSON_DARK = Color(0xFFE01B24)
    private val WEB_CRIMSON_LIGHT = Color(0xFFC8141E)
    private val WEB_SPIDER_LIGHT_FILL = Color(0xFFF8F8FA)
    private val WEB_SPIDER_DARK_FILL = Color(0xFF1A1416)

    private val SPIDER_SIDES = floatArrayOf(-1f, 1f)
    private val LEG_ANGLES_DEG = floatArrayOf(-55f, -22f, 18f, 52f)
    private val LEG_ELBOW_COS =
        FloatArray(LEG_ANGLES_DEG.size) { i ->
            cos(Math.toRadians(LEG_ANGLES_DEG[i].toDouble())).toFloat()
        }
    private val LEG_ELBOW_SIN =
        FloatArray(LEG_ANGLES_DEG.size) { i ->
            sin(Math.toRadians(LEG_ANGLES_DEG[i].toDouble())).toFloat()
        }
    private val LEG_TIP_COS =
        FloatArray(LEG_ANGLES_DEG.size) { i ->
            cos(Math.toRadians(LEG_ANGLES_DEG[i].toDouble() * 1.15)).toFloat()
        }
    private val LEG_TIP_SIN =
        FloatArray(LEG_ANGLES_DEG.size) { i ->
            sin(Math.toRadians(LEG_ANGLES_DEG[i].toDouble() * 1.15)).toFloat()
        }

    private class CachedSheen(
        val isLight: Boolean,
        val width: Float,
        val height: Float,
        val brush: Brush,
    )

    @Volatile
    private var cachedSheen: CachedSheen? = null

    override fun supports(decorationId: String): Boolean = decorationId in SUPPORTED_IDS

    override fun drawPanelBackground(
        scope: DrawScope,
        decorationId: String,
        isLight: Boolean,
    ) {
        when (decorationId) {
            ONYX_MINIMAL -> drawOnyxCornerSheen(scope, isLight)
            ARACHNID_WEB -> drawArachnidPanelWebs(scope, isLight)
        }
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
            OXBLOOD_CHARCOAL -> drawOxbloodCornerPip(scope, keyOutput, cornerPx, isLight)
            ARACHNID_WEB ->
                drawArachnidKeyWeb(
                    scope = scope,
                    keyOutput = keyOutput,
                    rowIndex = rowIndex,
                    colIndex = colIndex,
                    colCount = colCount,
                    cornerPx = cornerPx,
                    isPressed = isPressed,
                    isLight = isLight,
                )
        }
    }

    private fun drawOnyxCornerSheen(
        scope: DrawScope,
        isLight: Boolean,
    ) {
        val w = scope.size.width
        val h = scope.size.height
        if (w <= 0f || h <= 0f) return
        val existing = cachedSheen
        val brush =
            if (existing != null &&
                existing.isLight == isLight &&
                existing.width == w &&
                existing.height == h
            ) {
                existing.brush
            } else {
                Brush
                    .radialGradient(
                        colors = if (isLight) ONYX_LIGHT_SHEEN else ONYX_DARK_SHEEN,
                        center = Offset(w * 0.08f, h * 0.05f),
                        radius = maxOf(w, h) * 0.78f,
                    ).also { created ->
                        cachedSheen = CachedSheen(isLight, w, h, created)
                    }
            }
        scope.drawRect(brush = brush)
    }

    private fun drawOxbloodCornerPip(
        scope: DrawScope,
        keyOutput: String,
        cornerPx: Float,
        isLight: Boolean,
    ) {
        val isSpecial =
            keyOutput == "SHIFT" ||
                keyOutput == "DEL" ||
                keyOutput == "ENTER" ||
                keyOutput == "SPACE" ||
                keyOutput == "SYMBOLS" ||
                keyOutput == "ABC"
        if (!isSpecial) return

        val w = scope.size.width
        val h = scope.size.height
        val minDim = minOf(w, h)
        if (minDim < 8f) return

        val pipColor =
            when {
                isLight && keyOutput == "SPACE" -> OXBLOOD_DARK_PIP.copy(alpha = 0.42f)
                isLight -> OXBLOOD_BONE_PIP.copy(alpha = 0.55f)
                else -> OXBLOOD_BONE_PIP.copy(alpha = 0.45f)
            }
        val inset = maxOf(cornerPx * 0.55f, minDim * 0.18f).coerceAtMost(minDim * 0.34f)
        val dotRadius = (minDim * 0.052f).coerceIn(1.1f, 2.3f)

        if (keyOutput == "SPACE") {
            val cy = h - inset * 0.65f
            val span = (minDim * 0.36f).coerceAtMost(w * 0.18f)
            val cx = w * 0.5f
            scope.drawLine(
                color = pipColor,
                start = Offset(cx - span, cy),
                end = Offset(cx + span, cy),
                strokeWidth = (dotRadius * 0.9f).coerceAtLeast(1f),
                cap = StrokeCap.Round,
            )
            scope.drawCircle(
                color = pipColor,
                radius = dotRadius,
                center = Offset(cx - span, cy),
            )
            scope.drawCircle(
                color = pipColor,
                radius = dotRadius,
                center = Offset(cx + span, cy),
            )
        } else {
            val px = w - inset
            val py = h - inset
            val step = dotRadius * 2.4f
            scope.drawCircle(
                color = pipColor,
                radius = dotRadius,
                center = Offset(px, py),
            )
            scope.drawCircle(
                color = pipColor,
                radius = dotRadius * 0.78f,
                center = Offset(px - step, py),
            )
        }
    }

    private fun drawArachnidPanelWebs(
        scope: DrawScope,
        isLight: Boolean,
    ) {
        val w = scope.size.width
        val h = scope.size.height
        if (w <= 0f || h <= 0f) return
        val webColor =
            (if (isLight) WEB_CRIMSON_LIGHT else WEB_CRIMSON_DARK).copy(
                alpha = if (isLight) 0.22f else 0.30f,
            )
        val stroke = with(scope) { 1.dp.toPx().coerceAtLeast(0.8f) }
        drawCornerWeb(
            scope = scope,
            origin = Offset(w, 0f),
            startDeg = 95f,
            endDeg = 175f,
            maxRadius = minOf(w, h) * 0.58f,
            color = webColor,
            strokeWidth = stroke,
        )
        drawCornerWeb(
            scope = scope,
            origin = Offset(0f, h),
            startDeg = 275f,
            endDeg = 355f,
            maxRadius = minOf(w, h) * 0.48f,
            color = webColor,
            strokeWidth = stroke,
        )
    }

    private fun drawCornerWeb(
        scope: DrawScope,
        origin: Offset,
        startDeg: Float,
        endDeg: Float,
        maxRadius: Float,
        color: Color,
        strokeWidth: Float,
    ) {
        val spokes = 5
        val rings = 3
        for (i in 0 until spokes) {
            val deg = startDeg + (endDeg - startDeg) * (i.toFloat() / (spokes - 1))
            val rad = Math.toRadians(deg.toDouble())
            val end =
                Offset(
                    origin.x + maxRadius * cos(rad).toFloat(),
                    origin.y + maxRadius * sin(rad).toFloat(),
                )
            scope.drawLine(
                color = color,
                start = origin,
                end = end,
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
        for (r in 1..rings) {
            val radius = maxRadius * (r.toFloat() / (rings + 0.3f))
            for (i in 0 until spokes - 1) {
                val degA = startDeg + (endDeg - startDeg) * (i.toFloat() / (spokes - 1))
                val degB = startDeg + (endDeg - startDeg) * ((i + 1).toFloat() / (spokes - 1))
                val radA = Math.toRadians(degA.toDouble())
                val radB = Math.toRadians(degB.toDouble())
                val pA =
                    Offset(
                        origin.x + radius * cos(radA).toFloat(),
                        origin.y + radius * sin(radA).toFloat(),
                    )
                val pB =
                    Offset(
                        origin.x + radius * cos(radB).toFloat(),
                        origin.y + radius * sin(radB).toFloat(),
                    )
                scope.drawLine(
                    color = color,
                    start = pA,
                    end = pB,
                    strokeWidth = strokeWidth * 0.85f,
                    cap = StrokeCap.Round,
                )
            }
        }
    }

    private fun drawArachnidKeyWeb(
        scope: DrawScope,
        keyOutput: String,
        rowIndex: Int,
        colIndex: Int,
        colCount: Int,
        cornerPx: Float,
        isPressed: Boolean,
        isLight: Boolean,
    ) {
        val w = scope.size.width
        val h = scope.size.height
        val minDim = minOf(w, h)
        if (minDim < 6f) return

        val strokePx = with(scope) { 0.9.dp.toPx().coerceIn(0.6f, minDim * 0.08f) }
        val webAlpha =
            when {
                isPressed -> 0.45f
                isLight -> 0.24f
                else -> 0.34f
            }
        val baseWebColor = if (isLight) WEB_CRIMSON_LIGHT else WEB_CRIMSON_DARK
        val webColor = baseWebColor.copy(alpha = webAlpha)

        if (keyOutput == "SPACE") {
            drawArachnidSpaceEmblem(scope, w, h, minDim, strokePx, webColor, isLight)
            return
        }

        val resolvedSlot =
            when (keyOutput) {
                "NAV_LEFT" -> 1
                "NAV_UP" -> 3
                "NAV_DOWN" -> 5
                "NAV_RIGHT" -> 7
                else -> if (colIndex >= 0) colIndex else (keyOutput.hashCode() and 0x7)
            }
        val seed = (rowIndex * 13 + resolvedSlot * 7) and 0xF
        val pad = maxOf(cornerPx * 0.45f, strokePx * 1.5f).coerceAtMost(minDim * 0.25f)
        val x0 = pad
        val y0 = pad
        val x1 = (w - pad).coerceAtLeast(x0 + 1f)
        val y1 = (h - pad).coerceAtLeast(y0 + 1f)
        val dx = x1 - x0
        val dy = y1 - y0
        val midX = (x0 + x1) * 0.5f
        val midY = (y0 + y1) * 0.5f

        when (seed % 4) {
            0 -> {
                scope.drawLine(
                    color = webColor,
                    start = Offset(x0, y0 + dy * 0.25f),
                    end = Offset(x1, y1 - dy * 0.15f),
                    strokeWidth = strokePx,
                )
                scope.drawLine(
                    color = webColor,
                    start = Offset(midX, y0),
                    end = Offset(x1, midY),
                    strokeWidth = strokePx * 0.85f,
                )
                scope.drawLine(
                    color = webColor,
                    start = Offset(x0, midY * 1.1f),
                    end = Offset(midX, y1),
                    strokeWidth = strokePx * 0.85f,
                )
            }
            1 -> {
                scope.drawLine(
                    color = webColor,
                    start = Offset(x1, y0 + dy * 0.2f),
                    end = Offset(x0, y1 - dy * 0.2f),
                    strokeWidth = strokePx,
                )
                scope.drawLine(
                    color = webColor,
                    start = Offset(x0, y0 + dy * 0.55f),
                    end = Offset(x1, y0 + dy * 0.35f),
                    strokeWidth = strokePx * 0.85f,
                )
            }
            2 -> {
                scope.drawLine(
                    color = webColor,
                    start = Offset(x0, y0),
                    end = Offset(x1 * 0.85f, y1),
                    strokeWidth = strokePx,
                )
                scope.drawLine(
                    color = webColor,
                    start = Offset(x1, y0),
                    end = Offset(x0 + dx * 0.3f, y1),
                    strokeWidth = strokePx * 0.85f,
                )
                scope.drawLine(
                    color = webColor,
                    start = Offset(x0, midY),
                    end = Offset(x1, midY * 0.85f),
                    strokeWidth = strokePx * 0.75f,
                )
            }
            else -> {
                val safeCols = colCount.coerceAtLeast(1)
                val shift = ((resolvedSlot % safeCols).toFloat() / safeCols) * 0.35f
                scope.drawLine(
                    color = webColor,
                    start = Offset(x0 + dx * shift, y0),
                    end = Offset(x1, y1 - dy * shift),
                    strokeWidth = strokePx,
                )
                scope.drawLine(
                    color = webColor,
                    start = Offset(x0, y1 - dy * 0.25f),
                    end = Offset(x1 - dx * 0.2f, y0),
                    strokeWidth = strokePx * 0.8f,
                )
            }
        }
    }

    private fun drawArachnidSpaceEmblem(
        scope: DrawScope,
        w: Float,
        h: Float,
        minDim: Float,
        strokePx: Float,
        webColor: Color,
        isLight: Boolean,
    ) {
        val cx = w * 0.78f
        val cy = h * 0.5f
        val bodyR = (minDim * 0.14f).coerceIn(1.5f, 5.5f)
        val emblemBase = if (isLight) WEB_SPIDER_DARK_FILL else WEB_SPIDER_LIGHT_FILL
        val emblemColor = emblemBase.copy(alpha = 0.65f)
        val legStroke = (strokePx * 0.9f).coerceAtLeast(0.7f)

        scope.drawLine(
            color = webColor,
            start = Offset(minDim * 0.2f, 0f),
            end = Offset(minDim * 0.75f, h * 0.85f),
            strokeWidth = strokePx,
        )
        scope.drawLine(
            color = webColor,
            start = Offset(0f, h * 0.45f),
            end = Offset(minDim * 0.95f, h * 0.2f),
            strokeWidth = strokePx * 0.85f,
        )

        scope.drawOval(
            color = emblemColor,
            topLeft = Offset(cx - bodyR * 0.8f, cy - bodyR * 0.35f),
            size = Size(bodyR * 1.6f, bodyR * 1.75f),
        )
        scope.drawCircle(
            color = emblemColor,
            radius = bodyR * 0.58f,
            center = Offset(cx, cy - bodyR * 0.75f),
        )

        val legSpan = bodyR * 2.2f
        for (side in SPIDER_SIDES) {
            for (i in LEG_ANGLES_DEG.indices) {
                val elbowX = cx + side * legSpan * 0.58f * LEG_ELBOW_COS[i]
                val elbowY = cy + legSpan * 0.52f * LEG_ELBOW_SIN[i]
                val tipX = cx + side * legSpan * LEG_TIP_COS[i]
                val tipY = cy + legSpan * 0.95f * LEG_TIP_SIN[i]
                scope.drawLine(
                    color = emblemColor,
                    start = Offset(cx + side * bodyR * 0.35f, cy),
                    end = Offset(elbowX, elbowY),
                    strokeWidth = legStroke,
                    cap = StrokeCap.Round,
                )
                scope.drawLine(
                    color = emblemColor,
                    start = Offset(elbowX, elbowY),
                    end = Offset(tipX, tipY),
                    strokeWidth = legStroke * 0.85f,
                    cap = StrokeCap.Round,
                )
            }
        }
        scope.drawCircle(
            color = if (isLight) WEB_CRIMSON_LIGHT else WEB_CRIMSON_DARK,
            radius = (bodyR * 0.28f).coerceAtLeast(0.8f),
            center = Offset(cx, cy + bodyR * 0.45f),
        )
    }
}
