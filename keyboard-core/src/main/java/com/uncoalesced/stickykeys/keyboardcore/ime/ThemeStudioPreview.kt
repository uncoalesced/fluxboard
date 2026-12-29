// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uncoalesced.stickykeys.keyboardcore.layout.keyGlyph
import com.uncoalesced.stickykeys.keyboardcore.theme.BackgroundGradient
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyboardTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorations
import kotlin.math.cos
import kotlin.math.sin

/**
 * Interactive live keyboard preview for Theme Studio, rendered with the real [KeyboardKey]
 * composable and [resolveKeyColors] pipeline so every keycap style, gradient, border, haze,
 * and 1:1 haptic response matches the active IME pixel-for-pixel.
 */
@Composable
fun ThemeStudioInteractivePreview(
    theme: KeyboardTheme,
    modifier: Modifier = Modifier,
) {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val previewWidthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val previewHeightPx = with(density) { 148.dp.roundToPx() }
    val bgBitmap =
        rememberBackgroundBitmap(
            path = theme.backgroundImagePath,
            reqWidthPx = previewWidthPx,
            reqHeightPx = previewHeightPx,
        )
    val alternates = remember { KeyAlternatesState() }
    val isZapDecorated = theme.decorationId == "zap_cannon"
    var zapTapCount by remember(theme.decorationId) { mutableIntStateOf(0) }
    var lastPressed by remember(theme.decorationId) {
        mutableStateOf(
            if (isZapDecorated) {
                "WILD KEY APPEARED! Tap to zap"
            } else {
                "Tap keys to feel style & haptics"
            },
        )
    }
    val onPreviewKeyPress: (String) -> Unit = { key ->
        if (isZapDecorated) {
            zapTapCount++
            lastPressed =
                if (zapTapCount % 2 == 1) {
                    "ZAP! Key tapped: $key"
                } else {
                    ZAP_PREVIEW_LINES[(zapTapCount / 2 - 1) % ZAP_PREVIEW_LINES.size]
                }
        } else {
            lastPressed = "Key tapped: $key"
        }
    }

    StickyKeysTheme(
        darkTheme = !theme.isLight,
        typeScale = theme.typeScale,
        customColors = theme.colors,
        keyStyle = theme.keyStyle,
        roleColors = theme.roleColors,
        backgroundGradient =
            BackgroundGradient(
                colors = theme.backgroundGradientColors,
                angleDegrees = theme.backgroundGradientAngle,
            ),
        decorationId = theme.decorationId,
    ) {
        val bgGrad = StickyKeysTheme.backgroundGradient
        val bgMod =
            when {
                bgBitmap != null -> Modifier
                bgGrad.colors.size >= 2 ->
                    Modifier.drawBehind {
                        val rad = Math.toRadians(bgGrad.angleDegrees.toDouble())
                        val dx = cos(rad).toFloat() * size.width * 0.5f
                        val dy = sin(rad).toFloat() * size.height * 0.5f
                        val center = Offset(size.width * 0.5f, size.height * 0.5f)
                        drawRect(
                            brush =
                                Brush.linearGradient(
                                    colors = bgGrad.colors,
                                    start = Offset(center.x - dx, center.y - dy),
                                    end = Offset(center.x + dx, center.y + dy),
                                ),
                        )
                        ThemeDecorations.drawPanelBackground(
                            this,
                            theme.decorationId,
                            theme.isLight,
                        )
                    }
                else ->
                    Modifier.drawBehind {
                        drawRect(color = theme.colors.background)
                        ThemeDecorations.drawPanelBackground(
                            this,
                            theme.decorationId,
                            theme.isLight,
                        )
                    }
            }

        Surface(
            modifier = modifier,
            shape = StickyKeysTheme.shapes.medium,
            border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .then(bgMod),
            ) {
                if (bgBitmap != null) {
                    Image(
                        bitmap = bgBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alpha = theme.keyStyle.backgroundImageOpacity,
                        modifier = Modifier.fillMaxSize(),
                    )
                    val scrimColor = if (theme.isLight) Color.White else Color.Black
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(scrimColor.copy(alpha = theme.imageOverlayOpacity)),
                    )
                }

                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = lastPressed,
                        fontFamily = FluxMono,
                        fontSize = 10.sp,
                        color = theme.colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        listOf("q", "w", "e", "r", "t", "y").forEachIndexed { index, key ->
                            val c =
                                resolveKeyColors(
                                    keyOutput = key,
                                    weight = 1f,
                                    mode = KeyboardMode.LETTERS_LOWER,
                                    palette = theme.colors,
                                    hasBackgroundImage = bgBitmap != null,
                                    keyStyle = theme.keyStyle,
                                    roleColors = theme.roleColors,
                                )
                            KeyboardKey(
                                keyOutput = key,
                                glyph = keyGlyph(key),
                                hint = null,
                                mode = KeyboardMode.LETTERS_LOWER,
                                background = c.background,
                                foreground = c.foreground,
                                border = c.border,
                                haze = c.haze,
                                alternates = alternates,
                                preferredCellWidthPx = 48f,
                                availableWidthPx = previewWidthPx.toFloat(),
                                onKeyPress = onPreviewKeyPress,
                                rowIndex = 0,
                                rowCount = 2,
                                colIndex = index,
                                colCount = 6,
                                modifier = Modifier.weight(1f).fillMaxSize(),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        listOf(
                            "SHIFT" to 1.4f,
                            "SPACE" to 3.4f,
                            "DEL" to 1.3f,
                            "ENTER" to 1.5f,
                        ).forEach { (key, weight) ->
                            val c =
                                resolveKeyColors(
                                    keyOutput = key,
                                    weight = weight,
                                    mode = KeyboardMode.LETTERS_LOWER,
                                    palette = theme.colors,
                                    hasBackgroundImage = bgBitmap != null,
                                    keyStyle = theme.keyStyle,
                                    roleColors = theme.roleColors,
                                )
                            KeyboardKey(
                                keyOutput = key,
                                glyph = keyGlyph(key),
                                hint = null,
                                mode = KeyboardMode.LETTERS_LOWER,
                                background = c.background,
                                foreground = c.foreground,
                                border = c.border,
                                haze = c.haze,
                                alternates = alternates,
                                preferredCellWidthPx = 48f,
                                availableWidthPx = previewWidthPx.toFloat(),
                                onKeyPress = onPreviewKeyPress,
                                gradientEndColor =
                                    if (key == "SPACE") {
                                        theme.roleColors.spacebarGradientEnd
                                    } else {
                                        null
                                    },
                                rowIndex = 1,
                                rowCount = 2,
                                colIndex = -1,
                                colCount = 0,
                                modifier = Modifier.weight(weight).fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

private val ZAP_PREVIEW_LINES =
    listOf(
        "CRITICAL HIT!",
        "SUPER EFFECTIVE!",
        "WILD KEY APPEARED!",
    )
