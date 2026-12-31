// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

import android.os.Build
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.TextAttribute
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PhantomSpaceController
import com.uncoalesced.stickykeys.keyboardcore.ime.CursorMove
import com.uncoalesced.stickykeys.keyboardcore.ime.backspaceLengthFor
import com.uncoalesced.stickykeys.keyboardcore.ime.cursorTargetFor
import com.uncoalesced.stickykeys.keyboardcore.ime.enterInsertsNewline
import com.uncoalesced.stickykeys.keyboardcore.ime.textAroundSelectionEnd
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single testable owner of active composing state, [PhantomSpaceController], caret prediction
 * queue (`pendingCarets`), API 33/34 dispatch, editor strategy routing, password/PIN privacy
 * isolation, and the runtime `useComposingMode` kill-switch.
 */
class InputConnectionController(
    private val selector: CommitStrategySelector = CommitStrategySelector(),
    val phantomSpace: PhantomSpaceController = PhantomSpaceController(),
    private val sdkInt: Int = Build.VERSION.SDK_INT,
    private val enableReplaceTextApi34: Boolean = true,
    private val uptimeMillis: () -> Long = { SystemClock.uptimeMillis() },
    private val onCaretPredicted: ((Int) -> Unit)? = null,
) {
    /** Active editor profile, re-classified on every [onStartInput]. */
    var activeProfile: EditorProfile = EditorProfile.from(null)
        private set

    /** Active commit strategy matching [activeProfile]. */
    var activeStrategy: EditorCommitStrategy = selector.selectStrategy(activeProfile)
        private set

    /**
     * Runtime kill-switch for active-word composing mode.
     *
     * Defaults to `true` for standard and rich-text chat editors. Setting to `false` routes
     * composing calls through a legacy commit-on-press fallback without calling
     * `InputConnection.setComposingText`.
     */
    var useComposingMode: Boolean = true

    /** User's manual private mode switch, folded into [isPrivacyIsolated]. */
    var manualPrivateMode: Boolean = false

    /** Current composing buffer tracked locally by this controller. */
    var composingText: String = ""
        private set

    /** Whether an `InputConnection` composing span is currently open in the host editor. */
    var isComposing: Boolean = false
        private set

    /** Mirror of the caret selection start, kept in sync by [onUpdateSelection]. */
    var selStart: Int = 0
        private set

    /** Mirror of the caret selection end, kept in sync by [onUpdateSelection]. */
    var selEnd: Int = 0
        private set

    /** Number of times `setComposingText` threw [RuntimeException] and recovered cleanly. */
    var composingRuntimeFallbackCount: Int = 0
        private set

    private val _hasSelection = MutableStateFlow(false)

    /** Whether the host editor currently has a non-empty selection. */
    val hasSelection: StateFlow<Boolean> = _hasSelection.asStateFlow()

    private var composingStart: Int = -1
    private val pendingCarets = ArrayDeque<Pair<Int, Int>>()
    private var caretMoveRefused = false

    private var hasStartedSession = false
    private var lastPackage: String? = null
    private var lastFieldId: Int = -1
    private var lastInputType: Int = -1
    private var lastImeOptions: Int = -1
    private var lastInitialSelStart: Int = -1
    private var lastInitialSelEnd: Int = -1

    /** True when the active session is a credential, incognito, or manually private field. */
    val isPrivacyIsolated: Boolean
        get() = activeProfile.isPrivacyIsolated(manualPrivateMode)

    val allowsSuggestions: Boolean
        get() =
            !isPrivacyIsolated &&
                !activeProfile.isUriOrEmailOrCode &&
                activeProfile.supportsComposing

    val allowsAutoCorrect: Boolean
        get() = !isPrivacyIsolated && activeProfile.supportsAutoCorrect

    val allowsAutoSpace: Boolean
        get() = !isPrivacyIsolated && activeProfile.supportsAutoSpace

    val allowsLearning: Boolean
        get() = !isPrivacyIsolated && !activeProfile.isUriOrEmailOrCode && !activeProfile.isTypeNull

    val allowsGlide: Boolean
        get() = !isPrivacyIsolated && activeProfile.supportsComposing

    val allowsClipboardCapture: Boolean
        get() = !isPrivacyIsolated

    /**
     * Resets session state and selects the editor strategy for [editorInfo].
     */
    fun onStartInput(
        editorInfo: EditorInfo?,
        restarting: Boolean = false,
    ) {
        val (profile, strategy) = selector.select(editorInfo)
        activeProfile = profile
        activeStrategy = strategy
        pendingCarets.clear()
        caretMoveRefused = false
        clearComposingState()
        phantomSpace.onEditorSwitched()
        selStart = (editorInfo?.initialSelStart ?: 0).coerceAtLeast(0)
        selEnd = (editorInfo?.initialSelEnd ?: 0).coerceAtLeast(selStart)
        _hasSelection.value = selStart != selEnd
        recordSessionInfo(editorInfo)
    }

    /**
     * View-start hook that avoids overwriting a fresher [onUpdateSelection] caret when
     * `onStartInputView` fires for the same editor session started in [onStartInput].
     */
    fun onStartInputView(
        editorInfo: EditorInfo?,
        restarting: Boolean = false,
    ) {
        if (hasStartedSession && sameEditor(editorInfo)) {
            return
        }
        onStartInput(editorInfo, restarting)
    }

    /** Clears per-session composing and phantom-space state when the input session finishes. */
    fun onFinishInput() {
        clearComposingState()
        phantomSpace.onEditorSwitched()
        pendingCarets.clear()
        caretMoveRefused = false
        hasStartedSession = false
        _hasSelection.value = false
    }

    /**
     * Reconciles a host selection update against predicted caret positions.
     *
     * Returns `true` when the caret moved externally (user tap, paste, autofill), meaning the
     * caller should re-read surrounding text and invalidate any in-flight decode.
     */
    fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ): Boolean {
        val incoming = newSelStart to newSelEnd
        val matchIdx = pendingCarets.indexOf(incoming)
        val external: Boolean
        if (matchIdx >= 0) {
            repeat(matchIdx + 1) { pendingCarets.removeFirst() }
            if (pendingCarets.isEmpty()) {
                selStart = newSelStart
                selEnd = newSelEnd
            }
            external = false
        } else {
            external = newSelStart != selStart || newSelEnd != selEnd
            pendingCarets.clear()
            selStart = newSelStart
            selEnd = newSelEnd
        }
        _hasSelection.value = selStart != selEnd
        if (external) {
            phantomSpace.onCaretMoved()
            clearComposingState()
        }
        return external
    }

    /** Commits [text] through the active strategy with optional phantom-space arming. */
    fun commitText(
        ic: InputConnection?,
        text: String,
        newCursorPosition: Int = 1,
        trailingSeparator: String? = null,
        armPhantomSpace: Boolean = false,
    ): CommitResult {
        if (ic == null) return CommitResult(succeeded = false)
        val shouldArm = armPhantomSpace && allowsAutoSpace
        val payload =
            CommitPayload(
                replacementText = text,
                trailingSeparator = trailingSeparator,
                usePhantomSpace = shouldArm,
                finalizeComposing = isComposing,
                newCursorPosition = newCursorPosition,
            )
        return commit(ic, payload)
    }

    /**
     * Updates the composing span, or falls back to legacy commit-on-press when
     * [useComposingMode] is `false` or the active strategy is literal.
     */
    fun setComposingText(
        ic: InputConnection?,
        text: CharSequence,
        newCursorPosition: Int = 1,
        textAttribute: TextAttribute? = null,
    ): CommitResult {
        if (ic == null) return CommitResult(succeeded = false)

        if (!useComposingMode && activeProfile.supportsComposing) {
            return commitComposingFallback(ic, text, newCursorPosition)
        }

        val spanStartBefore =
            if (isComposing && composingStart >= 0) {
                composingStart
            } else {
                minOf(selStart, selEnd).coerceAtLeast(0)
            }
        val result =
            activeStrategy.setComposing(
                ic = ic,
                text = text,
                newCursorPosition = newCursorPosition,
                textAttribute = textAttribute,
                runtime = runtime(),
            )
        if (result.succeeded) {
            if (result.composingActive) {
                composingStart = spanStartBefore
                composingText = text.toString()
                isComposing = true
            } else {
                clearComposingState()
            }
            result.predictedCaret?.let(::predictCaret)
        }
        return result
    }

    /** Finishes any active composing span cleanly without deleting its text. */
    fun finishComposingText(ic: InputConnection?): CommitResult {
        if (ic == null) return CommitResult(succeeded = false)
        if (!useComposingMode && !isComposing) {
            clearComposingState()
            return CommitResult(succeeded = true, composingActive = false)
        }
        val result = activeStrategy.finishComposing(ic, runtime())
        clearComposingState()
        return result
    }

    /** Executes a structured [CommitPayload] via the active [EditorCommitStrategy]. */
    fun commit(
        ic: InputConnection?,
        payload: CommitPayload,
    ): CommitResult {
        if (ic == null) return CommitResult(succeeded = false)
        val effectivePayload =
            if (payload.usePhantomSpace && !allowsAutoSpace) {
                payload.copy(usePhantomSpace = false)
            } else {
                payload
            }
        val spanStartBefore =
            if (isComposing && composingStart >= 0) {
                composingStart
            } else {
                minOf(selStart, selEnd).coerceAtLeast(0)
            }
        val result = activeStrategy.commit(ic, effectivePayload, runtime())
        if (result.succeeded) {
            if (result.composingActive) {
                composingStart = spanStartBefore
                composingText =
                    (effectivePayload.composingText ?: effectivePayload.effectiveText).toString()
                isComposing = true
            } else {
                clearComposingState()
            }
            result.predictedCaret?.let(::predictCaret)
            if (result.predictedCaret == null && selStart != selEnd) {
                _hasSelection.value = false
            }
            if (result.armedPhantomSpace) {
                phantomSpace.arm()
            } else {
                phantomSpace.reset()
            }
        }
        return result
    }

    /** Replaces [charCount] characters before the caret with [replacement]. */
    fun replaceTextBeforeCursor(
        ic: InputConnection?,
        charCount: Int,
        replacement: String,
        oldText: CharSequence? = null,
    ): CommitResult {
        if (ic == null) return CommitResult(succeeded = false)
        val end = minOf(selStart, selEnd).coerceAtLeast(0)
        val start = (end - charCount.coerceAtLeast(0)).coerceAtLeast(0)
        return replaceRange(
            ic = ic,
            start = start,
            end = end,
            text = replacement,
            oldText = oldText,
            newCursorPosition = 1,
            allowComposingRegion = true,
        )
    }

    /** Replaces the document range `[start, end)` via the active strategy. */
    fun replaceRange(
        ic: InputConnection?,
        start: Int,
        end: Int,
        text: CharSequence,
        oldText: CharSequence? = null,
        newCursorPosition: Int = 1,
        allowComposingRegion: Boolean = true,
    ): CommitResult {
        if (ic == null) return CommitResult(succeeded = false)
        val result =
            activeStrategy.replaceRange(
                ic = ic,
                start = start,
                end = end,
                text = text,
                oldText = oldText,
                newCursorPosition = newCursorPosition,
                allowComposingRegion = allowComposingRegion,
                runtime = runtime(),
            )
        if (result.succeeded) {
            clearComposingState()
            phantomSpace.reset()
            result.predictedCaret?.let(::predictCaret)
        }
        return result
    }

    /**
     * Deletes the active selection or one surrogate-safe character before the caret.
     *
     * Uses `deleteSurroundingText` rather than a zero-timestamp `KEYCODE_DEL` event so editors
     * never drop the delete as stale.
     */
    fun sendDelete(ic: InputConnection?): Boolean {
        if (ic == null) return false
        phantomSpace.onBackspace()
        if (selStart != selEnd) {
            val ok = ic.commitText("", 1)
            clearComposingState()
            if (ok) {
                predictCaret(minOf(selStart, selEnd).coerceAtLeast(0))
            }
            return ok
        }
        if (activeStrategy.quirkClass == EditorQuirkClass.TERMINAL_LITERAL) {
            sendRawDelete(ic)
            return true
        }
        val before = ic.getTextBeforeCursor(2, 0)?.toString()
        if (before == null) {
            sendRawDelete(ic)
            return true
        }
        val charCount = backspaceLengthFor(before)
        if (charCount == 0) return false
        val ok = ic.deleteSurroundingText(charCount, 0)
        if (ok) {
            if (composingText.isNotEmpty()) {
                composingText = composingText.dropLast(charCount.coerceAtMost(composingText.length))
                if (composingText.isEmpty()) {
                    clearComposingState()
                }
            }
            predictCaret((selEnd - charCount).coerceAtLeast(0))
        }
        return ok
    }

    /** Removes [charCount] characters immediately before the caret in one edit. */
    fun deleteBefore(
        ic: InputConnection?,
        charCount: Int,
    ): Boolean {
        if (ic == null || charCount <= 0) return false
        phantomSpace.onBackspace()
        if (selStart != selEnd) {
            val ok = ic.commitText("", 1)
            clearComposingState()
            if (ok) {
                predictCaret(minOf(selStart, selEnd).coerceAtLeast(0))
            }
            return ok
        }
        val ok = ic.deleteSurroundingText(charCount, 0)
        if (ok) {
            if (composingText.isNotEmpty()) {
                composingText = composingText.dropLast(charCount.coerceAtMost(composingText.length))
                if (composingText.isEmpty()) {
                    clearComposingState()
                }
            }
            predictCaret((selEnd - charCount).coerceAtLeast(0))
        }
        return ok
    }

    /** Bounded read before the cursor; `null` when unavailable or unanswered by the host. */
    fun readTextBeforeCursor(
        ic: InputConnection?,
        maxChars: Int,
    ): String? = ic?.getTextBeforeCursor(maxChars, 0)?.toString()

    /** Dispatches Enter according to [editorInfo], sending a raw key event on newline/fallback. */
    fun sendEnter(
        ic: InputConnection?,
        editorInfo: EditorInfo?,
    ): Boolean {
        if (ic == null) return false
        phantomSpace.reset()
        if (isComposing) {
            finishComposingText(ic)
        }
        if (editorInfo == null) {
            return sendRawEnter(ic)
        }
        if (enterInsertsNewline(editorInfo.inputType, editorInfo.imeOptions)) {
            val sent = sendRawEnter(ic)
            if (sent) {
                predictCaret(minOf(selStart, selEnd) + 1)
            }
            return sent
        }
        val action = editorInfo.imeOptions and EditorInfo.IME_MASK_ACTION
        val actionable =
            action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED
        if (!actionable || !ic.performEditorAction(action)) {
            return sendRawEnter(ic)
        }
        return true
    }

    /**
     * Moves the caret inside [ic]. Uses `setSelection` for horizontal/document navigation and
     * boundary-guarded vertical DPAD key events in multiline fields so `UP`/`DOWN` follow visual
     * wrapped lines instead of skipping whole newline-delimited paragraphs.
     */
    fun moveCursor(
        ic: InputConnection?,
        move: CursorMove,
        extend: Boolean = false,
        onLimitRefused: () -> Unit = {},
    ): Boolean {
        if (ic == null) return false
        val caret = if (extend) selEnd else maxOf(selStart, selEnd)
        val anchor = if (extend) selStart else caret
        val scan = if (move == CursorMove.LEFT || move == CursorMove.RIGHT) 2 else MAX_SCAN
        var before = ic.getTextBeforeCursor(scan, 0)?.toString() ?: return false
        var after = ic.getTextAfterCursor(scan, 0)?.toString() ?: return false

        if (extend && selStart != selEnd) {
            val selected = ic.getSelectedText(0)?.toString().orEmpty()
            val around = textAroundSelectionEnd(before, after, selected, selStart, selEnd, scan)
            before = around.first
            after = around.second
        }

        if (move == CursorMove.UP || move == CursorMove.DOWN) {
            val atBoundary =
                (move == CursorMove.UP && before.isEmpty()) ||
                    (move == CursorMove.DOWN && after.isEmpty())
            if (atBoundary) {
                if (!caretMoveRefused) {
                    caretMoveRefused = true
                    onLimitRefused()
                }
                return false
            }
            val allowVisualDpad =
                !activeProfile.isSensitive &&
                    !activeProfile.isUriOrEmailOrCode &&
                    (activeProfile.isMultiline || before.contains('\n') || after.contains('\n'))
            if (allowVisualDpad) {
                caretMoveRefused = false
                phantomSpace.onCaretMoved()
                if (isComposing) {
                    finishComposingText(ic)
                }
                val keyCode =
                    if (move == CursorMove.UP) {
                        KeyEvent.KEYCODE_DPAD_UP
                    } else {
                        KeyEvent.KEYCODE_DPAD_DOWN
                    }
                if (sendDpadVertical(ic, keyCode, extend)) {
                    if (!extend) {
                        _hasSelection.value = false
                    }
                    return true
                }
            }
        }

        val target =
            (if (move == CursorMove.DOC_END) docEnd(ic)?.takeIf { it > caret } else null)
                ?: cursorTargetFor(before, after, caret, move)?.coerceAtLeast(0)
        if (target == null) {
            if (!caretMoveRefused) {
                caretMoveRefused = true
                onLimitRefused()
            }
            return false
        }
        caretMoveRefused = false
        phantomSpace.onCaretMoved()
        if (isComposing) {
            finishComposingText(ic)
        }

        return if (extend) {
            val ok = ic.setSelection(anchor, target)
            if (ok) recordPendingCaret(anchor, target)
            ok
        } else {
            val ok = ic.setSelection(target, target)
            if (ok) recordPendingCaret(target, target)
            ok
        }
    }

    /** Delegates a context menu action (`selectAll`, `copy`, `paste`, etc.) to the host editor. */
    fun performContextMenuAction(
        ic: InputConnection?,
        actionId: Int,
    ): Boolean {
        if (ic == null) return false
        phantomSpace.onCaretMoved()
        val handled = ic.performContextMenuAction(actionId)
        if (handled) {
            when (actionId) {
                android.R.id.selectAll -> {
                    val hasSelectedText =
                        runCatching { ic.getSelectedText(0)?.isNotEmpty() == true }
                            .getOrDefault(false)
                    val hasText =
                        hasSelectedText ||
                            runCatching {
                                ic.getTextBeforeCursor(1, 0)?.isNotEmpty() == true ||
                                    ic.getTextAfterCursor(1, 0)?.isNotEmpty() == true
                            }.getOrDefault(false)
                    _hasSelection.value = hasText
                }
                android.R.id.cut -> {
                    _hasSelection.value = false
                }
            }
        }
        return handled
    }

    /** Re-syncs [hasSelection] from the live [InputConnection] and cached selection bounds. */
    fun refreshSelection(ic: InputConnection?) {
        if (ic == null) {
            _hasSelection.value = false
            return
        }
        val hasSelectedText =
            runCatching { ic.getSelectedText(0)?.isNotEmpty() == true }.getOrDefault(false)
        _hasSelection.value = hasSelectedText || (selStart != selEnd)
    }

    private fun commitComposingFallback(
        ic: InputConnection,
        text: CharSequence,
        newCursorPosition: Int,
    ): CommitResult {
        phantomSpace.reset()
        if (isComposing) {
            ic.finishComposingText()
            isComposing = false
            composingStart = -1
        }
        val next = text.toString()
        val prev = composingText
        val result: CommitResult
        val caretAlreadyPredicted: Boolean
        if (prev.isEmpty()) {
            val ok = ic.commitText(next, newCursorPosition)
            val base = minOf(selStart, selEnd).coerceAtLeast(0)
            result =
                CommitResult(
                    succeeded = ok,
                    committedTextLength = if (ok) next.length else 0,
                    predictedCaret = if (ok) base + next.length else null,
                    usedFallback = true,
                    composingActive = false,
                    diagnosticEvent = DIAGNOSTIC_KILL_SWITCH_COMMIT,
                )
            caretAlreadyPredicted = false
        } else if (next.startsWith(prev)) {
            val delta = next.substring(prev.length)
            val ok = if (delta.isEmpty()) true else ic.commitText(delta, newCursorPosition)
            val base = minOf(selStart, selEnd).coerceAtLeast(0)
            result =
                CommitResult(
                    succeeded = ok,
                    committedTextLength = if (ok) delta.length else 0,
                    predictedCaret = if (ok && delta.isNotEmpty()) base + delta.length else null,
                    usedFallback = true,
                    composingActive = false,
                    diagnosticEvent = DIAGNOSTIC_KILL_SWITCH_COMMIT,
                )
            caretAlreadyPredicted = false
        } else {
            val end = minOf(selStart, selEnd).coerceAtLeast(0)
            val start = (end - prev.length).coerceAtLeast(0)
            result =
                replaceRange(
                    ic = ic,
                    start = start,
                    end = end,
                    text = next,
                    oldText = prev,
                    newCursorPosition = newCursorPosition,
                    allowComposingRegion = false,
                ).copy(
                    usedFallback = true,
                    composingActive = false,
                    diagnosticEvent = DIAGNOSTIC_KILL_SWITCH_COMMIT,
                )
            caretAlreadyPredicted = true
        }
        if (result.succeeded) {
            composingText = next
            isComposing = false
            composingStart = -1
            if (!caretAlreadyPredicted) {
                result.predictedCaret?.let(::predictCaret)
            }
        }
        return result
    }

    private fun clearComposingState() {
        composingText = ""
        isComposing = false
        composingStart = -1
    }

    private fun recordSessionInfo(editorInfo: EditorInfo?) {
        hasStartedSession = true
        lastPackage = editorInfo?.packageName
        lastFieldId = editorInfo?.fieldId ?: -1
        lastInputType = editorInfo?.inputType ?: -1
        lastImeOptions = editorInfo?.imeOptions ?: -1
        lastInitialSelStart = editorInfo?.initialSelStart ?: -1
        lastInitialSelEnd = editorInfo?.initialSelEnd ?: -1
    }

    private fun sameEditor(editorInfo: EditorInfo?): Boolean =
        editorInfo != null &&
            editorInfo.packageName == lastPackage &&
            editorInfo.fieldId == lastFieldId &&
            editorInfo.inputType == lastInputType &&
            editorInfo.imeOptions == lastImeOptions &&
            editorInfo.initialSelStart == lastInitialSelStart &&
            editorInfo.initialSelEnd == lastInitialSelEnd

    private fun sendDpadVertical(
        ic: InputConnection,
        keyCode: Int,
        extend: Boolean,
    ): Boolean {
        val now = uptimeMillis()
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        val meta = if (extend) KeyEvent.META_SHIFT_ON else 0
        if (extend) {
            ic.sendKeyEvent(
                KeyEvent(
                    now,
                    now,
                    KeyEvent.ACTION_DOWN,
                    KeyEvent.KEYCODE_SHIFT_LEFT,
                    0,
                    KeyEvent.META_SHIFT_ON,
                    KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0,
                    flags,
                ),
            )
        }
        val down =
            ic.sendKeyEvent(
                KeyEvent(
                    now,
                    now,
                    KeyEvent.ACTION_DOWN,
                    keyCode,
                    0,
                    meta,
                    KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0,
                    flags,
                ),
            )
        val up =
            ic.sendKeyEvent(
                KeyEvent(
                    now,
                    now,
                    KeyEvent.ACTION_UP,
                    keyCode,
                    0,
                    meta,
                    KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0,
                    flags,
                ),
            )
        if (extend) {
            ic.sendKeyEvent(
                KeyEvent(
                    now,
                    now,
                    KeyEvent.ACTION_UP,
                    KeyEvent.KEYCODE_SHIFT_LEFT,
                    0,
                    0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0,
                    flags,
                ),
            )
        }
        return down || up
    }

    private fun sendRawDelete(ic: InputConnection) {
        val now = uptimeMillis()
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        ic.sendKeyEvent(
            KeyEvent(
                now,
                now,
                KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_DEL,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                flags,
            ),
        )
        ic.sendKeyEvent(
            KeyEvent(
                now,
                now,
                KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_DEL,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                flags,
            ),
        )
    }

    private fun sendRawEnter(ic: InputConnection): Boolean {
        val now = uptimeMillis()
        val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        val down =
            ic.sendKeyEvent(
                KeyEvent(
                    now,
                    now,
                    KeyEvent.ACTION_DOWN,
                    KeyEvent.KEYCODE_ENTER,
                    0,
                    0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0,
                    flags,
                ),
            )
        val up =
            ic.sendKeyEvent(
                KeyEvent(
                    now,
                    now,
                    KeyEvent.ACTION_UP,
                    KeyEvent.KEYCODE_ENTER,
                    0,
                    0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0,
                    flags,
                ),
            )
        return down || up
    }

    private fun docEnd(ic: InputConnection): Int? =
        ic.getExtractedText(ExtractedTextRequest(), 0)?.let {
            it.startOffset + (it.text?.length ?: 0)
        }

    private fun predictCaret(position: Int) {
        recordPendingCaret(position, position)
        onCaretPredicted?.invoke(position)
    }

    private fun recordPendingCaret(
        start: Int,
        end: Int,
    ) {
        if (pendingCarets.size >= MAX_PENDING_CARETS) {
            pendingCarets.removeFirst()
        }
        pendingCarets.addLast(start to end)
        selStart = start
        selEnd = end
        _hasSelection.value = start != end
    }

    private fun runtime(): StrategyRuntime =
        StrategyRuntime(
            sdkInt = sdkInt,
            enableReplaceTextApi34 = enableReplaceTextApi34,
            currentSelStart = selStart,
            currentSelEnd = selEnd,
            hasActiveComposing = isComposing,
            composingStart = composingStart,
            uptimeMillis = uptimeMillis,
            onComposingFallback = { composingRuntimeFallbackCount++ },
        )

    companion object {
        const val MAX_PENDING_CARETS = 32
        const val MAX_SCAN = 2000
        const val DIAGNOSTIC_KILL_SWITCH_COMMIT = "composing_kill_switch_commit"
    }
}
