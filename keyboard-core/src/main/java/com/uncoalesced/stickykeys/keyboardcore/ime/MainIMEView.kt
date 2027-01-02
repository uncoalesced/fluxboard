// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.os.Build
import android.view.View
import android.view.WindowInsetsController
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.LocalAnimatorScale
import com.uncoalesced.stickykeys.keyboardcore.theme.MotionEaseOut
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.TypeScale
import com.uncoalesced.stickykeys.keyboardcore.theme.motionMs
import com.uncoalesced.stickykeys.keyboardcore.theme.rememberSystemAnimatorScale
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceSessionState
import com.uncoalesced.stickykeys.stickercore.data.file.StickerFileManager
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Short enough not to sit between the user and their keyboard. */
internal const val MODE_TRANSITION_MS = 150

private val IdleVoiceStateFlow: StateFlow<VoiceSessionState> =
    MutableStateFlow(VoiceSessionState.Idle)

/**
 * The mode-intercepting wrapper around the real [KeyboardController], allocated once.
 *
 * This object used to be built fresh on every recomposition and handed straight to
 * [TypingKeyboardView], whose `KeyboardController` parameter Compose cannot prove stable. A
 * new instance each time meant the entire typing view was invalidated on any state change, so
 * per-key skipping never got a chance to apply. It writes through [appModeState] instead of
 * capturing the mode by value, which is what lets a single instance stay correct.
 */
@Composable
internal fun rememberInterceptingController(
    delegate: KeyboardController,
    appModeState: MutableState<AppMode>,
): KeyboardController =
    remember(delegate, appModeState) {
        object : KeyboardController {
            override val phantomSpace
                get() = delegate.phantomSpace

            override val allowsAutoSpace
                get() = delegate.allowsAutoSpace

            override fun commitText(text: String) = delegate.commitText(text)

            override fun setComposingText(text: String) = delegate.setComposingText(text)

            override fun finishComposingText() = delegate.finishComposingText()

            override fun textBeforeCursor(maxChars: Int): String =
                delegate.textBeforeCursor(maxChars)

            override fun readTextBeforeCursorOrNull(maxChars: Int): String? =
                delegate.readTextBeforeCursorOrNull(maxChars)

            override fun replaceTextBeforeCursor(
                charCount: Int,
                replacement: String,
            ) = delegate.replaceTextBeforeCursor(charCount, replacement)

            override fun sendDelete() = delegate.sendDelete()

            override fun deleteBefore(charCount: Int) = delegate.deleteBefore(charCount)

            override fun sendEnter() = delegate.sendEnter()

            override fun switchMode(mode: AppMode) {
                appModeState.value = mode
                delegate.switchMode(mode)
            }

            override fun moveCursor(
                move: CursorMove,
                extend: Boolean,
            ) = delegate.moveCursor(move, extend)

            override val hasSelection: StateFlow<Boolean>
                get() = delegate.hasSelection

            override val hasClipboardContent: StateFlow<Boolean>
                get() = delegate.hasClipboardContent

            override fun refreshEditState() = delegate.refreshEditState()

            override fun performEditAction(actionId: Int) = delegate.performEditAction(actionId)

            override fun showInputMethodPicker() = delegate.showInputMethodPicker()
        }
    }

@Composable
fun MainIMEView(
    keyboardController: KeyboardController,
    typingViewModel: TypingViewModel,
    clipboardIMEViewModel: ClipboardIMEViewModel,
    emojiPickerViewModel: EmojiPickerViewModel,
    fileManager: StickerFileManager,
    onStickerClick: (Sticker) -> Unit,
    voiceState: StateFlow<VoiceSessionState> = IdleVoiceStateFlow,
    onMicClick: () -> Unit = {},
    onVoiceStopClick: () -> Unit = {},
    onVoiceCancelClick: () -> Unit = {},
) {
    MainIMEView(
        keyboardController = keyboardController,
        typingViewModel = typingViewModel,
        clipboardIMEViewModelProvider = { clipboardIMEViewModel },
        emojiPickerViewModelProvider = { emojiPickerViewModel },
        fileManagerProvider = { fileManager },
        onStickerClick = onStickerClick,
        voiceState = voiceState,
        onMicClick = onMicClick,
        onVoiceStopClick = onVoiceStopClick,
        onVoiceCancelClick = onVoiceCancelClick,
    )
}

