// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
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
                            horizontal = if (compact) 8.dp else 12.dp,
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
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val grad = theme.backgroundGradientColors
        if (grad.size >= 2) {
            val rad = Math.toRadians(theme.backgroundGradientAngle.toDouble())
            val dx = cos(rad).toFloat() * w * 0.5f
            val dy = sin(rad).toFloat() * h * 0.5f
            val center = Offset(w * 0.5f, h * 0.5f)
            drawRect(
                brush =
                    Brush.linearGradient(
                        colors = grad,
                        start = Offset(center.x - dx, center.y - dy),
                        end = Offset(center.x + dx, center.y + dy),
                    ),
            )
        } else {
            drawRect(color = theme.colors.background)
        }

        val ks = theme.keyStyle
        val rc = theme.roleColors
        val toolbarColor = rc.toolbarSurface ?: theme.colors.surface
        val toolbarAccent = rc.toolbarAccent ?: theme.colors.primary
        val stripH = h * 0.16f
        drawRect(color = toolbarColor.copy(alpha = 0.92f), size = Size(w, stripH))
        drawCircle(
            color = toolbarAccent,
            radius = stripH * 0.28f,
            center = Offset(w * 0.5f, stripH * 0.5f),
        )

        val keyFill = ks.resolveFill(theme.colors.surface)
        val modFill = ks.resolveFill(rc.modifierBg ?: theme.colors.surfaceVariant)
        val shiftFill = ks.resolveFill(rc.shiftBg ?: theme.colors.surfaceVariant)
        val enterFill = rc.enterBg ?: theme.colors.primary
        val spaceFill = ks.resolveFill(rc.spacebarBg ?: theme.colors.surfaceVariant)
        val glyphColor = ks.resolveText(theme.colors.onSurface)
        val borderColor = ks.resolveBorder(glyphColor)
        val cornerPx =
            when (ks.capStyle) {
                KeyCapStyle.FLAT -> 2.dp.toPx()
                KeyCapStyle.GLASS_PILL -> 6.dp.toPx()
                else -> (ks.cornerRadiusDp * 0.42f).coerceIn(1.5f, 6f).dp.toPx()
            }
        val radius = CornerRadius(cornerPx, cornerPx)

        val padX = w * 0.05f
        val gap = (w * 0.018f).coerceAtLeast(1.5f)
        val rowTop0 = stripH + h * 0.06f
        val usableH = h - rowTop0 - h * 0.06f
        val rowH = (usableH - gap * 3f) / 4f

        fun drawMiniKey(
            x: Float,
            y: Float,
            kw: Float,
            kh: Float,
            color: Color,
            gradEnd: Color? = null,
        ) {
            when (ks.capStyle) {
                KeyCapStyle.BORDERLESS -> {
                    drawLine(
                        color = color.copy(alpha = 0.4f),
                        start = Offset(x + kw * 0.25f, y + kh * 0.5f),
                        end = Offset(x + kw * 0.75f, y + kh * 0.5f),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
                KeyCapStyle.BEVEL_3D -> {
                    val lip = (kh * 0.16f).coerceAtLeast(1.5f)
                    drawRoundRect(
                        color =
                            Color(
                                red = (color.red * 0.52f).coerceIn(0f, 1f),
                                green = (color.green * 0.52f).coerceIn(0f, 1f),
                                blue = (color.blue * 0.52f).coerceIn(0f, 1f),
                                alpha = color.alpha,
                            ),
                        topLeft = Offset(x, y),
                        size = Size(kw, kh),
                        cornerRadius = radius,
                    )
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, y),
                        size = Size(kw, (kh - lip).coerceAtLeast(1f)),
                        cornerRadius = radius,
                    )
                }
                KeyCapStyle.NEON_OUTLINE -> {
                    drawRoundRect(
                        color = color.copy(alpha = color.alpha.coerceAtMost(0.7f)),
                        topLeft = Offset(x, y),
                        size = Size(kw, kh),
                        cornerRadius = radius,
                    )
                    drawRoundRect(
                        color = borderColor ?: theme.colors.primary,
                        topLeft = Offset(x, y),
                        size = Size(kw, kh),
                        cornerRadius = radius,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
                KeyCapStyle.GLASS_PILL -> {
                    drawRoundRect(
                        color = color.copy(alpha = color.alpha.coerceAtMost(0.6f)),
                        topLeft = Offset(x, y),
                        size = Size(kw, kh),
                        cornerRadius = radius,
                    )
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.25f),
                        topLeft = Offset(x, y),
                        size = Size(kw, kh),
                        cornerRadius = radius,
                        style = Stroke(width = 0.75.dp.toPx()),
                    )
                }
                KeyCapStyle.ROUNDED, KeyCapStyle.FLAT -> {
                    if (gradEnd != null) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(listOf(color, gradEnd)),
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
                    }
                    if (borderColor != null) {
                        drawRoundRect(
                            color = borderColor,
                            topLeft = Offset(x, y),
                            size = Size(kw, kh),
                            cornerRadius = radius,
                            style = Stroke(width = 0.6.dp.toPx()),
                        )
                    }
                }
            }
        }

        // Row 1 (10 keys)
        val r1Cols = 10
        val r1W = ((w - padX * 2f) - gap * (r1Cols - 1)) / r1Cols
        for (i in 0 until r1Cols) {
            drawMiniKey(padX + i * (r1W + gap), rowTop0, r1W, rowH, keyFill)
        }

        // Row 2 (9 centered keys)
        val r2Top = rowTop0 + rowH + gap
        val r2Cols = 9
        val r2Inset = padX + r1W * 0.5f
        val r2W = ((w - r2Inset * 2f) - gap * (r2Cols - 1)) / r2Cols
        for (i in 0 until r2Cols) {
            drawMiniKey(r2Inset + i * (r2W + gap), r2Top, r2W, rowH, keyFill)
        }

        // Row 3 (Shift + 7 letters + Backspace)
        val r3Top = r2Top + rowH + gap
        val totalW = w - padX * 2f
        val unit3 = (totalW - gap * 8f) / 10f
        var x3 = padX
        drawMiniKey(x3, r3Top, unit3 * 1.5f, rowH, shiftFill)
        x3 += unit3 * 1.5f + gap
        for (i in 0 until 7) {
            drawMiniKey(x3, r3Top, unit3, rowH, keyFill)
            x3 += unit3 + gap
        }
        drawMiniKey(x3, r3Top, unit3 * 1.5f, rowH, rc.backspaceBg ?: modFill)

        // Row 4 (123 + Spacebar pill + Enter accent pill)
        val r4Top = r3Top + rowH + gap
        val symW = totalW * 0.2f
        val entW = totalW * 0.22f
        val spcW = totalW - symW - entW - gap * 2f
        drawMiniKey(padX, r4Top, symW, rowH, modFill)
        drawMiniKey(
            padX + symW + gap,
            r4Top,
            spcW,
            rowH,
            spaceFill,
            gradEnd = rc.spacebarGradientEnd,
        )
        drawMiniKey(padX + symW + gap * 2f + spcW, r4Top, entW, rowH, enterFill)
    }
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
