// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme.decorations

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorationProvider
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal object Batch5Decorations : ThemeDecorationProvider {
    const val KAWAII_PAW = "kawaii_paw"
    const val MONOCHROME_SUNBEAM = "monochrome_sunbeam"
    const val COCOA_FROST = "cocoa_frost"
    const val WATERMELON_SLICE = "watermelon_slice"

    private val SUPPORTED_IDS =
        setOf(
            KAWAII_PAW,
            MONOCHROME_SUNBEAM,
            COCOA_FROST,
            WATERMELON_SLICE,
        )

    // Kawaii Paw tokens
    private val PAW_LIGHT_FILL = Color(0xFFFAD6E2)
    private val PAW_LIGHT_TEXT = Color(0xFF4B1C30)
    private val PAW_LIGHT_BASE_FILL = Color(0xFFFFFFFF)
    private val PAW_LIGHT_BASE_TEXT = Color(0xFF1F1D24)
    private val PAW_LIGHT_PINK_ACCENT = Color(0xFFF194B4)
    private val PAW_LIGHT_BAND = Color(0xFF9C9DA6)

    private val PAW_DARK_FILL = Color(0xFF5A2C40)
    private val PAW_DARK_TEXT = Color(0xFFFFDCE8)
    private val PAW_DARK_BASE_FILL = Color(0xFF2E2836)
    private val PAW_DARK_BASE_TEXT = Color(0xFFF7EFF4)
    private val PAW_DARK_PINK_ACCENT = Color(0xFFFF88B5)
    private val PAW_DARK_BAND = Color(0xFF342E3D)

    private val KAWAII_PAW_KEYS = setOf("w", "a", "s", "d")

    // Monochrome Sunbeam tokens & hoisted beam geometry
    private val SUNBEAM_RAY_LIGHT = Color(0xFFFFFCEB)
    private val SUNBEAM_RAY_DARK = Color(0xFFE6EAF2)
    private val SUNBEAM_LEAF_LIGHT = Color(0xFF42463E).copy(alpha = 0.13f)
    private val SUNBEAM_LEAF_DARK = Color(0xFF060708).copy(alpha = 0.38f)
    private val SUNBEAM_BEAM_ORIGIN_X = floatArrayOf(0f, 0.02f, 0f)
    private val SUNBEAM_BEAM_ORIGIN_Y = floatArrayOf(0f, 0f, 0.06f)
    private val SUNBEAM_BEAM_P1_X = floatArrayOf(0.16f, 0.40f, 0f)
    private val SUNBEAM_BEAM_P1_Y = floatArrayOf(1f, 1f, 0.78f)
    private val SUNBEAM_BEAM_P2_X = floatArrayOf(0.34f, 0.56f, 0.14f)
    private val SUNBEAM_LIGHT_BEAM_COLORS =
        arrayOf(
            listOf(SUNBEAM_RAY_LIGHT.copy(alpha = 0.40f), SUNBEAM_RAY_LIGHT.copy(alpha = 0f)),
            listOf(SUNBEAM_RAY_LIGHT.copy(alpha = 0.328f), SUNBEAM_RAY_LIGHT.copy(alpha = 0f)),
            listOf(SUNBEAM_RAY_LIGHT.copy(alpha = 0.256f), SUNBEAM_RAY_LIGHT.copy(alpha = 0f)),
        )
    private val SUNBEAM_DARK_BEAM_COLORS =
        arrayOf(
            listOf(SUNBEAM_RAY_DARK.copy(alpha = 0.14f), SUNBEAM_RAY_DARK.copy(alpha = 0f)),
            listOf(SUNBEAM_RAY_DARK.copy(alpha = 0.1148f), SUNBEAM_RAY_DARK.copy(alpha = 0f)),
            listOf(SUNBEAM_RAY_DARK.copy(alpha = 0.0896f), SUNBEAM_RAY_DARK.copy(alpha = 0f)),
        )
    private val SUNBEAM_LIGHT_GLOW_COLORS =
        listOf(SUNBEAM_RAY_LIGHT.copy(alpha = 0.32f), Color.Transparent)
    private val SUNBEAM_DARK_GLOW_COLORS =
        listOf(SUNBEAM_RAY_DARK.copy(alpha = 0.11f), Color.Transparent)

    // Cocoa Frost tokens
    private val COCOA_LIGHT_RIM = Color(0xFFFFF8F5)
    private val COCOA_DARK_RIM = Color(0xFFF5E6DF)
    private val COCOA_SNOW_LIGHT = Color(0xFFB5E3FA)
    private val COCOA_SNOW_CORE_LIGHT = Color(0xFF4995C2)
    private val COCOA_SNOW_DARK = Color(0xFFC8EEFF)
    private val COCOA_SPARKLE_LIGHT = Color(0xFFFFE570)
    private val COCOA_SPARKLE_STROKE_LIGHT = Color(0xFF7B5718)
    private val COCOA_SPARKLE_DARK = Color(0xFFFFE885)

    // Watermelon Slice tokens
    private val MELON_LIGHT_CORAL = Color(0xFFF49496)
    private val MELON_LIGHT_RIND = Color(0xFFB8CF92)
    private val MELON_LIGHT_CREAM = Color(0xFFFAF4EE)
    private val MELON_LIGHT_DARK_INK = Color(0xFF2A1416)
    private val MELON_LIGHT_RIND_INK = Color(0xFF202E14)
    private val MELON_LIGHT_STRIPE = Color(0xFF8CA862)
    private val MELON_LIGHT_SEED = Color(0xFF321E20)

    private val MELON_DARK_CORAL = Color(0xFF6E2C36)
    private val MELON_DARK_RIND = Color(0xFF354C2B)
    private val MELON_DARK_CREAM = Color(0xFF4B3C3D)
    private val MELON_DARK_CORAL_INK = Color(0xFFFFF0F2)
    private val MELON_DARK_RIND_INK = Color(0xFFEAF5E0)
    private val MELON_DARK_STRIPE = Color(0xFF4F6B3A)
    private val MELON_DARK_SEED = Color(0xFF1A0E10)
    private val RIND_STRIPE_BANDS = floatArrayOf(0.28f, 0.72f)
    private val SPACE_SEED_FRACS = floatArrayOf(0.18f, 0.34f, 0.66f, 0.82f)

    // Pre-allocated strokes (0.5px..6.0px in 0.5px steps) and reusable thread-local Path/Brushes.
    private val STROKE_LEVELS =
        Array(12) { idx -> Stroke(width = (idx + 1) * 0.5f) }
    private val ROUND_STROKE_LEVELS =
        Array(12) { idx -> Stroke(width = (idx + 1) * 0.5f, cap = StrokeCap.Round) }
    private val reusablePath: ThreadLocal<Path> = ThreadLocal.withInitial { Path() }
    private val sunbeamCache: ThreadLocal<SunbeamBrushCache?> = ThreadLocal()

    private class SunbeamBrushCache(
        val width: Float,
        val height: Float,
        val isLight: Boolean,
        val beamBrushes: Array<Brush>,
        val glowBrush: Brush,
    )

    private enum class MelonTone { CORAL, RIND, CREAM }

    private fun strokeFor(widthPx: Float): Stroke {
        val idx = (widthPx * 2f).roundToInt().coerceIn(1, STROKE_LEVELS.size) - 1
        return STROKE_LEVELS[idx]
    }

    private fun roundStrokeFor(widthPx: Float): Stroke {
        val idx = (widthPx * 2f).roundToInt().coerceIn(1, ROUND_STROKE_LEVELS.size) - 1
        return ROUND_STROKE_LEVELS[idx]
    }

    override fun supports(decorationId: String): Boolean = decorationId in SUPPORTED_IDS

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
            KAWAII_PAW -> kawaiiPawFill(keyOutput, isLight)
            WATERMELON_SLICE -> watermelonFill(keyOutput, rowIndex, rowCount, colIndex, isLight)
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
            KAWAII_PAW -> kawaiiPawText(keyOutput, isLight)
            WATERMELON_SLICE -> watermelonText(keyOutput, rowIndex, rowCount, colIndex, isLight)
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
        if (scope.size.width <= 0f || scope.size.height <= 0f) return
        when (decorationId) {
            KAWAII_PAW -> drawKawaiiPawKey(scope, keyOutput, isLight)
            COCOA_FROST -> drawCocoaFrostKey(scope, keyOutput, cornerPx, isLight)
            WATERMELON_SLICE ->
                drawWatermelonKey(scope, keyOutput, rowIndex, rowCount, colIndex, cornerPx, isLight)
        }
    }

    override fun drawPanelBackground(
        scope: DrawScope,
        decorationId: String,
        isLight: Boolean,
    ) {
        if (scope.size.width <= 0f || scope.size.height <= 0f) return
        when (decorationId) {
            KAWAII_PAW -> drawKawaiiPawPanel(scope, isLight)
            MONOCHROME_SUNBEAM -> drawSunbeamPanel(scope, isLight)
            WATERMELON_SLICE -> drawWatermelonPanel(scope, isLight)
        }
    }

    private fun kawaiiPawFill(
        keyOutput: String,
        isLight: Boolean,
    ): Color? {
        val lower = keyOutput.lowercase()
        return when {
            lower in KAWAII_PAW_KEYS || keyOutput == "NAV_UP" || keyOutput == "NAV_DOWN" ->
                if (isLight) PAW_LIGHT_FILL else PAW_DARK_FILL
            keyOutput == "NAV_LEFT" || keyOutput == "NAV_RIGHT" ->
                if (isLight) PAW_LIGHT_BASE_FILL else PAW_DARK_BASE_FILL
            else -> null
        }
    }

    private fun kawaiiPawText(
        keyOutput: String,
        isLight: Boolean,
    ): Color? {
        val lower = keyOutput.lowercase()
        return when {
            lower in KAWAII_PAW_KEYS || keyOutput == "NAV_UP" || keyOutput == "NAV_DOWN" ->
                if (isLight) PAW_LIGHT_TEXT else PAW_DARK_TEXT
            keyOutput == "NAV_LEFT" || keyOutput == "NAV_RIGHT" ->
                if (isLight) PAW_LIGHT_BASE_TEXT else PAW_DARK_BASE_TEXT
            else -> null
        }
    }

    private fun drawKawaiiPawKey(
        scope: DrawScope,
        keyOutput: String,
        isLight: Boolean,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return
        val unit = minOf(w, h)
        if (unit < 6f) return

        val pinkAccent = if (isLight) PAW_LIGHT_PINK_ACCENT else PAW_DARK_PINK_ACCENT
        val lower = keyOutput.lowercase()

        if (lower in KAWAII_PAW_KEYS || keyOutput == "NAV_UP" || keyOutput == "NAV_DOWN") {
            val padColor = pinkAccent.copy(alpha = if (isLight) 0.42f else 0.50f)
            val cx = w * 0.78f
            val cy = h * 0.28f
            val r = (unit * 0.10f).coerceIn(1.2f, 5.5f)
            drawOval(
                color = padColor,
                topLeft = Offset(cx - r * 1.15f, cy - r * 0.4f),
                size = Size(r * 2.3f, r * 1.6f),
            )
            val toeR = r * 0.46f
            drawCircle(padColor, toeR, Offset(cx - r * 1.05f, cy - r * 0.95f))
            drawCircle(padColor, toeR, Offset(cx, cy - r * 1.25f))
            drawCircle(padColor, toeR, Offset(cx + r * 1.05f, cy - r * 0.95f))
            return
        }

        if (keyOutput == "SPACE") {
            val earColor = pinkAccent.copy(alpha = if (isLight) 0.35f else 0.45f)
            val earW = (h * 0.22f).coerceIn(3f, 12f)
            val path = reusablePath.get()!!
            path.reset()
            path.moveTo(w * 0.14f, h * 0.16f)
            path.quadraticTo(
                w * 0.14f + earW * 0.4f,
                h * 0.03f,
                w * 0.14f + earW,
                h * 0.16f,
            )
            path.close()
            drawPath(path, color = earColor)

            path.reset()
            path.moveTo(w * 0.86f - earW, h * 0.16f)
            path.quadraticTo(
                w * 0.86f - earW * 0.4f,
                h * 0.03f,
                w * 0.86f,
                h * 0.16f,
            )
            path.close()
            drawPath(path, color = earColor)

            drawRibbonBow(
                center = Offset(w * 0.86f - earW * 0.5f, h * 0.24f),
                radius = (h * 0.11f).coerceIn(1.5f, 6f),
                color = pinkAccent.copy(alpha = 0.75f),
            )
            return
        }

        val bowRadius = (unit * 0.105f).coerceIn(1.4f, 5.2f)
        drawRibbonBow(
            center = Offset(w - bowRadius * 2.0f, bowRadius * 1.6f),
            radius = bowRadius,
            color = pinkAccent.copy(alpha = if (isLight) 0.72f else 0.82f),
        )
    }

    private fun DrawScope.drawRibbonBow(
        center: Offset,
        radius: Float,
        color: Color,
    ) {
        val path = reusablePath.get()!!
        path.reset()
        path.moveTo(center.x, center.y)
        path.lineTo(center.x - radius * 1.25f, center.y - radius * 0.65f)
        path.lineTo(center.x - radius * 1.15f, center.y + radius * 0.65f)
        path.close()
        drawPath(path, color = color)

        path.reset()
        path.moveTo(center.x, center.y)
        path.lineTo(center.x + radius * 1.25f, center.y - radius * 0.65f)
        path.lineTo(center.x + radius * 1.15f, center.y + radius * 0.65f)
        path.close()
        drawPath(path, color = color)
        drawCircle(color = color, radius = radius * 0.36f, center = center)
    }

    private fun drawKawaiiPawPanel(
        scope: DrawScope,
        isLight: Boolean,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return
        val bandColor =
            (if (isLight) PAW_LIGHT_BAND else PAW_DARK_BAND)
                .copy(alpha = if (isLight) 0.24f else 0.36f)
        val bandH = h * 0.14f
        val startY = h * 0.23f
        val stepY = h * 0.20f
        val padX = w * 0.035f
        val radius = CornerRadius(bandH * 0.45f, bandH * 0.45f)
        for (row in 0 until 3) {
            val y = startY + row * stepY
            val inset = if (row == 1) w * 0.035f else 0f
            drawRoundRect(
                color = bandColor,
                topLeft = Offset(padX + inset, y),
                size = Size((w - (padX + inset) * 2f).coerceAtLeast(1f), bandH),
                cornerRadius = radius,
            )
        }
    }

    private fun sunbeamBrushesFor(
        w: Float,
        h: Float,
        isLight: Boolean,
    ): SunbeamBrushCache? {
        val glowRadius = maxOf(w, h) * 0.24f
        if (glowRadius <= 0f) return null
        val cached = sunbeamCache.get()
        if (cached != null &&
            cached.width == w &&
            cached.height == h &&
            cached.isLight == isLight
        ) {
            return cached
        }
        val beamColors = if (isLight) SUNBEAM_LIGHT_BEAM_COLORS else SUNBEAM_DARK_BEAM_COLORS
        val beams =
            Array(SUNBEAM_BEAM_ORIGIN_X.size) { idx ->
                val ox = w * SUNBEAM_BEAM_ORIGIN_X[idx]
                val oy = h * SUNBEAM_BEAM_ORIGIN_Y[idx]
                val endX = (w * SUNBEAM_BEAM_P1_X[idx] + w * SUNBEAM_BEAM_P2_X[idx]) * 0.5f
                Brush.linearGradient(
                    colors = beamColors[idx],
                    start = Offset(ox, oy),
                    end = Offset(endX, h),
                )
            }
        val glow =
            Brush.radialGradient(
                colors = if (isLight) SUNBEAM_LIGHT_GLOW_COLORS else SUNBEAM_DARK_GLOW_COLORS,
                center = Offset(w * 0.68f, h * 0.68f),
                radius = glowRadius,
            )
        return SunbeamBrushCache(w, h, isLight, beams, glow).also { sunbeamCache.set(it) }
    }

    private fun drawSunbeamPanel(
        scope: DrawScope,
        isLight: Boolean,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return
        val brushes = sunbeamBrushesFor(w, h, isLight) ?: return
        val path = reusablePath.get()!!

        for (idx in SUNBEAM_BEAM_ORIGIN_X.indices) {
            path.reset()
            path.moveTo(w * SUNBEAM_BEAM_ORIGIN_X[idx], h * SUNBEAM_BEAM_ORIGIN_Y[idx])
            path.lineTo(w * SUNBEAM_BEAM_P1_X[idx], h * SUNBEAM_BEAM_P1_Y[idx])
            path.lineTo(w * SUNBEAM_BEAM_P2_X[idx], h)
            path.close()
            drawPath(path = path, brush = brushes.beamBrushes[idx])
        }

        val glowRadius = maxOf(w, h) * 0.24f
        if (glowRadius > 0f) {
            drawCircle(
                brush = brushes.glowBrush,
                radius = glowRadius,
                center = Offset(w * 0.68f, h * 0.68f),
            )
        }

        val leafShadow = if (isLight) SUNBEAM_LEAF_LIGHT else SUNBEAM_LEAF_DARK
        drawBotanicalFrond(
            origin = Offset(w * 0.24f, -h * 0.04f),
            length = h * 0.48f,
            baseAngleDeg = 72f,
            leafCount = 7,
            color = leafShadow,
        )
        drawBotanicalFrond(
            origin = Offset(w * 0.42f, -h * 0.05f),
            length = h * 0.44f,
            baseAngleDeg = 104f,
            leafCount = 6,
            color = leafShadow,
        )
        drawBotanicalFrond(
            origin = Offset(w * 0.88f, -h * 0.02f),
            length = h * 0.52f,
            baseAngleDeg = 126f,
            leafCount = 6,
            color = leafShadow,
        )
        drawBotanicalFrond(
            origin = Offset(w * 0.96f, h * 1.04f),
            length = h * 0.54f,
            baseAngleDeg = -124f,
            leafCount = 7,
            color = leafShadow,
        )
        drawBotanicalFrond(
            origin = Offset(w * 0.04f, h * 1.02f),
            length = h * 0.44f,
            baseAngleDeg = -58f,
            leafCount = 5,
            color = leafShadow,
        )
    }

    private fun DrawScope.drawBotanicalFrond(
        origin: Offset,
        length: Float,
        baseAngleDeg: Float,
        leafCount: Int,
        color: Color,
    ) {
        if (length <= 0f) return
        val rad = Math.toRadians(baseAngleDeg.toDouble())
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()
        val tip = Offset(origin.x + dx * length, origin.y + dy * length)
        drawLine(
            color = color,
            start = origin,
            end = tip,
            strokeWidth = (length * 0.022f).coerceAtLeast(1f),
        )
        val perpX = -dy
        val perpY = dx
        val path = reusablePath.get()!!
        for (i in 1..leafCount) {
            val t = i.toFloat() / (leafCount + 0.6f)
            val anchorX = origin.x + dx * length * t
            val anchorY = origin.y + dy * length * t
            val side = if (i % 2 == 0) 1f else -1f
            val leafLen = length * (0.28f - 0.14f * t)
            val leafSpreadX = dx * leafLen * 0.45f + perpX * side * leafLen * 0.85f
            val leafSpreadY = dy * leafLen * 0.45f + perpY * side * leafLen * 0.85f
            path.reset()
            path.moveTo(anchorX, anchorY)
            path.quadraticTo(
                anchorX + leafSpreadX * 0.45f + perpX * side * leafLen * 0.18f,
                anchorY + leafSpreadY * 0.45f + perpY * side * leafLen * 0.18f,
                anchorX + leafSpreadX,
                anchorY + leafSpreadY,
            )
            path.quadraticTo(
                anchorX + leafSpreadX * 0.45f - perpX * side * leafLen * 0.18f,
                anchorY + leafSpreadY * 0.45f - perpY * side * leafLen * 0.18f,
                anchorX,
                anchorY,
            )
            path.close()
            drawPath(path, color = color)
        }
    }

    private fun drawCocoaFrostKey(
        scope: DrawScope,
        keyOutput: String,
        cornerPx: Float,
        isLight: Boolean,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return
        val unit = minOf(w, h)
        if (unit < 8f) return

        val inset = (unit * 0.055f).coerceIn(0.8f, 2.2f)
        val innerStrokeWidth = (unit * 0.032f).coerceIn(0.6f, 1.4f)
        val innerRimColor =
            (if (isLight) COCOA_LIGHT_RIM else COCOA_DARK_RIM)
                .copy(alpha = if (isLight) 0.88f else 0.72f)
        drawRoundRect(
            color = innerRimColor,
            topLeft = Offset(inset, inset),
            size = Size((w - inset * 2f).coerceAtLeast(1f), (h - inset * 2f).coerceAtLeast(1f)),
            cornerRadius = CornerRadius((cornerPx - inset).coerceAtLeast(0f)),
            style = strokeFor(innerStrokeWidth),
        )

        val pipRadius = (unit * 0.115f).coerceIn(1.5f, 5.5f)
        val snowCenter = Offset(inset + pipRadius * 1.45f, inset + pipRadius * 1.45f)
        drawSnowflakePip(
            center = snowCenter,
            radius = pipRadius,
            outerColor = if (isLight) COCOA_SNOW_LIGHT else COCOA_SNOW_DARK,
            coreColor = if (isLight) COCOA_SNOW_CORE_LIGHT else COCOA_SNOW_DARK,
        )

        val sparkleCenter = Offset(w - inset - pipRadius * 1.45f, h - inset - pipRadius * 1.45f)
        drawFourPointSparkle(
            center = sparkleCenter,
            radius = pipRadius * 0.95f,
            fillColor = if (isLight) COCOA_SPARKLE_LIGHT else COCOA_SPARKLE_DARK,
            strokeColor = if (isLight) COCOA_SPARKLE_STROKE_LIGHT else COCOA_SNOW_CORE_LIGHT,
        )

        if (keyOutput == "SPACE" && w > h * 2f) {
            drawFourPointSparkle(
                center = Offset(w * 0.28f, h * 0.30f),
                radius = pipRadius * 0.9f,
                fillColor = if (isLight) COCOA_SPARKLE_LIGHT else COCOA_SPARKLE_DARK,
                strokeColor = if (isLight) COCOA_SPARKLE_STROKE_LIGHT else COCOA_SNOW_CORE_LIGHT,
            )
            drawSnowflakePip(
                center = Offset(w * 0.72f, h * 0.30f),
                radius = pipRadius * 0.95f,
                outerColor = if (isLight) COCOA_SNOW_LIGHT else COCOA_SNOW_DARK,
                coreColor = if (isLight) COCOA_SNOW_CORE_LIGHT else COCOA_SNOW_DARK,
            )
        }
    }

    private fun DrawScope.drawSnowflakePip(
        center: Offset,
        radius: Float,
        outerColor: Color,
        coreColor: Color,
    ) {
        val strokeW = (radius * 0.28f).coerceAtLeast(0.6f)
        drawCircle(color = outerColor.copy(alpha = 0.35f), radius = radius * 1.05f, center = center)
        for (i in 0 until 3) {
            val angle = Math.PI * i / 3.0
            val dx = cos(angle).toFloat() * radius
            val dy = sin(angle).toFloat() * radius
            drawLine(
                color = coreColor,
                start = Offset(center.x - dx, center.y - dy),
                end = Offset(center.x + dx, center.y + dy),
                strokeWidth = strokeW,
                cap = StrokeCap.Round,
            )
        }
        drawCircle(color = Color.White, radius = radius * 0.26f, center = center)
    }

    private fun DrawScope.drawFourPointSparkle(
        center: Offset,
        radius: Float,
        fillColor: Color,
        strokeColor: Color,
    ) {
        val inner = radius * 0.34f
        val path = reusablePath.get()!!
        path.reset()
        path.moveTo(center.x, center.y - radius)
        path.lineTo(center.x + inner, center.y - inner)
        path.lineTo(center.x + radius, center.y)
        path.lineTo(center.x + inner, center.y + inner)
        path.lineTo(center.x, center.y + radius)
        path.lineTo(center.x - inner, center.y + inner)
        path.lineTo(center.x - radius, center.y)
        path.lineTo(center.x - inner, center.y - inner)
        path.close()
        drawPath(path = path, color = fillColor)
        drawPath(
            path = path,
            color = strokeColor.copy(alpha = 0.70f),
            style = strokeFor((radius * 0.16f).coerceAtLeast(0.5f)),
        )
    }

    private fun melonToneFor(
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
    ): MelonTone {
        when (keyOutput) {
            "NAV_LEFT", "NAV_RIGHT" -> return MelonTone.RIND
            "NAV_UP" -> return MelonTone.CORAL
            "NAV_DOWN" -> return MelonTone.CREAM
            "SHIFT", "DEL" -> return MelonTone.CREAM
            "ENTER", "SYMBOLS", "ABC", "SYMBOLS_SHIFT", "NUMPAD" -> return MelonTone.RIND
            "SPACE", ",", "." -> return MelonTone.CORAL
        }
        val lower = keyOutput.lowercase()
        return when (lower) {
            "e", "u" -> MelonTone.CREAM
            "j" -> MelonTone.CORAL
            "a", "s", "d", "f", "g", "h", "k", "l" -> MelonTone.RIND
            else -> {
                val hasNumberRow = rowCount >= 5
                val isDigitRow = hasNumberRow && rowIndex == 0
                val isHomeRow = rowIndex == (if (hasNumberRow) 2 else 1) && colIndex >= 0
                when {
                    isDigitRow && (colIndex == 2 || colIndex == 7) -> MelonTone.CREAM
                    isHomeRow -> MelonTone.RIND
                    else -> MelonTone.CORAL
                }
            }
        }
    }

    private fun watermelonFill(
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        isLight: Boolean,
    ): Color {
        val tone = melonToneFor(keyOutput, rowIndex, rowCount, colIndex)
        return when (tone) {
            MelonTone.CORAL -> if (isLight) MELON_LIGHT_CORAL else MELON_DARK_CORAL
            MelonTone.RIND -> if (isLight) MELON_LIGHT_RIND else MELON_DARK_RIND
            MelonTone.CREAM -> if (isLight) MELON_LIGHT_CREAM else MELON_DARK_CREAM
        }
    }

    private fun watermelonText(
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        isLight: Boolean,
    ): Color {
        val tone = melonToneFor(keyOutput, rowIndex, rowCount, colIndex)
        return when (tone) {
            MelonTone.CORAL -> if (isLight) MELON_LIGHT_DARK_INK else MELON_DARK_CORAL_INK
            MelonTone.RIND -> if (isLight) MELON_LIGHT_RIND_INK else MELON_DARK_RIND_INK
            MelonTone.CREAM -> if (isLight) MELON_LIGHT_DARK_INK else MELON_DARK_CORAL_INK
        }
    }

    private fun drawWatermelonKey(
        scope: DrawScope,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        cornerPx: Float,
        isLight: Boolean,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return
        val unit = minOf(w, h)
        if (unit < 7f) return

        val tone = melonToneFor(keyOutput, rowIndex, rowCount, colIndex)
        val inset = (unit * 0.055f).coerceIn(0.8f, 2.2f)
        val rimAlpha = if (isLight) 0.55f else 0.18f
        drawRoundRect(
            color = Color.White.copy(alpha = rimAlpha),
            topLeft = Offset(inset, inset),
            size = Size((w - inset * 2f).coerceAtLeast(1f), (h - inset * 2f).coerceAtLeast(1f)),
            cornerRadius = CornerRadius((cornerPx - inset).coerceAtLeast(0f)),
            style = strokeFor((unit * 0.03f).coerceIn(0.6f, 1.4f)),
        )

        if (tone == MelonTone.RIND) {
            val stripeColor =
                (if (isLight) MELON_LIGHT_STRIPE else MELON_DARK_STRIPE)
                    .copy(alpha = if (isLight) 0.45f else 0.55f)
            val stripeW = (w * 0.12f).coerceIn(1.5f, 6f)
            val stripeStroke = roundStrokeFor(stripeW)
            val wave = reusablePath.get()!!
            for (i in RIND_STRIPE_BANDS.indices) {
                val sx = w * RIND_STRIPE_BANDS[i]
                wave.reset()
                wave.moveTo(sx, h * 0.12f)
                wave.quadraticTo(
                    sx - stripeW * 0.6f,
                    h * 0.36f,
                    sx + stripeW * 0.25f,
                    h * 0.58f,
                )
                wave.quadraticTo(
                    sx + stripeW * 0.65f,
                    h * 0.74f,
                    sx - stripeW * 0.2f,
                    h * 0.86f,
                )
                drawPath(path = wave, color = stripeColor, style = stripeStroke)
            }
            return
        }

        val seedColor =
            (if (isLight) MELON_LIGHT_SEED else MELON_DARK_SEED)
                .copy(alpha = if (isLight) 0.76f else 0.68f)
        val seedSize = (unit * 0.085f).coerceIn(1.2f, 4.2f)
        if (keyOutput == "SPACE" && w > h * 2f) {
            for (i in SPACE_SEED_FRACS.indices) {
                val frac = SPACE_SEED_FRACS[i]
                drawTeardropSeed(
                    center = Offset(w * frac, h * (if (frac < 0.5f) 0.34f else 0.62f)),
                    size = seedSize,
                    angleDeg = if (frac < 0.5f) -14f else 14f,
                    color = seedColor,
                )
            }
        } else {
            drawTeardropSeed(
                center = Offset(w * 0.24f, h * 0.26f),
                size = seedSize,
                angleDeg = -18f,
                color = seedColor,
            )
            drawTeardropSeed(
                center = Offset(w * 0.76f, h * 0.70f),
                size = seedSize,
                angleDeg = 16f,
                color = seedColor,
            )
        }
    }

    private fun DrawScope.drawTeardropSeed(
        center: Offset,
        size: Float,
        angleDeg: Float,
        color: Color,
    ) {
        rotate(degrees = angleDeg, pivot = center) {
            val seed = reusablePath.get()!!
            seed.reset()
            seed.moveTo(center.x, center.y - size * 1.15f)
            seed.quadraticTo(
                center.x + size * 0.75f,
                center.y + size * 0.25f,
                center.x,
                center.y + size * 0.95f,
            )
            seed.quadraticTo(
                center.x - size * 0.75f,
                center.y + size * 0.25f,
                center.x,
                center.y - size * 1.15f,
            )
            seed.close()
            drawPath(seed, color = color)
        }
    }

    private fun drawWatermelonPanel(
        scope: DrawScope,
        isLight: Boolean,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return
        val rindColor =
            (if (isLight) MELON_LIGHT_RIND else MELON_DARK_RIND)
                .copy(alpha = if (isLight) 0.55f else 0.45f)
        val pithColor =
            (if (isLight) MELON_LIGHT_CREAM else MELON_DARK_CREAM)
                .copy(alpha = if (isLight) 0.65f else 0.35f)
        val fleshColor =
            (if (isLight) MELON_LIGHT_CORAL else MELON_DARK_CORAL)
                .copy(alpha = if (isLight) 0.48f else 0.40f)

        val rTop = minOf(w, h) * 0.19f
        drawMelonCornerWedge(Offset(0f, 0f), rTop, 0f, 90f, rindColor, pithColor, fleshColor)

        val rBottom = minOf(w, h) * 0.28f
        drawMelonCornerWedge(Offset(0f, h), rBottom, 270f, 90f, rindColor, pithColor, fleshColor)
        drawMelonCornerWedge(Offset(w, h), rBottom, 180f, 90f, rindColor, pithColor, fleshColor)
    }

    private fun DrawScope.drawMelonCornerWedge(
        corner: Offset,
        radius: Float,
        startAngle: Float,
        sweepAngle: Float,
        rindColor: Color,
        pithColor: Color,
        fleshColor: Color,
    ) {
        if (radius <= 0f) return
        drawArc(
            color = rindColor,
            startAngle = startAngle,
            sweepAngle = sweepAngle,
            useCenter = true,
            topLeft = Offset(corner.x - radius, corner.y - radius),
            size = Size(radius * 2f, radius * 2f),
        )
        val pithRadius = radius * 0.88f
        drawArc(
            color = pithColor,
            startAngle = startAngle,
            sweepAngle = sweepAngle,
            useCenter = true,
            topLeft = Offset(corner.x - pithRadius, corner.y - pithRadius),
            size = Size(pithRadius * 2f, pithRadius * 2f),
        )
        val fleshRadius = radius * 0.78f
        drawArc(
            color = fleshColor,
            startAngle = startAngle,
            sweepAngle = sweepAngle,
            useCenter = true,
            topLeft = Offset(corner.x - fleshRadius, corner.y - fleshRadius),
            size = Size(fleshRadius * 2f, fleshRadius * 2f),
        )
    }
}
