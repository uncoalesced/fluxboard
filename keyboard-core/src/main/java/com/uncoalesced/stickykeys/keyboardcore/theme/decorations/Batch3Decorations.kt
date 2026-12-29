// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme.decorations

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorationProvider

internal object Batch3Decorations : ThemeDecorationProvider {
    const val CARAMEL_BOBA = "caramel_boba"
    const val LEMON_CRATE = "lemon_crate"
    const val WALNUT_CRAFT = "walnut_craft"
    const val CLOVER_MOSS = "clover_moss"

    private val SUPPORTED_IDS =
        setOf(
            CARAMEL_BOBA,
            LEMON_CRATE,
            WALNUT_CRAFT,
            CLOVER_MOSS,
        )

    private val BOBA_LIGHT_FILL = Color(0xFF7D4623)
    private val BOBA_LIGHT_GRAD =
        listOf(
            Color(0xFF9C5E34),
            Color(0xFF743F1D),
            Color(0xFF5D2F13),
            Color(0xFF8C532B),
        )
    private val BOBA_LIGHT_BORDER = Color(0xFFB97D4E)
    private val BOBA_LIGHT_TEXT = Color(0xFFFFF7ED)
    private val BOBA_ICE_LIGHT_GRAD =
        listOf(
            Color(0xFFDCA972),
            Color(0xFFC2854B),
            Color(0xFFD19961),
        )
    private val BOBA_ICE_LIGHT_BORDER = Color(0xFFFFF3E4)

    private val BOBA_DARK_FILL = Color(0xFF462816)
    private val BOBA_DARK_GRAD =
        listOf(
            Color(0xFF5E3820),
            Color(0xFF3E2212),
            Color(0xFF2C170B),
            Color(0xFF54311B),
        )
    private val BOBA_DARK_BORDER = Color(0xFF7E502E)
    private val BOBA_DARK_TEXT = Color(0xFFFAF0E2)
    private val BOBA_ICE_DARK_GRAD =
        listOf(
            Color(0xFF784927),
            Color(0xFF57331A),
            Color(0xFF6A3F21),
        )
    private val BOBA_ICE_DARK_BORDER = Color(0xFFC79464)
    private val BOBA_ICE_STROKE = Stroke(width = 1f)
    private val SLAT_FRACTIONS = floatArrayOf(0.20f, 0.40f, 0.60f, 0.80f)
    private val LEMON_SPACE_PORE_X = floatArrayOf(0.14f, 0.28f, 0.46f, 0.64f, 0.82f)
    private val LEMON_SPACE_PORE_Y = floatArrayOf(0.28f, 0.62f, 0.30f, 0.58f, 0.34f)

    private val LEMON_DARK_FILLS =
        listOf(
            Color(0xFFECCB3D),
            Color(0xFFE7C435),
            Color(0xFFF0D24B),
            Color(0xFFE4BF2F),
        )
    private val LEMON_LIGHT_FILLS =
        listOf(
            Color(0xFFF4DC5E),
            Color(0xFFF0D450),
            Color(0xFFF7E26D),
            Color(0xFFECD04B),
        )
    private val LEMON_DARK_INK = Color(0xFF211903)
    private val LEMON_LIGHT_INK = Color(0xFF231B04)
    private val LEMON_SPACE_DARK = Color(0xFFE4C547)
    private val LEMON_SPACE_LIGHT = Color(0xFFF2D95C)

    private val WALNUT_DARK_FILLS =
        listOf(
            Color(0xFF744525),
            Color(0xFF633A1E),
            Color(0xFF82502D),
            Color(0xFF573118),
            Color(0xFF8D5833),
            Color(0xFF6D4123),
        )
    private val WALNUT_DARK_TEXT = Color(0xFFFFF6EB)

    private val BIRCH_LIGHT_FILLS =
        listOf(
            Color(0xFFDEC39B),
            Color(0xFFD1B082),
            Color(0xFFE5CEAA),
            Color(0xFFC9A679),
            Color(0xFFD7BA8F),
            Color(0xFFCEAC7E),
        )
    private val BIRCH_LIGHT_TEXT = Color(0xFF241408)

    private data class CloverTone(
        val fill: Color,
        val text: Color,
        val sunlit: Boolean,
    )