@Composable
fun MainIMEView(
    keyboardController: KeyboardController,
    typingViewModel: TypingViewModel,
    clipboardIMEViewModelProvider: () -> ClipboardIMEViewModel,
    emojiPickerViewModelProvider: () -> EmojiPickerViewModel,
    fileManagerProvider: () -> StickerFileManager,
    onStickerClick: (Sticker) -> Unit,
    voiceState: StateFlow<VoiceSessionState> = IdleVoiceStateFlow,
    onMicClick: () -> Unit = {},
    onVoiceStopClick: () -> Unit = {},
    onVoiceCancelClick: () -> Unit = {},
) {
    val appModeState = remember { mutableStateOf(AppMode.TYPING) }
    val currentAppMode = appModeState.value
    val activeTheme by typingViewModel.activeTheme.collectAsState()

    val interceptingController = rememberInterceptingController(keyboardController, appModeState)

    // A new field means the keyboard, whatever panel was open over the last one.
    //
    // Every other latch is already session-scoped -- shift, caps lock, the symbols page, the
    // quick-access row -- and the app mode was the one that was not. Observed on device:
    // opening clipboard history and then tapping a different text field left the clipboard
    // panel sitting over the new field, with no way to type into it until the user found their
    // way back. Keyed on the session counter rather than on the mode so that switching panels
    // by hand is untouched.
    val inputSession by typingViewModel.inputSession.collectAsState()
    LaunchedEffect(inputSession) {
        appModeState.value = AppMode.TYPING
    }

    // Panels edit through this keyboard's own controller, so their edits look predicted and
    // onUpdateSelection never resyncs. Without one read on the way back, a glide offer still in
    // the strip sizes its replace to the glide and deletes the emoji just sent. One bounded read
    // per panel visit, never per key.
    val leftTyping = remember { mutableStateOf(false) }
    LaunchedEffect(currentAppMode) {
        if (currentAppMode != AppMode.TYPING) {
            leftTyping.value = true
        } else if (leftTyping.value) {
            leftTyping.value = false
            typingViewModel.onEditorContextChanged(
                interceptingController.textBeforeCursor(WORD_CONTEXT_CHARS),
            )
        }
    }

    // Sizing is read once, here, and published to every mode. rememberImePanelHeight() is
    // called from five different views and none of them should have to know about preferences
    // to be the right height.
    val heightPercent by typingViewModel.keyboardHeightPercent.collectAsState()
    val bottomPaddingDp by typingViewModel.keyboardBottomPaddingDp.collectAsState()
    val numberRowShown by typingViewModel.showNumberRow.collectAsState()
    val arrowRowShown by typingViewModel.showArrowRow.collectAsState()
    val keySizePercent by typingViewModel.keySizePercent.collectAsState()
    val showKeyHints by typingViewModel.showKeyHints.collectAsState()
    // Session-scoped, and cleared by the view model along with every other latch when a new
    // field is focused -- see TypingViewModel.resizeMode.

    val panelMetrics =
        remember(
            heightPercent,
            bottomPaddingDp,
            numberRowShown,
            arrowRowShown,
            keySizePercent,
            showKeyHints,
        ) {
            ImePanelMetrics(
                heightScale = heightPercent / 100f,
                keyScale = keySizePercent / 100f,
                bottomPadding = bottomPaddingDp.dp,
                // Not gated on the mode, and that is the fix rather than an oversight.
                //
                // This used to read `numberRowShown && currentAppMode == AppMode.TYPING`, whose
                // comment claimed it stopped a mode switch resizing the window. Measured on
                // device, it caused exactly that: with the number row on -- the default --
                // typing was 956px and the emoji picker, clipboard and text-edit panels were
                // 830px, a 126px jump on every switch, which is precisely
                // `ime_number_row_height`. Opening the picker shrank the IME window and closing
                // it grew it back, shoving the host app's content down and up each time.
                //
                // The other modes now get the same height whether or not they draw a digit row,
                // which is what `dimens.xml` says the value is for: one number, every mode, so
                // switching changes what is drawn and never how tall the window is.
                showNumberRow = numberRowShown,
                showArrowRow = arrowRowShown,
                showKeyHints = showKeyHints,
            )
        }

    // Read once here and handed down as a static local, so the ~80 keys below it look the value
    // up rather than each asking the system for it.
    val animatorScale = rememberSystemAnimatorScale()

    CompositionLocalProvider(
        LocalImePanelMetrics provides panelMetrics,
        LocalAnimatorScale provides animatorScale,
    ) {
        StickyKeysTheme(
            darkTheme = activeTheme?.isLight?.not() ?: true,
            typeScale = activeTheme?.typeScale ?: TypeScale.MEDIUM,
            customColors = activeTheme?.colors,
            keyStyle = activeTheme?.keyStyle ?: KeyStyle.Default,
            roleColors =
                activeTheme?.roleColors
                    ?: com.uncoalesced.stickykeys.keyboardcore.theme
                        .KeyRoleColors(),
            backgroundGradient =
                com.uncoalesced.stickykeys.keyboardcore.theme.BackgroundGradient(
                    colors = activeTheme?.backgroundGradientColors.orEmpty(),
                    angleDegrees = activeTheme?.backgroundGradientAngle ?: 135f,
                ),
            decorationId = activeTheme?.decorationId,
        ) {
            // Hold the panel above the gesture bar.
            //
            // An IME window is anchored to the bottom of the screen and, under the edge-to-edge
            // behaviour that targetSdk 35+ enforces, extends *behind* the navigation bar rather
            // than being inset out of it. Nothing in this project consumed insets anywhere, so
            // the bottom key row was drawn underneath the gesture pill: the two shared the same
            // pixels, and a swipe there hit whichever won the gesture race.
            //
            // Padding here rather than inside each mode's own view for two reasons: it is the one
            // place all three modes pass through, and it grows the window instead of shrinking the
            // keys -- `rememberImePanelHeight()` stays the height of the *content*, so the panel
            // keeps its usable size and the strip below it is what gets added.
            //
            // The background is painted outside the padding so that strip is opaque keyboard
            // surface; left transparent it showed the host app through the gap.
            // Keep the system keyboard-hide chevron and globe icons legible over the strip
            // painted behind the navigation bar. Keyed on background luminance rather than
            // `isLight` so light-key themes on a dark tray (e.g. Ceramic Mechanical) keep
            // light icons while light-ground themes get dark ones.
            val hostView = LocalView.current
            val lightNavBar = StickyKeysTheme.colors.background.luminance() > 0.5f
            LaunchedEffect(hostView, lightNavBar) {
                applyLightNavigationBarAppearance(hostView, lightNavBar)
            }

            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(StickyKeysTheme.colors.background)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(bottom = panelMetrics.bottomPadding),
            ) {
                // The resize bar sits above the panel and the panel keeps its own height, so
                // the two stack rather than the bar eating key space.
                Column(modifier = Modifier.fillMaxWidth()) {
                    // The three modes are the same height, so a crossfade reads as the surface changing
                    // contents rather than the window jumping. Sliding would fight the IME window, which
                    // is anchored to the bottom of the screen; a fade is the honest motion here.
                    val modeFadeMs = motionMs(MODE_TRANSITION_MS)
                    AnimatedContent(
                        targetState = currentAppMode,
                        // No size animation, and that is the important half of this spec. The
                        // modes share the panel height, but the typing view also carries the
                        // quick-access rows above the panel, so with those open it is taller
                        // than the emoji picker. The default SizeTransform animated that
                        // difference, which in a WRAP_CONTENT IME window means resizing the
                        // window and relaying out the host app on every frame of the switch.
                        // Snapping makes it at most one resize, under a fade.
                        transitionSpec = {
                            val fadeMs = modeFadeMs
                            fadeIn(animationSpec = tween(fadeMs, easing = MotionEaseOut))
                                .togetherWith(
                                    fadeOut(animationSpec = tween(fadeMs, easing = MotionEaseOut)),
                                ).using(SizeTransform(clip = false) { _, _ -> snap() })
                        },
                        label = "ime-mode",
                    ) { targetMode ->
                        when (targetMode) {
                            AppMode.TYPING -> {
                                TypingKeyboardView(
                                    keyboardController = interceptingController,
                                    typingViewModel = typingViewModel,
                                    voiceState = voiceState,
                                    onMicClick = onMicClick,
                                    onVoiceStopClick = onVoiceStopClick,
                                    onVoiceCancelClick = onVoiceCancelClick,
                                )
                            }
                            AppMode.EMOJI_PICKER, AppMode.STICKER_PICKER -> {
                                val emojiPickerViewModel =
                                    remember(emojiPickerViewModelProvider) {
                                        emojiPickerViewModelProvider()
                                    }
                                val fileManager =
                                    remember(fileManagerProvider) {
                                        fileManagerProvider()
                                    }
                                LaunchedEffect(Unit) {
                                    if (targetMode == AppMode.STICKER_PICKER) {
                                        emojiPickerViewModel.openAtStickersTab()
                                    } else {
                                        emojiPickerViewModel.openAtDefaultTab()
                                    }
                                }
                                EmojiPickerView(
                                    viewModel = emojiPickerViewModel,
                                    fileManager = fileManager,
                                    onEmojiClick = { glyph ->
                                        // Recorded before the commit so the Recent tab is already
                                        // correct if the user reopens the picker immediately.
                                        emojiPickerViewModel.onEmojiUsed(glyph)
                                        typingViewModel.onEmojiCommitted(glyph)
                                        // Committed as plain text; the platform's emoji font draws
                                        // it. Deliberately no mode switch afterwards -- picking one
                                        // emoji is almost always followed by picking another.
                                        interceptingController.commitText(glyph)
                                    },
                                    onEmoticonClick = { interceptingController.commitText(it) },
                                    // Stays open, like the two above it. Sending a sticker used
                                    // to switch straight back to the keyboard, so the panel shut
                                    // itself after one use and a second sticker meant reopening
                                    // the picker and finding the tab again. Reported as the
                                    // sticker screen exiting on its own, and it was this line.
                                    //
                                    // The exits are the back arrow and the ABC chip, which is
                                    // true of every other panel here. A panel that closes itself
                                    // on use is the odd one out, and it also made the picker the
                                    // only surface where the way out was "do the thing it is
                                    // for".
                                    onStickerClick = { onStickerClick(it) },
                                    onBackToKeyboard = {
                                        interceptingController.switchMode(AppMode.TYPING)
                                    },
                                    // Deletes without leaving the picker. Routed through the
                                    // controller rather than the typing model because there is no
                                    // word being tracked here -- an emoji is a committed glyph, not
                                    // a letter in progress.
                                    onBackspace = { interceptingController.sendDelete() },
                                    onOpenSearch = {
                                        emojiPickerViewModel.clearSearch()
                                        interceptingController.switchMode(AppMode.EMOJI_SEARCH)
                                    },
                                    modifier = Modifier.height(rememberImePanelHeight()),
                                )
                            }
                            AppMode.EMOJI_SEARCH -> {
                                val emojiPickerViewModel =
                                    remember(emojiPickerViewModelProvider) {
                                        emojiPickerViewModelProvider()
                                    }
                                val searchController =
                                    remember(
                                        interceptingController,
                                        emojiPickerViewModel,
                                    ) {
                                        SearchQueryKeyboardController(
                                            delegate = interceptingController,
                                            updateQuery = { transform ->
                                                emojiPickerViewModel.onSearchQueryChanged(
                                                    transform(
                                                        emojiPickerViewModel.searchQuery.value,
                                                    ),
                                                )
                                            },
                                            onSwitchMode = { mode ->
                                                emojiPickerViewModel.clearSearch()
                                                interceptingController.switchMode(mode)
                                            },
                                        )
                                    }
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    EmojiSearchOverlay(
                                        viewModel = emojiPickerViewModel,
                                        onEmojiSelect = { glyph ->
                                            emojiPickerViewModel.onEmojiUsed(glyph)
                                            typingViewModel.onEmojiCommitted(glyph)
                                            interceptingController.commitText(glyph)
                                        },
                                        onBackToPicker = {
                                            emojiPickerViewModel.clearSearch()
                                            interceptingController.switchMode(AppMode.EMOJI_PICKER)
                                        },
                                        onDone = {
                                            emojiPickerViewModel.clearSearch()
                                            interceptingController.switchMode(AppMode.TYPING)
                                        },
                                    )
                                    TypingKeyboardView(
                                        keyboardController = searchController,
                                        typingViewModel = typingViewModel,
                                        isEmojiSearchKeyboard = true,
                                    )
                                }
                            }
                            AppMode.TEXT_EDIT -> {
                                TextEditPanel(
                                    controller = interceptingController,
                                    palette = StickyKeysTheme.colors,
                                    onBackToKeyboard = {
                                        interceptingController.switchMode(AppMode.TYPING)
                                    },
                                    modifier = Modifier.height(rememberImePanelHeight()),
                                    backgroundImagePath = activeTheme?.backgroundImagePath,
                                    backgroundImageOpacity =
                                        (activeTheme?.keyStyle ?: KeyStyle.Default)
                                            .backgroundImageOpacity,
                                    imageOverlayOpacity =
                                        activeTheme?.imageOverlayOpacity ?: 0.4f,
                                )
                            }
                            AppMode.CLIPBOARD -> {
                                val clipboardIMEViewModel =
                                    remember(clipboardIMEViewModelProvider) {
                                        clipboardIMEViewModelProvider()
                                    }
                                ClipboardIMEView(
                                    viewModel = clipboardIMEViewModel,
                                    onPasteText = { text ->
                                        interceptingController.commitText(text)
                                        typingViewModel.onClipPasted()
                                        interceptingController.switchMode(AppMode.TYPING)
                                    },
                                    onBackToKeyboard = {
                                        interceptingController.switchMode(AppMode.TYPING)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun applyLightNavigationBarAppearance(
    view: View,
    lightIcons: Boolean,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val controller = view.windowInsetsController ?: return
        val mask = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        controller.setSystemBarsAppearance(if (lightIcons) mask else 0, mask)
    } else {
        val root = view.rootView ?: return

        @Suppress("DEPRECATION")
        val flag = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        @Suppress("DEPRECATION")
        val current = root.systemUiVisibility
        @Suppress("DEPRECATION")
        root.systemUiVisibility = if (lightIcons) current or flag else current and flag.inv()
    }
}
