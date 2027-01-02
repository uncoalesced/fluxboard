// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch1Decorations
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch2Decorations
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch3Decorations
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch4Decorations
import com.uncoalesced.stickykeys.keyboardcore.theme.decorations.Batch5Decorations
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.sin

/** Tiny geometric marks drawn in the top-start corner of a special key by Ceramic Mechanical. */
enum class CeramicPip { STAR, DIAMOND, DOT, HEART, SQUARE }

interface ThemeDecorationProvider {
    fun supports(decorationId: String): Boolean

    fun keyFill(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        isLight: Boolean = false,
    ): Color? = null

    fun keyText(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        isLight: Boolean = false,
    ): Color? = null

    fun keyBorder(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        isLight: Boolean = false,
    ): Color? = null

    fun keyHaze(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        isLight: Boolean = false,
    ): Color? = null

    fun keyGradientBrush(
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        size: Size,
        isLight: Boolean = false,
    ): Brush? = null

    fun drawKeyOverlay(
        scope: DrawScope,
        decorationId: String,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int,
        colCount: Int,
        cornerPx: Float,
        isPressed: Boolean,
        isLight: Boolean = false,
    ) = Unit

    fun drawPanelBackground(
        scope: DrawScope,
        decorationId: String,
        isLight: Boolean,
    ) = Unit
}

/**
 * Per-key colour rules and shapes for presets that carry a `decorationId`.
 *
 * Pure and allocation-light so the live keyboard and the theme gallery's miniature preview
 * share one source of truth: a preset card must show the same columns, rows and marks that
 * the real board draws. Nothing here touches Compose state.
 *
 * The slot arguments describe where a key sits in the grid it was drawn in:
 *  - `rowIndex` / `rowCount`: the row, counted from the top of the grid (the digit row, when
 *    shown, is row 0).
 *  - `colIndex` / `colCount`: the key's position among the *typing* keys of its row, or a
 *    `colCount` of 0 when the key has no such position. Wide keys never take part.
 */
object ThemeDecorations {
    const val PASTEL_MACARON = "pastel_macaron"
    const val CERAMIC_MECHANICAL = "ceramic_mechanical"
    const val SLATE_OMBRE = "slate_ombre"
    const val BLUSH_PORCELAIN = "blush_porcelain"
    const val SMOKED_GLASS = "smoked_glass"

    private const val ENTER_OUTPUT = "ENTER"
    private const val STAR_POINTS = 5
    private const val HEART_GRID = 24f

    private val LAVENDER = Color(0xFFEADAF4)
    private val SKY = Color(0xFFCCE6F4)
    private val MINT = Color(0xFFDCEBC9)
    private val PEACH = Color(0xFFFBD5A3)
    private val BLUSH = Color(0xFFFBC5C9)
    private val BUTTER = Color(0xFFF4F1B8)

    private val PASTEL_TEN =
        listOf(LAVENDER, SKY, MINT, PEACH, BLUSH, BLUSH, PEACH, MINT, SKY, LAVENDER)
    private val PASTEL_NINE =
        listOf(LAVENDER, SKY, MINT, PEACH, BLUSH, PEACH, MINT, SKY, LAVENDER)
    private val PASTEL_SEVEN = listOf(LAVENDER, SKY, MINT, BUTTER, MINT, SKY, LAVENDER)
    private val PASTEL_CYCLE = listOf(LAVENDER, SKY, MINT, PEACH, BLUSH)

    /** Diagonal cloud sheen laid over a Smoked Glass key, top-start to bottom-end. */
    val SMOKED_SHEEN_COLORS =
        listOf(
            Color.White.copy(alpha = 0.18f),
            Color.White.copy(alpha = 0.02f),
            Color(0xFFD8DEE8).copy(alpha = 0.08f),
        )

    /** The dark hairline inset inside a Smoked Glass key's silver border. */
    val SMOKED_INNER_RIM = Color.Black.copy(alpha = 0.45f)

    /** Blush Porcelain's dish: near white at the centre, blushing toward the rim. */
    val BLUSH_DISH_COLORS =
        listOf(
            Color.White.copy(alpha = 0.90f),
            Color(0xFFF6EBF0).copy(alpha = 0.75f),
        )

    private val SLATE_FROST = Color(0xFFF4F6F8)
    private val SLATE_SILVER = Color(0xFFC8CDD3)
    private val SLATE_DEEP = Color(0xFF454C57)
    private val SLATE_LIGHT_TEXT = Color(0xFFF4F6F9)

