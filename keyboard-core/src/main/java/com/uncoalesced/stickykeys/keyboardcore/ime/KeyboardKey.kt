// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.TouchPoint
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.layout.HintPlacement
import com.uncoalesced.stickykeys.keyboardcore.layout.KeyGlyph
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutStyleProfile
import com.uncoalesced.stickykeys.keyboardcore.layout.keyGlyph
import com.uncoalesced.stickykeys.keyboardcore.theme.CeramicPip
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyCapStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.PRESS_COLOR_ANIM_MS
import com.uncoalesced.stickykeys.keyboardcore.theme.PRESS_ELEVATION_SINK
import com.uncoalesced.stickykeys.keyboardcore.theme.PRESS_SCALE
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorations
import com.uncoalesced.stickykeys.keyboardcore.theme.motionMs
import com.uncoalesced.stickykeys.keyboardcore.theme.pressAnimationSpec
import com.uncoalesced.stickykeys.keyboardcore.theme.pressedFill
import kotlinx.coroutines.launch

/**
 * A single key.
 *
 * The drawn glyph and the spoken label are separate on purpose: [displayLabel] is what the
 * eye gets, [accessibleKeyLabel] is what a screen reader gets, and the glyph is stripped
 * from the semantics tree so it cannot leak into the announcement.
 *
 * [onKeyPress] takes the key rather than being a per-key closure so one handler instance can
 * be shared by every key on the board. Passing a `() -> Unit` built at the call site was what
 * defeated skipping: the closure captured unstable values, so it was reallocated on each
 * recomposition and no key ever compared equal to its previous arguments.
 */
@Composable
internal fun KeyboardKey(
    keyOutput: String,
    glyph: KeyGlyph,
    hint: String?,
    mode: KeyboardMode,
    background: Color,
    foreground: Color,
    alternates: KeyAlternatesState,
    preferredCellWidthPx: Float,
    availableWidthPx: Float,
    onKeyPress: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyAlternates: KeyAlternatesList? = null,
    keyAlternatesDefaultIndex: Int = 0,
    border: Color? = null,
    haze: Color? = null,
    onScrub: (CursorMove?, Boolean) -> Unit = { _, _ -> },
    onTrackpadActiveChange: (Boolean) -> Unit = {},
    onDeleteWord: () -> Unit = {},
    glide: GlideTracker? = null,
    onGlide: (com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke) -> Unit = {},
    onKeyRevoke: (String) -> Unit = {},
    drawInset: KeyDrawInset = KeyDrawInset.None,
    onTouchPress: ((String, TouchPoint) -> Unit)? = null,
    gradientEndColor: Color? = null,
    rowIndex: Int = 0,
    rowCount: Int = 0,
    colIndex: Int = 0,
    colCount: Int = 0,
    styleProfile: LayoutStyleProfile = LayoutStyleProfile.Default,
) {
    KeyboardKey(
        keyOutput = keyOutput,
        glyph = glyph,
        hint = hint,
        isLatched = accentForKey(keyOutput, mode) != KeyAccent.None,
        spokenState = accessibleKeyState(keyOutput, mode),
        background = background,
        foreground = foreground,
        alternates = alternates,
        preferredCellWidthPx = preferredCellWidthPx,
        availableWidthPx = availableWidthPx,
        onKeyPress = onKeyPress,
        modifier = modifier,
        keyAlternates = keyAlternates,
        keyAlternatesDefaultIndex = keyAlternatesDefaultIndex,
        border = border,
        haze = haze,
        onScrub = onScrub,
        onTrackpadActiveChange = onTrackpadActiveChange,
        onDeleteWord = onDeleteWord,
        glide = glide,
        onGlide = onGlide,
        onKeyRevoke = onKeyRevoke,
        drawInset = drawInset,
        onTouchPress = onTouchPress,
        gradientEndColor = gradientEndColor,
        rowIndex = rowIndex,
        rowCount = rowCount,
        colIndex = colIndex,
        colCount = colCount,
        styleProfile = styleProfile,
    )
}

