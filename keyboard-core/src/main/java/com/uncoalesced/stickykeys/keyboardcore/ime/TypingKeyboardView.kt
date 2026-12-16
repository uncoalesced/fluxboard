// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.R
import com.uncoalesced.stickykeys.keyboardcore.clipboard.visibleClip
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.TypeScale
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private val IdleTypingVoiceState: StateFlow<VoiceSessionState> =
    MutableStateFlow(VoiceSessionState.Idle)

@Composable
fun TypingKeyboardView(
    keyboardController: KeyboardController,
    typingViewModel: TypingViewModel,
    voiceState: StateFlow<VoiceSessionState> = IdleTypingVoiceState,
    onMicClick: () -> Unit = {},
    onVoiceStopClick: () -> Unit = {},
    onVoiceCancelClick: () -> Unit = {},
) {
    // Held as a MutableState rather than a `by` local so the key-press handler can be
    // remembered once and still read the current mode -- capturing the mode by value would
    // reallocate the handler, and with it every key, on each mode change.
    val modeState = remember { mutableStateOf(KeyboardMode.LETTERS_LOWER) }
    val mode = modeState.value
    val activeLayoutConfig by typingViewModel.activeLayout.collectAsState()

    val showNumberRow by typingViewModel.showNumberRow.collectAsState()

    // Collapsed by default: the row is a disclosure, and leaving it open would permanently
    // cost the panel its height for six buttons most sessions never touch.
    var quickExpanded by remember { mutableStateOf(false) }

    // Null when nothing is being announced. Holds the label of the stubbed feature so one
    // notice serves translate, grammar and voice rather than three near-identical ones.
    var comingSoon by remember { mutableStateOf<String?>(null) }

    // Recomputed only when the layout, the letter case or the number-row setting actually
    // changes. Rebuilding this list on every recomposition handed the key grid a fresh List
    // each keystroke, which is enough on its own to stop it skipping.
    val fieldKind by typingViewModel.fieldKind.collectAsState()
    val shouldAutoCapitalize by typingViewModel.shouldAutoCapitalize.collectAsState()
    val englishVariant by typingViewModel.englishVariant.collectAsState()
    val currencySymbol = englishVariant.currencySymbol
    // A number field's own column, or everything a number can take when the pad was opened
    // from the 1234 key in a text field.
    val numberFieldColumn by typingViewModel.numpadColumn.collectAsState()
    val numpadSymbols =
        numberFieldColumn ?: remember(englishVariant) {
            fullNumpadColumn(englishVariant.decimalSeparator)
        }

    val keyRows =
        remember(
            activeLayoutConfig,
            mode,
            showNumberRow,
            fieldKind,
            shouldAutoCapitalize,
            currencySymbol,
            englishVariant,
        ) {
            if (fieldKind == FieldKind.PIN) {
                return@remember KeyboardRows(KeyboardLayouts.pinRows)
            }
            if (mode == KeyboardMode.NUMPAD) {
                return@remember KeyboardRows(KeyboardLayouts.numpadRows)
            }
            val isLetterMode =
                mode == KeyboardMode.LETTERS_LOWER ||
                    mode == KeyboardMode.LETTERS_UPPER ||
                    mode == KeyboardMode.LETTERS_CAPS_LOCK
            if (isLetterMode) {
                val isUpper =
                    mode == KeyboardMode.LETTERS_UPPER || mode == KeyboardMode.LETTERS_CAPS_LOCK
                val letters =
                    activeLayoutConfig.rows.map { row ->
                        row.map { key ->
                            if (key.output.length == 1 && key.output.first().isLetter()) {
                                key.copy(
                                    output =
                                        if (isUpper) {
                                            key.output.uppercase(englishVariant.locale)
                                        } else {
                                            key.output.lowercase(englishVariant.locale)
                                        },
                                )
                            } else {
                                key
                            }
                        }
                    }
                // Prepended at render time rather than baked into the layout, so toggling the
                // setting does not rewrite the user's saved layout -- and so the symbol pages,
                // whose own first row is already digits, never get a duplicate.
                //
                // While shift is armed the row shows each digit's shifted symbol, matching the
                // reference and every hardware keyboard. Substituted rather than transformed,
                // so the symbols are real keys: pressing one consumes a one-shot shift through
                // the same branch as any other key, with no special case for the digit row.
                // Automatic sentence-start shift is the exception; see showsShiftedDigits.
                val digits = KeyboardLayouts.numberRowFor(mode, shouldAutoCapitalize)
                KeyboardRows(
                    if (showNumberRow) listOf(digits) + letters else letters,
                )
            } else {
                // Read from the layout, not from a hardcoded table converted on the fly. The
                // symbol pages used to live outside KeyboardLayoutConfig entirely, which is
                // the single reason they could not be remapped, weighted, or given the corner
                // hints and long-press alternates the letter pages have had all along.
                // The currency key shows the local symbol. Swapped in here rather than stored,
                // so a saved layout never freezes one locale's currency into itself.
                KeyboardRows(
                    withLocalCurrency(
                        KeyboardLayouts.symbolRowsForMode(mode, activeLayoutConfig),
                        currencySymbol,
                    ),
                )
            }
        }

    val suggestions by typingViewModel.suggestions.collectAsState()
    val undoState by typingViewModel.undoState.collectAsState()
    val clipChip by typingViewModel.clipChip.collectAsState()
    val incognito by typingViewModel.incognito.collectAsState()
    val privateMode by typingViewModel.privateMode.collectAsState()
    val shownClip = visibleClip(clipChip, incognito, fieldKind)
    val clipPreview = remember(shownClip) { shownClip?.let(::formatClipChipLabel) }
    val activeTheme by typingViewModel.activeTheme.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(clipChip) {
        if (clipChip != null) {
            val remaining = typingViewModel.expireStaleClip(System.currentTimeMillis())
            if (remaining > 0L) {
                kotlinx.coroutines.delay(remaining)
                typingViewModel.expireStaleClip(System.currentTimeMillis())
            }
        }
    }

    val coroutineScope = rememberCoroutineScope()

    val panelHeight = rememberImePanelHeight()
    val stripHeight = dimensionResource(R.dimen.suggestion_strip_height)
    val contentPadding = dimensionResource(R.dimen.ime_content_padding)

    // Decoded off the main thread and downsampled to the strip it is drawn into, rather
    // than a full-resolution decode inside remember during composition.
    val bgPath = activeTheme?.backgroundImagePath
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val bgWidthPx = with(density) { configuration.screenWidthDp.dp.roundToPx() }
    val bgHeightPx = with(density) { panelHeight.roundToPx() }
    val bgBitmap = rememberBackgroundBitmap(bgPath, bgWidthPx, bgHeightPx)

    val onKeyPress =
        rememberKeyPressHandler(
            keyboardController = keyboardController,
            typingViewModel = typingViewModel,
            coroutineScope = coroutineScope,
            modeState = modeState,
        )

    val onTouchPress =
        rememberTouchKeyPressHandler(
            keyboardController = keyboardController,
            typingViewModel = typingViewModel,
            coroutineScope = coroutineScope,
            modeState = modeState,
        )

    val onKeyRevoke =
        rememberKeyRevokeHandler(
            keyboardController = keyboardController,
            typingViewModel = typingViewModel,
            modeState = modeState,
        )

    val onDeleteWord = rememberDeleteWordHandler(keyboardController, typingViewModel)

    val onScrub = rememberScrubHandler(keyboardController, typingViewModel)

    // One tracker for the whole grid, remembered: every key registers its rectangle into it,
    // and a reallocated instance would lose the map mid-gesture.
    val glideTracker = remember { GlideTracker() }
    val glideEnabled by typingViewModel.glideTypingEnabled.collectAsState()
    val enterAction by typingViewModel.enterAction.collectAsState()

    val onGlide =
        rememberGlideHandler(keyboardController, typingViewModel, coroutineScope, modeState)

    val onSuggestionTap = rememberSuggestionTapHandler(keyboardController, typingViewModel)
    val onClipChipTap =
        remember(keyboardController, typingViewModel) {
            { text: String ->
                keyboardController.commitText(text)
                typingViewModel.onClipPasted()
                typingViewModel.onEditorContextChanged(
                    keyboardController.textBeforeCursor(WORD_CONTEXT_CHARS),
                )
            }
        }

    // A different field is now focused, possibly in a different app. Every latch is
    // session-scoped: a caps lock set while writing one message must not still be on when the
    // user taps into a search box somewhere else, and neither must the symbols page.
    val inputSession by typingViewModel.inputSession.collectAsState()
    // Keyed on whether the field is a PIN, not on fieldKind itself: the privacy padlock flips
    // NORMAL to PRIVATE in place, and re-running this then dropped caps lock and the symbols
    // page under the user's finger.
    val isPin = fieldKind == FieldKind.PIN
    LaunchedEffect(inputSession, isPin) {
        // The field's own type wins over the letter-case reset. Both of these effects used to
        // force a LETTERS_* mode unconditionally, which is exactly what would have flipped a
        // numeric pad back to QWERTY the instant it was shown -- a keypad that looks right in
        // a screenshot and is gone by the time a finger reaches it.
        modeState.value =
            when {
                isPin -> KeyboardMode.PIN
                // A number, phone or date field opens on the pad. Read once per session like
                // capsCharacters: the pad's own ABC key must be able to leave it.
                typingViewModel.numpadColumn.value != null -> KeyboardMode.NUMPAD
                // A field that wants every letter in capitals (CAP_CHARACTERS): a code, a plate.
                typingViewModel.capsCharacters.value -> KeyboardMode.LETTERS_CAPS_LOCK
                shouldAutoCapitalize -> KeyboardMode.LETTERS_UPPER
                else -> KeyboardMode.LETTERS_LOWER
            }
    }

    // Panel state is scoped to the input *session*, and deliberately not to [fieldKind].
    //
    // These two lines used to sit in the effect above, which keys on both. That was correct
    // while every fieldKind change meant a new field -- and stopped being correct the moment
    // the manual privacy switch could change it in place. Observed on device: tapping the
    // padlock flipped NORMAL to PRIVATE, which re-ran that effect and closed the toolbar out
    // from under the finger that had just opened it, so confirming the switch had taken meant
    // reopening the row. Keying the resets on the session alone keeps a new field clearing
    // them without a same-field reclassification doing the same.
    LaunchedEffect(inputSession) {
        quickExpanded = false
        comingSoon = null
    }

    LaunchedEffect(shouldAutoCapitalize) {
        if (fieldKind == FieldKind.PIN) return@LaunchedEffect
        if (shouldAutoCapitalize && modeState.value == KeyboardMode.LETTERS_LOWER) {
            modeState.value = KeyboardMode.LETTERS_UPPER
        } else if (!shouldAutoCapitalize && modeState.value == KeyboardMode.LETTERS_UPPER) {
            modeState.value = KeyboardMode.LETTERS_LOWER
        }
    }

    StickyKeysTheme(
        darkTheme = activeTheme?.isLight?.not() ?: true,
        typeScale =
            activeTheme?.typeScale ?: TypeScale.MEDIUM,
        customColors = activeTheme?.colors,
        keyStyle = activeTheme?.keyStyle ?: KeyStyle.Default,
    ) {
        // The quick-access toolbar grows the window upward; it never takes space from the
        // keyboard.
        //
        // It used to sit inside the fixed-height panel, below the suggestion strip, with the
        // key grid on `weight(1f)`. That meant the only place its height could come from was
        // the grid: opening the toolbar squashed every key and shifted the whole board down
        // under the user's thumbs. Hoisting it out here, above a panel that keeps its own
        // fixed height, means the extra height is added at the top edge and the grid's
        // position and size are identical in both states.
        val resizing by typingViewModel.resizeMode.collectAsState()
        val heightPercent by typingViewModel.keyboardHeightPercent.collectAsState()

        Column(modifier = Modifier.fillMaxWidth()) {
            if (resizing) {
                KeyboardResizeBar(
                    onHeightDelta = { steps ->
                        typingViewModel.setKeyboardHeightPercent(heightPercent + steps)
                    },
                    onReset = typingViewModel::resetKeyboardSize,
                    onDone = { typingViewModel.setResizeMode(false) },
                )
            } else {
                QuickAccessRow(
                    expanded = quickExpanded,
                    palette = StickyKeysTheme.colors,
                    privateMode = privateMode,
                    onAction = { action ->
                        typingViewModel.performKeyPressHaptic()
                        when {
                            action.comingSoon -> comingSoon = action.label
                            action.id == "grid" ->
                                keyboardController.switchMode(
                                    AppMode.EMOJI_PICKER,
                                )
                            action.id == "clipboard" ->
                                keyboardController.switchMode(AppMode.CLIPBOARD)
                            action.id == "textedit" ->
                                keyboardController.switchMode(AppMode.TEXT_EDIT)
                            action.id == "private" ->
                                typingViewModel.setPrivateMode(!privateMode)
                            action.id == "settings" ->
                                openAppAt(context, ROUTE_KEYBOARD_SETTINGS)
                            action.id == "switchime" -> keyboardController.showInputMethodPicker()
                            action.id == "resize" -> typingViewModel.setResizeMode(true)
                        }
                        // The privacy toggle stays put. Collapsing the row on it would hide the
                        // control the instant it was used, so confirming the state means reopening
                        // the toolbar -- and a privacy switch you cannot see is one you stop
                        // trusting. Everything else here navigates away, so it collapses.
                        if (!action.comingSoon && action.id != "private") quickExpanded = false
                    },
                    onMedia = { action -> MediaTransport.dispatch(context, action) },
                    isMediaPlaying = { MediaTransport.isPlaying(context) },
                )
            }

            // Everything below here is the unchanging part: one fixed height, shared with the
            // sticker and clipboard panels, so switching mode changes what is drawn and never
            // how tall this section is.
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(panelHeight),
            ) {
                if (bgBitmap != null) {
                    Image(
                        bitmap = bgBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        // Fades the image itself. Distinct from imageOverlayOpacity below, which
                        // darkens *over* it for legibility -- so a busy photo can be softened
                        // without also blackening the keyboard.
                        alpha = (activeTheme?.keyStyle ?: KeyStyle.Default).backgroundImageOpacity,
                        modifier = Modifier.matchParentSize(),
                    )
                    // Legibility dark overlay
                    Box(
                        modifier =
                            Modifier
                                .matchParentSize()
                                .background(
                                    Color.Black.copy(
                                        alpha =
                                            activeTheme?.imageOverlayOpacity ?: 0.4f,
                                    ),
                                ),
                    )
                }

                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(
                                if (bgBitmap ==
                                    null
                                ) {
                                    StickyKeysTheme.colors.background
                                } else {
                                    Color.Transparent
                                },
                            )
                            // Vertical only. The side margin is handed to the key grid as
                            // edgeInset instead, so the outermost keys own it rather than it
                            // being a strip down each edge where a tap types nothing (4R.1).
                            .padding(vertical = contentPadding),
                ) {
                    // Suggestion strip; also carries the passive incognito indicator.
                    //
                    // Always present, never conditionally absent. Showing it only when there was
                    // something to show changed the IME window height by the strip's height every
                    // time a word completed, which shoves the host app's content up and down mid
                    // sentence. An empty strip costs one blank row and keeps the window still.
                    val undo = undoState
                    run {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = contentPadding)
                                    .height(stripHeight)
                                    .background(StickyKeysTheme.colors.surface)
                                    .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            QuickAccessToggle(
                                expanded = quickExpanded,
                                palette = StickyKeysTheme.colors,
                                onToggle = { quickExpanded = !quickExpanded },
                                modifier = Modifier.padding(end = 6.dp),
                            )
                            if (incognito) {
                                // Status only: intentionally not clickable and not a toggle.
                                // The toggle is a labelled control in the quick-access row, and
                                // overloading the indicator with a hidden action would mean the
                                // one thing on screen reporting the state could also silently
                                // change it.
                                //
                                // It says which of the two it is, because they end differently:
                                // the automatic one lifts by itself when the field changes, the
                                // manual one only when the user turns it off, and a user who
                                // cannot tell them apart cannot know whether to go looking.
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription =
                                        if (privateMode) {
                                            "Private mode on: nothing typed is being learned"
                                        } else {
                                            "Incognito: typing is not being learned"
                                        },
                                    tint = StickyKeysTheme.colors.onSurfaceVariant,
                                    modifier =
                                        Modifier
                                            .padding(end = 8.dp)
                                            .size(16.dp)
                                            // The indicator appears and disappears on its own as
                                            // the host field changes; without a live region a
                                            // screen reader user is never told either happened.
                                            .semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                            val activeVoice by voiceState.collectAsState()
                            val allowVoice = !incognito && fieldKind != FieldKind.PIN
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement =
                                    if (activeVoice !is VoiceSessionState.Idle) {
                                        Arrangement.SpaceBetween
                                    } else if (undo != null ||
                                        (shownClip != null && suggestions.isEmpty())
                                    ) {
                                        Arrangement.Center
                                    } else {
                                        Arrangement.SpaceEvenly
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (activeVoice !is VoiceSessionState.Idle) {
                                    VoiceStatusBar(
                                        voiceState = activeVoice,
                                        onStopClick = onVoiceStopClick,
                                        onCancelClick = onVoiceCancelClick,
                                        modifier = Modifier.weight(1f),
                                    )
                                } else if (undo != null) {
                                    StripChip(
                                        label = "Undo: ${undo.original}",
                                        description =
                                            "Undo autocorrect, restore ${undo.original}",
                                        color = StickyKeysTheme.colors.accentText,
                                        announce = true,
                                        onClick = {
                                            // Corrected -> original, one round-trip.
                                            val span = undo.corrected.length + undo.suffix.length
                                            keyboardController.replaceTextBeforeCursor(
                                                span,
                                                undo.original + undo.suffix,
                                            )
                                            typingViewModel.onUndoApplied(undo.original)
                                        },
                                    )
                                } else if (shownClip != null && clipPreview != null) {
                                    val clipIcon = painterResource(R.drawable.ic_key_clipboard)
                                    if (suggestions.isEmpty()) {
                                        StripChip(
                                            label = clipPreview,
                                            description = "Paste from clipboard: $clipPreview",
                                            color = StickyKeysTheme.colors.onSurface,
                                            leadingIcon = clipIcon,
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 4.dp),
                                            onClick = { onClipChipTap(shownClip) },
                                        )
                                    } else {
                                        suggestions.take(2).forEach { suggestion ->
                                            StripChip(
                                                label = suggestion,
                                                description = "Suggestion: $suggestion",
                                                color = StickyKeysTheme.colors.onSurface,
                                                onClick = { onSuggestionTap(suggestion) },
                                            )
                                        }
                                        StripChip(
                                            label = clipPreview,
                                            description = "Paste from clipboard: $clipPreview",
                                            color = StickyKeysTheme.colors.onSurface,
                                            leadingIcon = clipIcon,
                                            modifier = Modifier.widthIn(max = 128.dp),
                                            onClick = { onClipChipTap(shownClip) },
                                        )
                                    }
                                } else {
                                    suggestions.forEach { suggestion ->
                                        StripChip(
                                            label = suggestion,
                                            description = "Suggestion: $suggestion",
                                            color = StickyKeysTheme.colors.onSurface,
                                            onClick = { onSuggestionTap(suggestion) },
                                        )
                                    }
                                }
                            }

                            // Voice input sits here, at the strip's right edge, rather than in
                            // the quick-access row: it is reached for mid-sentence, and hiding
                            // it behind a disclosure toggle would cost two taps every time.
                            // Hidden on sensitive/PIN/incognito fields so mic never triggers there.
                            if (allowVoice) {
                                val isListening = activeVoice is VoiceSessionState.Listening
                                Box(
                                    modifier =
                                        Modifier
                                            .size(28.dp)
                                            // Drawn at 28dp to fit the 40dp strip; the touch
                                            // target is expanded to the 48dp minimum without
                                            // changing what is drawn.
                                            .minimumInteractiveComponentSize()
                                            .clickable(role = Role.Button) {
                                                if (isListening) {
                                                    onVoiceStopClick()
                                                } else {
                                                    onMicClick()
                                                }
                                            }.semantics {
                                                contentDescription =
                                                    if (isListening) {
                                                        "Stop voice input"
                                                    } else {
                                                        "Voice input"
                                                    }
                                            },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_key_mic),
                                        contentDescription = null,
                                        tint =
                                            if (isListening) {
                                                StickyKeysTheme.colors.primary
                                            } else {
                                                StickyKeysTheme.colors.onSurfaceVariant
                                            },
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Grid and trail share one Box so the trail can be drawn in the same
                    // coordinate space without the grid knowing it exists. KeyboardRowsView
                    // never reads glideTracker.trailPoints, so a moving finger repaints only
                    // the overlay -- the grid does not recompose for it.
                    // The number pad's symbol column sits beside the grid, inside the same
                    // fixed panel, so opening the pad never resizes the window. The grid's
                    // weight is its own width in key units, which keeps a column cell as wide
                    // as a digit.
                    val numpad = mode == KeyboardMode.NUMPAD
                    val gridWeight = if (numpad) NUMPAD_GRID_UNITS else 1f
                    Row(modifier = Modifier.weight(1f)) {
                        if (numpad) {
                            NumpadSymbolColumn(
                                symbols = numpadSymbols,
                                onKeyPress = onKeyPress,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .padding(start = contentPadding),
                            )
                        }
                        Box(modifier = Modifier.weight(gridWeight).fillMaxHeight()) {
                            KeyboardRowsView(
                                keyRows = keyRows,
                                mode = mode,
                                palette = StickyKeysTheme.colors,
                                hasBackgroundImage = bgBitmap != null,
                                onKeyPress = onKeyPress,
                                onKeyRevoke = onKeyRevoke,
                                modifier = Modifier.fillMaxSize(),
                                onScrub = onScrub,
                                onDeleteWord = onDeleteWord,
                                // Null when the feature is off, which is what disables it: the
                                // gesture branch is skipped entirely rather than running and
                                // discarding its result, so a user who turns glide off gets the
                                // old pointer handling back exactly.
                                glide = if (glideEnabled) glideTracker else null,
                                onGlide = onGlide,
                                enterAction = enterAction,
                                edgeInset = contentPadding,
                                onTouchPress = onTouchPress,
                            )
                            if (glideEnabled) {
                                GlideTrailOverlay(glideTracker = glideTracker)
                            }
                        }
                    }
                }

                // Drawn last so it sits over the keys. Tapping it dismisses.
                comingSoon?.let { label ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        ComingSoonNotice(
                            label = label,
                            palette = StickyKeysTheme.colors,
                            onDismiss = { comingSoon = null },
                        )
                    }
                }
            }
        }
    }
}