    /** The bottom two rows of the grid form the dark band; the row above is silver. */
    private const val SLATE_DARK_ROWS = 2

    private val batchProviders: List<ThemeDecorationProvider> =
        listOf(
            Batch1Decorations,
            Batch2Decorations,
            Batch3Decorations,
            Batch4Decorations,
            Batch5Decorations,
        )

    private val providerCache = ConcurrentHashMap<String, ThemeDecorationProvider>()
    private val unsupportedIds = ConcurrentHashMap.newKeySet<String>()

    private fun providerFor(decorationId: String?): ThemeDecorationProvider? {
        if (decorationId == null || decorationId in unsupportedIds) return null
        providerCache[decorationId]?.let { return it }
        val found = batchProviders.firstOrNull { it.supports(decorationId) }
        if (found != null) {
            providerCache[decorationId] = found
        } else {
            unsupportedIds.add(decorationId)
        }
        return found
    }

    /** Keycap fill a decoration wants for this key, or null to leave the theme's colour alone. */
    fun keyFill(
        decorationId: String?,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int = -1,
        colCount: Int = 0,
        isLight: Boolean = false,
    ): Color? =
        when (decorationId) {
            PASTEL_MACARON -> pastelFill(colIndex, colCount)
            SLATE_OMBRE -> slateFill(keyOutput, rowIndex, rowCount)
            null -> null
            else ->
                providerFor(decorationId)?.keyFill(
                    decorationId = decorationId,
                    keyOutput = keyOutput,
                    rowIndex = rowIndex,
                    rowCount = rowCount,
                    colIndex = colIndex,
                    colCount = colCount,
                    isLight = isLight,
                )
        }

    /** Legend colour a decoration wants for this key, or null to leave the theme's alone. */
    fun keyText(
        decorationId: String?,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int = -1,
        colCount: Int = 0,
        isLight: Boolean = false,
    ): Color? =
        when (decorationId) {
            SLATE_OMBRE ->
                if (isSlateDark(keyOutput, rowIndex, rowCount)) SLATE_LIGHT_TEXT else null
            null -> null
            else ->
                providerFor(decorationId)?.keyText(
                    decorationId = decorationId,
                    keyOutput = keyOutput,
                    rowIndex = rowIndex,
                    rowCount = rowCount,
                    colIndex = colIndex,
                    colCount = colCount,
                    isLight = isLight,
                )
        }

    fun keyBorder(
        decorationId: String?,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int = -1,
        colCount: Int = 0,
        isLight: Boolean = false,
    ): Color? {
        val id = decorationId ?: return null
        return providerFor(id)?.keyBorder(
            decorationId = id,
            keyOutput = keyOutput,
            rowIndex = rowIndex,
            rowCount = rowCount,
            colIndex = colIndex,
            colCount = colCount,
            isLight = isLight,
        )
    }

    fun keyHaze(
        decorationId: String?,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int = -1,
        colCount: Int = 0,
        isLight: Boolean = false,
    ): Color? {
        val id = decorationId ?: return null
        return providerFor(id)?.keyHaze(
            decorationId = id,
            keyOutput = keyOutput,
            rowIndex = rowIndex,
            rowCount = rowCount,
            colIndex = colIndex,
            colCount = colCount,
            isLight = isLight,
        )
    }

    fun keyGradientBrush(
        decorationId: String?,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int = -1,
        colCount: Int = 0,
        size: Size,
        isLight: Boolean = false,
    ): Brush? {
        val id = decorationId ?: return null
        return providerFor(id)?.keyGradientBrush(
            decorationId = id,
            keyOutput = keyOutput,
            rowIndex = rowIndex,
            rowCount = rowCount,
            colIndex = colIndex,
            colCount = colCount,
            size = size,
            isLight = isLight,
        )
    }

    fun drawKeyOverlay(
        scope: DrawScope,
        decorationId: String?,
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
        colIndex: Int = -1,
        colCount: Int = 0,
        cornerPx: Float = 0f,
        isPressed: Boolean = false,
        isLight: Boolean = false,
    ) {
        val id = decorationId ?: return
        providerFor(id)?.drawKeyOverlay(
            scope = scope,
            decorationId = id,
            keyOutput = keyOutput,
            rowIndex = rowIndex,
            rowCount = rowCount,
            colIndex = colIndex,
            colCount = colCount,
            cornerPx = cornerPx,
            isPressed = isPressed,
            isLight = isLight,
        )
    }

