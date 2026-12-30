// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.ime.KeyboardLayouts
import com.uncoalesced.stickykeys.keyboardcore.layout.HintPlacement
import com.uncoalesced.stickykeys.keyboardcore.layout.KeyDefinition
import com.uncoalesced.stickykeys.keyboardcore.layout.KeyGlyph
import com.uncoalesced.stickykeys.keyboardcore.layout.KeyboardLayoutConfig
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutStyleProfile
import com.uncoalesced.stickykeys.keyboardcore.layout.keyGlyph
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyCapStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyboardTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import kotlin.math.cos
import kotlin.math.sin

/**
 * Miniature tactile layout preview card that renders a [KeyboardLayoutConfig]'s real key rows,
 * spacers, bottom-row switches (`123`, `?123`, `!#1`), punctuation, and corner hints using the
 * user's active [KeyboardTheme].
 */
@Composable
fun MiniLayoutPreviewCard(
    layout: KeyboardLayoutConfig,
    theme: KeyboardTheme?,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    previewHeight: Dp = 64.dp,
    compact: Boolean = false,
    onDelete: (() -> Unit)? = null,
) {
    val haptics = LocalHapticsManager.current
    val indication = LocalIndication.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "layout-card-scale",
    )
    val borderColor by animateColorAsState(
        targetValue =
            if (isSelected) {
                StickyKeysTheme.colors.primary
            } else {
                StickyKeysTheme.colors.outline
            },
        label = "layout-card-border",
    )
    val isDefault = layout.id == LayoutManager.DEFAULT_LAYOUT_ID
    val isBuiltIn =
        layout.id in LayoutManager.BUILT_IN_PRESET_IDS || layout.id.startsWith("preset_")

    Surface(
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }.clip(StickyKeysTheme.shapes.medium)
                .clickable(
                    interactionSource = interactionSource,
                    indication = indication,
                    role = Role.Button,
                ) {
                    haptics?.performKeyPressHaptic()
                    onSelect()
                }.semantics {
                    contentDescription = "Layout ${layout.name}"
                    role = Role.RadioButton
                    stateDescription = if (isSelected) "Selected" else "Not selected"
                },
        shape = StickyKeysTheme.shapes.medium,
        color = StickyKeysTheme.colors.surface,
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(previewHeight),
            ) {
                MiniLayoutCanvas(
                    layout = layout,
                    theme = theme,
                    showHints =
                        layout.styleProfile.hintPlacement != HintPlacement.NONE,
                    compact = compact,
                    modifier = Modifier.fillMaxSize(),
                )
                if (isSelected) {
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(if (compact) 18.dp else 22.dp)
                                .clip(CircleShape)
                                .background(StickyKeysTheme.colors.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Active layout",
                            tint = StickyKeysTheme.colors.onPrimary,
                            modifier = Modifier.size(if (compact) 12.dp else 14.dp),
                        )
                    }
                }
            }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(if (compact) Modifier.height(30.dp) else Modifier)
                        .padding(
                            horizontal = if (compact) 8.dp else 12.dp,
                            vertical = if (compact) 0.dp else 8.dp,
                        ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = layout.name,
                            style =
                                if (compact) {
                                    MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 12.sp,
                                        lineHeight = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                } else {
                                    MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                },
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isDefault) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "DEFAULT",
                                fontFamily = FluxMono,
                                fontSize = if (compact) 8.sp else 9.sp,
                                lineHeight = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = StickyKeysTheme.colors.primary,
                                maxLines = 1,
                                modifier =
                                    Modifier
                                        .background(
                                            StickyKeysTheme.colors.primary.copy(alpha = 0.12f),
                                            RoundedCornerShape(4.dp),
                                        ).padding(
                                            horizontal = 4.dp,
                                            vertical = if (compact) 0.dp else 1.dp,
                                        ),
                            )
                        }
                    }
                    if (!compact && layout.description.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = layout.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onDelete != null && !isBuiltIn) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete ${layout.name}",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

