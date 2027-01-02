// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import com.uncoalesced.stickykeys.keyboardcore.domain.engine.TouchPoint
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PhantomSpaceController
import kotlinx.coroutines.launch

// What a key press does, kept apart from TypingKeyboardView so the composable file
// holds only drawing and gesture wiring. Nothing here is composable or remembered, so
// moving it has no effect on recomposition; KeyboardRecompositionTest still guards that.

internal fun handleKeyPress(
    keyLabel: String,
    controller: KeyboardController,
    currentMode: KeyboardMode,
    viewModel: TypingViewModel,
    coroutineScope: kotlinx.coroutines.CoroutineScope,
    touchPoint: TouchPoint? = null,
    fireHaptic: Boolean = true,
    phantomSpace: PhantomSpaceController? = null,
    setMode: (KeyboardMode) -> Unit,
) {
    if (keyLabel == KeyboardLayouts.SPACER) return
    // Always record keystroke telemetry/stats regardless of whether down-haptics already fired.
    viewModel.recordKeystroke()
    if (fireHaptic) viewModel.performKeyPressHaptic()
    when (keyLabel) {
        "SHIFT" -> {
            // Timing decides, not position in a cycle. A second tap soon after the first
            // latches caps lock; a later one turns shift back off. See nextShiftMode.
            setMode(nextShiftMode(currentMode, viewModel.consumeShiftTapGap()))
        }
        "SYMBOLS_SHIFT" -> {
            val page =
                if (currentMode == KeyboardMode.SYMBOLS) {
                    KeyboardMode.SYMBOLS_SHIFTED
                } else {
                    KeyboardMode.SYMBOLS
                }
            viewModel.symbolsPageMemory.remember(page)
            setMode(page)
        }
        // Opens on the page the user last used, not always the first one (issue #30).
        "SYMBOLS" -> setMode(viewModel.symbolsPageMemory.page)
        "ABC" -> setMode(sentenceStartMode(viewModel, KeyboardMode.LETTERS_LOWER))
        "NUMPAD" -> setMode(KeyboardMode.NUMPAD)
        // One tap from either key straight into the unified picker: no menu, no intermediate
        // panel. They differ only in which tab the picker opens on.
        "EMOJI" -> controller.switchMode(AppMode.EMOJI_PICKER)
        "STICKERS" -> controller.switchMode(AppMode.STICKER_PICKER)
        "CLIPBOARD" -> controller.switchMode(AppMode.CLIPBOARD)
        "DEL" -> {
            // Fast path when deleting strictly inside a tracked word with no pending undo or
            // glide commit: reuse the local tail mirror and skip the blocking getTextBeforeCursor
            // Binder IPC altogether.
            if (viewModel.canDeleteLocally()) {
                val deleteLen = backspaceLengthFor(viewModel.localLastTwoChars())
                if (deleteLen in 1..viewModel.getCurrentWord().length) {
                    phantomSpace?.reset()
                    viewModel.onDeleteLocal(deleteLen)
                    controller.deleteBefore(deleteLen)
                    return
                }
            }
            // Read before the delete lands, the same shape and for the same reason the SPACE
            // branch below reads for doubleSpaceReplacement: onDelete has to know whether the
            // caret is landing on a sentence boundary, and the local currentWord mirror cannot
            // answer that -- it is always empty straight after punctuation, which is not the
            // same fact (roadmap 4G.7).
            //
            // One bounded read per backspace; reuse its last two characters to size the delete
            // directly instead of issuing a second blocking getTextBeforeCursor IPC inside
            // StickyKeysIME.sendDelete().
            val textBefore = controller.textBeforeCursor(WORD_CONTEXT_CHARS)
            // Straight after an autocorrect, backspace takes the correction back rather than
            // eating the space: "The " returns to "teh" with the caret at its end (roadmap
            // 4R.3). Same one round-trip the undo chip uses, minus the trailing space.
            val revert = viewModel.autocorrectToRevert(textBefore)
            if (revert != null) {
                phantomSpace?.reset()
                controller.replaceTextBeforeCursor(
                    revert.corrected.length + revert.suffix.length,
                    revert.original,
                )
                viewModel.onAutocorrectReverted(revert.original)
                return
            }
            // Always run onDelete before disarming so a glide undo consumes lastGlideCommit and
            // deletes the whole word + space in one step instead of leaving stale glide state.
            phantomSpace?.reset()
            val charCount = viewModel.onDelete(textBefore)
            if (charCount > 1) {
                controller.deleteBefore(charCount)
            } else if (textBefore.isNotEmpty()) {
                val deleteLen = backspaceLengthFor(textBefore.takeLast(2))
                if (deleteLen > 0) controller.deleteBefore(deleteLen)
            } else {
                controller.sendDelete()
            }
        }
        "ENTER" -> {
            // Whether Enter may finish a word depends on what Enter *is* in this field, and
            // the two cases are opposites rather than shades.
            //
            // Submit-style Enter must not learn. It deliberately does not autocorrect -- there
            // is no safe moment, since before needs a blocking lookup and after is too late in
            // a field that has already sent -- so learning anyway writes an unchecked word to
            // disk. Measured on device: two sends of "teh" put it in the dictionary at
            // frequency 2, after which autocorrect stops fixing it permanently and the
            // suggestion strip starts offering it. In a send-on-enter chat app that is the
            // ordinary typing path, so the damage is routine rather than exotic.
            //
            // Newline Enter has no send and therefore no race, so the word is genuinely
            // finished and may be learned.
            //
            // The correction is *evaluated* and never *applied*. The return key does not
            // rewrite what the user typed, in any field -- that part is settled -- but running
            // the lookup anyway is what stops Enter teaching the dictionary a misspelling. The
            // dictionary learns what the word should have been; the text on screen keeps what
            // the user actually pressed, and they can see it and fix it themselves.
            //
            // No generation token here, unlike the space and punctuation paths. Those guard a
            // *rewrite* against text having moved underneath it. Nothing is rewritten here, and
            // a word the user finished stays a word they finished however much they type next.
            if (viewModel.enterEndsAWord()) {
                phantomSpace?.onEditorSwitched()
                val typedWord = currentWordText(controller)
                val touches = viewModel.consumeWordTouches()
                controller.sendEnter()
                viewModel.onSentenceStarted()
                if (typedWord.isNotBlank()) {
                    val session = viewModel.inputSession.value
                    coroutineScope.launch {
                        val corrected =
                            viewModel.getAutoCorrectionFor(
                                typedWord,
                                touchesSnapshot = touches,
                            )
                        if (viewModel.inputSession.value != session ||
                            viewModel.incognito.value
                        ) {
                            return@launch
                        }
                        viewModel.onWordAccepted(
                            corrected ?: typedWord,
                            touchesSnapshot = if (corrected == null) touches else emptyList(),
                            updateContext = false,
                        )
                    }
                }
                setMode(sentenceStartMode(viewModel, currentMode))
                return
            }
            viewModel.onWordAbandoned()
            phantomSpace?.onEditorSwitched()
            controller.sendEnter()
            // Enter both finishes what was typed and starts something new -- a sent message,
            // or a fresh line. Latched shift and caps lock used to survive that, so the next
            // message began in whatever case the last one ended in, and a caps lock set for
            // one word stayed on across everything after it. Symbol pages are dropped for the
            // same reason: nobody starts a new message on the symbols page on purpose.
            viewModel.onSentenceStarted()
            // Read the flag rather than leaving this to the auto-capitalize effect: that
            // effect only re-runs when its key *changes*, so if the flag was already true
            // nothing would fire and the board would sit in lower case at a sentence start.
            setMode(sentenceStartMode(viewModel, currentMode))
        }
        "SPACE" -> {
            val rawTextBefore = controller.readTextBeforeCursorOrNull(WORD_CONTEXT_CHARS)
            val textBefore = rawTextBefore ?: ""
            val localFallbackWord = if (rawTextBefore == null) viewModel.getCurrentWord() else ""
            val typedWord = wordUnderCaret(textBefore)
            val clauseStart = startsClause(textBefore)

            if (currentMode != KeyboardMode.NUMPAD && viewModel.consumeDoubleSpace()) {
                val replacement = doubleSpaceReplacement(textBefore)
                if (replacement != null) {
                    phantomSpace?.reset()
                    viewModel.consumeWordTouches()
                    controller.replaceTextBeforeCursor(1, replacement)
                    viewModel.onSentenceStarted()
                    setMode(sentenceStartMode(viewModel, currentMode))
                    return
                }
            }

            val touches = viewModel.consumeWordTouches()
            phantomSpace?.consume()
            // Commit the space FIRST, synchronously, so key order can never invert.
            controller.commitText(" ")
            val token = viewModel.onSpacePressed()

            if (currentMode == KeyboardMode.SYMBOLS ||
                currentMode == KeyboardMode.SYMBOLS_SHIFTED
            ) {
                setMode(sentenceStartMode(viewModel, KeyboardMode.LETTERS_LOWER))
            }

            if (typedWord.isNotBlank()) {
                val session = viewModel.inputSession.value
                coroutineScope.launch {
                    val outcome =
                        viewModel.evaluateBoundaryWord(
                            typedWord,
                            clauseStart,
                            touchesSnapshot = touches,
                        )
                    if (viewModel.inputSession.value != session) return@launch
                    val corrected = outcome.autoCommit
                    if (corrected != null && viewModel.isCurrent(token)) {
                        controller.replaceTextBeforeCursor(typedWord.length + 1, "$corrected ")
                        viewModel.onAutoCorrected(
                            typedWord,
                            corrected,
                            suffix = " ",
                            touchesSnapshot = touches,
                        )
                    } else if (corrected == null) {
                        viewModel.onWordAccepted(
                            typedWord,
                            offerCorrections = true,
                            touchesSnapshot = touches,
                            precomputedOffers = outcome.declinedOffers,
                        )
                    }
                }
            } else if (rawTextBefore == null && localFallbackWord.isNotBlank()) {
                viewModel.onUnansweredEditorWordEnded(localFallbackWord)
            } else {
                // Comma / closing bracket / quote followed by Space: refresh next-word predictions.
                viewModel.refreshSuggestions()
            }
        }
        else -> {
            val isLetter = keyLabel.length == 1 && keyLabel.first().isLetter()
            if (isLetter) {
                phantomSpace?.onLetterOrDigit()
                val (resolvedLabel, resolvedTouch) =
                    viewModel.resolveContextWeightedKey(keyLabel, touchPoint)
                viewModel.onKeyPressed(resolvedLabel, resolvedTouch)
                controller.commitText(resolvedLabel)
            } else {
                // Only pay the blocking getTextBeforeCursor Binder IPC when this symbol actually
                // terminates a word or can collapse a live phantom space (skips IPC on every
                // PIN/numpad digit and interior punctuation like apostrophe/hyphen).
                val wordEnding = endsAWord(keyLabel)
                val needsEditorRead = wordEnding || phantomSpace?.isArmed == true
                val textBefore =
                    if (needsEditorRead) {
                        controller.textBeforeCursor(WORD_CONTEXT_CHARS)
                    } else {
                        ""
                    }
                val eatPhantomSpace =
                    phantomSpace?.onPunctuation(keyLabel) == true && textBefore.endsWith(" ")
                val contextBefore = if (eatPhantomSpace) textBefore.dropLast(1) else textBefore
                val typedWord = if (wordEnding) wordUnderCaret(contextBefore) else ""
                val clauseStart = if (wordEnding) startsClause(contextBefore) else false
                val touches = viewModel.consumeWordTouches()
                if (eatPhantomSpace) {
                    controller.replaceTextBeforeCursor(1, keyLabel)
                } else {
                    controller.commitText(keyLabel)
                }
                val token = viewModel.onSymbolCommitted(keyLabel)

                if (typedWord.isNotBlank() && wordEnding) {
                    val session = viewModel.inputSession.value
                    coroutineScope.launch {
                        val outcome =
                            viewModel.evaluateBoundaryWord(
                                typedWord,
                                clauseStart,
                                touchesSnapshot = touches,
                            )
                        if (viewModel.inputSession.value != session) return@launch
                        val corrected = outcome.autoCommit
                        if (corrected != null && viewModel.isCurrent(token)) {
                            controller.replaceTextBeforeCursor(
                                typedWord.length + keyLabel.length,
                                corrected + keyLabel,
                            )
                            viewModel.onAutoCorrected(
                                typedWord,
                                corrected,
                                suffix = keyLabel,
                                touchesSnapshot = touches,
                            )
                        } else if (corrected != null) {
                            val currentTail =
                                controller.textBeforeCursor(
                                    typedWord.length + keyLabel.length + 2,
                                )
                            if (viewModel.getCurrentWord().isEmpty() &&
                                currentTail.endsWith(typedWord + keyLabel + " ")
                            ) {
                                controller.replaceTextBeforeCursor(
                                    typedWord.length + keyLabel.length + 1,
                                    corrected + keyLabel + " ",
                                )
                                viewModel.onAutoCorrected(
                                    typedWord,
                                    corrected,
                                    suffix = keyLabel + " ",
                                    touchesSnapshot = touches,
                                )
                            }
                        } else {
                            viewModel.onWordAccepted(typedWord, touchesSnapshot = touches)
                        }
                    }
                }
            }

            // One-shot shift is consumed by any key -- unless the key that consumed it also
            // re-armed it, which a sentence-ending mark does. See modeAfterPrintableKey.
            modeAfterPrintableKey(currentMode, viewModel.shouldAutoCapitalize.value)
                ?.let(setMode)
        }
    }
}

