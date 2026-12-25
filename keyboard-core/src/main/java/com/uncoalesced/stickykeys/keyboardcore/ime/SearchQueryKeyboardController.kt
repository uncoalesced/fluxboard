// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

/**
 * [KeyboardController] that routes keystrokes into [EmojiPickerViewModel]'s search query instead
 * of touching the host [android.view.inputmethod.InputConnection] or Bloom engine.
 *
 * Host commits happen only when the user explicitly taps an emoji result in [EmojiSearchOverlay],
 * keeping emoji search completely isolated from typing learning and cursor text.
 */
internal class SearchQueryKeyboardController(
    private val delegate: KeyboardController,
    private val updateQuery: ((String) -> String) -> Unit,
    private val onSwitchMode: (AppMode) -> Unit,
) : KeyboardController {
    override fun commitText(text: String) {
        if (text.isEmpty()) return
        updateQuery { current -> current + text }
    }

    override fun setComposingText(text: String) = Unit

    override fun finishComposingText() = Unit

    override fun textBeforeCursor(maxChars: Int): String = ""

    override fun replaceTextBeforeCursor(
        charCount: Int,
        replacement: String,
    ) {
        updateQuery { current ->
            val trimmed =
                if (charCount > 0) {
                    current.dropLast(charCount.coerceAtMost(current.length))
                } else {
                    current
                }
            trimmed + replacement
        }
    }

    override fun sendDelete() {
        updateQuery { current -> current.dropLast(1) }
    }

    override fun deleteBefore(charCount: Int) {
        if (charCount <= 0) return
        updateQuery { current -> current.dropLast(charCount.coerceAtMost(current.length)) }
    }

    override fun sendEnter() {
        onSwitchMode(AppMode.TYPING)
    }

    override fun switchMode(mode: AppMode) {
        onSwitchMode(mode)
    }

    override fun moveCursor(
        move: CursorMove,
        extend: Boolean,
    ) = Unit

    override fun performEditAction(actionId: Int) {
        sendEnter()
    }

    override fun showInputMethodPicker() {
        delegate.showInputMethodPicker()
    }
}
