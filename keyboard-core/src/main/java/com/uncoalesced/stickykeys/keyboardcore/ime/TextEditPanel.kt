// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.R
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyCapStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.PRESS_COLOR_ANIM_MS
import com.uncoalesced.stickykeys.keyboardcore.theme.PRESS_ELEVATION_SINK
import com.uncoalesced.stickykeys.keyboardcore.theme.PRESS_SCALE
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysColors
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeDecorations
import com.uncoalesced.stickykeys.keyboardcore.theme.motionMs
import com.uncoalesced.stickykeys.keyboardcore.theme.pressAnimationSpec
import com.uncoalesced.stickykeys.keyboardcore.theme.pressedFill
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.cos
import kotlin.math.sin

private val GRID_GAP = 6.dp
private val PANEL_PADDING = 6.dp
private val HEADER_HEIGHT = 42.dp
private val BACK_BUTTON_SIZE = 36.dp
private val ICON_SIZE = 22.dp
private val BACKSPACE_ICON_SIZE = 24.dp
private const val DISABLED_CONTENT_ALPHA = 0.38f
private const val IMAGE_KEY_ALPHA = 0.75f
private const val DEL_KEY_OUTPUT = "DEL"

/** Actionable controls exposed by [TextEditPanel]. */
internal enum class TextEditAction {
    MOVE_LEFT,
    MOVE_RIGHT,
    MOVE_UP,
    MOVE_DOWN,
    MOVE_HOME,
    MOVE_END,
    SELECT_ALL,
    COPY,
    PASTE,
    BACKSPACE,
}

/**
 * Pure dispatcher for every button in [TextEditPanel], separated from Compose so unit tests can
 * verify selection extension, clipboard gating, and navigation actions without a live Window.
 *
 * Returns `false` when a gated action (`COPY` without selection, `PASTE` without clipboard
 * content) is ignored.
 */
internal fun dispatchTextEditAction(
    action: TextEditAction,
    controller: KeyboardController,
    selecting: Boolean,
    hasSelection: Boolean,
    hasClipboardContent: Boolean,
): Boolean =
    when (action) {
        TextEditAction.MOVE_LEFT -> {
            controller.moveCursor(CursorMove.LEFT, extend = selecting)
            true
        }
        TextEditAction.MOVE_RIGHT -> {
            controller.moveCursor(CursorMove.RIGHT, extend = selecting)
            true
        }
        TextEditAction.MOVE_UP -> {
            controller.moveCursor(CursorMove.UP, extend = selecting)
            true
        }
        TextEditAction.MOVE_DOWN -> {
            controller.moveCursor(CursorMove.DOWN, extend = selecting)
            true
        }
        TextEditAction.MOVE_HOME -> {
            controller.moveCursor(CursorMove.DOC_START, extend = selecting)
            true
        }
        TextEditAction.MOVE_END -> {
            controller.moveCursor(CursorMove.DOC_END, extend = selecting)
            true
        }
        TextEditAction.SELECT_ALL -> {
            controller.performEditAction(android.R.id.selectAll)
            controller.refreshEditState()
            true
        }
        TextEditAction.COPY -> {
            if (!hasSelection) {
                false
            } else {
                controller.performEditAction(android.R.id.copy)
                controller.refreshEditState()
                true
            }
        }
        TextEditAction.PASTE -> {
            if (!hasClipboardContent) {
                false
            } else {
                controller.performEditAction(android.R.id.paste)
                true
            }
        }
        TextEditAction.BACKSPACE -> {
            controller.sendDelete()
            true
        }
    }

/**
 * Cursor movement, selection and clipboard actions, laid out in a 4-column editing pad without
 * leaving the keyboard.
 *
 * Clipboard actions go through the host editor via `performContextMenuAction`, so its own undo
 * stack, rich text and any overridden paste behaviour keep working.
 *
 * Movement routes through [KeyboardController.moveCursor], addressing the InputConnection instead
 * of emitting focus-escaping arrow events at horizontal/document boundaries.
 */