/**
 * Whether committing [keyLabel] means the word before it is finished.
 *
 * Only marks that genuinely close a word. The apostrophe is excluded because it sits *inside*
 * words ("don't"), and the hyphen because a hyphenated compound is still being typed --
 * correcting on either would fire halfway through a word the user had not finished.
 */
internal fun endsAWord(keyLabel: String): Boolean =
    keyLabel.length == 1 && keyLabel[0] in WORD_TERMINATORS

/** Punctuation after which the preceding word is complete and worth checking. */
private const val WORD_TERMINATORS = ".,!?;:"

/**
 * The word under the caret, as the *editor* has it.
 *
 * The single source for anything that must be true of the text rather than of this keyboard's
 * running buffer. Two things depend on that distinction, and both were bugs before they did:
 *
 *  - **Sizing a destructive edit.** The suggestion strip deleted `currentWord.length`
 *    characters of whatever happened to be there, which is the wrong span after a caret tap
 *    or a paste.
 *  - **Learning.** A field with an input filter accepts none of what was typed and the buffer
 *    records all of it, so `qwxzj` typed into a phone field was learned from an empty field.
 *
 * One editor read per word boundary, never per keystroke -- the thing this codebase forbids
 * everywhere else.
 */
internal fun currentWordText(controller: KeyboardController): String =
    wordUnderCaret(controller.textBeforeCursor(WORD_CONTEXT_CHARS))