    fun drawPanelBackground(
        scope: DrawScope,
        decorationId: String?,
        isLight: Boolean = false,
    ) {
        val id = decorationId ?: return
        providerFor(id)?.drawPanelBackground(
            scope = scope,
            decorationId = id,
            isLight = isLight,
        )
    }

    /** The pip a Ceramic Mechanical special key carries, or null for every other key. */
    fun ceramicPipFor(keyOutput: String): CeramicPip? =
        when (keyOutput) {
            "SHIFT" -> CeramicPip.STAR
            "DEL" -> CeramicPip.DIAMOND
            ENTER_OUTPUT -> CeramicPip.DOT
            "SPACE" -> CeramicPip.HEART
            "SYMBOLS", "SYM" -> CeramicPip.SQUARE
            else -> null
        }

    /** The outline of [pip] inside a square of side [size], with its origin at (0, 0). */
    fun ceramicPipPath(
        pip: CeramicPip,
        size: Float,
    ): Path {
        val path = Path()
        val half = size * 0.5f
        when (pip) {
            CeramicPip.DOT ->
                path.addOval(Rect(size * 0.15f, size * 0.15f, size * 0.85f, size * 0.85f))
            CeramicPip.SQUARE ->
                path.addRect(Rect(size * 0.12f, size * 0.12f, size * 0.88f, size * 0.88f))
            CeramicPip.DIAMOND -> {
                path.moveTo(half, 0f)
                path.lineTo(size, half)
                path.lineTo(half, size)
                path.lineTo(0f, half)
                path.close()
            }
            CeramicPip.STAR -> {
                val outer = half
                val inner = half * 0.42f
                for (i in 0 until STAR_POINTS * 2) {
                    val radius = if (i % 2 == 0) outer else inner
                    val angle = Math.PI * i / STAR_POINTS - Math.PI / 2.0
                    val x = half + radius * cos(angle).toFloat()
                    val y = half + radius * sin(angle).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
            }
            CeramicPip.HEART -> {
                // The outline of a 24 x 24 heart, scaled into the square.
                val k = size / HEART_GRID
                path.moveTo(12f * k, 21.35f * k)
                path.lineTo(10.55f * k, 20.03f * k)
                path.cubicTo(5.4f * k, 15.36f * k, 2f * k, 12.28f * k, 2f * k, 8.5f * k)
                path.cubicTo(2f * k, 5.42f * k, 4.42f * k, 3f * k, 7.5f * k, 3f * k)
                path.cubicTo(9.24f * k, 3f * k, 10.91f * k, 3.81f * k, 12f * k, 5.09f * k)
                path.cubicTo(13.09f * k, 3.81f * k, 14.76f * k, 3f * k, 16.5f * k, 3f * k)
                path.cubicTo(19.58f * k, 3f * k, 22f * k, 5.42f * k, 22f * k, 8.5f * k)
                path.cubicTo(22f * k, 12.28f * k, 18.6f * k, 15.36f * k, 13.45f * k, 20.04f * k)
                path.lineTo(12f * k, 21.35f * k)
                path.close()
            }
        }
        return path
    }

    private fun pastelFill(
        colIndex: Int,
        colCount: Int,
    ): Color? {
        if (colCount <= 0 || colIndex < 0 || colIndex >= colCount) return null
        val palette =
            when (colCount) {
                10 -> PASTEL_TEN
                9 -> PASTEL_NINE
                7 -> PASTEL_SEVEN
                else -> null
            }
        if (palette != null) return palette[colIndex]
        // Any other row length mirrors the same five colours outward from the centre.
        val distance = minOf(colIndex, colCount - 1 - colIndex)
        return PASTEL_CYCLE[distance % PASTEL_CYCLE.size]
    }

    private fun slateFill(
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
    ): Color? {
        if (rowCount <= 0 || keyOutput == ENTER_OUTPUT) return null
        val fromBottom = rowCount - 1 - rowIndex
        return when {
            fromBottom == SLATE_DARK_ROWS -> SLATE_SILVER
            fromBottom < SLATE_DARK_ROWS -> SLATE_DEEP
            else -> SLATE_FROST
        }
    }

    private fun isSlateDark(
        keyOutput: String,
        rowIndex: Int,
        rowCount: Int,
    ): Boolean =
        rowCount > 0 &&
            keyOutput != ENTER_OUTPUT &&
            rowCount - 1 - rowIndex < SLATE_DARK_ROWS
}