private data class OemPreviewPalette(
    val bg: Color,
    val keyFill: Color,
    val modFill: Color,
    val shiftFill: Color,
    val delFill: Color,
    val spaceFill: Color,
    val enterFill: Color,
    val keyText: Color,
    val modText: Color,
    val enterText: Color,
    val lipColor: Color,
    val isLight: Boolean,
    val includeNumberRow: Boolean = false,
)

private fun previewPaletteFor(layoutId: String): OemPreviewPalette? =
    when (layoutId) {
        LayoutManager.ANDROID_PIXEL_LAYOUT_ID ->
            OemPreviewPalette(
                bg = Color(0xFFE8EDF4),
                keyFill = Color(0xFFFFFFFF),
                modFill = Color(0xFFCFD8E6),
                shiftFill = Color(0xFFCFD8E6),
                delFill = Color(0xFFCFD8E6),
                spaceFill = Color(0xFFFFFFFF),
                enterFill = Color(0xFFA8C7FA),
                keyText = Color(0xFF1F1F1F),
                modText = Color(0xFF1F2937),
                enterText = Color(0xFF062E6F),
                lipColor = Color(0xFFC5CDD8),
                isLight = true,
            )
        LayoutManager.SAMSUNG_LAYOUT_ID ->
            OemPreviewPalette(
                bg = Color(0xFF121212),
                keyFill = Color(0xFF2D2D2F),
                modFill = Color(0xFF1E1E20),
                shiftFill = Color(0xFF1E1E20),
                delFill = Color(0xFF1E1E20),
                spaceFill = Color(0xFF2D2D2F),
                enterFill = Color(0xFF1E1E20),
                keyText = Color(0xFFFFFFFF),
                modText = Color(0xFFE5E7EB),
                enterText = Color(0xFFE5E7EB),
                lipColor = Color(0xFF0A0A0A),
                isLight = false,
                includeNumberRow = true,
            )
        LayoutManager.OPPO_LAYOUT_ID ->
            OemPreviewPalette(
                bg = Color(0xFFF3F5F8),
                keyFill = Color(0xFFFFFFFF),
                modFill = Color.Transparent,
                shiftFill = Color.Transparent,
                delFill = Color.Transparent,
                spaceFill = Color(0xFFFFFFFF),
                enterFill = Color(0xFFAED4F7),
                keyText = Color(0xFF14171A),
                modText = Color(0xFF1F2937),
                enterText = Color(0xFF18344E),
                lipColor = Color(0xFFE0E4E8),
                isLight = true,
            )
        LayoutManager.APPLE_LAYOUT_ID ->
            OemPreviewPalette(
                bg = Color(0xFFD1D5DB),
                keyFill = Color(0xFFFFFFFF),
                modFill = Color(0xFFADB3BC),
                shiftFill = Color(0xFFADB3BC),
                delFill = Color(0xFFADB3BC),
                spaceFill = Color(0xFFFFFFFF),
                enterFill = Color(0xFFADB3BC),
                keyText = Color(0xFF111111),
                modText = Color(0xFF111111),
                enterText = Color(0xFF111111),
                lipColor = Color(0xFF8A8E96),
                isLight = true,
            )
        else -> null
    }