    private val CLOVER_DARK_TONES =
        listOf(
            CloverTone(Color(0xFF88B64C), Color(0xFF10220D), sunlit = true),
            CloverTone(Color(0xFF234E27), Color(0xFFF2FAE8), sunlit = false),
            CloverTone(Color(0xFF94C155), Color(0xFF10220D), sunlit = true),
            CloverTone(Color(0xFF2E6131), Color(0xFFF2FAE8), sunlit = false),
            CloverTone(Color(0xFF377039), Color(0xFFF2FAE8), sunlit = false),
            CloverTone(Color(0xFF1E4322), Color(0xFFF2FAE8), sunlit = false),
        )

    private val CLOVER_LIGHT_TONES =
        listOf(
            CloverTone(Color(0xFFD7EBC0), Color(0xFF132611), sunlit = true),
            CloverTone(Color(0xFFB8DB94), Color(0xFF132611), sunlit = false),
            CloverTone(Color(0xFFCEE6B5), Color(0xFF132611), sunlit = true),
            CloverTone(Color(0xFFAAD283), Color(0xFF132611), sunlit = false),
            CloverTone(Color(0xFFC4DFA8), Color(0xFF132611), sunlit = false),
            CloverTone(Color(0xFFB2D88B), Color(0xFF132611), sunlit = false),
        )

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
            CARAMEL_BOBA -> {
                if (isTypingOrNav(keyOutput, colIndex)) {
                    if (isLight) BOBA_LIGHT_FILL else BOBA_DARK_FILL
                } else {
                    null
                }
            }
            LEMON_CRATE -> {
                when {
                    isTypingOrNav(keyOutput, colIndex) -> {
                        val slot = effectiveSlot(keyOutput, rowIndex, colIndex)
                        val palette = if (isLight) LEMON_LIGHT_FILLS else LEMON_DARK_FILLS
                        palette[slot % palette.size]
                    }
                    keyOutput == "SPACE" -> if (isLight) LEMON_SPACE_LIGHT else LEMON_SPACE_DARK
                    else -> null
                }
            }
            WALNUT_CRAFT -> {
                val slot = woodSlot(keyOutput, rowIndex, colIndex)
                if (slot >= 0) {
                    val palette = if (isLight) BIRCH_LIGHT_FILLS else WALNUT_DARK_FILLS
                    palette[slot % palette.size]
                } else {
                    null
                }
            }
            CLOVER_MOSS -> {
                val slot = cloverSlot(keyOutput, rowIndex, colIndex)
                if (slot >= 0) {
                    val tones = if (isLight) CLOVER_LIGHT_TONES else CLOVER_DARK_TONES
                    tones[slot % tones.size].fill
                } else {
                    null
                }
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
            CARAMEL_BOBA -> {
                if (isTypingOrNav(keyOutput, colIndex)) {
                    if (isLight) BOBA_LIGHT_TEXT else BOBA_DARK_TEXT
                } else {
                    null
                }
            }
            LEMON_CRATE -> {
                if (isTypingOrNav(keyOutput, colIndex) || keyOutput == "SPACE") {
                    if (isLight) LEMON_LIGHT_INK else LEMON_DARK_INK
                } else {
                    null
                }
            }
            WALNUT_CRAFT -> {
                if (woodSlot(keyOutput, rowIndex, colIndex) >= 0) {
                    if (isLight) BIRCH_LIGHT_TEXT else WALNUT_DARK_TEXT
                } else {
                    null
                }
            }
            CLOVER_MOSS -> {
                val slot = cloverSlot(keyOutput, rowIndex, colIndex)
                if (slot >= 0) {
                    val tones = if (isLight) CLOVER_LIGHT_TONES else CLOVER_DARK_TONES
                    tones[slot % tones.size].text
                } else {
                    null
                }
            }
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
        if (decorationId == CARAMEL_BOBA) {
            when {
                keyOutput == "ENTER" -> null
                isTypingOrNav(keyOutput, colIndex) ->
                    if (isLight) BOBA_LIGHT_BORDER else BOBA_DARK_BORDER
                else ->
                    if (isLight) BOBA_ICE_LIGHT_BORDER else BOBA_ICE_DARK_BORDER
            }
        } else {
            null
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
        if (decorationId != CARAMEL_BOBA || size.width <= 0f || size.height <= 0f) {
            return null
        }
        return when {
            keyOutput == "ENTER" -> null
            isTypingOrNav(keyOutput, colIndex) ->
                Brush.verticalGradient(
                    colors = if (isLight) BOBA_LIGHT_GRAD else BOBA_DARK_GRAD,
                    startY = 0f,
                    endY = size.height,
                )
            else ->
                Brush.linearGradient(
                    colors = if (isLight) BOBA_ICE_LIGHT_GRAD else BOBA_ICE_DARK_GRAD,
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                )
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
        if (keyOutput == "ENTER") return
        val w = scope.size.width
        val h = scope.size.height
        if (w <= 2f || h <= 2f) return
        when (decorationId) {
            CARAMEL_BOBA ->
                drawBobaOverlay(scope, keyOutput, colIndex, cornerPx, isPressed, isLight)
            LEMON_CRATE ->
                drawLemonOverlay(scope, keyOutput, rowIndex, colIndex, isPressed, isLight)
            WALNUT_CRAFT ->
                drawWoodGrainOverlay(scope, rowIndex, colIndex, keyOutput, isLight)
            CLOVER_MOSS ->
                drawCloverOverlay(scope, keyOutput, rowIndex, colIndex, cornerPx, isLight)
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
            CARAMEL_BOBA -> {
                val swirlColor =
                    if (isLight) {
                        Color(0xFFFFFBF4).copy(alpha = 0.28f)
                    } else {
                        Color(0xFF7D4822).copy(alpha = 0.14f)
                    }
                scope.drawCircle(
                    color = swirlColor,
                    radius = w * 0.42f,
                    center = Offset(w * 0.18f, h * 0.18f),
                )
                scope.drawCircle(
                    color = swirlColor,
                    radius = w * 0.36f,
                    center = Offset(w * 0.82f, h * 0.68f),
                )
            }
            LEMON_CRATE -> drawHorizontalSlats(scope, isLight, warmOak = false)
            WALNUT_CRAFT -> drawHorizontalSlats(scope, isLight, warmOak = true)
            CLOVER_MOSS -> {
                val bokehLight =
                    if (isLight) {
                        Color(0xFFFFFFFF).copy(alpha = 0.32f)
                    } else {
                        Color(0xFF9CD05A).copy(alpha = 0.14f)
                    }
                val bokehDeep =
                    if (isLight) {
                        Color(0xFF92BE6B).copy(alpha = 0.16f)
                    } else {
                        Color(0xFF285C2B).copy(alpha = 0.34f)
                    }
                scope.drawCircle(
                    color = bokehDeep,
                    radius = w * 0.22f,
                    center = Offset(w * 0.16f, h * 0.26f),
                )
                scope.drawCircle(
                    color = bokehLight,
                    radius = w * 0.16f,
                    center = Offset(w * 0.66f, h * 0.20f),
                )
                scope.drawCircle(
                    color = bokehDeep,
                    radius = w * 0.26f,
                    center = Offset(w * 0.85f, h * 0.72f),
                )
                scope.drawCircle(
                    color = bokehLight,
                    radius = w * 0.13f,
                    center = Offset(w * 0.38f, h * 0.76f),
                )
            }
        }
    }

    private fun drawBobaOverlay(
        scope: DrawScope,
        keyOutput: String,
        colIndex: Int,
        cornerPx: Float,
        isPressed: Boolean,
        isLight: Boolean,
    ) {
        val w = scope.size.width
        val h = scope.size.height
        val pressDim = if (isPressed) 0.55f else 1f
        if (isTypingOrNav(keyOutput, colIndex)) {
            val shineAlpha = (if (isLight) 0.38f else 0.28f) * pressDim
            scope.drawOval(
                color = Color.White.copy(alpha = shineAlpha),
                topLeft = Offset(w * 0.18f, h * 0.12f),
                size = Size(w * 0.34f, h * 0.18f),
            )
            val rimAlpha = (if (isLight) 0.24f else 0.18f) * pressDim
            scope.drawRoundRect(
                color = Color(0xFFFFD8A6).copy(alpha = rimAlpha),
                topLeft = Offset(w * 0.14f, h * 0.76f),
                size = Size(w * 0.72f, h * 0.12f),
                cornerRadius = CornerRadius(cornerPx * 0.5f, cornerPx * 0.5f),
            )
        } else {
            val inset = (minOf(w, h) * 0.08f).coerceAtLeast(1f)
            scope.drawRoundRect(
                color = Color.White.copy(alpha = (if (isLight) 0.42f else 0.24f) * pressDim),
                topLeft = Offset(inset, inset),
                size = Size((w - inset * 2f).coerceAtLeast(1f), (h - inset * 2f).coerceAtLeast(1f)),
                cornerRadius = CornerRadius((cornerPx - inset).coerceAtLeast(1f)),
                style = BOBA_ICE_STROKE,
            )
        }
        if (isPressed) {
            scope.drawRoundRect(
                color = Color.White.copy(alpha = 0.14f),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
            )
        }
    }

    private fun drawLemonOverlay(
        scope: DrawScope,
        keyOutput: String,
        rowIndex: Int,
        colIndex: Int,
        isPressed: Boolean,
        isLight: Boolean,
    ) {
        if (!isTypingOrNav(keyOutput, colIndex) && keyOutput != "SPACE") return
        val w = scope.size.width
        val h = scope.size.height
        val dim = if (isPressed) 0.5f else 1f
        val poreColor = Color(0xFFB38910).copy(alpha = (if (isLight) 0.22f else 0.28f) * dim)
        val dotRadius = (minOf(w, h) * 0.032f).coerceIn(0.8f, 1.8f)
        val seed = (rowIndex * 13 + maxOf(colIndex, 0) * 7) % 5
        if (keyOutput == "SPACE") {
            for (i in LEMON_SPACE_PORE_X.indices) {
                scope.drawCircle(
                    color = poreColor,
                    radius = dotRadius,
                    center = Offset(w * LEMON_SPACE_PORE_X[i], h * LEMON_SPACE_PORE_Y[i]),
                )
            }
        } else {
            scope.drawCircle(
                color = poreColor,
                radius = dotRadius,
                center = Offset(w * (0.24f + seed * 0.02f), h * 0.26f),
            )
            scope.drawCircle(
                color = poreColor,
                radius = dotRadius,
                center = Offset(w * 0.72f, h * 0.32f),
            )
            scope.drawCircle(
                color = poreColor,
                radius = dotRadius,
                center = Offset(w * 0.34f, h * 0.66f),
            )
            scope.drawCircle(
                color = poreColor,
                radius = dotRadius,
                center = Offset(w * (0.68f - seed * 0.02f), h * 0.62f),
            )
        }
    }

    private fun drawWoodGrainOverlay(
        scope: DrawScope,
        rowIndex: Int,
        colIndex: Int,
        keyOutput: String,
        isLight: Boolean,
    ) {
        val w = scope.size.width
        val h = scope.size.height
        val grainDark =
            if (isLight) {
                Color(0xFF7A552C).copy(alpha = 0.16f)
            } else {
                Color(0xFF281205).copy(alpha = 0.28f)
            }
        val grainHighlight =
            if (isLight) {
                Color(0xFFFFF8EC).copy(alpha = 0.24f)
            } else {
                Color(0xFFC58D59).copy(alpha = 0.16f)
            }
        val stroke = (minOf(w, h) * 0.025f).coerceIn(0.7f, 1.4f)
        val slot = effectiveSlot(keyOutput, rowIndex, colIndex)
        if (keyOutput == "SPACE") {
            scope.drawLine(
                color = grainDark,
                start = Offset(w * 0.08f, h * 0.32f),
                end = Offset(w * 0.92f, h * 0.36f),
                strokeWidth = stroke,
            )
            scope.drawLine(
                color = grainHighlight,
                start = Offset(w * 0.12f, h * 0.64f),
                end = Offset(w * 0.88f, h * 0.60f),
                strokeWidth = stroke,
            )
            return
        }
        val x1 = w * (0.24f + (slot % 3) * 0.06f)
        val x2 = w * (0.58f + ((slot + 1) % 3) * 0.05f)
        scope.drawLine(
            color = grainDark,
            start = Offset(x1, h * 0.12f),
            end = Offset(x1 + w * 0.04f, h * 0.82f),
            strokeWidth = stroke,
        )
        scope.drawLine(
            color = grainHighlight,
            start = Offset(x2, h * 0.14f),
            end = Offset(x2 - w * 0.03f, h * 0.80f),
            strokeWidth = stroke,
        )
    }

    private fun drawCloverOverlay(
        scope: DrawScope,
        keyOutput: String,
        rowIndex: Int,
        colIndex: Int,
        cornerPx: Float,
        isLight: Boolean,
    ) {
        val slot = cloverSlot(keyOutput, rowIndex, colIndex)
        if (slot < 0) return
        val tones = if (isLight) CLOVER_LIGHT_TONES else CLOVER_DARK_TONES
        val tone = tones[slot % tones.size]
        if (!tone.sunlit) return
        val w = scope.size.width
        val h = scope.size.height
        val glow =
            if (isLight) {
                Color.White.copy(alpha = 0.22f)
            } else {
                Color(0xFFD2F58A).copy(alpha = 0.16f)
            }
        scope.drawRoundRect(
            color = glow,
            topLeft = Offset(w * 0.08f, h * 0.08f),
            size = Size(w * 0.84f, h * 0.34f),
            cornerRadius = CornerRadius(cornerPx * 0.6f, cornerPx * 0.6f),
        )
    }

    private fun drawHorizontalSlats(
        scope: DrawScope,
        isLight: Boolean,
        warmOak: Boolean,
    ) {
        val w = scope.size.width
        val h = scope.size.height
        val slatShadow =
            when {
                isLight && warmOak -> Color(0xFF9F7E52).copy(alpha = 0.28f)
                isLight -> Color(0xFFB5A47D).copy(alpha = 0.28f)
                warmOak -> Color(0xFF1D0D04).copy(alpha = 0.55f)
                else -> Color(0xFF0A0502).copy(alpha = 0.65f)
            }
        val slatHighlight =
            when {
                isLight -> Color.White.copy(alpha = 0.35f)
                warmOak -> Color(0xFF8C5A32).copy(alpha = 0.28f)
                else -> Color(0xFF47331D).copy(alpha = 0.28f)
            }
        for (f in SLAT_FRACTIONS) {
            val y = h * f
            scope.drawLine(
                color = slatShadow,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = 2f,
            )
            scope.drawLine(
                color = slatHighlight,
                start = Offset(0f, y + 1.5f),
                end = Offset(w, y + 1.5f),
                strokeWidth = 1f,
            )
        }
    }

    private fun navSlotIndex(keyOutput: String): Int =
        when (keyOutput) {
            "NAV_LEFT" -> 0
            "NAV_DOWN" -> 1
            "NAV_UP" -> 2
            "NAV_RIGHT" -> 3
            else -> -1
        }

    private fun isTypingOrNav(
        keyOutput: String,
        colIndex: Int,
    ): Boolean = colIndex >= 0 || navSlotIndex(keyOutput) >= 0

    private fun effectiveSlot(
        keyOutput: String,
        rowIndex: Int,
        colIndex: Int,
    ): Int {
        val nav = navSlotIndex(keyOutput)
        val baseCol = if (nav >= 0) nav * 2 else maxOf(colIndex, 0)
        return rowIndex * 5 + baseCol
    }

    private fun woodSlot(
        keyOutput: String,
        rowIndex: Int,
        colIndex: Int,
    ): Int {
        val nav = navSlotIndex(keyOutput)
        if (colIndex < 0 && nav < 0) return -1
        val effectiveCol = if (nav >= 0) nav * 2 else colIndex
        return (rowIndex * 7 + effectiveCol * 3 + (effectiveCol / 2)) % WALNUT_DARK_FILLS.size
    }

    private fun cloverSlot(
        keyOutput: String,
        rowIndex: Int,
        colIndex: Int,
    ): Int {
        val nav = navSlotIndex(keyOutput)
        if (colIndex < 0 && nav < 0) return -1
        val effectiveCol = if (nav >= 0) nav * 2 else colIndex
        return (rowIndex * 5 + effectiveCol * 3 + 1) % CLOVER_DARK_TONES.size
    }
}
