// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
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
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyCapStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyboardTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorations
import kotlin.math.cos
import kotlin.math.sin

/**
 * Miniature tactile keyboard card that renders a [KeyboardTheme]'s true visual identity:
 * background solid/gradient, keycap geometry (`BEVEL_3D`, `NEON_OUTLINE`, `GLASS_PILL`,
 * `BORDERLESS`, `FLAT`, `ROUNDED`), modifier/shift/spacebar/enter accents, active checkmark,
 * and subtle spring press animation + 1:1 haptic feedback.
 */
@Composable
fun MiniKeyboardPreviewCard(
    theme: KeyboardTheme,
    isSelected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    previewHeight: Dp = 74.dp,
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
        label = "card-scale",
    )
    val borderColor by animateColorAsState(
        targetValue =
            if (isSelected) {
                StickyKeysTheme.colors.primary
            } else {
                StickyKeysTheme.colors.outline
            },
        label = "card-border",
    )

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
                    contentDescription = "Theme ${theme.name}"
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
                MiniKeyboardCanvas(
                    theme = theme,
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
                            contentDescription = "Active theme",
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
                        .padding(
                            horizontal = if (compact) 6.dp else 12.dp,
                            vertical = if (compact) 6.dp else 8.dp,
                        ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = theme.name,
                        style =
                            if (compact) {
                                MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            } else {
                                MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                )
                            },
                        color = MaterialTheme.colorScheme.onSurface,
                        minLines = if (compact) 2 else 1,
                        maxLines = if (compact) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!compact) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text =
                                "${theme.category.uppercase()} | " +
                                    theme.keyStyle.capStyle.displayLabel(),
                            fontFamily = FluxMono,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onDelete != null && !theme.id.startsWith("preset_")) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete ${theme.name}",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MiniKeyboardCanvas(
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
) {
    // Cache gradients, strokes, and paths per (theme, size) so 120 Hz gallery scrolling avoids
    // reallocating ~30 objects per card per frame.
    Spacer(
        modifier =
            modifier.drawWithCache {
                val w = size.width
                val h = size.height
                val grad = theme.backgroundGradientColors
                val bgBrush =
                    if (grad.size >= 2) {
                        val rad = Math.toRadians(theme.backgroundGradientAngle.toDouble())
                        val dx = cos(rad).toFloat() * w * 0.5f
                        val dy = sin(rad).toFloat() * h * 0.5f
                        val center = Offset(w * 0.5f, h * 0.5f)
                        Brush.linearGradient(
                            colors = grad,
                            start = Offset(center.x - dx, center.y - dy),
                            end = Offset(center.x + dx, center.y + dy),
                        )
                    } else {
                        null
                    }
                val ks = theme.keyStyle
                val rc = theme.roleColors
                val toolbarColor = (rc.toolbarSurface ?: theme.colors.surface).copy(alpha = 0.92f)
                val toolbarAccent = rc.toolbarAccent ?: theme.colors.primary
                val stripH = h * 0.16f
                val keyFill = ks.resolveFill(theme.colors.surface)
                val modFill = ks.resolveFill(rc.modifierBg ?: theme.colors.surfaceVariant)
                val shiftFill = ks.resolveFill(rc.shiftBg ?: theme.colors.surfaceVariant)
                val delFill =
                    ks.resolveFill(
                        rc.backspaceBg ?: rc.modifierBg ?: theme.colors.surfaceVariant,
                    )
                val enterFill = rc.enterBg ?: theme.colors.primary
                val spaceFill = ks.resolveFill(rc.spacebarBg ?: theme.colors.surfaceVariant)
                val glyphColor = ks.resolveText(theme.colors.onSurface)
                val modTextColor = ks.resolveText(rc.modifierFg ?: theme.colors.onSurfaceVariant)
                val shiftTextColor = ks.resolveText(rc.shiftFg ?: theme.colors.onSurfaceVariant)
                val delTextColor = ks.resolveText(rc.backspaceFg ?: theme.colors.onSurfaceVariant)
                val spaceTextColor = ks.resolveText(rc.spacebarFg ?: theme.colors.onSurfaceVariant)
                val enterTextColor = ks.resolveText(rc.enterFg ?: theme.colors.onSurfaceVariant)
                val hazeFallbackColor =
                    if (theme.isLight) {
                        Color(
                            red = (theme.colors.onBackground.red * 0.65f).coerceIn(0f, 1f),
                            green = (theme.colors.onBackground.green * 0.65f).coerceIn(0f, 1f),
                            blue = (theme.colors.onBackground.blue * 0.65f).coerceIn(0f, 1f),
                            alpha = 1f,
                        )
                    } else {
                        keyFill
                    }
                val baseHaze = ks.resolveHaze(hazeFallbackColor)
                val cornerPx =
                    when (ks.capStyle) {
                        KeyCapStyle.FLAT -> 2.dp.toPx()
                        KeyCapStyle.GLASS_PILL -> 6.dp.toPx()
                        else -> (ks.cornerRadiusDp * 0.42f).coerceIn(1.5f, 6f).dp.toPx()
                    }
                val radius = CornerRadius(cornerPx, cornerPx)
                val decorationId = theme.decorationId
                val smoked = decorationId == ThemeDecorations.SMOKED_GLASS
                val blush = decorationId == ThemeDecorations.BLUSH_PORCELAIN
                val rowCount = 4
                val borderlessStroke = 1.5.dp.toPx()
                val neonStroke = Stroke(width = 1.dp.toPx())
                val glassStroke = Stroke(width = 0.75.dp.toPx())
                val innerRimStroke = Stroke(width = 0.5.dp.toPx())
                val roundedBorderStroke = Stroke(width = 0.6.dp.toPx())
                val smokedInset = 1.dp.toPx()
                val smokedInnerRadius = CornerRadius((cornerPx - smokedInset).coerceAtLeast(0f))
                val glassAlphaCap = if (theme.isLight) 0.80f else 0.60f
                val glassStrokeColor =
                    if (theme.isLight) {
                        glyphColor.copy(alpha = 0.16f)
                    } else {
                        Color.White.copy(alpha = 0.25f)
                    }
                val padX = w * 0.05f
                val gap = (w * 0.018f).coerceAtLeast(1.5f)
                val rowTop0 = stripH + h * 0.06f
                val usableH = h - rowTop0 - h * 0.06f
                val rowH = (usableH - gap * 3f) / 4f
                val r1Chars = "qwertyuiop"
                val r1Cols = r1Chars.length
                val r1W = ((w - padX * 2f) - gap * (r1Cols - 1)) / r1Cols
                val r2Top = rowTop0 + rowH + gap
                val r2Chars = "asdfghjkl"
                val r2Cols = r2Chars.length
                val r2Inset = padX + r1W * 0.5f
                val r2W = ((w - r2Inset * 2f) - gap * (r2Cols - 1)) / r2Cols
                val r3Top = r2Top + rowH + gap
                val r3Chars = "zxcvbnm"
                val totalW = w - padX * 2f
                val unit3 = (totalW - gap * 8f) / 10f
                val delX = padX + unit3 * 1.5f + gap + (unit3 + gap) * 7
                val r4Top = r3Top + rowH + gap
                val symW = totalW * 0.2f
                val entW = totalW * 0.22f
                val spcW = totalW - symW - entW - gap * 2f
                val spaceGradBrush =
                    rc.spacebarGradientEnd?.let { endColor ->
                        val base =
                            ThemeDecorations
                                .keyFill(
                                    decorationId = decorationId,
                                    keyOutput = "SPACE",
                                    rowIndex = 3,
                                    rowCount = rowCount,
                                    colIndex = -1,
                                    colCount = 0,
                                    isLight = theme.isLight,
                                )?.let { ks.resolveFill(it) } ?: spaceFill
                        Brush.horizontalGradient(listOf(base, endColor))
                    }
                val zapOrbR = (rowH * 0.30f).coerceAtLeast(2.2f)
                val zapSpcCenterX = padX + symW + gap + spcW * 0.5f
                val zapSpcCenterY = r4Top + rowH * 0.5f
                val zapBoltPath =
                    if (decorationId == "zap_cannon") {
                        val bx = zapSpcCenterX + zapOrbR * 0.8f
                        val bh = zapOrbR * 1.9f
                        val bw = zapOrbR * 1.3f
                        val by = zapSpcCenterY - bh * 0.5f
                        Path().apply {
                            moveTo(bx + bw * 0.62f, by)
                            lineTo(bx + bw * 0.14f, by + bh * 0.54f)
                            lineTo(bx + bw * 0.52f, by + bh * 0.54f)
                            lineTo(bx + bw * 0.34f, by + bh)
                            lineTo(bx + bw * 0.88f, by + bh * 0.42f)
                            lineTo(bx + bw * 0.50f, by + bh * 0.42f)
                            close()
                        }
                    } else {
                        null
                    }
                val ceramicPipSize = (rowH * 0.26f).coerceAtLeast(3f)
                val ceramicPipInset = (rowH * 0.18f).coerceAtLeast(1.5f)
                val ceramicPipColor = theme.colors.onSurfaceVariant.copy(alpha = 0.55f)
                val ceramicPips =
                    if (decorationId == ThemeDecorations.CERAMIC_MECHANICAL) {
                        listOf(
                            Triple("SHIFT", padX, r3Top),
                            Triple("DEL", delX, r3Top),
                            Triple("SYMBOLS", padX, r4Top),
                            Triple("SPACE", padX + symW + gap, r4Top),
                            Triple("ENTER", padX + symW + gap * 2f + spcW, r4Top),
                        ).mapNotNull { (output, x, y) ->
                            val pip =
                                ThemeDecorations.ceramicPipFor(output) ?: return@mapNotNull null
                            Triple(ThemeDecorations.ceramicPipPath(pip, ceramicPipSize), x, y)
                        }
                    } else {
                        emptyList()
                    }
                val lip = (rowH * 0.16f).coerceAtLeast(1.5f)
                val lipFactor = if (theme.isLight) 0.85f else 0.52f
                val orbStroke = Stroke(width = 0.7f)

                fun buildMiniKey(
                    output: String,
                    row: Int,
                    col: Int,
                    cols: Int,
                    x: Float,
                    y: Float,
                    kw: Float,
                    kh: Float,
                    baseFill: Color,
                    baseText: Color,
                    explicitGradBrush: Brush? = null,
                    opaque: Boolean = false,
                ): MiniKeySpec {
                    val resolvedFill =
                        ThemeDecorations
                            .keyFill(
                                decorationId = decorationId,
                                keyOutput = output,
                                rowIndex = row,
                                rowCount = rowCount,
                                colIndex = col,
                                colCount = cols,
                                isLight = theme.isLight,
                            )?.let { ks.resolveFill(it) } ?: baseFill
                    val resolvedText =
                        ThemeDecorations
                            .keyText(
                                decorationId = decorationId,
                                keyOutput = output,
                                rowIndex = row,
                                rowCount = rowCount,
                                colIndex = col,
                                colCount = cols,
                                isLight = theme.isLight,
                            )?.let { ks.resolveText(it) } ?: baseText
                    val decoratedBorder =
                        if (decorationId != null && ks.borderColor == null) {
                            ThemeDecorations
                                .keyBorder(
                                    decorationId = decorationId,
                                    keyOutput = output,
                                    rowIndex = row,
                                    rowCount = rowCount,
                                    colIndex = col,
                                    colCount = cols,
                                    isLight = theme.isLight,
                                )?.let { ks.resolveBorder(it) }
                        } else {
                            null
                        }
                    val resolvedBorder = decoratedBorder ?: ks.resolveBorder(resolvedText)
                    val decoratedHaze =
                        if (decorationId != null && ks.hazeColor == null) {
                            ThemeDecorations
                                .keyHaze(
                                    decorationId = decorationId,
                                    keyOutput = output,
                                    rowIndex = row,
                                    rowCount = rowCount,
                                    colIndex = col,
                                    colCount = cols,
                                    isLight = theme.isLight,
                                )?.let { ks.resolveHaze(it) }
                        } else {
                            null
                        }
                    val resolvedHaze = decoratedHaze ?: baseHaze
                    val resolvedGradBrush =
                        explicitGradBrush
                            ?: if (decorationId != null && ks.fillColor == null) {
                                ThemeDecorations.keyGradientBrush(
                                    decorationId = decorationId,
                                    keyOutput = output,
                                    rowIndex = row,
                                    rowCount = rowCount,
                                    colIndex = col,
                                    colCount = cols,
                                    size = Size(kw, kh),
                                    isLight = theme.isLight,
                                )
                            } else {
                                null
                            }
                    val smokedSheenBrush =
                        if (smoked) {
                            Brush.linearGradient(
                                colors = ThemeDecorations.SMOKED_SHEEN_COLORS,
                                start = Offset(x, y),
                                end = Offset(x + kw, y + kh),
                            )
                        } else {
                            null
                        }
                    val blushDishBrush =
                        if (blush) {
                            Brush.radialGradient(
                                colors = ThemeDecorations.BLUSH_DISH_COLORS,
                                center = Offset(x + kw * 0.5f, y + kh * 0.5f),
                                radius = (maxOf(kw, kh) * 0.62f).coerceAtLeast(1f),
                            )
                        } else {
                            null
                        }
                    return MiniKeySpec(
                        output = output,
                        row = row,
                        col = col,
                        colCount = cols,
                        x = x,
                        y = y,
                        width = kw,
                        height = kh,
                        fill = resolvedFill,
                        border = resolvedBorder,
                        haze = resolvedHaze,
                        gradBrush = resolvedGradBrush,
                        smokedSheenBrush = smokedSheenBrush,
                        blushDishBrush = blushDishBrush,
                        opaque = opaque,
                    )
                }

                val miniKeys =
                    buildList {
                        for (i in 0 until r1Cols) {
                            add(
                                buildMiniKey(
                                    output = r1Chars[i].toString(),
                                    row = 0,
                                    col = i,
                                    cols = r1Cols,
                                    x = padX + i * (r1W + gap),
                                    y = rowTop0,
                                    kw = r1W,
                                    kh = rowH,
                                    baseFill = keyFill,
                                    baseText = glyphColor,
                                ),
                            )
                        }
                        for (i in 0 until r2Cols) {
                            add(
                                buildMiniKey(
                                    output = r2Chars[i].toString(),
                                    row = 1,
                                    col = i,
                                    cols = r2Cols,
                                    x = r2Inset + i * (r2W + gap),
                                    y = r2Top,
                                    kw = r2W,
                                    kh = rowH,
                                    baseFill = keyFill,
                                    baseText = glyphColor,
                                ),
                            )
                        }
                        var x3 = padX
                        add(
                            buildMiniKey(
                                output = "SHIFT",
                                row = 2,
                                col = -1,
                                cols = 0,
                                x = x3,
                                y = r3Top,
                                kw = unit3 * 1.5f,
                                kh = rowH,
                                baseFill = shiftFill,
                                baseText = shiftTextColor,
                            ),
                        )
                        x3 += unit3 * 1.5f + gap
                        for (i in r3Chars.indices) {
                            add(
                                buildMiniKey(
                                    output = r3Chars[i].toString(),
                                    row = 2,
                                    col = i,
                                    cols = r3Chars.length,
                                    x = x3,
                                    y = r3Top,
                                    kw = unit3,
                                    kh = rowH,
                                    baseFill = keyFill,
                                    baseText = glyphColor,
                                ),
                            )
                            x3 += unit3 + gap
                        }
                        add(
                            buildMiniKey(
                                output = "DEL",
                                row = 2,
                                col = -1,
                                cols = 0,
                                x = delX,
                                y = r3Top,
                                kw = unit3 * 1.5f,
                                kh = rowH,
                                baseFill = delFill,
                                baseText = delTextColor,
                            ),
                        )
                        add(
                            buildMiniKey(
                                output = "SYMBOLS",
                                row = 3,
                                col = -1,
                                cols = 0,
                                x = padX,
                                y = r4Top,
                                kw = symW,
                                kh = rowH,
                                baseFill = modFill,
                                baseText = modTextColor,
                            ),
                        )
                        add(
                            buildMiniKey(
                                output = "SPACE",
                                row = 3,
                                col = -1,
                                cols = 0,
                                x = padX + symW + gap,
                                y = r4Top,
                                kw = spcW,
                                kh = rowH,
                                baseFill = spaceFill,
                                baseText = spaceTextColor,
                                explicitGradBrush = spaceGradBrush,
                            ),
                        )
                        add(
                            buildMiniKey(
                                output = "ENTER",
                                row = 3,
                                col = -1,
                                cols = 0,
                                x = padX + symW + gap * 2f + spcW,
                                y = r4Top,
                                kw = entW,
                                kh = rowH,
                                baseFill = enterFill,
                                baseText = enterTextColor,
                                opaque = smoked,
                            ),
                        )
                    }

                onDrawBehind {
                    if (bgBrush != null) {
                        drawRect(brush = bgBrush)
                    } else {
                        drawRect(color = theme.colors.background)
                    }
                    ThemeDecorations.drawPanelBackground(this, decorationId, theme.isLight)
                    drawRect(color = toolbarColor, size = Size(w, stripH))
                    drawCircle(
                        color = toolbarAccent,
                        radius = stripH * 0.28f,
                        center = Offset(w * 0.5f, stripH * 0.5f),
                    )

                    fun drawMiniKey(key: MiniKeySpec) {
                        val x = key.x
                        val y = key.y
                        val kw = key.width
                        val kh = key.height
                        val color = key.fill
                        val gradBrush = key.gradBrush
                        val keyBorder = key.border
                        val keyHaze = key.haze
                        when (ks.capStyle) {
                            KeyCapStyle.BORDERLESS -> {
                                drawLine(
                                    color = color.copy(alpha = 0.4f),
                                    start = Offset(x + kw * 0.25f, y + kh * 0.5f),
                                    end = Offset(x + kw * 0.75f, y + kh * 0.5f),
                                    strokeWidth = borderlessStroke,
                                )
                            }
                            KeyCapStyle.BEVEL_3D -> {
                                drawRoundRect(
                                    color =
                                        Color(
                                            red = (color.red * lipFactor).coerceIn(0f, 1f),
                                            green = (color.green * lipFactor).coerceIn(0f, 1f),
                                            blue = (color.blue * lipFactor).coerceIn(0f, 1f),
                                            alpha = color.alpha,
                                        ),
                                    topLeft = Offset(x, y),
                                    size = Size(kw, kh),
                                    cornerRadius = radius,
                                )
                                if (gradBrush != null) {
                                    drawRoundRect(
                                        brush = gradBrush,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, (kh - lip).coerceAtLeast(1f)),
                                        cornerRadius = radius,
                                    )
                                } else {
                                    drawRoundRect(
                                        color = color,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, (kh - lip).coerceAtLeast(1f)),
                                        cornerRadius = radius,
                                    )
                                }
                            }
                            KeyCapStyle.NEON_OUTLINE -> {
                                if (gradBrush != null) {
                                    drawRoundRect(
                                        brush = gradBrush,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = radius,
                                        alpha = color.alpha.coerceAtMost(0.7f),
                                    )
                                } else {
                                    drawRoundRect(
                                        color = color.copy(alpha = color.alpha.coerceAtMost(0.7f)),
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = radius,
                                    )
                                }
                                drawRoundRect(
                                    color = keyBorder ?: keyHaze ?: theme.colors.primary,
                                    topLeft = Offset(x, y),
                                    size = Size(kw, kh),
                                    cornerRadius = radius,
                                    style = neonStroke,
                                )
                            }
                            KeyCapStyle.GLASS_PILL -> {
                                val glassAlpha =
                                    if (key.opaque) {
                                        color.alpha
                                    } else {
                                        color.alpha.coerceAtMost(glassAlphaCap)
                                    }
                                if (gradBrush != null) {
                                    drawRoundRect(
                                        brush = gradBrush,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = radius,
                                        alpha = glassAlpha,
                                    )
                                } else {
                                    drawRoundRect(
                                        color = color.copy(alpha = glassAlpha),
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = radius,
                                    )
                                }
                                drawRoundRect(
                                    color =
                                        if (smoked) {
                                            keyBorder ?: glassStrokeColor
                                        } else {
                                            glassStrokeColor
                                        },
                                    topLeft = Offset(x, y),
                                    size = Size(kw, kh),
                                    cornerRadius = radius,
                                    style = glassStroke,
                                )
                                key.smokedSheenBrush?.let { sheenBrush ->
                                    drawRoundRect(
                                        brush = sheenBrush,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = radius,
                                    )
                                    val innerW = (kw - smokedInset * 2f).coerceAtLeast(1f)
                                    val innerH = (kh - smokedInset * 2f).coerceAtLeast(1f)
                                    drawRoundRect(
                                        color = ThemeDecorations.SMOKED_INNER_RIM,
                                        topLeft = Offset(x + smokedInset, y + smokedInset),
                                        size = Size(innerW, innerH),
                                        cornerRadius = smokedInnerRadius,
                                        style = innerRimStroke,
                                    )
                                }
                            }
                            KeyCapStyle.ROUNDED, KeyCapStyle.FLAT -> {
                                if (gradBrush != null) {
                                    drawRoundRect(
                                        brush = gradBrush,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = radius,
                                    )
                                } else {
                                    drawRoundRect(
                                        color = color,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = radius,
                                    )
                                    key.blushDishBrush?.let { dishBrush ->
                                        drawRoundRect(
                                            brush = dishBrush,
                                            topLeft = Offset(x, y),
                                            size = Size(kw, kh),
                                            cornerRadius = radius,
                                        )
                                    }
                                }
                                if (keyBorder != null) {
                                    drawRoundRect(
                                        color = keyBorder,
                                        topLeft = Offset(x, y),
                                        size = Size(kw, kh),
                                        cornerRadius = radius,
                                        style = roundedBorderStroke,
                                    )
                                }
                            }
                        }
                    }

                    for (key in miniKeys) {
                        drawMiniKey(key)
                        if (decorationId != null &&
                            key.width > 0f &&
                            key.height > 0f &&
                            w > key.x &&
                            h > key.y
                        ) {
                            inset(
                                left = key.x,
                                top = key.y,
                                right = (w - key.x - key.width).coerceAtLeast(0f),
                                bottom = (h - key.y - key.height).coerceAtLeast(0f),
                            ) {
                                ThemeDecorations.drawKeyOverlay(
                                    scope = this,
                                    decorationId = decorationId,
                                    keyOutput = key.output,
                                    rowIndex = key.row,
                                    rowCount = rowCount,
                                    colIndex = key.col,
                                    colCount = key.colCount,
                                    cornerPx = cornerPx,
                                    isPressed = false,
                                    isLight = theme.isLight,
                                )
                            }
                        }
                    }

                    for ((path, px, py) in ceramicPips) {
                        translate(px + ceramicPipInset, py + ceramicPipInset) {
                            drawPath(path, color = ceramicPipColor)
                        }
                    }

                    if (zapBoltPath != null) {
                        val ink = Color(0xFF0B0E17)
                        val orbRed = Color(0xFFFF3B5C)
                        val orbYellow = Color(0xFFFFE600)
                        val orbWhite = Color(0xFFF4F8FF)
                        val orbCenter = Offset(zapSpcCenterX - zapOrbR * 0.9f, zapSpcCenterY)
                        drawArc(
                            color = orbRed,
                            startAngle = 180f,
                            sweepAngle = 180f,
                            useCenter = true,
                            topLeft = Offset(orbCenter.x - zapOrbR, orbCenter.y - zapOrbR),
                            size = Size(zapOrbR * 2f, zapOrbR * 2f),
                        )
                        drawArc(
                            color = orbWhite,
                            startAngle = 0f,
                            sweepAngle = 180f,
                            useCenter = true,
                            topLeft = Offset(orbCenter.x - zapOrbR, orbCenter.y - zapOrbR),
                            size = Size(zapOrbR * 2f, zapOrbR * 2f),
                        )
                        drawLine(
                            color = ink,
                            start = Offset(orbCenter.x - zapOrbR, orbCenter.y),
                            end = Offset(orbCenter.x + zapOrbR, orbCenter.y),
                            strokeWidth = (zapOrbR * 0.28f).coerceAtLeast(0.8f),
                        )
                        drawCircle(
                            color = ink,
                            radius = zapOrbR,
                            center = orbCenter,
                            style = orbStroke,
                        )
                        drawCircle(
                            color = orbYellow,
                            radius = zapOrbR * 0.32f,
                            center = orbCenter,
                        )
                        drawPath(zapBoltPath, color = orbYellow)
                    }
                }
            },
    )
}

internal fun KeyCapStyle.displayLabel(): String =
    when (this) {
        KeyCapStyle.FLAT -> "Flat"
        KeyCapStyle.ROUNDED -> "Rounded"
        KeyCapStyle.BEVEL_3D -> "3D Mechanical"
        KeyCapStyle.NEON_OUTLINE -> "Neon Outline"
        KeyCapStyle.BORDERLESS -> "Borderless"
        KeyCapStyle.GLASS_PILL -> "Glass Pill"
    }

private data class MiniKeySpec(
    val output: String,
    val row: Int,
    val col: Int,
    val colCount: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val fill: Color,
    val border: Color?,
    val haze: Color?,
    val gradBrush: Brush?,
    val smokedSheenBrush: Brush?,
    val blushDishBrush: Brush?,
    val opaque: Boolean,
)