@Composable
private fun MiniLayoutCanvas(
    layout: KeyboardLayoutConfig,
    theme: KeyboardTheme?,
    showHints: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val fallbackBg = MaterialTheme.colorScheme.surfaceVariant
    val fallbackKey = MaterialTheme.colorScheme.surface
    val fallbackMod = MaterialTheme.colorScheme.secondaryContainer
    val fallbackEnter = StickyKeysTheme.colors.primary
    val fallbackText = MaterialTheme.colorScheme.onSurface
    val fallbackModText = MaterialTheme.colorScheme.onSecondaryContainer
    val fallbackEnterText = StickyKeysTheme.colors.onPrimary

    Spacer(
        modifier =
            modifier.drawWithCache {
                val w = size.width
                val h = size.height
                val profile = layout.styleProfile
                val oemPalette = previewPaletteFor(layout.id)
                val rows =
                    if (oemPalette?.includeNumberRow == true && layout.rows.size == 4) {
                        listOf(
                            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
                                .map { d -> KeyDefinition(id = "prev_$d", output = d) },
                        ) + layout.rows
                    } else {
                        layout.rows
                    }
                val rowCount = rows.size.coerceAtLeast(1)

                val bgColor = oemPalette?.bg ?: theme?.colors?.background ?: fallbackBg
                val bgGrad =
                    if (oemPalette == null) {
                        theme?.backgroundGradientColors.orEmpty()
                    } else {
                        emptyList()
                    }
                val bgBrush =
                    if (oemPalette == null && theme != null && bgGrad.size >= 2) {
                        val rad = Math.toRadians(theme.backgroundGradientAngle.toDouble())
                        val dx = cos(rad).toFloat() * w * 0.5f
                        val dy = sin(rad).toFloat() * h * 0.5f
                        val center = Offset(w * 0.5f, h * 0.5f)
                        Brush.linearGradient(
                            colors = bgGrad,
                            start = Offset(center.x - dx, center.y - dy),
                            end = Offset(center.x + dx, center.y + dy),
                        )
                    } else {
                        null
                    }

                val ks = if (oemPalette == null) theme?.keyStyle else null
                val rc = if (oemPalette == null) theme?.roleColors else null
                val keyFill =
                    oemPalette?.keyFill
                        ?: if (theme != null && ks != null) {
                            ks.resolveFill(theme.colors.surface)
                        } else {
                            fallbackKey
                        }
                val modFill =
                    oemPalette?.modFill
                        ?: if (theme != null && ks != null) {
                            ks.resolveFill(rc?.modifierBg ?: theme.colors.surfaceVariant)
                        } else {
                            fallbackMod
                        }
                val shiftFill =
                    oemPalette?.shiftFill
                        ?: if (theme != null && ks != null) {
                            ks.resolveFill(rc?.shiftBg ?: theme.colors.surfaceVariant)
                        } else {
                            fallbackMod
                        }
                val delFill =
                    oemPalette?.delFill
                        ?: if (theme != null && ks != null) {
                            ks.resolveFill(
                                rc?.backspaceBg ?: rc?.modifierBg ?: theme.colors.surfaceVariant,
                            )
                        } else {
                            fallbackMod
                        }
                val spaceFill =
                    oemPalette?.spaceFill
                        ?: if (theme != null && ks != null) {
                            ks.resolveFill(rc?.spacebarBg ?: theme.colors.surface)
                        } else {
                            fallbackKey
                        }
                val enterFill =
                    oemPalette?.enterFill
                        ?: rc?.enterBg
                        ?: theme?.colors?.primary
                        ?: fallbackEnter

                val keyText =
                    oemPalette?.keyText
                        ?: if (theme != null && ks != null) {
                            ks.resolveText(theme.colors.onSurface)
                        } else {
                            fallbackText
                        }
                val modText =
                    oemPalette?.modText
                        ?: if (theme != null && ks != null) {
                            ks.resolveText(rc?.modifierFg ?: theme.colors.onSurfaceVariant)
                        } else {
                            fallbackModText
                        }
                val shiftText =
                    oemPalette?.modText
                        ?: if (theme != null && ks != null) {
                            ks.resolveText(rc?.shiftFg ?: theme.colors.onSurfaceVariant)
                        } else {
                            fallbackModText
                        }
                val delText =
                    oemPalette?.modText
                        ?: if (theme != null && ks != null) {
                            ks.resolveText(rc?.backspaceFg ?: theme.colors.onSurfaceVariant)
                        } else {
                            fallbackModText
                        }
                val enterText =
                    oemPalette?.enterText
                        ?: if (theme != null && ks != null) {
                            ks.resolveText(rc?.enterFg ?: theme.colors.onPrimary)
                        } else {
                            fallbackEnterText
                        }

                val capStyle = ks?.capStyle ?: KeyCapStyle.ROUNDED
                val cornerOverride = profile.cornerRadiusOverrideDp
                val cornerPx =
                    when {
                        oemPalette != null && cornerOverride != null ->
                            (cornerOverride * 0.42f).coerceIn(1.5f, 5.5f).dp.toPx()
                        capStyle == KeyCapStyle.FLAT -> 2.dp.toPx()
                        capStyle == KeyCapStyle.GLASS_PILL -> 6.dp.toPx()
                        else ->
                            ((cornerOverride ?: ks?.cornerRadiusDp ?: 8f) * 0.42f)
                                .coerceIn(1.5f, 5.5f)
                                .dp
                                .toPx()
                    }
                val enterCornerPx =
                    profile.enterCornerRadiusDp
                        ?.let { (it * 0.42f).coerceIn(2f, 12f).dp.toPx() }
                        ?: cornerPx
                val radius = CornerRadius(cornerPx, cornerPx)
                val enterRadius = CornerRadius(enterCornerPx, enterCornerPx)
                val borderStroke = Stroke(width = 0.8.dp.toPx())
                val iconStroke =
                    Stroke(
                        width = (h * 0.015f).coerceIn(1f, 1.6f),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                val isLight = oemPalette?.isLight ?: theme?.isLight ?: true
                val lipFactor = if (isLight) 0.84f else 0.52f
                val borderColor =
                    ks?.resolveBorder(keyText)
                        ?: keyText.copy(alpha = if (isLight) 0.2f else 0.35f)
                val glassStrokeColor =
                    if (isLight) {
                        keyText.copy(alpha = 0.16f)
                    } else {
                        Color.White.copy(alpha = 0.25f)
                    }

                val padX = w * 0.032f
                val padY = h * 0.07f
                val baseGap = (w * 0.013f).coerceAtLeast(1.4f)
                val gapX = baseGap * profile.horizontalGapScale
                val gapY = baseGap * profile.verticalGapScale
                val usableW = (w - padX * 2f).coerceAtLeast(1f)
                val usableH = (h - padY * 2f).coerceAtLeast(1f)
                val rowH = (usableH - gapY * (rowCount - 1)) / rowCount
                val lip = (rowH * 0.14f).coerceAtLeast(1.2f)
                val thinLip = if (profile.bottomEdgeLip) 1.0.dp.toPx() else 0f

                val keySpecs =
                    buildList {
                        rows.forEachIndexed { rowIdx, row ->
                            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
                            if (totalWeight <= 0f) return@forEachIndexed
                            val totalGap = gapX * (row.size - 1).coerceAtLeast(0)
                            val availW = (usableW - totalGap).coerceAtLeast(1f)
                            val y = padY + rowIdx * (rowH + gapY)
                            var x = padX
                            row.forEach { keyDef ->
                                val kw = availW * (keyDef.weight / totalWeight)
                                if (keyDef.output != KeyboardLayouts.SPACER) {
                                    val (fill, fg) =
                                        when (keyDef.output) {
                                            "SHIFT" -> shiftFill to shiftText
                                            "DEL" -> delFill to delText
                                            "ENTER" -> enterFill to enterText
                                            "SPACE" -> spaceFill to keyText
                                            "SYMBOLS",
                                            "SYMBOLS_SHIFT",
                                            "ABC",
                                            "NUMPAD",
                                            "EMOJI",
                                            "STICKERS",
                                            "CLIPBOARD",
                                            "MIC",
                                            -> modFill to modText
                                            else -> keyFill to keyText
                                        }
                                    add(
                                        MiniLayoutKeySpec(
                                            key = keyDef,
                                            x = x,
                                            y = y,
                                            width = kw,
                                            height = rowH,
                                            fill = fill,
                                            textColor = fg,
                                            isBorderless =
                                                profile.borderlessSideModifiers &&
                                                    keyDef.output in
                                                    LayoutStyleProfile.BORDERLESS_SIDE_MODIFIERS,
                                        ),
                                    )
                                }
                                x += kw + gapX
                            }
                        }
                    }

                val letterTextSize = (rowH * 0.48f).coerceIn(5.5f, 15.5f)
                val specialTextSize = (rowH * 0.34f).coerceIn(5.0f, 11.0f)
                val spaceTextSize = (rowH * 0.30f).coerceIn(4.5f, 9.0f)
                val hintTextSize =
                    (rowH * if (compact) 0.21f else 0.25f).coerceIn(3.6f, 7.5f)
                val labelPaint =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textAlign = Paint.Align.CENTER
                        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    }
                val hintPaint =
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textAlign =
                            when (profile.hintPlacement) {
                                HintPlacement.TOP_START -> Paint.Align.LEFT
                                HintPlacement.TOP_CENTER -> Paint.Align.CENTER
                                HintPlacement.TOP_END, HintPlacement.NONE -> Paint.Align.RIGHT
                            }
                        textSize = hintTextSize
                        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                    }
                val shiftSize = (rowH * 0.24f).coerceAtLeast(2.5f)
                val shiftPath =
                    Path().apply {
                        moveTo(0f, -shiftSize)
                        lineTo(shiftSize, shiftSize * 0.05f)
                        lineTo(shiftSize * 0.42f, shiftSize * 0.05f)
                        lineTo(shiftSize * 0.42f, shiftSize * 0.9f)
                        lineTo(-shiftSize * 0.42f, shiftSize * 0.9f)
                        lineTo(-shiftSize * 0.42f, shiftSize * 0.05f)
                        lineTo(-shiftSize, shiftSize * 0.05f)
                        close()
                    }
                val delSize = (rowH * 0.22f).coerceAtLeast(2.5f)
                val delPath =
                    Path().apply {
                        moveTo(-delSize * 1.15f, 0f)
                        lineTo(-delSize * 0.35f, -delSize * 0.72f)
                        lineTo(delSize * 1.1f, -delSize * 0.72f)
                        lineTo(delSize * 1.1f, delSize * 0.72f)
                        lineTo(-delSize * 0.35f, delSize * 0.72f)
                        close()
                    }
                val enterSize = (rowH * 0.22f).coerceAtLeast(2.5f)
                val enterPath =
                    Path().apply {
                        moveTo(enterSize, -enterSize * 0.55f)
                        lineTo(enterSize, enterSize * 0.25f)
                        lineTo(-enterSize, enterSize * 0.25f)
                        moveTo(-enterSize * 0.45f, -enterSize * 0.3f)
                        lineTo(-enterSize, enterSize * 0.25f)
                        lineTo(-enterSize * 0.45f, enterSize * 0.8f)
                    }

                onDrawBehind {
                    if (bgBrush != null) {
                        drawRect(brush = bgBrush)
                    } else {
                        drawRect(color = bgColor)
                    }

                    val nativeCanvas = drawContext.canvas.nativeCanvas
                    for (spec in keySpecs) {
                        val x = spec.x
                        val y = spec.y
                        val kw = spec.width
                        val kh = spec.height
                        val fill = spec.fill
                        val keyRadius = if (spec.key.output == "ENTER") enterRadius else radius

                        if (!spec.isBorderless) {
                            when (capStyle) {
                                KeyCapStyle.BORDERLESS -> {
                                    if (spec.key.output == "SPACE" || spec.key.output == "ENTER") {
                                        drawRoundRect(
                                            color = fill.copy(alpha = 0.6f),
                                            topLeft = Offset(x, y),
                                            size = Size(kw, kh),
                                            cornerRadius = keyRadius,
                                        )
                                    }
                                }
                                KeyCapStyle.BEVEL_3D -> {
                                    drawRoundRect(
                                        color =
                                            Color(
                                                red = (fill.red * lipFactor).coerceIn(0f, 1f),
                                                green = (fill.green * lipFactor).coerceIn(0f, 1f),
                                                blue = (fill.blue * lipFactor).coerceIn(0f, 1f),
                                                alpha = fill.alpha,
                                            ),
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = keyRadius,
                                    )
                                    drawRoundRect(
                                        color = fill,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, (kh - lip).coerceAtLeast(1f)),
                                        cornerRadius = keyRadius,
                                    )
                                }
                                KeyCapStyle.NEON_OUTLINE -> {
                                    drawRoundRect(
                                        color = fill.copy(alpha = fill.alpha.coerceAtMost(0.7f)),
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = keyRadius,
                                    )
                                    drawRoundRect(
                                        color = borderColor,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = keyRadius,
                                        style = borderStroke,
                                    )
                                }
                                KeyCapStyle.GLASS_PILL -> {
                                    drawRoundRect(
                                        color =
                                            fill.copy(
                                                alpha =
                                                    fill.alpha.coerceAtMost(
                                                        if (isLight) 0.80f else 0.60f,
                                                    ),
                                            ),
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = keyRadius,
                                    )
                                    drawRoundRect(
                                        color = glassStrokeColor,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = keyRadius,
                                        style = borderStroke,
                                    )
                                }
                                KeyCapStyle.ROUNDED, KeyCapStyle.FLAT -> {
                                    if (thinLip > 0f) {
                                        val lipColor =
                                            oemPalette?.lipColor
                                                ?: Color(
                                                    red =
                                                        (fill.red * lipFactor)
                                                            .coerceIn(0f, 1f),
                                                    green =
                                                        (fill.green * lipFactor)
                                                            .coerceIn(0f, 1f),
                                                    blue =
                                                        (fill.blue * lipFactor)
                                                            .coerceIn(0f, 1f),
                                                    alpha = fill.alpha,
                                                )
                                        drawRoundRect(
                                            color = lipColor,
                                            topLeft = Offset(x, y + thinLip),
                                            size = Size(kw, (kh - thinLip).coerceAtLeast(1f)),
                                            cornerRadius = keyRadius,
                                        )
                                        drawRoundRect(
                                            color = fill,
                                            topLeft = Offset(x, y),
                                            size = Size(kw, (kh - thinLip).coerceAtLeast(1f)),
                                            cornerRadius = keyRadius,
                                        )
                                    } else {
                                        drawRoundRect(
                                            color = fill,
                                            topLeft = Offset(x, y),
                                            size = Size(kw, kh),
                                            cornerRadius = keyRadius,
                                        )
                                    }
                                }
                            }
                        }

                        val cx = x + kw * 0.5f
                        val lipOffset =
                            when {
                                capStyle == KeyCapStyle.BEVEL_3D -> lip * 0.4f
                                thinLip > 0f -> thinLip * 0.4f
                                else -> 0f
                            }
                        val cy = y + kh * 0.5f - lipOffset
                        when (spec.key.output) {
                            "SPACE" -> {
                                val spaceLabel = spec.key.displayLabel
                                if (profile.showSpacebarLabel && !spaceLabel.isNullOrBlank()) {
                                    labelPaint.color =
                                        spec.textColor.copy(alpha = 0.78f).toArgb()
                                    labelPaint.textSize = spaceTextSize
                                    val baseline =
                                        cy - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
                                    nativeCanvas.drawText(spaceLabel, cx, baseline, labelPaint)
                                } else {
                                    val barW = kw * 0.36f
                                    drawLine(
                                        color = spec.textColor.copy(alpha = 0.28f),
                                        start = Offset(cx - barW * 0.5f, cy),
                                        end = Offset(cx + barW * 0.5f, cy),
                                        strokeWidth = (kh * 0.08f).coerceIn(1f, 2f),
                                        cap = StrokeCap.Round,
                                    )
                                }
                            }
                            "SHIFT" -> {
                                translate(cx, cy) {
                                    drawPath(shiftPath, color = spec.textColor, style = iconStroke)
                                }
                            }
                            "DEL" -> {
                                translate(cx, cy) {
                                    drawPath(delPath, color = spec.textColor, style = iconStroke)
                                }
                            }
                            "ENTER" -> {
                                val enterLabel = spec.key.displayLabel
                                if (!enterLabel.isNullOrBlank()) {
                                    labelPaint.color = spec.textColor.toArgb()
                                    labelPaint.textSize = specialTextSize
                                    val baseline =
                                        cy - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
                                    nativeCanvas.drawText(enterLabel, cx, baseline, labelPaint)
                                } else {
                                    translate(cx, cy) {
                                        drawPath(
                                            enterPath,
                                            color = spec.textColor,
                                            style = iconStroke,
                                        )
                                    }
                                }
                            }
                            "EMOJI" -> {
                                val r = (kh * 0.24f).coerceAtLeast(2.5f)
                                drawCircle(
                                    color = spec.textColor,
                                    radius = r,
                                    center = Offset(cx, cy),
                                    style = iconStroke,
                                )
                                drawCircle(
                                    color = spec.textColor,
                                    radius = (r * 0.16f).coerceAtLeast(0.7f),
                                    center = Offset(cx - r * 0.35f, cy - r * 0.2f),
                                )
                                drawCircle(
                                    color = spec.textColor,
                                    radius = (r * 0.16f).coerceAtLeast(0.7f),
                                    center = Offset(cx + r * 0.35f, cy - r * 0.2f),
                                )
                                drawArc(
                                    color = spec.textColor,
                                    startAngle = 20f,
                                    sweepAngle = 140f,
                                    useCenter = false,
                                    topLeft = Offset(cx - r * 0.5f, cy - r * 0.3f),
                                    size = Size(r, r * 0.8f),
                                    style = iconStroke,
                                )
                            }
                            else -> {
                                val hasCenterHint =
                                    showHints &&
                                        spec.key.hint != null &&
                                        profile.hintPlacement == HintPlacement.TOP_CENTER
                                val glyph = keyGlyph(spec.key.output, spec.key.displayLabel)
                                val label =
                                    when (glyph) {
                                        is KeyGlyph.Label -> glyph.text
                                        is KeyGlyph.Icon -> ""
                                    }
                                if (label.isNotEmpty()) {
                                    val isMulti = label.length > 1
                                    labelPaint.color = spec.textColor.toArgb()
                                    labelPaint.textSize =
                                        if (isMulti) specialTextSize else letterTextSize
                                    val labelCenterY = if (hasCenterHint) cy + kh * 0.12f else cy
                                    val baseline =
                                        labelCenterY -
                                            (labelPaint.descent() + labelPaint.ascent()) * 0.5f
                                    nativeCanvas.drawText(label, cx, baseline, labelPaint)
                                }
                                if (showHints && spec.key.hint != null) {
                                    val hint = spec.key.hint!!
                                    if (hint.length <= 2) {
                                        hintPaint.color =
                                            spec.textColor.copy(alpha = 0.58f).toArgb()
                                        val hintX =
                                            when (profile.hintPlacement) {
                                                HintPlacement.TOP_START -> x + 1.8.dp.toPx()
                                                HintPlacement.TOP_CENTER -> cx
                                                HintPlacement.TOP_END, HintPlacement.NONE ->
                                                    x + kw - 1.8.dp.toPx()
                                            }
                                        nativeCanvas.drawText(
                                            hint,
                                            hintX,
                                            y + hintTextSize + 0.8.dp.toPx(),
                                            hintPaint,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
    )
}

private data class MiniLayoutKeySpec(
    val key: KeyDefinition,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val fill: Color,
    val textColor: Color,
    val isBorderless: Boolean = false,
)
