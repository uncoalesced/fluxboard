// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.policy

/**
 * Snapshot of an applied autocorrection eligible for one-step undo or backspace revert.
 */
data class UndoEntry(
    val original: String,
    val corrected: String,
    val priorWord: String? = null,
    val suffix: String = " ",
)

/**
 * Tracks single-step autocorrect undo state outside `TypingViewModel`.
 *
 * Feedback hooks live on `TypingViewModel.onAutocorrectRevertedHook` so incognito gating is
 * enforced in a single place.
 */
class UndoCoordinator {
    private var pending: UndoEntry? = null

    /** Records the latest applied autocorrection as the active undo target. */
    fun record(
        original: String,
        corrected: String,
        priorWord: String? = null,
        suffix: String = " ",
    ): UndoEntry {
        val entry =
            UndoEntry(
                original = original,
                corrected = corrected,
                priorWord = priorWord,
                suffix = suffix,
            )
        pending = entry
        return entry
    }

    /** Returns the currently active undo target without consuming it. */
    fun current(): UndoEntry? = pending

    /**
     * Returns the pending undo target only when [textBeforeCursor] still ends with the exact
     * `corrected + suffix` written by the autocorrection.
     */
    fun pendingToRevert(textBeforeCursor: String): UndoEntry? {
        val entry = pending ?: return null
        return if (textBeforeCursor.endsWith(entry.corrected + entry.suffix)) entry else null
    }

    /**
     * Extends a single punctuation suffix with a trailing space when the user presses space
     * immediately after punctuation-triggered autocorrection; otherwise clears undo state.
     */
    fun extendSuffixOnSpace(endsWord: (String) -> Boolean): UndoEntry? {
        val currentEntry = pending ?: return null
        val next =
            if (currentEntry.suffix.length == 1 && endsWord(currentEntry.suffix)) {
                currentEntry.copy(suffix = currentEntry.suffix + " ")
            } else {
                null
            }
        pending = next
        return next
    }

    /** Consumes and returns the pending undo target, or `null` if none was active. */
    fun consume(): UndoEntry? {
        val entry = pending ?: return null
        pending = null
        return entry
    }

    /** Clears pending undo state. */
    fun clear() {
        pending = null
    }
}
