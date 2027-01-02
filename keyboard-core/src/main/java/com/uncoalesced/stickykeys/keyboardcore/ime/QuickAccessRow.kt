// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uncoalesced.stickykeys.keyboardcore.R
import com.uncoalesced.stickykeys.keyboardcore.data.local.OneHandedMode
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.theme.CHEVRON_TURN_MS
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.MotionEaseOut
import com.uncoalesced.stickykeys.keyboardcore.theme.PANEL_FADE_MS
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysColors
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.motionMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Height of the revealed row. Matches the suggestion strip so the panel grows predictably. */
internal val QUICK_ROW_HEIGHT = 44.dp

/** Idle delay before the expanded volume pill collapses when no button is held or tapped. */
internal const val VOLUME_IDLE_COLLAPSE_MS = 5_000L

/** Delay before a held `-` / `+` volume button begins continuous stepping. */
internal const val VOLUME_REPEAT_INITIAL_DELAY_MS = 320L

/** Interval between continuous volume steps while `-` or `+` remains pressed. */
internal const val VOLUME_REPEAT_INTERVAL_MS = 100L

/**
 * One entry in the quick-access row.
 */
internal data class QuickAction(
    val id: String,
    @DrawableRes val icon: Int,
    val label: String,
)

internal val quickActions =
    listOf(
        QuickAction("grid", R.drawable.ic_quick_grid, "Stickers"),
        QuickAction("resize", R.drawable.ic_quick_resize, "Resize keyboard"),
        QuickAction("onehanded", R.drawable.ic_quick_one_handed, "One-handed mode"),
        QuickAction("clipboard", R.drawable.ic_key_clipboard, "Clipboard history"),
        QuickAction("textedit", R.drawable.ic_quick_text_edit, "Text editing"),
        QuickAction("private", R.drawable.ic_quick_private, "Incognito mode"),
        QuickAction("settings", R.drawable.ic_quick_settings, "Keyboard settings"),
    )

/** Cycles one-handed mode from the quick-access bar: Off -> Left -> Right -> Off. */
internal fun nextOneHandedMode(current: OneHandedMode): OneHandedMode =
    when (current) {
        OneHandedMode.OFF -> OneHandedMode.LEFT
        OneHandedMode.LEFT -> OneHandedMode.RIGHT
        OneHandedMode.RIGHT -> OneHandedMode.OFF
    }

internal fun oneHandedStateLabel(mode: OneHandedMode): String =
    when (mode) {
        OneHandedMode.OFF -> "Off"
        OneHandedMode.LEFT -> "Left-handed"
        OneHandedMode.RIGHT -> "Right-handed"
    }

/** The disclosure chevron that sits at the left end of the suggestion strip. */
@Composable
internal fun QuickAccessToggle(
    expanded: Boolean,
    palette: StickyKeysColors,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(motionMs(CHEVRON_TURN_MS), easing = MotionEaseOut),
        label = "quick-chevron",
    )
    val toolbarAccent = StickyKeysTheme.roleColors.toolbarAccent ?: palette.primary
    Box(
        modifier =
            modifier
                .size(32.dp)
                .minimumInteractiveComponentSize()
                .clip(CircleShape)
                .background(
                    if (expanded) toolbarAccent.copy(alpha = 0.18f) else palette.surfaceVariant,
                    CircleShape,
                ).clickable(onClick = onToggle)
                .semantics {
                    role = Role.Button
                    contentDescription = "Quick actions"
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_quick_arrow),
            contentDescription = null,
            tint = if (expanded) toolbarAccent else palette.onSurfaceVariant,
            modifier = Modifier.size(20.dp).rotate(rotation),
        )
    }
}

/**
 * The revealed rows. Collapses to zero height so they cost nothing when closed.
 *
 * Uses a single-pass fade so the IME window does not relayout the host app frame-by-frame.
 */