@Composable
internal fun KeyboardKey(
    keyOutput: String,
    glyph: KeyGlyph,
    hint: String?,
    isLatched: Boolean,
    spokenState: String?,
    background: Color,
    foreground: Color,
    alternates: KeyAlternatesState,
    preferredCellWidthPx: Float,
    availableWidthPx: Float,
    onKeyPress: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyAlternates: KeyAlternatesList? = null,
    keyAlternatesDefaultIndex: Int = 0,
    border: Color? = null,
    haze: Color? = null,
    onScrub: (CursorMove?, Boolean) -> Unit = { _, _ -> },
    onTrackpadActiveChange: (Boolean) -> Unit = {},
    onDeleteWord: () -> Unit = {},
    glide: GlideTracker? = null,
    onGlide: (com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke) -> Unit = {},
    onKeyRevoke: (String) -> Unit = {},
    drawInset: KeyDrawInset = KeyDrawInset.None,
    onTouchPress: ((String, TouchPoint) -> Unit)? = null,
    gradientEndColor: Color? = null,
    rowIndex: Int = 0,
    rowCount: Int = 0,
    colIndex: Int = 0,
    colCount: Int = 0,
    styleProfile: LayoutStyleProfile = LayoutStyleProfile.Default,
) {
    val spokenLabel = accessibleKeyLabel(keyOutput)
    val liveKeyOutput = remember { mutableStateOf(keyOutput) }
    liveKeyOutput.value = keyOutput
    val keyOutputLower = remember(keyOutput) { keyOutput.lowercase() }
    val longPress =
        remember(keyOutputLower, hint, keyAlternates, keyAlternatesDefaultIndex) {
            longPressFor(keyOutput, hint, keyAlternates?.items, keyAlternatesDefaultIndex)
        }
    val alternateCellWidthPx =
        remember(longPress, availableWidthPx, preferredCellWidthPx) {
            val count = (longPress as? LongPress.Alternates)?.options?.size ?: 1
            alternateCellWidthPx(
                alternatesColumnCount(count),
                availableWidthPx,
                preferredCellWidthPx,
            )
        }
    val keyStyle = StickyKeysTheme.keyStyle
    val isLightTheme = StickyKeysTheme.colors.isLight
    val decorationId = StickyKeysTheme.decorationId
    val isZapDecorated = decorationId == ZAP_DECORATION_ID
    val isCeramicDecorated = decorationId == ThemeDecorations.CERAMIC_MECHANICAL
    val isBlushDecorated = decorationId == ThemeDecorations.BLUSH_PORCELAIN
    val isSmokedDecorated = decorationId == ThemeDecorations.SMOKED_GLASS
    val isSmokedEnter = isSmokedDecorated && keyOutput == "ENTER"
    val hasLabeledSpace =
        keyOutput == "SPACE" && glyph is KeyGlyph.Label && glyph.text.isNotBlank()
    val isBorderlessSideMod =
        styleProfile.borderlessSideModifiers &&
            !isLatched &&
            keyOutput in LayoutStyleProfile.BORDERLESS_SIDE_MODIFIERS
    val decoratedFill =
        if (decorationId == null || isLatched || keyStyle.fillColor != null) {
            null
        } else {
            ThemeDecorations
                .keyFill(
                    decorationId,
                    keyOutput,
                    rowIndex,
                    rowCount,
                    colIndex,
                    colCount,
                    isLight = isLightTheme,
                )?.let { keyStyle.resolveFill(it) }
        }
    val decoratedText =
        if (decorationId == null || isLatched || keyStyle.textColor != null) {
            null
        } else {
            ThemeDecorations
                .keyText(
                    decorationId,
                    keyOutput,
                    rowIndex,
                    rowCount,
                    colIndex,
                    colCount,
                    isLight = isLightTheme,
                )?.let { keyStyle.resolveText(it) }
        }
    val decoratedBorder =
        if (decorationId == null || isLatched || keyStyle.borderColor != null) {
            null
        } else {
            ThemeDecorations
                .keyBorder(
                    decorationId,
                    keyOutput,
                    rowIndex,
                    rowCount,
                    colIndex,
                    colCount,
                    isLight = isLightTheme,
                )?.let { keyStyle.resolveBorder(it) }
        }
    val decoratedHaze =
        if (decorationId == null || isLatched || keyStyle.hazeColor != null) {
            null
        } else {
            ThemeDecorations
                .keyHaze(
                    decorationId,
                    keyOutput,
                    rowIndex,
                    rowCount,
                    colIndex,
                    colCount,
                    isLight = isLightTheme,
                )?.let { keyStyle.resolveHaze(it) }
        }
    val keyBackground = decoratedFill ?: background
    val keyForeground = decoratedText ?: foreground
    val effectiveBorder = decoratedBorder ?: border
    val effectiveHaze = decoratedHaze ?: haze
    val haptics = LocalHapticsManager.current
    val pressed = remember { mutableStateOf(false) }

    // Draw-phase-only press animation: snapshotFlow observes `pressed.value` inside an effect
    // without reading it during composition, so tapping any key causes ZERO recompositions of
    // KeyboardKey (scale, background tint, and haze elevation all update directly in draw phase).
    val accent = StickyKeysTheme.colors.primary
    val pressedBackground = remember(keyBackground, accent) { pressedFill(keyBackground, accent) }
    val releaseAnimMs = motionMs(PRESS_COLOR_ANIM_MS)
    val pressSpec = pressAnimationSpec()
    val pressTintAnim = remember { Animatable(0f) }
    val pressScaleAnim = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        snapshotFlow { pressed.value }.collect { isDown ->
            if (isDown) {
                pressTintAnim.snapTo(1f)
                launch { pressScaleAnim.animateTo(PRESS_SCALE, pressSpec) }
            } else {
                launch {
                    if (releaseAnimMs <= 0) {
                        pressTintAnim.snapTo(0f)
                    } else {
                        pressTintAnim.animateTo(0f, tween(releaseAnimMs))
                    }
                }
                launch { pressScaleAnim.animateTo(1f, pressSpec) }
            }
        }
    }

    // Only SHIFT changes its foreground color between latched states; every other key uses
    // keyForeground directly to avoid ~44 idle animateColorAsState coroutines per keyboard.
    val animatedForeground =
        if (keyOutput == "SHIFT") {
            animateColorAsState(
                keyForeground,
                animationSpec = tween(releaseAnimMs),
                label = "shift-foreground",
            ).value
        } else {
            keyForeground
        }
    val restingElevation = keyStyle.hazeRadius.value

    // Read at hold time rather than captured, so a relayout between the down event and the
    // long-press threshold cannot anchor the alternates strip to a stale rectangle.
    val bounds = remember { mutableStateOf(Rect.Zero) }
    val effectiveCornerDp =
        when (keyStyle.capStyle) {
            KeyCapStyle.FLAT -> 3f
            KeyCapStyle.GLASS_PILL -> keyStyle.cornerRadiusDp.coerceAtLeast(14f)
            KeyCapStyle.ROUNDED ->
                when {
                    keyOutput == "ENTER" && styleProfile.enterCornerRadiusDp != null ->
                        styleProfile.enterCornerRadiusDp
                    styleProfile.cornerRadiusOverrideDp != null ->
                        styleProfile.cornerRadiusOverrideDp
                    else -> keyStyle.cornerRadiusDp
                }
            else -> keyStyle.cornerRadiusDp
        }
    val shape =
        remember(keyStyle.capStyle, effectiveCornerDp) {
            RoundedCornerShape(effectiveCornerDp.dp)
        }
    val neonInsetDp =
        if (keyStyle.capStyle == KeyCapStyle.NEON_OUTLINE) {
            maxOf(keyStyle.neonGlowRadiusDp * 0.5f, 0.7f)
        } else {
            0f
        }
    val cornerExtraDp = (effectiveCornerDp - 8f).coerceAtLeast(0f) * 0.28f
    val hintStartPadding = (5f + cornerExtraDp + neonInsetDp).dp
    val hintTopPadding = (2f + cornerExtraDp + neonInsetDp).dp
    val dotEndPadding = (4f + cornerExtraDp + neonInsetDp).dp
    val dotTopPadding = (4f + cornerExtraDp + neonInsetDp).dp
    val useBottomEdgeLip =
        styleProfile.bottomEdgeLip &&
            keyStyle.capStyle == KeyCapStyle.ROUNDED &&
            !isBorderlessSideMod
    val bevelBottomPadding =
        when {
            keyStyle.capStyle == KeyCapStyle.BEVEL_3D ->
                (if (keyStyle.bevelDepthDp > 0f) keyStyle.bevelDepthDp else 3.5f).dp
            useBottomEdgeLip -> 1.2.dp
            else -> 0.dp
        }
    val glyphHorizontalPadding =
        if (keyStyle.capStyle == KeyCapStyle.NEON_OUTLINE || effectiveCornerDp >= 12f) {
            3.dp
        } else {
            2.dp
        }

    // The gap around the key comes from the user's key-size preference rather than a
    // constant: the cell is fixed by the row layout, so the only way to make a key bigger
    // inside it is to make the gap smaller. See keyPaddingFor for the inversion.
    val keyPadding = keyPaddingFor(LocalImePanelMetrics.current.keyScale, KEY_BASE_PADDING)
    val horizontalKeyPadding = keyPadding * styleProfile.horizontalGapScale
    val verticalKeyPadding = keyPadding * styleProfile.verticalGapScale

    Box(
        modifier =
            modifier
                // First in the chain, so the scale wraps the padding too and the key shrinks
                // toward the centre of its own cell. Applied after the padding it would pull
                // the key's edge away from where the finger came down.
                //
                // The lambda form is load-bearing: it defers the transform to the draw phase,
                // so a press does not invalidate layout and cannot re-fire the
                // onGloballyPositioned below with a transformed rectangle -- which would hand
                // GlideTracker a key six percent smaller than the one on screen.
                .graphicsLayer {
                    val scale = pressScaleAnim.value
                    scaleX = scale
                    scaleY = scale
                }
                // Measured and touched at the *cell*, drawn inset from it.
                //
                // These two sit above `padding` on purpose, and it is a hit-testing fix
                // rather than tidying. Below the padding they describe the painted key, and
                // the 2dp gap around it then belongs to no key at all. Horizontally that
                // never showed: a key is about 36dp wide, under the 48dp minimum touch
                // target, so Compose quietly expands the touch bounds outward and the gap is
                // covered. Vertically a key is about 52dp, over the minimum, nothing is
                // expanded, and the gap between two rows stayed dead -- a tap landing there
                // produced no letter, no correction and no feedback of any kind. Measured on
                // device at 420dpi: a 9px band at every row boundary, about 6 percent of the
                // grid's height, and it is the only mechanism found so far that drops a tap
                // silently rather than typing the wrong thing.
                //
                // Keeping them together is a correctness requirement, not a preference.
                // `keyGestures` reconstructs root coordinates as `keyBounds().topLeft +
                // change.position`, so the rectangle reported here and the node receiving the
                // pointer have to be the same one. Split them and every glide is decoded
                // against a position off by the padding, which nothing would report.
                //
                // The rectangles handed to GlideTracker are now cells, which tile the board
                // with no gaps, so a path crossing between two keys is still evidence of
                // both instead of falling into a hole in the grid.
                .onGloballyPositioned {
                    bounds.value = it.boundsInRoot()
                    // Re-registered on every layout pass rather than once: the grid changes
                    // shape when the number row is toggled, when the height preference moves
                    // and on rotation, and a stale rectangle would decode glides against the
                    // previous layout without anything looking wrong.
                    if (glide != null && isGlideCandidate(keyOutput)) {
                        glide.register(keyOutput[0], bounds.value)
                    }
                }.keyGestures(
                    keyOutput = keyOutput,
                    longPress = longPress,
                    alternates = alternates,
                    cellWidthPx = alternateCellWidthPx,
                    keyBounds = { bounds.value },
                    onCommit = onKeyPress,
                    pressed = pressed,
                    onScrub = onScrub,
                    onTrackpadActiveChange = onTrackpadActiveChange,
                    onDeleteWord = onDeleteWord,
                    glide = glide,
                    onGlide = onGlide,
                    onRevoke = onKeyRevoke,
                    recorder = LocalUsageRecorder.current,
                    onTouchCommit = onTouchPress,
                    liveKeyOutput = liveKeyOutput,
                    haptics = haptics,
                    keyOutputLower = keyOutputLower,
                )
                // Everything below this line is drawing, and the padding belongs to drawing
                // alone: it is what makes a key look separate from its neighbour without
                // making the space between them untouchable.
                //
                // The draw inset is the same idea one level out. An end key's cell also covers
                // the home row's half-key stagger and the panel margin, so a thumb landing
                // there types the key instead of nothing (roadmap 4R.1); the key is still
                // painted where it always was.
                .drawInset(drawInset)
                .padding(horizontal = horizontalKeyPadding, vertical = verticalKeyPadding)
                // Haze before the fill so it reads as glow behind the key rather than a
                // wash over it. Deferred into graphicsLayer so press elevation animates in
                // the draw phase without recomposing the key per frame.
                .then(
                    if (effectiveHaze != null &&
                        restingElevation > 0f &&
                        !isBorderlessSideMod
                    ) {
                        Modifier.graphicsLayer {
                            val t = pressTintAnim.value
                            val elev = restingElevation * (1f - t * (1f - PRESS_ELEVATION_SINK))
                            shadowElevation = elev.dp.toPx()
                            this.shape = shape
                            clip = false
                            ambientShadowColor = effectiveHaze
                            spotShadowColor = effectiveHaze
                        }
                    } else {
                        Modifier
                    },
                ).drawWithCache {
                    val cornerPx =
                        effectiveCornerDp
                            .dp
                            .toPx()
                            .coerceAtMost(minOf(size.width, size.height) * 0.5f)
                    val cornerRadius = CornerRadius(cornerPx, cornerPx)
                    val bevelPx =
                        (if (keyStyle.bevelDepthDp > 0f) keyStyle.bevelDepthDp else 3.5f)
                            .dp
                            .toPx()
                            .coerceAtMost(size.height * 0.28f)
                    val bevelLipFactor = if (isLightTheme) 0.85f else 0.55f
                    val bevelSheenAlpha = if (isLightTheme) 0.28f else 0.14f
                    val glassAlphaCap = if (isLightTheme) 0.80f else 0.58f
                    val glassStrokeColor =
                        if (isLightTheme) {
                            keyForeground.copy(alpha = 0.16f)
                        } else {
                            Color.White.copy(alpha = 0.22f)
                        }
                    val oneDp = 1.dp.toPx()
                    val halfDp = 0.5.dp.toPx()
                    val neonHaloStroke =
                        if (keyStyle.capStyle == KeyCapStyle.NEON_OUTLINE &&
                            keyStyle.neonGlowRadiusDp > 0f
                        ) {
                            Stroke(width = keyStyle.neonGlowRadiusDp.dp.toPx())
                        } else {
                            null
                        }
                    val neonInnerStroke =
                        if (keyStyle.capStyle == KeyCapStyle.NEON_OUTLINE) {
                            Stroke(width = 1.4.dp.toPx())
                        } else {
                            null
                        }
                    val glassStroke =
                        if (keyStyle.capStyle == KeyCapStyle.GLASS_PILL) {
                            Stroke(width = oneDp)
                        } else {
                            null
                        }
                    var cachedBrushFill = Color.Unspecified
                    var cachedBrush: Brush? = null
                    // Smoked Glass: a diagonal cloud sheen and an inset dark rim inside the
                    // theme's own silver border, built once per size rather than per frame.
                    val smokedInset = 2.dp.toPx()
                    val smokedInnerTopLeft = Offset(smokedInset, smokedInset)
                    val smokedInnerSize =
                        Size(
                            (size.width - smokedInset * 2f).coerceAtLeast(1f),
                            (size.height - smokedInset * 2f).coerceAtLeast(1f),
                        )
                    val smokedInnerRadius =
                        CornerRadius((cornerPx - smokedInset).coerceAtLeast(0f))
                    val smokedSheen =
                        if (isSmokedDecorated) {
                            Brush.linearGradient(
                                colors = ThemeDecorations.SMOKED_SHEEN_COLORS,
                                start = Offset.Zero,
                                end = Offset(size.width, size.height),
                            )
                        } else {
                            null
                        }
                    // Blush Porcelain: a shallow concave dish, white at the centre and
                    // blushing toward the rim.
                    val dishBrush =
                        if (isBlushDecorated) {
                            Brush.radialGradient(
                                colors = ThemeDecorations.BLUSH_DISH_COLORS,
                                center = Offset(size.width * 0.5f, size.height * 0.5f),
                                radius =
                                    (maxOf(size.width, size.height) * 0.62f).coerceAtLeast(1f),
                            )
                        } else {
                            null
                        }
                    val decoratedGradientBrush =
                        if (decorationId != null &&
                            !isLatched &&
                            keyStyle.fillColor == null &&
                            gradientEndColor == null
                        ) {
                            ThemeDecorations.keyGradientBrush(
                                decorationId = decorationId,
                                keyOutput = keyOutput,
                                rowIndex = rowIndex,
                                rowCount = rowCount,
                                colIndex = colIndex,
                                colCount = colCount,
                                size = size,
                                isLight = isLightTheme,
                            )
                        } else {
                            null
                        }

                    val lipDp = 1.2.dp.toPx()
                    val lipColorFactor = if (isLightTheme) 0.72f else 0.45f

                    onDrawBehind {
                        val tintT = pressTintAnim.value
                        val fill =
                            when {
                                tintT <= 0.001f -> keyBackground
                                tintT >= 0.999f -> pressedBackground
                                else -> lerp(keyBackground, pressedBackground, tintT)
                            }
                        if (isBorderlessSideMod) {
                            if (pressed.value) {
                                drawRoundRect(
                                    color = accent.copy(alpha = 0.22f),
                                    cornerRadius = cornerRadius,
                                )
                            }
                            return@onDrawBehind
                        }
                        when (keyStyle.capStyle) {
                            KeyCapStyle.BORDERLESS -> {
                                if (pressed.value) {
                                    drawRoundRect(
                                        color = fill.copy(alpha = 0.28f),
                                        cornerRadius = cornerRadius,
                                    )
                                }
                            }
                            KeyCapStyle.BEVEL_3D -> {
                                val sink = if (pressed.value) bevelPx * 0.5f else 0f
                                val baseColor =
                                    Color(
                                        red = (fill.red * bevelLipFactor).coerceIn(0f, 1f),
                                        green = (fill.green * bevelLipFactor).coerceIn(0f, 1f),
                                        blue = (fill.blue * bevelLipFactor).coerceIn(0f, 1f),
                                        alpha = fill.alpha,
                                    )
                                drawRoundRect(
                                    color = baseColor,
                                    topLeft = Offset(0f, sink),
                                    size =
                                        Size(
                                            size.width,
                                            (size.height - sink).coerceAtLeast(1f),
                                        ),
                                    cornerRadius = cornerRadius,
                                )
                                val faceHeight = (size.height - bevelPx).coerceAtLeast(1f)
                                if (decoratedGradientBrush != null) {
                                    drawRoundRect(
                                        brush = decoratedGradientBrush,
                                        topLeft = Offset(0f, sink),
                                        size = Size(size.width, faceHeight),
                                        cornerRadius = cornerRadius,
                                    )
                                } else {
                                    drawRoundRect(
                                        color = fill,
                                        topLeft = Offset(0f, sink),
                                        size = Size(size.width, faceHeight),
                                        cornerRadius = cornerRadius,
                                    )
                                }
                                drawRoundRect(
                                    color = Color.White.copy(alpha = bevelSheenAlpha),
                                    topLeft = Offset(oneDp, sink + halfDp),
                                    size =
                                        Size(
                                            (size.width - oneDp * 2f).coerceAtLeast(1f),
                                            faceHeight * 0.45f,
                                        ),
                                    cornerRadius = cornerRadius,
                                )
                            }
                            KeyCapStyle.NEON_OUTLINE -> {
                                val glowColor = effectiveBorder ?: effectiveHaze ?: keyForeground
                                if (decoratedGradientBrush != null) {
                                    drawRoundRect(
                                        brush = decoratedGradientBrush,
                                        alpha = fill.alpha.coerceAtMost(0.7f),
                                        cornerRadius = cornerRadius,
                                    )
                                } else {
                                    drawRoundRect(
                                        color = fill.copy(alpha = fill.alpha.coerceAtMost(0.7f)),
                                        cornerRadius = cornerRadius,
                                    )
                                }
                                if (neonHaloStroke != null) {
                                    drawRoundRect(
                                        color = glowColor.copy(alpha = 0.26f),
                                        cornerRadius = cornerRadius,
                                        style = neonHaloStroke,
                                    )
                                }
                                if (neonInnerStroke != null) {
                                    drawRoundRect(
                                        color = glowColor.copy(alpha = 0.92f),
                                        cornerRadius = cornerRadius,
                                        style = neonInnerStroke,
                                    )
                                }
                            }
                            KeyCapStyle.GLASS_PILL -> {
                                val glassAlpha =
                                    if (isSmokedEnter) {
                                        fill.alpha
                                    } else {
                                        fill.alpha.coerceAtMost(glassAlphaCap)
                                    }
                                if (decoratedGradientBrush != null) {
                                    drawRoundRect(
                                        brush = decoratedGradientBrush,
                                        alpha = glassAlpha,
                                        cornerRadius = cornerRadius,
                                    )
                                } else {
                                    drawRoundRect(
                                        color = fill.copy(alpha = glassAlpha),
                                        cornerRadius = cornerRadius,
                                    )
                                }
                                if (glassStroke != null) {
                                    drawRoundRect(
                                        color = glassStrokeColor,
                                        cornerRadius = cornerRadius,
                                        style = glassStroke,
                                    )
                                }
                                if (smokedSheen != null && glassStroke != null) {
                                    drawRoundRect(brush = smokedSheen, cornerRadius = cornerRadius)
                                    drawRoundRect(
                                        color = ThemeDecorations.SMOKED_INNER_RIM,
                                        topLeft = smokedInnerTopLeft,
                                        size = smokedInnerSize,
                                        cornerRadius = smokedInnerRadius,
                                        style = glassStroke,
                                    )
                                }
                            }
                            KeyCapStyle.ROUNDED, KeyCapStyle.FLAT -> {
                                val drawLip = useBottomEdgeLip && !pressed.value
                                val roundedSize =
                                    if (drawLip) {
                                        Size(size.width, (size.height - lipDp).coerceAtLeast(1f))
                                    } else {
                                        size
                                    }
                                if (drawLip) {
                                    val lipColor =
                                        Color(
                                            red = (fill.red * lipColorFactor).coerceIn(0f, 1f),
                                            green = (fill.green * lipColorFactor).coerceIn(0f, 1f),
                                            blue = (fill.blue * lipColorFactor).coerceIn(0f, 1f),
                                            alpha = fill.alpha,
                                        )
                                    drawRoundRect(
                                        color = lipColor,
                                        topLeft = Offset(0f, lipDp),
                                        size = roundedSize,
                                        cornerRadius = cornerRadius,
                                    )
                                }
                                if (gradientEndColor != null) {
                                    val brush =
                                        if (cachedBrush != null && cachedBrushFill == fill) {
                                            cachedBrush!!
                                        } else {
                                            Brush
                                                .horizontalGradient(
                                                    colors = listOf(fill, gradientEndColor),
                                                ).also {
                                                    cachedBrushFill = fill
                                                    cachedBrush = it
                                                }
                                        }
                                    drawRoundRect(
                                        brush = brush,
                                        size = roundedSize,
                                        cornerRadius = cornerRadius,
                                    )
                                } else if (decoratedGradientBrush != null) {
                                    drawRoundRect(
                                        brush = decoratedGradientBrush,
                                        size = roundedSize,
                                        cornerRadius = cornerRadius,
                                    )
                                    if (dishBrush != null && !pressed.value) {
                                        drawRoundRect(
                                            brush = dishBrush,
                                            size = roundedSize,
                                            cornerRadius = cornerRadius,
                                        )
                                    }
                                } else {
                                    drawRoundRect(
                                        color = fill,
                                        size = roundedSize,
                                        cornerRadius = cornerRadius,
                                    )
                                    // Left off while pressed so the key's press tint still reads.
                                    if (dishBrush != null && !pressed.value) {
                                        drawRoundRect(
                                            brush = dishBrush,
                                            size = roundedSize,
                                            cornerRadius = cornerRadius,
                                        )
                                    }
                                }
                            }
                        }
                        if (decorationId != null && !hasLabeledSpace) {
                            ThemeDecorations.drawKeyOverlay(
                                scope = this,
                                decorationId = decorationId,
                                keyOutput = keyOutput,
                                rowIndex = rowIndex,
                                rowCount = rowCount,
                                colIndex = colIndex,
                                colCount = colCount,
                                cornerPx = cornerPx,
                                isPressed = pressed.value,
                                isLight = isLightTheme,
                            )
                        }
                    }
                }.then(
                    effectiveBorder
                        ?.takeIf {
                            keyStyle.capStyle != KeyCapStyle.NEON_OUTLINE && !isBorderlessSideMod
                        }?.let {
                            Modifier.border(keyStyle.borderWidth, it, shape)
                        } ?: Modifier,
                )
                // pointerInput replaces `clickable`, which also supplied the button role and
                // the click action. Both are restated here rather than lost: a screen reader
                // reaches a key through the semantics action, never through the raw pointer
                // stream, so dropping this would have made every key unusable with TalkBack.
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = spokenLabel
                    if (spokenState != null) {
                        stateDescription = spokenState
                    }
                    onClick(label = "Type") {
                        onKeyPress(keyOutput)
                        true
                    }
                    val held = longPress
                    if (held is LongPress.Alternates) {
                        // A drag-to-choose strip is not operable without sight of it, so the
                        // accessibility path commits the default cell outright -- the same
                        // character a sighted user gets by holding and releasing without
                        // moving. Not `first()`: on the currency key the default sits in the
                        // middle of the strip, and committing the first entry there would give
                        // TalkBack users a different character than everyone else.
                        val default = held.options[held.defaultIndex]
                        onLongClick(label = "Type $default") {
                            onKeyPress(default)
                            true
                        }
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        // Decoration only, on both of these. Without clearing them the merged node would also
        // announce the raw glyph -- "backspace, backspace" -- or, for the space bar, a single
        // blank character.
        // Drawn only when the user wants corner symbols. The hint is still handed to the
        // gesture machine above, so hiding it changes what the key *looks like* and never what
        // it types -- a long press produces the symbol either way. Withholding the hint instead
        // would have been the obvious implementation and the wrong one: `longPressFor` falls
        // back to the hint for keys with no alternates of their own, so a visual setting would
        // have quietly removed a way of typing.
        //
        // The branch shape matters as much as the condition. A hidden hint must not fall
        // through to the hold-available dot below, or turning the setting off would swap one
        // mark for another on every letter -- the opposite of the quieter board it was asked
        // for. Keys that never had a hint keep their dot exactly as before.
        if (hint != null) {
            if (LocalImePanelMetrics.current.showKeyHints &&
                styleProfile.hintPlacement != HintPlacement.NONE
            ) {
                val hintAlignModifier =
                    when (styleProfile.hintPlacement) {
                        HintPlacement.TOP_END ->
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(end = hintStartPadding, top = hintTopPadding)
                        HintPlacement.TOP_CENTER ->
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = hintTopPadding)
                        HintPlacement.TOP_START, HintPlacement.NONE ->
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(start = hintStartPadding, top = hintTopPadding)
                    }
                KeyGlyphContent(
                    glyph = keyGlyph(hint),
                    tint = animatedForeground.copy(alpha = HINT_ALPHA),
                    style = StickyKeysTheme.typography.labelMedium,
                    iconSize = HINT_ICON_SIZE,
                    modifier = hintAlignModifier.clearAndSetSemantics { },
                )
            }
        } else if (longPress is LongPress.Alternates &&
            styleProfile.hintPlacement != HintPlacement.NONE
        ) {
            // A key can carry alternates without carrying a hint glyph -- the punctuation keys
            // do, from PUNCTUATION_ALTERNATES rather than from the layout. Those had a hold
            // behaviour with nothing on screen to suggest it, so it was only ever found by
            // accident. A dot rather than the first alternate: the strip holds up to six
            // characters and printing one of them would imply it is the only one.
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = dotEndPadding, top = dotTopPadding)
                        .size(LONG_PRESS_DOT)
                        .background(
                            animatedForeground.copy(alpha = HINT_ALPHA),
                            CircleShape,
                        ).clearAndSetSemantics { },
            )
        }
        if (isZapDecorated && keyOutput == "SPACE") {
            var labelIndex by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) {
                snapshotFlow { pressed.value }.collect { isDown ->
                    if (isDown) {
                        labelIndex = (labelIndex + 1) % ZAP_SPACE_LABELS.size
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier =
                    Modifier
                        .padding(horizontal = glyphHorizontalPadding)
                        .padding(bottom = bevelBottomPadding)
                        .clearAndSetSemantics { },
            ) {
                CaptureOrbEmblem(modifier = Modifier.size(13.dp))
                Text(
                    text = ZAP_SPACE_LABELS[labelIndex],
                    fontFamily = FluxMono,
                    fontSize = 10.sp,
                    maxLines = 1,
                    softWrap = false,
                    color = animatedForeground.copy(alpha = 0.90f),
                )
            }
        } else {
            val isCenterHintedAlpha =
                hint != null &&
                    styleProfile.hintPlacement == HintPlacement.TOP_CENTER &&
                    LocalImePanelMetrics.current.showKeyHints &&
                    glyph is KeyGlyph.Label &&
                    glyph.text.length == 1
            val isLabeledEnter =
                keyOutput == "ENTER" && glyph is KeyGlyph.Label && glyph.text.isNotBlank()
            val primaryStyle =
                when {
                    hasLabeledSpace -> StickyKeysTheme.typography.labelMedium
                    isLabeledEnter -> StickyKeysTheme.typography.labelLarge
                    else -> StickyKeysTheme.typography.keyboardKey
                }
            val primaryTint =
                if (hasLabeledSpace) {
                    animatedForeground.copy(alpha = 0.72f)
                } else {
                    animatedForeground
                }
            KeyGlyphContent(
                glyph = glyph,
                tint = primaryTint,
                style = primaryStyle,
                iconSize = KEY_ICON_SIZE,
                modifier =
                    Modifier
                        .padding(horizontal = glyphHorizontalPadding)
                        .padding(
                            top = if (isCenterHintedAlpha) 5.dp else 0.dp,
                            bottom = bevelBottomPadding,
                        ).clearAndSetSemantics { },
            )
        }
        if (isCeramicDecorated) {
            val pip = ThemeDecorations.ceramicPipFor(keyOutput)
            if (pip != null) {
                CeramicPipMark(
                    pip = pip,
                    color = animatedForeground.copy(alpha = CERAMIC_PIP_ALPHA),
                    modifier =
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(start = hintStartPadding, top = dotTopPadding)
                            .clearAndSetSemantics { },
                )
            }
        }
        if (isZapDecorated && (keyOutput == "SHIFT" || keyOutput == "ENTER")) {
            val cheekInset = (4f + cornerExtraDp + neonInsetDp).dp
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = cheekInset, bottom = cheekInset + bevelBottomPadding)
                        .size(4.dp)
                        .background(ZAP_CHEEK_RED, CircleShape)
                        .border(0.6.dp, ZAP_INK, CircleShape)
                        .clearAndSetSemantics { },
            )
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = cheekInset, bottom = cheekInset + bevelBottomPadding)
                        .size(4.dp)
                        .background(ZAP_CHEEK_YELLOW, CircleShape)
                        .border(0.6.dp, ZAP_INK, CircleShape)
                        .clearAndSetSemantics { },
            )
            if (keyOutput == "ENTER") {
                MicroSparkGlyph(
                    color = animatedForeground,
                    modifier =
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(end = cheekInset, top = hintTopPadding)
                            .size(width = 7.dp, height = 9.dp)
                            .clearAndSetSemantics { },
                )
            }
        }
    }
}

