// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.uncoalesced.stickykeys.keyboardcore.theme.BackgroundGradient
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorations
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws the keyboard panel background (solid color or procedural gradient + theme decorations)
 * using [drawWithCache] so Skia `LinearGradient` shaders are allocated once per size change
 * instead of on every frame.
 */
internal fun Modifier.keyboardPanelBackground(
    hasBackgroundImage: Boolean,
    backgroundColor: Color,
    backgroundGradient: BackgroundGradient,
    decorationId: String?,
    isLightTheme: Boolean,
): Modifier =
    when {
        hasBackgroundImage -> this.background(Color.Transparent)
        backgroundGradient.colors.size >= 2 ->
            this.drawWithCache {
                val rad = Math.toRadians(backgroundGradient.angleDegrees.toDouble())
                val dx = cos(rad).toFloat() * size.width * 0.5f
                val dy = sin(rad).toFloat() * size.height * 0.5f
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val brush =
                    Brush.linearGradient(
                        colors = backgroundGradient.colors,
                        start = Offset(center.x - dx, center.y - dy),
                        end = Offset(center.x + dx, center.y + dy),
                    )
                onDrawBehind {
                    drawRect(brush = brush)
                    ThemeDecorations.drawPanelBackground(
                        this,
                        decorationId,
                        isLightTheme,
                    )
                }
            }
        else ->
            this.drawWithCache {
                onDrawBehind {
                    drawRect(color = backgroundColor)
                    ThemeDecorations.drawPanelBackground(
                        this,
                        decorationId,
                        isLightTheme,
                    )
                }
            }
    }