@Composable
internal fun QuickAccessRow(
    expanded: Boolean,
    palette: StickyKeysColors,
    privateMode: Boolean,
    oneHandedMode: OneHandedMode = OneHandedMode.OFF,
    fieldKind: FieldKind = FieldKind.NORMAL,
    volumeControlsOnLeft: Boolean = false,
    onAction: (QuickAction) -> Unit,
    onMedia: (MediaTransport.Action) -> Unit,
    isMediaPlaying: () -> Boolean,
    modifier: Modifier = Modifier,
    onAdjustVolume: ((Boolean) -> Int?)? = null,
    readVolumePercent: (() -> Int?)? = null,
) {
    AnimatedVisibility(
        visible = expanded,
        enter = fadeIn(tween(motionMs(PANEL_FADE_MS), easing = MotionEaseOut)),
        exit = fadeOut(tween(motionMs(PANEL_FADE_MS), easing = MotionEaseOut)),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            MediaRow(
                palette = palette,
                volumeControlsOnLeft = volumeControlsOnLeft,
                onMedia = onMedia,
                isMediaPlaying = isMediaPlaying,
                onAdjustVolume = onAdjustVolume,
                readVolumePercent = readVolumePercent,
            )
            val quickSurface = StickyKeysTheme.roleColors.toolbarSurface ?: palette.surface
            val quickAccent = StickyKeysTheme.roleColors.toolbarAccent ?: palette.primary
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(QUICK_ROW_HEIGHT)
                        .background(quickSurface)
                        .padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val visibleActions =
                    remember(fieldKind) {
                        quickActions.filter { action ->
                            when {
                                fieldKind.isSensitive && action.id == "clipboard" -> false
                                fieldKind == FieldKind.PIN &&
                                    (action.id == "grid" || action.id == "textedit") -> false
                                else -> true
                            }
                        }
                    }
                visibleActions.forEach { action ->
                    val on =
                        (action.id == "private" && privateMode) ||
                            (action.id == "onehanded" && oneHandedMode != OneHandedMode.OFF)
                    Box(
                        modifier =
                            Modifier
                                .size(36.dp)
                                .minimumInteractiveComponentSize()
                                .clip(CircleShape)
                                .background(
                                    if (on) quickAccent else Color.Transparent,
                                    CircleShape,
                                ).clickable { onAction(action) }
                                .semantics {
                                    role = Role.Button
                                    contentDescription = action.label
                                    when (action.id) {
                                        "private" -> stateDescription = if (on) "On" else "Off"
                                        "onehanded" ->
                                            stateDescription = oneHandedStateLabel(oneHandedMode)
                                    }
                                },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(action.icon),
                            contentDescription = null,
                            tint =
                                if (on) {
                                    palette.onPrimary
                                } else {
                                    StickyKeysTheme.roleColors.toolbarFg ?: palette.onSurface
                                },
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Theme-reactive media pill capsule with circular expanding tap-bursts, spring press,
 * Play/Pause morph, and an expandable corner speaker volume control (`-` / `%` / `+` / close).
 */
@Composable
internal fun MediaRow(
    palette: StickyKeysColors,
    volumeControlsOnLeft: Boolean = false,
    onMedia: (MediaTransport.Action) -> Unit,
    isMediaPlaying: () -> Boolean,
    onAdjustVolume: ((Boolean) -> Int?)? = null,
    readVolumePercent: (() -> Int?)? = null,
) {
    val context = LocalContext.current
    val haptics = LocalHapticsManager.current
    var playing by remember { mutableStateOf(false) }
    var speakerExpanded by remember { mutableStateOf(false) }
    var volumeInteractionToken by remember { mutableIntStateOf(0) }
    var activeVolumeHolds by remember { mutableIntStateOf(0) }
    var volumePercent by remember { mutableStateOf<Int?>(null) }

    val scope = rememberCoroutineScope()
    val adjustVolumeFn: (Boolean) -> Int? =
        onAdjustVolume ?: { raise ->
            MediaTransport.adjustVolume(context, raise = raise, showSystemUi = false)
        }
    val readVolumeFn: () -> Int? =
        readVolumePercent ?: { MediaTransport.getVolumePercent(context) }

    LaunchedEffect(Unit) {
        playing = withContext(Dispatchers.IO) { isMediaPlaying() }
    }

    LaunchedEffect(speakerExpanded, volumeInteractionToken, activeVolumeHolds) {
        if (speakerExpanded && activeVolumeHolds == 0) {
            delay(VOLUME_IDLE_COLLAPSE_MS)
            speakerExpanded = false
        }
    }

    val roleColors = StickyKeysTheme.roleColors
    val capsuleBg = roleColors.toolbarSurface ?: palette.surface
    val capsuleFg = roleColors.toolbarFg
    val capsuleAccent = roleColors.toolbarAccent ?: palette.primary
    val capsuleBorder = palette.outline.copy(alpha = 0.55f)

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(QUICK_ROW_HEIGHT)
                .background(palette.surfaceVariant.copy(alpha = 0.88f))
                .padding(horizontal = 10.dp),
    ) {
        // Centered tactile Media Pill Capsule
        Row(
            modifier =
                Modifier
                    .align(Alignment.Center)
                    .height(34.dp)
                    .clip(RoundedCornerShape(50))
                    .background(capsuleBg)
                    .border(1.dp, capsuleBorder, RoundedCornerShape(50))
                    .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularTapBurstButton(
                size = 30.dp,
                burstColor = capsuleAccent,
                description = "Previous track",
                onPressDown = { haptics?.performSubtleTapHaptic() },
                onClick = { onMedia(MediaTransport.Action.PREVIOUS) },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_media_previous),
                    contentDescription = null,
                    tint = capsuleFg ?: palette.onSurface,
                    modifier = Modifier.size(19.dp),
                )
            }

            CircularTapBurstButton(
                size = 32.dp,
                containerColor = capsuleAccent.copy(alpha = 0.16f),
                burstColor = capsuleAccent,
                description = if (playing) "Pause" else "Play",
                onPressDown = { haptics?.performSubtleTapHaptic() },
                onClick = {
                    onMedia(MediaTransport.Action.PLAY_PAUSE)
                    playing = !playing
                    scope.launch {
                        delay(150L)
                        playing = withContext(Dispatchers.IO) { isMediaPlaying() }
                    }
                },
            ) {
                AnimatedContent(
                    targetState = playing,
                    transitionSpec = {
                        (scaleIn(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn())
                            .togetherWith(scaleOut() + fadeOut())
                    },
                    label = "play-pause-morph",
                ) { isPlayingNow ->
                    val playPauseRes =
                        if (isPlayingNow) {
                            R.drawable.ic_media_pause
                        } else {
                            R.drawable.ic_media_play
                        }
                    Icon(
                        painter = painterResource(playPauseRes),
                        contentDescription = null,
                        tint = capsuleAccent,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            CircularTapBurstButton(
                size = 30.dp,
                burstColor = capsuleAccent,
                description = "Next track",
                onPressDown = { haptics?.performSubtleTapHaptic() },
                onClick = { onMedia(MediaTransport.Action.NEXT) },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_media_next),
                    contentDescription = null,
                    tint = capsuleFg ?: palette.onSurface,
                    modifier = Modifier.size(19.dp),
                )
            }
        }

        // Corner expandable Speaker volume control with explicit close toggle and inline %.
        // Suppresses the OS vertical volume HUD so it never covers these controls on tap/hold,
        // and scopes minimumTouchTargetSize to Zero so adjacent compact buttons never bleed
        // their hit targets onto one another (e.g. Close overlapping Increase volume).
        val baseViewConfig = LocalViewConfiguration.current
        val tightTouchViewConfig =
            remember(baseViewConfig) { ZeroMinTouchTargetViewConfig(baseViewConfig) }
        CompositionLocalProvider(LocalViewConfiguration provides tightTouchViewConfig) {
            Row(
                modifier =
                    Modifier
                        .align(
                            if (volumeControlsOnLeft) {
                                Alignment.CenterStart
                            } else {
                                Alignment.CenterEnd
                            },
                        ).height(34.dp)
                        .clip(RoundedCornerShape(50))
                        .background(capsuleBg)
                        .border(
                            1.dp,
                            if (speakerExpanded) {
                                capsuleAccent.copy(alpha = 0.55f)
                            } else {
                                capsuleBorder
                            },
                            RoundedCornerShape(50),
                        ).animateContentSize(
                            animationSpec =
                                spring(
                                    dampingRatio = Spring.DampingRatioLowBouncy,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                        ).padding(horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                val closeOrOpenButton: @Composable () -> Unit = {
                    CircularTapBurstButton(
                        size = 28.dp,
                        burstColor = capsuleAccent,
                        enforceMinTouchTarget = false,
                        description =
                            if (speakerExpanded) {
                                "Close volume controls"
                            } else {
                                "Volume controls"
                            },
                        onPressDown = { haptics?.performSubtleTapHaptic() },
                        onClick = {
                            if (speakerExpanded) {
                                speakerExpanded = false
                                activeVolumeHolds = 0
                            } else {
                                volumePercent = readVolumeFn()
                                speakerExpanded = true
                                volumeInteractionToken++
                            }
                        },
                    ) {
                        if (speakerExpanded) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                tint = capsuleFg ?: palette.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_volume_speaker),
                                contentDescription = null,
                                tint = capsuleFg ?: palette.onSurfaceVariant,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }

                if (!speakerExpanded) {
                    closeOrOpenButton()
                } else {
                    if (volumeControlsOnLeft) {
                        closeOrOpenButton()
                    }
                    VolumeHoldRepeatButton(
                        size = 30.dp,
                        burstColor = capsuleAccent,
                        description = "Decrease volume",
                        onHoldStart = {
                            activeVolumeHolds++
                            volumeInteractionToken++
                        },
                        onHoldEnd = {
                            activeVolumeHolds = (activeVolumeHolds - 1).coerceAtLeast(0)
                            volumeInteractionToken++
                        },
                        onStep = {
                            volumePercent = adjustVolumeFn(false)
                            haptics?.performVolumeStepHaptic(isUp = false)
                            volumeInteractionToken++
                        },
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_volume_minus),
                            contentDescription = null,
                            tint = capsuleFg ?: palette.onSurface,
                            modifier = Modifier.size(17.dp),
                        )
                    }

                    volumePercent?.let { pct ->
                        Text(
                            text = "$pct%",
                            fontFamily = FluxMono,
                            fontSize = 10.sp,
                            color = capsuleFg ?: palette.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }

                    VolumeHoldRepeatButton(
                        size = 30.dp,
                        burstColor = capsuleAccent,
                        description = "Increase volume",
                        onHoldStart = {
                            activeVolumeHolds++
                            volumeInteractionToken++
                        },
                        onHoldEnd = {
                            activeVolumeHolds = (activeVolumeHolds - 1).coerceAtLeast(0)
                            volumeInteractionToken++
                        },
                        onStep = {
                            volumePercent = adjustVolumeFn(true)
                            haptics?.performVolumeStepHaptic(isUp = true)
                            volumeInteractionToken++
                        },
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_volume_plus),
                            contentDescription = null,
                            tint = capsuleAccent,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    if (!volumeControlsOnLeft) {
                        closeOrOpenButton()
                    }
                }
            }
        }
    }
}

/**
 * Press-and-hold volume stepper driven directly by [pointerInput] so minor thumb drift or
 * parent layout animation never cancels the hold gesture.
 *
 * Fires [onStep] immediately on pointer down, waits [VOLUME_REPEAT_INITIAL_DELAY_MS], then
 * repeats every [VOLUME_REPEAT_INTERVAL_MS] until release or cancellation.
 */
@Composable
private fun VolumeHoldRepeatButton(
    size: Dp,
    burstColor: Color,
    description: String,
    onHoldStart: () -> Unit,
    onHoldEnd: () -> Unit,
    onStep: () -> Unit,
    content: @Composable () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val burstProgress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val currentOnStep by rememberUpdatedState(onStep)
    val currentOnHoldStart by rememberUpdatedState(onHoldStart)
    val currentOnHoldEnd by rememberUpdatedState(onHoldEnd)

    val triggerBurst: () -> Unit = {
        scope.launch {
            burstProgress.snapTo(0f)
            burstProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 220, easing = MotionEaseOut),
            )
        }
    }

    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec =
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        label = "volume-btn-scale",
    )

    Box(
        modifier =
            Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.clip(CircleShape)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        pressed = true
                        currentOnHoldStart()
                        try {
                            triggerBurst()
                            currentOnStep()
                            val releasedEarly =
                                withTimeoutOrNull(VOLUME_REPEAT_INITIAL_DELAY_MS) {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change =
                                            event.changes.firstOrNull { it.id == down.id }
                                                ?: return@withTimeoutOrNull true
                                        change.consume()
                                        if (!change.pressed) return@withTimeoutOrNull true
                                    }
                                    @Suppress("UNREACHABLE_CODE")
                                    true
                                } ?: false
                            if (!releasedEarly) {
                                while (true) {
                                    triggerBurst()
                                    currentOnStep()
                                    val released =
                                        withTimeoutOrNull(VOLUME_REPEAT_INTERVAL_MS) {
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val change =
                                                    event.changes.firstOrNull { it.id == down.id }
                                                        ?: return@withTimeoutOrNull true
                                                change.consume()
                                                if (!change.pressed) return@withTimeoutOrNull true
                                            }
                                            @Suppress("UNREACHABLE_CODE")
                                            true
                                        } ?: false
                                    if (released) break
                                }
                            }
                        } finally {
                            pressed = false
                            currentOnHoldEnd()
                        }
                    }
                }.semantics {
                    role = Role.Button
                    contentDescription = description
                    onClick {
                        currentOnStep()
                        true
                    }
                },
        contentAlignment = Alignment.Center,
    ) {
        val p = burstProgress.value
        if (p > 0f && p < 1f) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val radius = (this.size.minDimension * 0.5f) * (0.35f + 0.65f * p)
                drawCircle(
                    color = burstColor.copy(alpha = (1f - p) * 0.34f),
                    radius = radius,
                )
            }
        }
        content()
    }
}