private const val ZAP_DECORATION_ID = "zap_cannon"
private val ZAP_INK = Color(0xFF0B0E17)
private val ZAP_CHEEK_RED = Color(0xFFFF3B5C)
private val ZAP_CHEEK_YELLOW = Color(0xFFFFE600)
private val ZAP_ORB_LIGHT = Color(0xFFF4F8FF)
private val CERAMIC_PIP_SIZE = 5.dp
private const val CERAMIC_PIP_ALPHA = 0.55f
private val ZAP_SPACE_LABELS =
    listOf(
        "VOLT - LV.99",
        "ZAP!",
        "CHARGE",
        "THUNDER",
    )

/** A small geometric pip, its path built once per size and redrawn without allocating. */
@Composable
private fun CeramicPipMark(
    pip: CeramicPip,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .size(CERAMIC_PIP_SIZE)
                .drawWithCache {
                    val path = ThemeDecorations.ceramicPipPath(pip, size.minDimension)
                    onDrawBehind { drawPath(path, color = color) }
                },
    )
}

@Composable
private fun CaptureOrbEmblem(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val r = minOf(size.width, size.height) * 0.5f
        val center = Offset(size.width * 0.5f, size.height * 0.5f)
        val band = (size.height * 0.14f).coerceAtLeast(1.2f)
        val stroke = (size.width * 0.10f).coerceAtLeast(1f)
        drawArc(
            color = ZAP_CHEEK_RED,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(center.x - r, center.y - r),
            size = Size(r * 2f, r * 2f),
        )
        drawArc(
            color = ZAP_ORB_LIGHT,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(center.x - r, center.y - r),
            size = Size(r * 2f, r * 2f),
        )
        drawLine(
            color = ZAP_INK,
            start = Offset(center.x - r, center.y),
            end = Offset(center.x + r, center.y),
            strokeWidth = band,
        )
        drawCircle(
            color = ZAP_INK,
            radius = r - stroke * 0.5f,
            center = center,
            style = Stroke(width = stroke),
        )
        drawCircle(
            color = ZAP_INK,
            radius = r * 0.34f,
            center = center,
        )
        drawCircle(
            color = ZAP_CHEEK_YELLOW,
            radius = r * 0.18f,
            center = center,
        )
    }
}