/** The number pad grid's width in key units: three digits and the control column. */
private const val NUMPAD_GRID_UNITS = 4.2f

private val WS_RUN = Regex("\\s+")

/** Collapses line breaks and repeated whitespace so a copied block fits on one strip line. */
internal fun formatClipChipLabel(text: String): String = WS_RUN.replace(text, " ").trim()

@Composable
private fun VoiceStatusBar(
    voiceState: VoiceSessionState,
    onStopClick: () -> Unit,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val label =
            when (voiceState) {
                is VoiceSessionState.Listening -> {
                    val preview = voiceState.partialText.trim()
                    if (preview.isEmpty()) "Listening..." else preview
                }
                is VoiceSessionState.Processing -> "Transcribing..."
                is VoiceSessionState.DownloadingRequired ->
                    "Downloading voice model (${voiceState.progressPercent}%)"
                VoiceSessionState.PermissionRequired -> "Grant mic permission in prompt"
                is VoiceSessionState.ModelMissing -> "Voice model missing (open Settings > Voice)"
                is VoiceSessionState.Error -> voiceState.message
                VoiceSessionState.Idle -> ""
            }

        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (voiceState is VoiceSessionState.Listening) {
                val barFraction = (0.2f + voiceState.rmsLevel * 0.8f).coerceIn(0.2f, 1f)
                Box(
                    modifier =
                        Modifier
                            .width(28.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                StickyKeysTheme.colors.onSurfaceVariant.copy(alpha = 0.25f),
                            ),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(barFraction)
                                .background(StickyKeysTheme.colors.primary),
                    )
                }
            }
            Text(
                text = label,
                style = StickyKeysTheme.typography.labelLarge,
                color = StickyKeysTheme.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (voiceState is VoiceSessionState.Listening) {
                Text(
                    text = "Done",
                    style =
                        StickyKeysTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                    color = StickyKeysTheme.colors.accentText,
                    modifier =
                        Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(role = Role.Button, onClick = onStopClick)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            Text(
                text = "Cancel",
                style = StickyKeysTheme.typography.labelLarge,
                color = StickyKeysTheme.colors.onSurfaceVariant,
                modifier =
                    Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(role = Role.Button, onClick = onCancelClick)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}