@Composable
internal fun TextEditPanel(
    controller: KeyboardController,
    palette: StickyKeysColors,
    onBackToKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundImagePath: String? = null,
    backgroundImageOpacity: Float = 1f,
    imageOverlayOpacity: Float = 0.4f,
) {
    // Latching Select rather than requiring a second finger: the arrows and the modifier sit on
    // the same surface, so a hardware-style chord is not available.
    var selecting by remember { mutableStateOf(false) }
    val hasSelection by controller.hasSelection.collectAsState()
    val hasClipboardContent by controller.hasClipboardContent.collectAsState()

    LaunchedEffect(Unit) {
        controller.refreshEditState()
    }

    fun dispatch(action: TextEditAction) {
        dispatchTextEditAction(
            action = action,
            controller = controller,
            selecting = selecting,
            hasSelection = hasSelection,
            hasClipboardContent = hasClipboardContent,
        )
    }

    val panelHeight = rememberImePanelHeight()
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val bgWidthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val bgHeightPx = with(density) { panelHeight.roundToPx() }
    val bgBitmap = rememberBackgroundBitmap(backgroundImagePath, bgWidthPx, bgHeightPx)

    val bgGradient = StickyKeysTheme.backgroundGradient
    val decorationId = StickyKeysTheme.decorationId
    val isLightTheme = palette.isLight
    val bgColor = palette.background
    val panelBackgroundModifier =
        when {
            bgBitmap != null -> Modifier.background(Color.Transparent)
            bgGradient.colors.size >= 2 -> {
                Modifier.drawBehind {
                    val rad = Math.toRadians(bgGradient.angleDegrees.toDouble())
                    val dx = cos(rad).toFloat() * size.width * 0.5f
                    val dy = sin(rad).toFloat() * size.height * 0.5f
                    val center = Offset(size.width * 0.5f, size.height * 0.5f)
                    drawRect(
                        brush =
                            Brush.linearGradient(
                                colors = bgGradient.colors,
                                start = Offset(center.x - dx, center.y - dy),
                                end = Offset(center.x + dx, center.y + dy),
                            ),
                    )
                    ThemeDecorations.drawPanelBackground(
                        this,
                        decorationId,
                        isLightTheme,
                    )
                }
            }
            else -> {
                Modifier.drawBehind {
                    drawRect(color = bgColor)
                    ThemeDecorations.drawPanelBackground(
                        this,
                        decorationId,
                        isLightTheme,
                    )
                }
            }
        }

    Box(modifier = modifier.fillMaxWidth()) {
        if (bgBitmap != null) {
            Image(
                bitmap = bgBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = backgroundImageOpacity,
                modifier = Modifier.matchParentSize(),
            )
            val scrimColor = if (isLightTheme) Color.White else Color.Black
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .background(scrimColor.copy(alpha = imageOverlayOpacity)),
            )
        }

        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(panelBackgroundModifier)
                    .padding(horizontal = PANEL_PADDING, vertical = PANEL_PADDING),
            verticalArrangement = Arrangement.spacedBy(GRID_GAP),
        ) {
            TextEditHeader(
                palette = palette,
                hasBackgroundImage = bgBitmap != null,
                onBackToKeyboard = onBackToKeyboard,
            )

            // Main 4-column grid: Col 1 (<), Col 2 (^ / Select / v), Col 3 (>),
            // Col 4 (Select all / Copy / Paste).
            Row(
                modifier = Modifier.fillMaxWidth().weight(3f),
                horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
            ) {
                ThemedEditKey(
                    palette = palette,
                    contentDescription = "Move cursor left",
                    iconRes = R.drawable.ic_key_nav_left,
                    repeatOnHold = true,
                    hasBackgroundImage = bgBitmap != null,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onTrigger = { dispatch(TextEditAction.MOVE_LEFT) },
                )

                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(GRID_GAP),
                ) {
                    ThemedEditKey(
                        palette = palette,
                        contentDescription = "Move cursor up",
                        iconRes = R.drawable.ic_key_nav_up,
                        repeatOnHold = true,
                        hasBackgroundImage = bgBitmap != null,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onTrigger = { dispatch(TextEditAction.MOVE_UP) },
                    )
                    ThemedEditKey(
                        palette = palette,
                        contentDescription = "Select",
                        label = "Select",
                        active = selecting,
                        stateLabel = if (selecting) "On" else "Off",
                        hasBackgroundImage = bgBitmap != null,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onTrigger = { selecting = !selecting },
                    )
                    ThemedEditKey(
                        palette = palette,
                        contentDescription = "Move cursor down",
                        iconRes = R.drawable.ic_key_nav_down,
                        repeatOnHold = true,
                        hasBackgroundImage = bgBitmap != null,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onTrigger = { dispatch(TextEditAction.MOVE_DOWN) },
                    )
                }

                ThemedEditKey(
                    palette = palette,
                    contentDescription = "Move cursor right",
                    iconRes = R.drawable.ic_key_nav_right,
                    repeatOnHold = true,
                    hasBackgroundImage = bgBitmap != null,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onTrigger = { dispatch(TextEditAction.MOVE_RIGHT) },
                )

                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(GRID_GAP),
                ) {
                    ThemedEditKey(
                        palette = palette,
                        contentDescription = "Select all",
                        label = "Select all",
                        hasBackgroundImage = bgBitmap != null,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onTrigger = { dispatch(TextEditAction.SELECT_ALL) },
                    )
                    ThemedEditKey(
                        palette = palette,
                        contentDescription = "Copy",
                        label = "Copy",
                        enabled = hasSelection,
                        hasBackgroundImage = bgBitmap != null,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onTrigger = { dispatch(TextEditAction.COPY) },
                    )
                    ThemedEditKey(
                        palette = palette,
                        contentDescription = "Paste",
                        label = "Paste",
                        enabled = hasClipboardContent,
                        hasBackgroundImage = bgBitmap != null,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        onTrigger = { dispatch(TextEditAction.PASTE) },
                    )
                }
            }

            // Bottom utility row: |< and >| share the first three columns; Backspace aligns
            // directly under column 4.
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                val colWidth = ((maxWidth - GRID_GAP * 3) / 4f).coerceAtLeast(40.dp)
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
                ) {
                    Row(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
                    ) {
                        ThemedEditKey(
                            palette = palette,
                            contentDescription = "Move cursor to start",
                            iconRes = R.drawable.ic_key_nav_home,
                            hasBackgroundImage = bgBitmap != null,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onTrigger = { dispatch(TextEditAction.MOVE_HOME) },
                        )
                        ThemedEditKey(
                            palette = palette,
                            contentDescription = "Move cursor to end",
                            iconRes = R.drawable.ic_key_nav_end,
                            hasBackgroundImage = bgBitmap != null,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onTrigger = { dispatch(TextEditAction.MOVE_END) },
                        )
                    }
                    ThemedEditKey(
                        palette = palette,
                        contentDescription = "Backspace",
                        iconRes = R.drawable.ic_key_backspace,
                        isBackspace = true,
                        repeatOnHold = true,
                        hasBackgroundImage = bgBitmap != null,
                        modifier = Modifier.width(colWidth).fillMaxHeight(),
                        onTrigger = { dispatch(TextEditAction.BACKSPACE) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TextEditHeader(
    palette: StickyKeysColors,
    hasBackgroundImage: Boolean,
    onBackToKeyboard: () -> Unit,
) {
    val keyStyle = StickyKeysTheme.keyStyle
    val haptics = LocalHapticsManager.current
    val pressed = remember { mutableStateOf(false) }
    val currentOnBack by rememberUpdatedState(onBackToKeyboard)
    val scale by animateFloatAsState(
        targetValue = if (pressed.value) PRESS_SCALE else 1f,
        animationSpec = pressAnimationSpec(),
        label = "edit-back-scale",
    )
    val baseBg =
        if (hasBackgroundImage) {
            palette.surface.copy(alpha = IMAGE_KEY_ALPHA)
        } else {
            palette.surface
        }
    val restingFill = keyStyle.resolveFill(baseBg)
    val fillState =
        animateColorAsState(
            targetValue =
                if (pressed.value) pressedFill(restingFill, palette.primary) else restingFill,
            animationSpec = tween(if (pressed.value) 0 else motionMs(PRESS_COLOR_ANIM_MS)),
            label = "edit-back-fill",
        )
    val iconTint = keyStyle.resolveText(palette.onSurface)

    Row(
        modifier = Modifier.fillMaxWidth().height(HEADER_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier =
                Modifier
                    .minimumInteractiveComponentSize()
                    .size(BACK_BUTTON_SIZE)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }.clip(CircleShape)
                    .drawBehind {
                        drawCircle(color = fillState.value)
                    }.pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            pressed.value = true
                            try {
                                val releasedInside = waitForTapRelease(down.id)
                                if (releasedInside) {
                                    haptics?.performKeyPressHaptic()
                                    currentOnBack()
                                }
                            } finally {
                                pressed.value = false
                            }
                        }
                    }.semantics(mergeDescendants = true) {
                        role = Role.Button
                        contentDescription = "Back to keyboard"
                        onClick(label = "Back to keyboard") {
                            onBackToKeyboard()
                            true
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_key_arrow_back),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = "Text editing",
            color = palette.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = StickyKeysTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
private fun ThemedEditKey(
    palette: StickyKeysColors,
    contentDescription: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    @DrawableRes iconRes: Int? = null,
    active: Boolean = false,
    enabled: Boolean = true,
    isBackspace: Boolean = false,
    repeatOnHold: Boolean = false,
    stateLabel: String? = null,
    hasBackgroundImage: Boolean = false,
    onTrigger: () -> Unit,
) {
    val keyStyle = StickyKeysTheme.keyStyle
    val roleColors = StickyKeysTheme.roleColors
    val decorationId = StickyKeysTheme.decorationId
    val isLightTheme = palette.isLight
    val decorationKeyOutput = if (isBackspace) DEL_KEY_OUTPUT else ""
    val isBlushDecorated = decorationId == ThemeDecorations.BLUSH_PORCELAIN
    val isSmokedDecorated = decorationId == ThemeDecorations.SMOKED_GLASS

    val baseBg =
        when {
            active -> palette.primary
            isBackspace -> roleColors.backspaceBg ?: palette.surfaceVariant
            else -> palette.surface
        }
    val baseBgOverImage =
        if (hasBackgroundImage && !active) baseBg.copy(alpha = IMAGE_KEY_ALPHA) else baseBg
    val resolvedBaseFill =
        if (active) baseBgOverImage else keyStyle.resolveFill(baseBgOverImage)

    val baseFg =
        when {
            active -> palette.onPrimary
            isBackspace -> roleColors.backspaceFg ?: palette.onSurfaceVariant
            else -> palette.onSurface
        }
    val resolvedBaseFg = if (active) baseFg else keyStyle.resolveText(baseFg)

    val decoratedFill =
        if (decorationId == null || active || keyStyle.fillColor != null) {
            null
        } else {
            ThemeDecorations
                .keyFill(
                    decorationId = decorationId,
                    keyOutput = decorationKeyOutput,
                    rowIndex = 0,
                    rowCount = 4,
                    colIndex = -1,
                    colCount = 0,
                    isLight = isLightTheme,
                )?.let { keyStyle.resolveFill(it) }
        }
    val decoratedText =
        if (decorationId == null || active || keyStyle.textColor != null) {
            null
        } else {
            ThemeDecorations
                .keyText(
                    decorationId = decorationId,
                    keyOutput = decorationKeyOutput,
                    rowIndex = 0,
                    rowCount = 4,
                    colIndex = -1,
                    colCount = 0,
                    isLight = isLightTheme,
                )?.let { keyStyle.resolveText(it) }
        }
    val decoratedBorder =
        if (decorationId == null || active || keyStyle.borderColor != null) {
            null
        } else {
            ThemeDecorations
                .keyBorder(
                    decorationId = decorationId,
                    keyOutput = decorationKeyOutput,
                    rowIndex = 0,
                    rowCount = 4,
                    colIndex = -1,
                    colCount = 0,
                    isLight = isLightTheme,
                )?.let { keyStyle.resolveBorder(it) }
        }
    val decoratedHaze =
        if (decorationId == null || active || keyStyle.hazeColor != null) {
            null
        } else {
            ThemeDecorations
                .keyHaze(
                    decorationId = decorationId,
                    keyOutput = decorationKeyOutput,
                    rowIndex = 0,
                    rowCount = 4,
                    colIndex = -1,
                    colCount = 0,
                    isLight = isLightTheme,
                )?.let { keyStyle.resolveHaze(it) }
        }

    val keyBackground = decoratedFill ?: resolvedBaseFill
    val keyForeground = decoratedText ?: resolvedBaseFg
    val effectiveBorder = decoratedBorder ?: keyStyle.resolveBorder(baseFg)
    val defaultHazeFallback =
        if (isLightTheme) {
            Color(
                red = (palette.onBackground.red * 0.65f).coerceIn(0f, 1f),
                green = (palette.onBackground.green * 0.65f).coerceIn(0f, 1f),
                blue = (palette.onBackground.blue * 0.65f).coerceIn(0f, 1f),
                alpha = 1f,
            )
        } else {
            keyBackground
        }
    val effectiveHaze = decoratedHaze ?: keyStyle.resolveHaze(defaultHazeFallback)

    val haptics = LocalHapticsManager.current
    val pressed = remember { mutableStateOf(false) }
    val currentOnTrigger by rememberUpdatedState(onTrigger)
    val currentEnabled by rememberUpdatedState(enabled)

    val accent = palette.primary
    val pressTarget =
        if (pressed.value && enabled) pressedFill(keyBackground, accent) else keyBackground
    val animatedBackgroundState =
        animateColorAsState(
            targetValue = pressTarget,
            animationSpec = tween(if (pressed.value) 0 else motionMs(PRESS_COLOR_ANIM_MS)),
            label = "edit-key-bg",
        )
    val contentTint by animateColorAsState(
        targetValue =
            if (enabled) keyForeground else keyForeground.copy(alpha = DISABLED_CONTENT_ALPHA),
        animationSpec = tween(motionMs(PRESS_COLOR_ANIM_MS)),
        label = "edit-key-fg",
    )
    val pressScaleState =
        animateFloatAsState(
            targetValue = if (pressed.value && enabled) PRESS_SCALE else 1f,
            animationSpec = pressAnimationSpec(),
            label = "edit-key-scale",
        )
    val restingElevation = keyStyle.hazeRadius.value
    val pressElevationState =
        if (effectiveHaze != null) {
            animateFloatAsState(
                targetValue =
                    if (pressed.value && enabled) {
                        restingElevation * PRESS_ELEVATION_SINK
                    } else {
                        restingElevation
                    },
                animationSpec = tween(if (pressed.value) 0 else motionMs(PRESS_COLOR_ANIM_MS)),
                label = "edit-key-elevation",
            )
        } else {
            null
        }

    val effectiveCornerDp =
        when (keyStyle.capStyle) {
            KeyCapStyle.FLAT -> 3f
            KeyCapStyle.GLASS_PILL -> keyStyle.cornerRadiusDp.coerceAtLeast(14f)
            else -> keyStyle.cornerRadiusDp
        }
    val shape =
        remember(keyStyle.capStyle, effectiveCornerDp) {
            RoundedCornerShape(effectiveCornerDp.dp)
        }
    val bevelBottomPadding =
        if (keyStyle.capStyle == KeyCapStyle.BEVEL_3D) {
            (if (keyStyle.bevelDepthDp > 0f) keyStyle.bevelDepthDp else 3.5f).dp
        } else {
            0.dp
        }

    Box(
        modifier =
            modifier
                .graphicsLayer {
                    val scale = pressScaleState.value
                    scaleX = scale
                    scaleY = scale
                }.pointerInput(repeatOnHold) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!currentEnabled) {
                            waitForPointerEnd(down.id)
                            return@awaitEachGesture
                        }
                        pressed.value = true
                        try {
                            if (repeatOnHold) {
                                currentOnTrigger()
                                haptics?.performKeyPressHaptic()
                                val heldUp =
                                    withTimeoutOrNull(REPEAT_HOLD_MS) {
                                        waitForPointerEnd(down.id)
                                    }
                                if (heldUp == null) {
                                    var step = 0
                                    while (true) {
                                        if (!currentEnabled) break
                                        currentOnTrigger()
                                        haptics?.performSubtleTapHaptic()
                                        val ended =
                                            withTimeoutOrNull(repeatIntervalAt(step)) {
                                                waitForPointerEnd(down.id)
                                            }
                                        if (ended != null) break
                                        step++
                                    }
                                }
                            } else {
                                val releasedInside = waitForTapRelease(down.id)
                                if (releasedInside && currentEnabled) {
                                    haptics?.performKeyPressHaptic()
                                    currentOnTrigger()
                                }
                            }
                        } finally {
                            pressed.value = false
                        }
                    }
                }.then(
                    if (effectiveHaze != null && pressElevationState != null) {
                        Modifier.graphicsLayer {
                            shadowElevation = pressElevationState.value.dp.toPx()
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
                    val sheenHeight =
                        minOf(
                            (size.height - bevelPx).coerceAtLeast(1f) * 0.28f,
                            18.dp.toPx(),
                        )
                    val bevelSheenBrush =
                        Brush.verticalGradient(
                            colors =
                                listOf(
                                    Color.White.copy(alpha = bevelSheenAlpha * 0.65f),
                                    Color.Transparent,
                                ),
                            startY = halfDp,
                            endY = halfDp + sheenHeight,
                        )
                    val neonHaloStroke = Stroke(width = keyStyle.neonGlowRadiusDp.dp.toPx())
                    val neonInnerStroke = Stroke(width = 1.4.dp.toPx())
                    val glassStroke = Stroke(width = oneDp)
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
                        if (decorationId != null && !active && keyStyle.fillColor == null) {
                            ThemeDecorations.keyGradientBrush(
                                decorationId = decorationId,
                                keyOutput = decorationKeyOutput,
                                rowIndex = 0,
                                rowCount = 4,
                                colIndex = -1,
                                colCount = 0,
                                size = size,
                                isLight = isLightTheme,
                            )
                        } else {
                            null
                        }

                    onDrawBehind {
                        val fill = animatedBackgroundState.value
                        when (keyStyle.capStyle) {
                            KeyCapStyle.BORDERLESS -> {
                                if (pressed.value && enabled) {
                                    drawRoundRect(
                                        color = fill.copy(alpha = 0.28f),
                                        cornerRadius = cornerRadius,
                                    )
                                }
                            }
                            KeyCapStyle.BEVEL_3D -> {
                                val sink = if (pressed.value && enabled) bevelPx * 0.5f else 0f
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
                                translate(top = sink) {
                                    drawRoundRect(
                                        brush = bevelSheenBrush,
                                        topLeft = Offset(oneDp, halfDp),
                                        size =
                                            Size(
                                                (size.width - oneDp * 2f).coerceAtLeast(1f),
                                                sheenHeight,
                                            ),
                                        cornerRadius = cornerRadius,
                                    )
                                }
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
                                if (keyStyle.neonGlowRadiusDp > 0f) {
                                    drawRoundRect(
                                        color = glowColor.copy(alpha = 0.26f),
                                        cornerRadius = cornerRadius,
                                        style = neonHaloStroke,
                                    )
                                }
                                drawRoundRect(
                                    color = glowColor.copy(alpha = 0.92f),
                                    cornerRadius = cornerRadius,
                                    style = neonInnerStroke,
                                )
                            }
                            KeyCapStyle.GLASS_PILL -> {
                                val glassAlpha = fill.alpha.coerceAtMost(glassAlphaCap)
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
                                drawRoundRect(
                                    color = glassStrokeColor,
                                    cornerRadius = cornerRadius,
                                    style = glassStroke,
                                )
                                if (smokedSheen != null) {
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
                                if (decoratedGradientBrush != null) {
                                    drawRoundRect(
                                        brush = decoratedGradientBrush,
                                        cornerRadius = cornerRadius,
                                    )
                                    if (dishBrush != null && !pressed.value) {
                                        drawRoundRect(
                                            brush = dishBrush,
                                            cornerRadius = cornerRadius,
                                        )
                                    }
                                } else {
                                    drawRoundRect(
                                        color = fill,
                                        cornerRadius = cornerRadius,
                                    )
                                    if (dishBrush != null && !pressed.value) {
                                        drawRoundRect(
                                            brush = dishBrush,
                                            cornerRadius = cornerRadius,
                                        )
                                    }
                                }
                            }
                        }
                        if (decorationId != null) {
                            ThemeDecorations.drawKeyOverlay(
                                scope = this,
                                decorationId = decorationId,
                                keyOutput = decorationKeyOutput,
                                rowIndex = 0,
                                rowCount = 4,
                                colIndex = -1,
                                colCount = 0,
                                cornerPx = cornerPx,
                                isPressed = pressed.value && enabled,
                                isLight = isLightTheme,
                            )
                        }
                    }
                }.then(
                    effectiveBorder?.takeIf { keyStyle.capStyle != KeyCapStyle.NEON_OUTLINE }?.let {
                        Modifier.border(keyStyle.borderWidth, it, shape)
                    } ?: Modifier,
                ).padding(bottom = bevelBottomPadding, start = 4.dp, end = 4.dp)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    this.contentDescription = contentDescription
                    stateLabel?.let { stateDescription = it }
                    if (!enabled) {
                        disabled()
                    } else {
                        onClick(label = contentDescription) {
                            onTrigger()
                            true
                        }
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        when {
            iconRes != null -> {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = contentTint,
                    modifier = Modifier.size(if (isBackspace) BACKSPACE_ICON_SIZE else ICON_SIZE),
                )
            }
            label != null -> {
                Text(
                    text = label,
                    color = contentTint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = StickyKeysTheme.typography.labelLarge,
                )
            }
        }
    }
}

private suspend fun AwaitPointerEventScope.waitForPointerEnd(pointerId: PointerId) {
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == pointerId } ?: return
        if (!change.pressed) return
    }
}

private suspend fun AwaitPointerEventScope.waitForTapRelease(pointerId: PointerId): Boolean {
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == pointerId } ?: return false
        if (!change.pressed) {
            return !change.isConsumed &&
                change.position.x in 0f..size.width.toFloat() &&
                change.position.y in 0f..size.height.toFloat()
        }
    }
}
