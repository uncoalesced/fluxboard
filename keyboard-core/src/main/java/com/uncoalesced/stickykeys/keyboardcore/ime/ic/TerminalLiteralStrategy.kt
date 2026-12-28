// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import android.view.inputmethod.TextAttribute

/**
 * Literal strategy for `TYPE_NULL`, terminals, SSH clients, code editors, URI/email fields,
 * and credential fields (password/PIN).
 *
 * Disables composing spans, auto-space, and auto-correct. Commits synthesize hardware-like
 * [KeyEvent] sequences via a cached [KeyCharacterMap.VIRTUAL_KEYBOARD] lookup, falling back
 * to `commitText` only when zero key events were accepted.
 */
class TerminalLiteralStrategy(
    private val keyEventSynthesizer: ((CharSequence) -> Array<KeyEvent>?)? = null,
) : EditorCommitStrategy {
    override val quirkClass: EditorQuirkClass = EditorQuirkClass.TERMINAL_LITERAL

    @Volatile
    private var cachedKeyMap: KeyCharacterMap? = null

    override fun setComposing(
        ic: InputConnection,
        text: CharSequence,
        newCursorPosition: Int,
        textAttribute: TextAttribute?,
        runtime: StrategyRuntime,
    ): CommitResult {
        if (text.isEmpty()) {
            return CommitResult(succeeded = true, composingActive = false)
        }
        val result = sendLiteral(ic, text, newCursorPosition, runtime)
        return result.copy(usedFallback = true, composingActive = false)
    }

    override fun finishComposing(
        ic: InputConnection,
        runtime: StrategyRuntime,
    ): CommitResult = CommitResult(succeeded = true, composingActive = false)

    override fun commit(
        ic: InputConnection,
        payload: CommitPayload,
        runtime: StrategyRuntime,
    ): CommitResult {
        if (payload.replaceStartOffset >= 0 &&
            payload.replaceEndOffset >= payload.replaceStartOffset
        ) {
            return replaceRange(
                ic = ic,
                start = payload.replaceStartOffset,
                end = payload.replaceEndOffset,
                text = payload.replacementText,
                oldText = payload.oldText,
                newCursorPosition = payload.newCursorPosition,
                allowComposingRegion = false,
                runtime = runtime,
            )
        }
        // Never append an automatic phantom space in literal/terminal/credential fields.
        val text = payload.replacementText
        if (text.isEmpty()) {
            return CommitResult(succeeded = true, committedTextLength = 0, composingActive = false)
        }
        return sendLiteral(ic, text, payload.newCursorPosition, runtime)
    }

    override fun replaceRange(
        ic: InputConnection,
        start: Int,
        end: Int,
        text: CharSequence,
        oldText: CharSequence?,
        newCursorPosition: Int,
        allowComposingRegion: Boolean,
        runtime: StrategyRuntime,
    ): CommitResult =
        withBatchEdit(ic) {
            val safeStart = start.coerceAtLeast(0)
            val safeEnd = end.coerceAtLeast(safeStart)
            if (safeStart == safeEnd && text.isEmpty()) {
                return@withBatchEdit CommitResult(
                    succeeded = true,
                    committedTextLength = 0,
                    predictedCaret = safeStart,
                    composingActive = false,
                )
            }
            val deleteLen = safeEnd - safeStart
            if (deleteLen > 0) {
                if (runtime.currentSelStart != safeEnd || runtime.currentSelEnd != safeEnd) {
                    ic.setSelection(safeEnd, safeEnd)
                }
                ic.deleteSurroundingText(deleteLen, 0)
            } else if (runtime.currentSelStart != safeEnd || runtime.currentSelEnd != safeEnd) {
                ic.setSelection(safeEnd, safeEnd)
            }
            if (text.isEmpty()) {
                return@withBatchEdit CommitResult(
                    succeeded = true,
                    committedTextLength = 0,
                    predictedCaret = safeStart,
                    composingActive = false,
                )
            }
            val result = sendLiteral(ic, text, newCursorPosition, runtime)
            result.copy(
                predictedCaret = if (result.succeeded) safeStart + text.length else null,
                armedPhantomSpace = false,
                composingActive = false,
            )
        }

    private fun sendLiteral(
        ic: InputConnection,
        text: CharSequence,
        newCursorPosition: Int,
        runtime: StrategyRuntime,
    ): CommitResult {
        val events = synthesizeKeyEvents(text)
        if (!events.isNullOrEmpty()) {
            val now = runtime.uptimeMillis()
            val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
            var deliveredAny = false
            var allSent = true
            for (event in events) {
                val stamped =
                    KeyEvent(
                        now,
                        now,
                        event.action,
                        event.keyCode,
                        event.repeatCount,
                        event.metaState,
                        KeyCharacterMap.VIRTUAL_KEYBOARD,
                        event.scanCode,
                        event.flags or flags,
                    )
                if (ic.sendKeyEvent(stamped)) {
                    deliveredAny = true
                } else {
                    allSent = false
                    break
                }
            }
            if (allSent) {
                val caretBase =
                    minOf(runtime.currentSelStart, runtime.currentSelEnd).coerceAtLeast(0)
                return CommitResult(
                    succeeded = true,
                    committedTextLength = text.length,
                    predictedCaret = caretBase + text.length,
                    armedPhantomSpace = false,
                    composingActive = false,
                    diagnosticEvent = DIAGNOSTIC_KEY_EVENT_COMMIT,
                )
            }
            // Once any key event was accepted, do not replay the whole string via commitText.
            if (deliveredAny) {
                return CommitResult(
                    succeeded = false,
                    committedTextLength = 0,
                    armedPhantomSpace = false,
                    composingActive = false,
                    diagnosticEvent = DIAGNOSTIC_KEY_EVENT_COMMIT,
                )
            }
        }

        val ok = ic.commitText(text, newCursorPosition)
        val caretBase = minOf(runtime.currentSelStart, runtime.currentSelEnd).coerceAtLeast(0)
        return CommitResult(
            succeeded = ok,
            committedTextLength = if (ok) text.length else 0,
            predictedCaret = if (ok) caretBase + text.length else null,
            usedFallback = true,
            armedPhantomSpace = false,
            composingActive = false,
            diagnosticEvent = DIAGNOSTIC_KEY_EVENT_FALLBACK_COMMIT,
        )
    }

    private fun synthesizeKeyEvents(text: CharSequence): Array<KeyEvent>? {
        val custom = keyEventSynthesizer
        if (custom != null) {
            return runCatching { custom(text) }.getOrNull()
        }
        return runCatching {
            val keyMap =
                cachedKeyMap
                    ?: KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).also {
                        cachedKeyMap = it
                    }
            keyMap.getEvents(text.toString().toCharArray())
        }.getOrNull()
    }
}