/**
 * Tactile circular button with spring scale (`0.90f`), 1:1 pointer-down haptic trigger,
 * and an expanding circular tap-burst ripple.
 */
private class ZeroMinTouchTargetViewConfig(
    private val delegate: ViewConfiguration,
) : ViewConfiguration by delegate {
    override val minimumTouchTargetSize: DpSize = DpSize.Zero
}

@Composable
private fun CircularTapBurstButton(
    size: Dp,
    burstColor: Color,
    description: String,
    onPressDown: () -> Unit,
    onClick: () -> Unit,
    containerColor: Color = Color.Transparent,
    enforceMinTouchTarget: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val burstProgress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(interaction) {
        interaction.interactions.collect { event ->
            if (event is PressInteraction.Press) {
                onPressDown()
                scope.launch {
                    burstProgress.snapTo(0f)
                    burstProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 280, easing = MotionEaseOut),
                    )
                }
            }
        }
    }

    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec =
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        label = "media-btn-scale",
    )

    Box(
        modifier =
            Modifier
                .size(size)
                .then(
                    if (enforceMinTouchTarget) {
                        Modifier.minimumInteractiveComponentSize()
                    } else {
                        Modifier
                    },
                ).graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.clip(CircleShape)
                .background(containerColor, CircleShape)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val p = burstProgress.value
        if (p > 0f && p < 1f) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val radius = (this.size.minDimension * 0.5f) * (0.35f + 0.65f * p)
                drawCircle(
                    color = burstColor.copy(alpha = (1f - p) * 0.34f),
                    radius = radius,
                )
            }
        }
        content()
    }
}