/**
 * How far back a word-wise delete looks for its boundary.
 *
 * Generous enough for any single word plus the whitespace before it, and bounded because this
 * is a blocking read into the host process. A word longer than this is deleted as far as the
 * window reaches, which is the same thing a longer look would do one step later.
 */
internal const val MAX_WORD_DELETE_LOOKBEHIND = 64

/** How many characters the word under the caret occupies, read from the editor. */
internal fun currentWordSpan(controller: KeyboardController): Int =
    currentWordText(controller).length

/**
 * The board after something that starts a new sentence: Enter, or a double-space full stop.
 *
 * Letters, in the case auto-capitalize asks for, except on the number pad: Enter in an amount
 * or code field submits or moves on, and dropping the user onto QWERTY for the next value
 * would make them find the `1234` key again for every one.
 */
private fun sentenceStartMode(
    viewModel: TypingViewModel,
    currentMode: KeyboardMode,
): KeyboardMode =
    when {
        currentMode == KeyboardMode.NUMPAD -> KeyboardMode.NUMPAD
        viewModel.capsCharacters.value -> KeyboardMode.LETTERS_CAPS_LOCK
        viewModel.shouldAutoCapitalize.value -> KeyboardMode.LETTERS_UPPER
        else -> KeyboardMode.LETTERS_LOWER
    }
