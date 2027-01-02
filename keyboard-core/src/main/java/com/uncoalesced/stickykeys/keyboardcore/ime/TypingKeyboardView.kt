// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.R
import com.uncoalesced.stickykeys.keyboardcore.clipboard.visibleClip
import com.uncoalesced.stickykeys.keyboardcore.data.local.OneHandedMode
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.TouchPoint
import com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager
import com.uncoalesced.stickykeys.keyboardcore.layout.keyGlyph
import com.uncoalesced.stickykeys.keyboardcore.theme.KeyStyle
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysColors
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal fun shouldShowNavigationArrowRow(
    showArrowRow: Boolean,
    isEmojiSearchKeyboard: Boolean,
    mode: KeyboardMode,
    fieldKind: FieldKind,
): Boolean {
    if (!showArrowRow || isEmojiSearchKeyboard || fieldKind == FieldKind.PIN) return false
    return when (mode) {
        KeyboardMode.LETTERS_LOWER,
        KeyboardMode.LETTERS_UPPER,
        KeyboardMode.LETTERS_CAPS_LOCK,
        KeyboardMode.SYMBOLS,
        KeyboardMode.SYMBOLS_SHIFTED,
        -> true
        KeyboardMode.NUMPAD,
        KeyboardMode.PIN,
        -> false
    }
}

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
    isEmojiSearchKeyboard: Boolean = false,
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

    // Precompute lower/upper letter grids once per layout/locale so flipping shift on every
    // sentence start avoids copying ~40 KeyDefinitions on the composition thread.
    val lowerLetterRows =
        remember(activeLayoutConfig, englishVariant) {
            activeLayoutConfig.rows.map { row ->
                row.map { key ->
                    if (key.output.length == 1 && key.output.first().isLetter()) {
                        key.copy(output = key.output.lowercase(englishVariant.locale))
                    } else {
                        key
                    }
                }
            }
        }
    val upperLetterRows =
        remember(activeLayoutConfig, englishVariant) {
            activeLayoutConfig.rows.map { row ->
                row.map { key ->
                    if (key.output.length == 1 && key.output.first().isLetter()) {
                        key.copy(output = key.output.uppercase(englishVariant.locale))
                    } else {
                        key
                    }
                }
            }
        }

    val keyRows =
        remember(
            activeLayoutConfig,
            lowerLetterRows,
            upperLetterRows,
            mode,
            showNumberRow,
            fieldKind,
            shouldAutoCapitalize,
            currencySymbol,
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
                val letters = if (isUpper) upperLetterRows else lowerLetterRows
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

    val clipChip by typingViewModel.clipChip.collectAsState()
    val incognito by typingViewModel.incognito.collectAsState()
    val privateMode by typingViewModel.privateMode.collectAsState()
    val shownClip = visibleClip(clipChip, incognito, fieldKind)
    val clipPreview = remember(shownClip) { shownClip?.let(::formatClipChipLabel) }
    val activeTheme by typingViewModel.activeTheme.collectAsState()
    val context = LocalContext.current

    val onQuickAction =
        remember(typingViewModel, keyboardController, context) {
            { action: QuickAction ->
                typingViewModel.performKeyPressHaptic()
                when (action.id) {
                    "grid" -> keyboardController.switchMode(AppMode.STICKER_PICKER)
                    "clipboard" -> keyboardController.switchMode(AppMode.CLIPBOARD)
                    "textedit" -> keyboardController.switchMode(AppMode.TEXT_EDIT)
                    "private" ->
                        typingViewModel.setPrivateMode(!typingViewModel.privateMode.value)
                    "onehanded" ->
                        typingViewModel.setOneHandedMode(
                            nextOneHandedMode(typingViewModel.oneHandedMode.value),
                        )
                    "settings" -> openAppAt(context, ROUTE_KEYBOARD_SETTINGS)
                    "resize" -> typingViewModel.setResizeMode(true)
                }
                if (action.id != "private" && action.id != "onehanded") quickExpanded = false
            }
        }
    val onMediaAction =
        remember(context) {
            { action: MediaTransport.Action -> MediaTransport.dispatch(context, action) }
        }
    val isMediaPlayingCheck =
        remember(context) { { MediaTransport.isPlaying(context) } }
    val onUndoTap =
        remember(keyboardController, typingViewModel) {
            { activeUndo: UndoAction ->
                val span = activeUndo.corrected.length + activeUndo.suffix.length
                keyboardController.replaceTextBeforeCursor(
                    span,
                    activeUndo.original + activeUndo.suffix,
                )
                typingViewModel.onUndoApplied(activeUndo.original)
            }
        }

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

    val hasDownHaptics =
        com.uncoalesced.stickykeys.keyboardcore.haptics.LocalHapticsManager.current != null

    val developerModeEnabled by typingViewModel.developerModeEnabled.collectAsState()
    val termuxCliRowEnabled by typingViewModel.termuxCliRowEnabled.collectAsState()
    val termuxCliRowAllApps by typingViewModel.termuxCliRowAllApps.collectAsState()
    val devShowDiagnosticsOverlay by typingViewModel.devShowDiagnosticsOverlay.collectAsState()
    val editorPackageName by typingViewModel.editorPackageName.collectAsState()
    val showTermuxCliRow =
        shouldShowTermuxCliRow(
            developerModeEnabled = developerModeEnabled,
            termuxCliRowEnabled = termuxCliRowEnabled,
            termuxCliRowAllApps = termuxCliRowAllApps,
            editorPackageName = editorPackageName,
            isEmojiSearchKeyboard = isEmojiSearchKeyboard,
            fieldKind = fieldKind,
        )
    val ctrlArmedState = remember { mutableStateOf(false) }
    val altArmedState = remember { mutableStateOf(false) }
    LaunchedEffect(showTermuxCliRow, editorPackageName) {
        if (!showTermuxCliRow) {
            ctrlArmedState.value = false
            altArmedState.value = false
        }
    }

    val dispatchCliModifiedKey =
        remember(keyboardController, typingViewModel, hasDownHaptics) {
            { key: String ->
                val modified =
                    when {
                        ctrlArmedState.value -> ctrlControlCharFor(key)
                        altArmedState.value -> altEscapeSequenceFor(key)
                        else -> null
                    }
                if (modified != null) {
                    if (!hasDownHaptics) typingViewModel.performKeyPressHaptic()
                    keyboardController.commitText(modified)
                    ctrlArmedState.value = false
                    altArmedState.value = false
                    true
                } else {
                    false
                }
            }
        }

    val onKeyPress =
        remember(
            keyboardController,
            typingViewModel,
            coroutineScope,
            modeState,
            hasDownHaptics,
            isEmojiSearchKeyboard,
            dispatchCliModifiedKey,
        ) {
            if (isEmojiSearchKeyboard) {
                { key: String ->
                    handleEmojiSearchKeyPress(
                        keyLabel = key,
                        controller = keyboardController,
                        currentMode = modeState.value,
                        typingViewModel = typingViewModel,
                        fireHaptic = !hasDownHaptics,
                        setMode = { modeState.value = it },
                    )
                }
            } else {
                { key: String ->
                    if (!dispatchCliModifiedKey(key)) {
                        handleKeyPress(
                            keyLabel = key,
                            controller = keyboardController,
                            currentMode = modeState.value,
                            viewModel = typingViewModel,
                            coroutineScope = coroutineScope,
                            fireHaptic = !hasDownHaptics,
                            phantomSpace = keyboardController.phantomSpace,
                        ) { newMode -> modeState.value = newMode }
                    }
                }
            }
        }

    val onTouchPress =
        remember(
            keyboardController,
            typingViewModel,
            coroutineScope,
            modeState,
            hasDownHaptics,
            isEmojiSearchKeyboard,
            dispatchCliModifiedKey,
        ) {
            if (isEmojiSearchKeyboard) {
                null
            } else {
                { key: String, touch: TouchPoint ->
                    if (!dispatchCliModifiedKey(key)) {
                        handleKeyPress(
                            keyLabel = key,
                            controller = keyboardController,
                            currentMode = modeState.value,
                            viewModel = typingViewModel,
                            coroutineScope = coroutineScope,
                            touchPoint = touch,
                            fireHaptic = !hasDownHaptics,
                            phantomSpace = keyboardController.phantomSpace,
                        ) { newMode -> modeState.value = newMode }
                    }
                }
            }
        }

    val onKeyRevoke =
        rememberKeyRevokeHandler(
            keyboardController = keyboardController,
            typingViewModel = typingViewModel,
            modeState = modeState,
        )

    val onDeleteWord =
        if (isEmojiSearchKeyboard) {
            remember(keyboardController) { { keyboardController.deleteBefore(32) } }
        } else {
            rememberDeleteWordHandler(
                keyboardController,
                typingViewModel,
                keyboardController.phantomSpace,
            )
        }

    val onScrub =
        if (isEmojiSearchKeyboard) {
            remember { { _: CursorMove?, _: Boolean -> } }
        } else {
            rememberScrubHandler(
                keyboardController,
                typingViewModel,
                keyboardController.phantomSpace,
            )
        }
    val trackpadActiveState = remember { mutableStateOf(false) }
    val onTrackpadActiveChange =
        remember {
            { active: Boolean ->
                trackpadActiveState.value = active
            }
        }

    // One tracker for the whole grid, remembered: every key registers its rectangle into it,
    // and a reallocated instance would lose the map mid-gesture.
    val glideTracker = remember { GlideTracker() }
    val glidePref by typingViewModel.glideTypingEnabled.collectAsState()
    val glideEnabled = !isEmojiSearchKeyboard && glidePref
    val enterAction by typingViewModel.enterAction.collectAsState()

    val onGlide =
        if (isEmojiSearchKeyboard) {
            remember { { _: com.uncoalesced.stickykeys.keyboardcore.domain.engine.GlideStroke -> } }
        } else {
            rememberGlideHandler(
                keyboardController,
                typingViewModel,
                coroutineScope,
                modeState,
                keyboardController.phantomSpace,
            )
        }

    val onSuggestionTap =
        rememberSuggestionTapHandler(
            keyboardController,
            typingViewModel,
            keyboardController.phantomSpace,
        )
    val onEmojiSuggestionTap =
        remember(keyboardController, typingViewModel) {
            { glyph: String ->
                val span =
                    emojiSuggestionSpan(keyboardController.textBeforeCursor(WORD_CONTEXT_CHARS))
                keyboardController.replaceTextBeforeCursor(span, "$glyph ")
                if (keyboardController.allowsAutoSpace) {
                    keyboardController.phantomSpace?.arm()
                }
                typingViewModel.onEmojiSuggestionSelected(glyph)
            }
        }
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
    LaunchedEffect(inputSession, isPin, isEmojiSearchKeyboard) {
        if (isEmojiSearchKeyboard) {
            modeState.value = KeyboardMode.LETTERS_LOWER
            return@LaunchedEffect
        }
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
    }

    LaunchedEffect(shouldAutoCapitalize) {
        if (fieldKind == FieldKind.PIN) return@LaunchedEffect
        if (shouldAutoCapitalize && modeState.value == KeyboardMode.LETTERS_LOWER) {
            modeState.value = KeyboardMode.LETTERS_UPPER
        } else if (!shouldAutoCapitalize && modeState.value == KeyboardMode.LETTERS_UPPER) {
            modeState.value = KeyboardMode.LETTERS_LOWER
        }
    }

    // StickyKeysTheme is already provided by MainIMEView above this composable.
    // The quick-access toolbar grows the window upward; it never takes space from the
    // keyboard.
    val resizing by typingViewModel.resizeMode.collectAsState()
    val showArrowRow by typingViewModel.showArrowRow.collectAsState()
    val oneHandedMode by typingViewModel.oneHandedMode.collectAsState()
    val oneHandedWidthFraction by typingViewModel.oneHandedWidthFraction.collectAsState()
    val volumeControlsOnLeft by typingViewModel.volumeControlsOnLeft.collectAsState()
    val isOneHanded = !isEmojiSearchKeyboard && oneHandedMode != OneHandedMode.OFF
    val screenWidthPx = with(density) { configuration.screenWidthDp.dp.toPx() }.coerceAtLeast(1f)

    Column(modifier = Modifier.fillMaxWidth()) {
        if (!isEmojiSearchKeyboard) {
            if (resizing) {
                Spacer(modifier = Modifier.height(rememberResizeHeadroom(panelHeight)))
            } else {
                QuickAccessRow(
                    expanded = quickExpanded,
                    palette = StickyKeysTheme.colors,
                    privateMode = privateMode,
                    oneHandedMode = oneHandedMode,
                    fieldKind = fieldKind,
                    volumeControlsOnLeft = volumeControlsOnLeft,
                    onAction = onQuickAction,
                    onMedia = onMediaAction,
                    isMediaPlaying = isMediaPlayingCheck,
                )
            }
        }

        val keyboardPanelContent: @Composable () -> Unit = {
            // Everything below here is the unchanging part: one fixed height, shared with the
            // sticker and clipboard panels, so switching mode changes what is drawn and never
            // how tall this section is.
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(
                            if (isEmojiSearchKeyboard) {
                                (panelHeight - stripHeight).coerceAtLeast(140.dp)
                            } else {
                                panelHeight
                            },
                        ),
            ) {
                if (bgBitmap != null) {
                    Image(
                        bitmap = bgBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        alpha = (activeTheme?.keyStyle ?: KeyStyle.Default).backgroundImageOpacity,
                        modifier = Modifier.matchParentSize(),
                    )
                    val scrimColor =
                        if (activeTheme?.isLight == true) Color.White else Color.Black
                    Box(
                        modifier =
                            Modifier
                                .matchParentSize()
                                .background(
                                    scrimColor.copy(
                                        alpha =
                                            activeTheme?.imageOverlayOpacity ?: 0.4f,
                                    ),
                                ),
                    )
                }

                val panelBackgroundModifier =
                    Modifier.keyboardPanelBackground(
                        hasBackgroundImage = bgBitmap != null,
                        backgroundColor = StickyKeysTheme.colors.background,
                        backgroundGradient = StickyKeysTheme.backgroundGradient,
                        decorationId = StickyKeysTheme.decorationId,
                        isLightTheme = StickyKeysTheme.colors.isLight,
                    )
                val stripColor =
                    StickyKeysTheme.roleColors.toolbarSurface ?: StickyKeysTheme.colors.surface

                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .then(panelBackgroundModifier)
                            .padding(vertical = contentPadding),
                ) {
                    if (
                        !isEmojiSearchKeyboard &&
                        developerModeEnabled &&
                        devShowDiagnosticsOverlay
                    ) {
                        val pkgLabel = editorPackageName ?: "unknown"
                        val vaultStatus =
                            remember(context) {
                                com.uncoalesced.stickykeys.keyboardcore.domain.engine
                                    .BloomMemoryVault
                                    .inspectVaultFormat(
                                        java.io.File(
                                            context.filesDir,
                                            com.uncoalesced.stickykeys.keyboardcore.domain.engine
                                                .BloomStateFiles.USER_MEMORY,
                                        ),
                                    )
                            }
                        Text(
                            text = "DEV · $pkgLabel · ${fieldKind.name} · $vaultStatus",
                            fontFamily = com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono,
                            fontSize =
                                androidx.compose.ui.unit.TextUnit(
                                    10f,
                                    androidx.compose.ui.unit.TextUnitType.Sp,
                                ),
                            color = StickyKeysTheme.colors.accentText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = contentPadding + 4.dp, vertical = 2.dp),
                        )
                    }
                    if (!isEmojiSearchKeyboard) {
                        val stripShape = RoundedCornerShape(10.dp)
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = contentPadding)
                                    .height(stripHeight)
                                    .then(
                                        if (isOneHanded) {
                                            Modifier.clip(stripShape)
                                        } else {
                                            Modifier
                                        },
                                    ).background(stripColor)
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
                                Icon(
                                    painter = painterResource(R.drawable.ic_quick_private),
                                    contentDescription =
                                        if (privateMode) {
                                            "Private mode on: nothing typed is being learned"
                                        } else {
                                            "Incognito: typing is not being learned"
                                        },
                                    tint =
                                        StickyKeysTheme.roleColors.toolbarFg
                                            ?: StickyKeysTheme.colors.onSurfaceVariant,
                                    modifier =
                                        Modifier
                                            .padding(end = 8.dp)
                                            .size(18.dp)
                                            .semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                            SuggestionAndVoiceStrip(
                                voiceState = voiceState,
                                suggestionsState = typingViewModel.suggestions,
                                emojiSuggestionsState = typingViewModel.emojiSuggestions,
                                undoStateFlow = typingViewModel.undoState,
                                incognito = incognito,
                                fieldKind = fieldKind,
                                shownClip = shownClip,
                                clipPreview = clipPreview,
                                onSuggestionTap = onSuggestionTap,
                                onEmojiSuggestionTap = onEmojiSuggestionTap,
                                onClipChipTap = onClipChipTap,
                                onUndoTap = onUndoTap,
                                onMicClick = onMicClick,
                                onVoiceStopClick = onVoiceStopClick,
                                onVoiceCancelClick = onVoiceCancelClick,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    if (showTermuxCliRow) {
                        TerminalCliRow(
                            ctrlArmed = ctrlArmedState.value,
                            altArmed = altArmedState.value,
                            onToggleCtrl = {
                                typingViewModel.performKeyPressHaptic()
                                ctrlArmedState.value = !ctrlArmedState.value
                                if (ctrlArmedState.value) altArmedState.value = false
                            },
                            onToggleAlt = {
                                typingViewModel.performKeyPressHaptic()
                                altArmedState.value = !altArmedState.value
                                if (altArmedState.value) ctrlArmedState.value = false
                            },
                            onKeyCode = { code ->
                                typingViewModel.performKeyPressHaptic()
                                val meta =
                                    (
                                        if (ctrlArmedState.value) {
                                            android.view.KeyEvent.META_CTRL_ON
                                        } else {
                                            0
                                        }
                                    ) or (
                                        if (altArmedState.value) {
                                            android.view.KeyEvent.META_ALT_ON
                                        } else {
                                            0
                                        }
                                    )
                                keyboardController.sendRawKeyEvent(code, meta)
                                ctrlArmedState.value = false
                                altArmedState.value = false
                            },
                            onText = { symbol ->
                                typingViewModel.performKeyPressHaptic()
                                if (!dispatchCliModifiedKey(symbol)) {
                                    keyboardController.commitText(symbol)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    val numpad = mode == KeyboardMode.NUMPAD
                    val gridWeight = if (numpad) NUMPAD_GRID_UNITS else 1f
                    Row(modifier = Modifier.weight(1f)) {
                        if (numpad) {
                            NumpadSymbolColumn(
                                symbols = numpadSymbols,
                                hasBackgroundImage = bgBitmap != null,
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
                                onTrackpadActiveChange = onTrackpadActiveChange,
                                trackpadActiveState = trackpadActiveState,
                                onDeleteWord = onDeleteWord,
                                glide = if (glideEnabled) glideTracker else null,
                                onGlide = onGlide,
                                enterAction = enterAction,
                                edgeInset = contentPadding,
                                startEdgeInset = if (numpad) 0.dp else contentPadding,
                                onTouchPress = onTouchPress,
                                styleProfile = activeLayoutConfig.styleProfile,
                            )
                            if (glideEnabled) {
                                GlideTrailOverlay(glideTracker = glideTracker)
                            }
                        }
                    }

                    if (shouldShowNavigationArrowRow(
                            showArrowRow = showArrowRow,
                            isEmojiSearchKeyboard = isEmojiSearchKeyboard,
                            mode = mode,
                            fieldKind = fieldKind,
                        )
                    ) {
                        val hasDownHapticsNow = LocalHapticsManager.current != null
                        val onNavArrow =
                            rememberNavArrowHandler(
                                keyboardController = keyboardController,
                                typingViewModel = typingViewModel,
                                phantomSpace = keyboardController.phantomSpace,
                                hasDownHaptics = hasDownHapticsNow,
                            )
                        NavigationArrowRow(
                            palette = StickyKeysTheme.colors,
                            hasBackgroundImage = bgBitmap != null,
                            onMoveCursor = onNavArrow,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(ARROW_ROW_HEIGHT),
                        )
                    }
                }

                if (!isEmojiSearchKeyboard) {
                    VoiceAuroraOverlay(
                        voiceStateFlow = voiceState,
                        modifier = Modifier.matchParentSize(),
                    )
                }

                if (!isEmojiSearchKeyboard && resizing) {
                    val onHeightDelta =
                        remember(typingViewModel) {
                            { steps: Int ->
                                typingViewModel.setKeyboardHeightPercent(
                                    typingViewModel.keyboardHeightPercent.value + steps,
                                )
                            }
                        }
                    val onWidthDeltaPx =
                        remember(typingViewModel, screenWidthPx) {
                            { deltaPx: Float ->
                                typingViewModel.setOneHandedWidthFraction(
                                    typingViewModel.oneHandedWidthFraction.value +
                                        (deltaPx / screenWidthPx),
                                )
                            }
                        }
                    KeyboardResizeOverlay(
                        oneHanded = isOneHanded,
                        dockRight = oneHandedMode == OneHandedMode.RIGHT,
                        onHeightDelta = onHeightDelta,
                        onWidthDeltaPx = onWidthDeltaPx,
                        onReset = {
                            if (isOneHanded) {
                                typingViewModel.resetOneHandedSize()
                            } else {
                                typingViewModel.resetKeyboardSize()
                            }
                        },
                        onDone = { typingViewModel.setResizeMode(false) },
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
        }

        if (isOneHanded) {
            val dockedRight = oneHandedMode == OneHandedMode.RIGHT
            val cardShape = oneHandedCardCornerRadii(dockedRight).toRoundedCornerShape()
            val trayColor =
                oneHandedTrayColor(
                    StickyKeysTheme.colors.background,
                    activeTheme?.isLight == true,
                )
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(trayColor)
                        .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dockedRight) {
                    OneHandedSideGutter(
                        dockedRight = true,
                        onExpand = { typingViewModel.setOneHandedMode(OneHandedMode.OFF) },
                        onSwitchSide = { typingViewModel.setOneHandedMode(OneHandedMode.LEFT) },
                        onResize = { typingViewModel.setResizeMode(!resizing) },
                        modifier =
                            Modifier
                                .weight((1f - oneHandedWidthFraction).coerceAtLeast(0.05f))
                                .height(panelHeight),
                    )
                }
                Box(
                    modifier =
                        Modifier
                            .weight(oneHandedWidthFraction.coerceIn(0.65f, 0.95f))
                            .padding(
                                start = if (dockedRight) 6.dp else 0.dp,
                                end = if (dockedRight) 0.dp else 6.dp,
                            ).clip(cardShape)
                            .border(
                                BorderStroke(
                                    1.dp,
                                    StickyKeysTheme.colors.outline.copy(alpha = 0.32f),
                                ),
                                cardShape,
                            ).background(StickyKeysTheme.colors.background, cardShape),
                ) {
                    keyboardPanelContent()
                }
                if (!dockedRight) {
                    OneHandedSideGutter(
                        dockedRight = false,
                        onExpand = { typingViewModel.setOneHandedMode(OneHandedMode.OFF) },
                        onSwitchSide = { typingViewModel.setOneHandedMode(OneHandedMode.RIGHT) },
                        onResize = { typingViewModel.setResizeMode(!resizing) },
                        modifier =
                            Modifier
                                .weight((1f - oneHandedWidthFraction).coerceAtLeast(0.05f))
                                .height(panelHeight),
                    )
                }
            }
        } else {
            keyboardPanelContent()
        }
    }
}

private val NAV_ARROW_KEYS =
    listOf(
        "NAV_UP" to CursorMove.UP,
        "NAV_DOWN" to CursorMove.DOWN,
        "NAV_LEFT" to CursorMove.LEFT,
        "NAV_RIGHT" to CursorMove.RIGHT,
    )

@Composable
private fun NavigationArrowRow(
    palette: StickyKeysColors,
    hasBackgroundImage: Boolean,
    onMoveCursor: (CursorMove) -> Unit,
    modifier: Modifier = Modifier,
) {
    val keyStyle = StickyKeysTheme.keyStyle
    val roleColors = StickyKeysTheme.roleColors
    val alternates = remember { KeyAlternatesState() }
    val density = LocalDensity.current
    val availableWidthPx =
        with(density) {
            LocalConfiguration.current.screenWidthDp.dp
                .toPx()
        }
    val contentPadding = dimensionResource(R.dimen.ime_content_padding)
    val onNavKeyPress =
        remember(onMoveCursor) {
            { keyOutput: String ->
                val move = NAV_ARROW_KEYS.firstOrNull { it.first == keyOutput }?.second
                if (move != null) onMoveCursor(move)
            }
        }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NAV_ARROW_KEYS.forEachIndexed { index, (keyOutput, _) ->
            val colors =
                resolveKeyColors(
                    keyOutput = keyOutput,
                    weight = 1f,
                    mode = KeyboardMode.LETTERS_LOWER,
                    palette = palette,
                    hasBackgroundImage = hasBackgroundImage,
                    keyStyle = keyStyle,
                    roleColors = roleColors,
                )
            val drawInset =
                KeyDrawInset(
                    startDp = if (index == 0) contentPadding else 0.dp,
                    endDp = if (index == NAV_ARROW_KEYS.lastIndex) contentPadding else 0.dp,
                )
            KeyboardKey(
                keyOutput = keyOutput,
                glyph = keyGlyph(keyOutput),
                hint = null,
                mode = KeyboardMode.LETTERS_LOWER,
                background = colors.background,
                foreground = colors.foreground,
                border = colors.border,
                haze = colors.haze,
                alternates = alternates,
                preferredCellWidthPx = 40f,
                availableWidthPx = availableWidthPx,
                onKeyPress = onNavKeyPress,
                drawInset = drawInset,
                rowIndex = 4,
                rowCount = 5,
                colIndex = -1,
                colCount = 0,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

internal data class OneHandedCorners(
    val topStart: Dp,
    val topEnd: Dp,
    val bottomEnd: Dp,
    val bottomStart: Dp,
) {
    fun toRoundedCornerShape(): RoundedCornerShape =
        RoundedCornerShape(
            topStart = topStart,
            topEnd = topEnd,
            bottomEnd = bottomEnd,
            bottomStart = bottomStart,
        )
}

internal fun oneHandedCardCornerRadii(dockedRight: Boolean): OneHandedCorners =
    if (dockedRight) {
        OneHandedCorners(
            topStart = 16.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 16.dp,
        )
    } else {
        OneHandedCorners(
            topStart = 0.dp,
            topEnd = 16.dp,
            bottomEnd = 16.dp,
            bottomStart = 0.dp,
        )
    }

internal fun oneHandedTrayColor(
    background: Color,
    isLight: Boolean,
): Color =
    lerp(
        background,
        Color.Black,
        if (isLight) 0.08f else 0.28f,
    )

@Composable
private fun OneHandedSideGutter(
    dockedRight: Boolean,
    onExpand: () -> Unit,
    onSwitchSide: () -> Unit,
    onResize: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = StickyKeysTheme.colors.surfaceVariant.copy(alpha = 0.85f)
    val fg = StickyKeysTheme.colors.onSurfaceVariant
    val border = BorderStroke(1.dp, StickyKeysTheme.colors.outline.copy(alpha = 0.28f))
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        OneHandedGutterButton(
            description = "Expand to full keyboard",
            containerColor = bg,
            contentColor = fg,
            border = border,
            onClick = onExpand,
        ) {
            androidx.compose.foundation.Canvas(modifier = Modifier.size(18.dp)) {
                val stroke = 2.dp.toPx()
                val p = size.minDimension * 0.14f
                val arm = size.minDimension * 0.28f
                val w = size.width
                val h = size.height
                val cap = androidx.compose.ui.graphics.StrokeCap.Round
                // Diagonal shaft
                drawLine(fg, Offset(p, h - p), Offset(w - p, p), stroke, cap)
                // Top-right corner
                drawLine(fg, Offset(w - p - arm, p), Offset(w - p, p), stroke, cap)
                drawLine(fg, Offset(w - p, p), Offset(w - p, p + arm), stroke, cap)
                // Bottom-left corner
                drawLine(fg, Offset(p, h - p - arm), Offset(p, h - p), stroke, cap)
                drawLine(fg, Offset(p, h - p), Offset(p + arm, h - p), stroke, cap)
            }
        }
        OneHandedGutterButton(
            description = if (dockedRight) "Dock keyboard left" else "Dock keyboard right",
            containerColor = bg,
            contentColor = fg,
            border = border,
            onClick = onSwitchSide,
        ) {
            Icon(
                imageVector =
                    if (dockedRight) {
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft
                    } else {
                        Icons.AutoMirrored.Filled.KeyboardArrowRight
                    },
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(20.dp),
            )
        }
        OneHandedGutterButton(
            description = "Resize one-handed keyboard",
            containerColor = bg,
            contentColor = fg,
            border = border,
            onClick = onResize,
        ) {
            androidx.compose.foundation.Canvas(modifier = Modifier.size(18.dp)) {
                val stroke = 2.dp.toPx()
                val dash =
                    androidx.compose.ui.graphics.PathEffect.dashPathEffect(
                        floatArrayOf(3.dp.toPx(), 3.dp.toPx()),
                    )
                drawRoundRect(
                    color = fg,
                    topLeft = Offset(1.dp.toPx(), 2.dp.toPx()),
                    size =
                        androidx.compose.ui.geometry.Size(
                            size.width - 2.dp.toPx(),
                            size.height - 4.dp.toPx(),
                        ),
                    cornerRadius =
                        androidx.compose.ui.geometry
                            .CornerRadius(3.dp.toPx()),
                    style =
                        androidx.compose.ui.graphics.drawscope.Stroke(
                            width = stroke,
                            pathEffect = dash,
                        ),
                )
            }
        }
    }
}

@Composable
private fun OneHandedGutterButton(
    description: String,
    containerColor: Color,
    contentColor: Color,
    border: BorderStroke,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        border = border,
        modifier =
            Modifier
                .size(40.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

private fun handleEmojiSearchKeyPress(
    keyLabel: String,
    controller: KeyboardController,
    currentMode: KeyboardMode,
    typingViewModel: TypingViewModel,
    fireHaptic: Boolean,
    setMode: (KeyboardMode) -> Unit,
) {
    if (keyLabel == KeyboardLayouts.SPACER) return
    typingViewModel.recordKeystroke()
    if (fireHaptic) typingViewModel.performKeyPressHaptic()
    when (keyLabel) {
        "SHIFT" -> {
            setMode(
                when (currentMode) {
                    KeyboardMode.LETTERS_LOWER -> KeyboardMode.LETTERS_UPPER
                    KeyboardMode.LETTERS_UPPER, KeyboardMode.LETTERS_CAPS_LOCK ->
                        KeyboardMode.LETTERS_LOWER
                    else -> currentMode
                },
            )
        }
        "SYMBOLS_SHIFT" -> {
            val page =
                if (currentMode == KeyboardMode.SYMBOLS) {
                    KeyboardMode.SYMBOLS_SHIFTED
                } else {
                    KeyboardMode.SYMBOLS
                }
            setMode(page)
        }
        "SYMBOLS" -> setMode(KeyboardMode.SYMBOLS)
        "ABC" -> setMode(KeyboardMode.LETTERS_LOWER)
        "NUMPAD" -> setMode(KeyboardMode.NUMPAD)
        "EMOJI" -> controller.switchMode(AppMode.EMOJI_PICKER)
        "STICKERS" -> controller.switchMode(AppMode.STICKER_PICKER)
        "CLIPBOARD" -> controller.switchMode(AppMode.CLIPBOARD)
        "DEL" -> controller.sendDelete()
        "ENTER" -> controller.sendEnter()
        "SPACE" -> controller.commitText(" ")
        else -> {
            controller.commitText(keyLabel)
            if (currentMode == KeyboardMode.LETTERS_UPPER) {
                setMode(KeyboardMode.LETTERS_LOWER)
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
private fun SuggestionAndVoiceStrip(
    voiceState: StateFlow<VoiceSessionState>,
    suggestionsState: StateFlow<List<String>>,
    emojiSuggestionsState: StateFlow<List<String>>,
    undoStateFlow: StateFlow<UndoAction?>,
    incognito: Boolean,
    fieldKind: FieldKind,
    shownClip: String?,
    clipPreview: String?,
    onSuggestionTap: (String) -> Unit,
    onEmojiSuggestionTap: (String) -> Unit,
    onClipChipTap: (String) -> Unit,
    onUndoTap: (UndoAction) -> Unit,
    onMicClick: () -> Unit,
    onVoiceStopClick: () -> Unit,
    onVoiceCancelClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Collected inside this non-inline composable so keystroke suggestions, undo state, and
    // ~30 Hz voice RMS emissions only recompose this strip and never TypingKeyboardView.
    val activeVoice by voiceState.collectAsState()
    val suggestions by suggestionsState.collectAsState()
    val emojiSuggestions by emojiSuggestionsState.collectAsState()
    val activeUndo = undoStateFlow.collectAsState().value
    val allowVoice = !incognito && fieldKind != FieldKind.PIN

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement =
                if (activeVoice !is VoiceSessionState.Idle) {
                    Arrangement.SpaceBetween
                } else if (activeUndo != null || (shownClip != null && suggestions.isEmpty())) {
                    Arrangement.Center
                } else {
                    Arrangement.SpaceEvenly
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (activeVoice !is VoiceSessionState.Idle) {
                VoiceStatusBar(
                    voiceState = activeVoice,
                    onCancelClick = onVoiceCancelClick,
                    modifier = Modifier.weight(1f),
                )
            } else if (activeUndo != null) {
                StripChip(
                    label = "Undo: ${activeUndo.original}",
                    description = "Undo autocorrect, restore ${activeUndo.original}",
                    color = StickyKeysTheme.colors.accentText,
                    announce = true,
                    onClick = { onUndoTap(activeUndo) },
                )
                suggestions.take(2).forEach { suggestion ->
                    StripChip(
                        label = suggestion,
                        description = "Suggestion: $suggestion",
                        color = StickyKeysTheme.colors.onSurface,
                        onClick = { onSuggestionTap(suggestion) },
                    )
                }
            } else if (shownClip != null && clipPreview != null) {
                val clipIcon = painterResource(R.drawable.ic_key_clipboard)
                if (suggestions.isEmpty() && emojiSuggestions.isEmpty()) {
                    StripChip(
                        label = clipPreview,
                        description = "Paste from clipboard: $clipPreview",
                        color = StickyKeysTheme.colors.onSurface,
                        leadingIcon = clipIcon,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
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
                    emojiSuggestions.take(1).forEach { glyph ->
                        StripChip(
                            label = glyph,
                            description = "Insert emoji",
                            color = StickyKeysTheme.colors.onSurface,
                            onClick = { onEmojiSuggestionTap(glyph) },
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
                val wordLimit = if (emojiSuggestions.isNotEmpty()) 2 else 3
                suggestions.take(wordLimit).forEach { suggestion ->
                    StripChip(
                        label = suggestion,
                        description = "Suggestion: $suggestion",
                        color = StickyKeysTheme.colors.onSurface,
                        onClick = { onSuggestionTap(suggestion) },
                    )
                }
                emojiSuggestions.take(2).forEach { glyph ->
                    StripChip(
                        label = glyph,
                        description = "Insert emoji",
                        color = StickyKeysTheme.colors.onSurface,
                        onClick = { onEmojiSuggestionTap(glyph) },
                    )
                }
            }
        }

        if (allowVoice) {
            val isListening = activeVoice is VoiceSessionState.Listening
            Box(
                modifier =
                    Modifier
                        .size(30.dp)
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .background(
                            if (isListening) {
                                StickyKeysTheme.colors.primary.copy(alpha = 0.16f)
                            } else {
                                Color.Transparent
                            },
                        ).clickable(role = Role.Button) {
                            if (isListening) {
                                onVoiceStopClick()
                            } else {
                                onMicClick()
                            }
                        }.semantics {
                            contentDescription =
                                if (isListening) "Stop voice input" else "Voice input"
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
                            StickyKeysTheme.roleColors.toolbarFg
                                ?: StickyKeysTheme.colors.onSurfaceVariant
                        },
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun VoiceStatusBar(
    voiceState: VoiceSessionState,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(28.dp)
                    .minimumInteractiveComponentSize()
                    .clip(CircleShape)
                    .background(StickyKeysTheme.colors.surfaceVariant.copy(alpha = 0.65f))
                    .clickable(role = Role.Button, onClick = onCancelClick)
                    .semantics { contentDescription = "Discard voice input" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_voice_trash),
                contentDescription = null,
                tint = StickyKeysTheme.colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }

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
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (voiceState is VoiceSessionState.Listening) {
                val dotScale = (0.7f + voiceState.rmsLevel * 0.7f).coerceIn(0.7f, 1.4f)
                Box(
                    modifier =
                        Modifier
                            .size(8.dp)
                            .graphicsLayer {
                                scaleX = dotScale
                                scaleY = dotScale
                            }.clip(CircleShape)
                            .background(StickyKeysTheme.colors.primary),
                )
            }
            Text(
                text = label,
                style = StickyKeysTheme.typography.labelLarge,
                color = StickyKeysTheme.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
