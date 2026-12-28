// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.theme.DOCK_EXPAND_MS
import com.uncoalesced.stickykeys.keyboardcore.theme.MotionEaseOut
import com.uncoalesced.stickykeys.keyboardcore.theme.SCREEN_FADE_MS
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.motionMs
import com.uncoalesced.stickykeys.navigation.TopLevelDestinations

private val TEST_KEYBOARD_FAB_ROUTES =
    setOf(
        TopLevelDestinations.KEYBOARD,
        "theme_editor",
        "voice_settings",
        TopLevelDestinations.SETTINGS,
        "manage_categories",
    )

private val TEST_FAB_SIZE = 50.dp
private val TEST_FAB_ICON_SIZE = 24.dp
private val TEST_FAB_SHAPE = RoundedCornerShape(14.dp)
private val TEST_OVERLAY_CARD_SHAPE = RoundedCornerShape(16.dp)
private const val TEST_FAB_HIDDEN_SCALE = 0.85f
private const val TEST_OVERLAY_SCRIM_ALPHA = 0.38f
private const val TEST_KEYBOARD_DESC = "Test keyboard"
private const val TEST_KEYBOARD_PLACEHOLDER = "Type or glide to test your keyboard..."
private const val TEST_OVERLAY_CLEAR_DESC = "Clear test text"
private const val TEST_OVERLAY_CLOSE_DESC = "Close test keyboard"
private const val TEST_OVERLAY_SCRIM_LABEL = "Dismiss test keyboard"

/**
 * Returns whether the bottom-left Test Keyboard FAB should be shown for [route].
 *
 * Uses an explicit allowlist so full-screen image/video editors, the Stickers screen's
 * full-width bottom import bar, the dedicated live keyboard preview, the layout editor's
 * fixed bottom-left Save Layout button, and any future canvas routes never risk an
 * overlapping floating button.
 */
internal fun shouldShowTestKeyboardFab(route: String?): Boolean =
    route != null && route in TEST_KEYBOARD_FAB_ROUTES

/**
 * Compact bottom-left rounded-square action button that launches [KeyboardTestOverlay]
 * so users can try the live FluxBoard IME immediately without leaving the current screen.
 */
@Composable
fun TestKeyboardFab(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticsManager.current
    val animMs = motionMs(DOCK_EXPAND_MS)
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter =
            fadeIn(tween(animMs, easing = MotionEaseOut)) +
                scaleIn(
                    animationSpec = tween(animMs, easing = MotionEaseOut),
                    initialScale = TEST_FAB_HIDDEN_SCALE,
                ),
        exit =
            fadeOut(tween(animMs, easing = MotionEaseOut)) +
                scaleOut(
                    animationSpec = tween(animMs, easing = MotionEaseOut),
                    targetScale = TEST_FAB_HIDDEN_SCALE,
                ),
    ) {
        Surface(
            onClick = {
                haptics?.performKeyPressHaptic()
                onClick()
            },
            shape = TEST_FAB_SHAPE,
            color = StickyKeysTheme.colors.primary,
            contentColor = StickyKeysTheme.colors.onPrimary,
            border = BorderStroke(1.dp, StickyKeysTheme.colors.primaryVariant.copy(alpha = 0.5f)),
            shadowElevation = 6.dp,
            modifier =
                Modifier
                    .size(TEST_FAB_SIZE)
                    .semantics {
                        contentDescription = TEST_KEYBOARD_DESC
                        role = Role.Button
                    },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.ic_nav_keyboard),
                    contentDescription = null,
                    tint = StickyKeysTheme.colors.onPrimary,
                    modifier = Modifier.size(TEST_FAB_ICON_SIZE),
                )
            }
        }
    }
}

/**
 * Translucent scrim with a bottom-anchored input bar riding above the live IME.
 *
 * Keeps the underlying screen (such as Theme Gallery or Theme Studio) partially visible
 * while the user tests typing or gliding on the active FluxBoard keyboard.
 */
@Composable
fun KeyboardTestOverlay(
    visible: Boolean,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticsManager.current
    val animMs = motionMs(SCREEN_FADE_MS)
    val scrimInteraction = remember { MutableInteractionSource() }
    val barInteraction = remember { MutableInteractionSource() }

    var wasVisible by remember { mutableStateOf(false) }

    val dismiss: () -> Unit = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onDismiss()
    }

    // Runs outside AnimatedVisibility so programmatic closes (e.g. route changes under
    // reduced motion) still release focus and hide the IME even if content unmounts at 0 ms.
    LaunchedEffect(visible) {
        if (wasVisible && !visible) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
        wasVisible = visible
    }

    BackHandler(enabled = visible) {
        dismiss()
    }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxSize(),
        enter = fadeIn(tween(animMs, easing = MotionEaseOut)),
        exit = fadeOut(tween(animMs, easing = MotionEaseOut)),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = TEST_OVERLAY_SCRIM_ALPHA))
                    .clickable(
                        interactionSource = scrimInteraction,
                        indication = null,
                        onClickLabel = TEST_OVERLAY_SCRIM_LABEL,
                        onClick = dismiss,
                    ),
        ) {
            Surface(
                shape = TEST_OVERLAY_CARD_SHAPE,
                color = StickyKeysTheme.colors.surface,
                contentColor = StickyKeysTheme.colors.onSurface,
                border = BorderStroke(1.dp, StickyKeysTheme.colors.outline),
                shadowElevation = 10.dp,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .animateEnterExit(
                            enter =
                                slideInVertically(tween(animMs, easing = MotionEaseOut)) { it / 2 },
                            exit =
                                slideOutVertically(
                                    tween(animMs, easing = MotionEaseOut),
                                ) { it / 2 },
                        ).clickable(
                            interactionSource = barInteraction,
                            indication = null,
                            onClick = {},
                        ),
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.ic_nav_keyboard),
                        contentDescription = null,
                        tint = StickyKeysTheme.colors.accentText,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Box(
                        modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.text.isEmpty()) {
                            Text(
                                text = TEST_KEYBOARD_PLACEHOLDER,
                                style = StickyKeysTheme.typography.bodyLarge,
                                color = StickyKeysTheme.colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = value,
                            onValueChange = onValueChange,
                            textStyle =
                                StickyKeysTheme.typography.bodyLarge.copy(
                                    color = StickyKeysTheme.colors.onSurface,
                                ),
                            cursorBrush = SolidColor(StickyKeysTheme.colors.accentText),
                            maxLines = 3,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { dismiss() }),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester),
                        )
                    }
                    if (value.text.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                haptics?.performDetentTick()
                                onValueChange(TextFieldValue(""))
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = TEST_OVERLAY_CLEAR_DESC,
                                tint = StickyKeysTheme.colors.onSurfaceVariant,
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            haptics?.performDetentTick()
                            dismiss()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = TEST_OVERLAY_CLOSE_DESC,
                            tint = StickyKeysTheme.colors.onSurface,
                        )
                    }
                }
            }

            // Keyed on visible inside AnimatedVisibility so the BasicTextField node is
            // attached first and rapid close/reopen during exit still re-requests focus.
            LaunchedEffect(visible) {
                if (visible) {
                    focusRequester.requestFocus()
                    keyboardController?.show()
                }
            }
        }
    }
}