@Composable
private fun MicroSparkGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val bolt =
            Path().apply {
                moveTo(w * 0.62f, 0f)
                lineTo(w * 0.14f, h * 0.54f)
                lineTo(w * 0.52f, h * 0.54f)
                lineTo(w * 0.34f, h)
                lineTo(w * 0.88f, h * 0.42f)
                lineTo(w * 0.50f, h * 0.42f)
                close()
            }
        drawPath(bolt, color = color)
    }
}

/** The gap around a key at 100% key size. Scaled by the user's preference. */
internal val KEY_BASE_PADDING = 2.dp
private val KEY_ICON_SIZE = 22.dp
private val HINT_ICON_SIZE = 13.dp

/** Corner hints are present but secondary; full-strength they compete with the letter. */
private const val HINT_ALPHA = 0.45f

/** The hold-available marker on keys whose alternates have no printable hint. */
private val LONG_PRESS_DOT = 3.dp

/** Floor for a shrunk multi-character key label. */
private val MIN_KEY_LABEL_SIZE = 8.sp

/** Draws either case of [KeyGlyph] so no call site has to branch on it. */
@Composable
internal fun KeyGlyphContent(
    glyph: KeyGlyph,
    tint: Color,
    style: androidx.compose.ui.text.TextStyle,
    iconSize: Dp,
    modifier: Modifier = Modifier,
) {
    when (glyph) {
        is KeyGlyph.Label -> {
            val isMultiChar = glyph.text.length > 1
            Text(
                text = glyph.text,
                color = tint,
                style = style,
                maxLines = 1,
                softWrap = false,
                // Auto-size only multi-character labels so single letters skip the binary
                // search pass; multi-char labels ("1234", "{&=", ",!?") shrink down to 8.sp
                // instead of clipping on narrow keys.
                autoSize =
                    if (isMultiChar) {
                        TextAutoSize.StepBased(
                            minFontSize = MIN_KEY_LABEL_SIZE,
                            maxFontSize = style.fontSize,
                        )
                    } else {
                        null
                    },
                modifier = modifier,
            )
        }
        is KeyGlyph.Icon ->
            Icon(
                painter = painterResource(glyph.res),
                contentDescription = null,
                tint = tint,
                modifier = modifier.size(iconSize),
            )
    }
}
