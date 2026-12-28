// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.policy

/**
 * Pure state machine tracking an automatically inserted trailing space ("phantom space").
 *
 * When a glide, suggestion tap, or auto-commit appends an automatic space, that space is
 * armed here so that:
 * - typing closing/terminating punctuation eats the automatic space instead of producing
 *   `"word ."`,
 * - pressing backspace disarms it cleanly so the caller can drop the space and restore
 *   word editing without leaving stray whitespace,
 * - typing a letter/digit, moving the caret, or switching editors immediately disarms it.
 */
class PhantomSpaceController {
    var isArmed: Boolean = false
        private set

    /** Marks the most recently inserted automatic trailing space as armed. */
    fun arm() {
        isArmed = true
    }

    /**
     * Consumes the armed phantom space, returning `true` if one was armed.
     * Always leaves [isArmed] as `false`.
     */
    fun consume(): Boolean {
        if (!isArmed) return false
        isArmed = false
        return true
    }

    /**
     * Handles a punctuation character committed while a phantom space may be armed.
     *
     * Returns `true` when the caller should eat (replace) the armed trailing space with [ch].
     * Any punctuation mark disarms the state so a subsequent terminator cannot eat an older,
     * intentional space.
     */
    fun onPunctuation(ch: Char): Boolean {
        val wasArmed = isArmed
        isArmed = false
        return wasArmed && shouldEatOnPunctuation(ch)
    }

    /** Convenience overload for single-character punctuation strings. */
    fun onPunctuation(text: String): Boolean =
        if (text.length == 1) {
            onPunctuation(text[0])
        } else {
            disarm()
            false
        }

    /**
     * Handles a backspace press.
     *
     * Returns `true` if a phantom space was armed and has now been disarmed.
     */
    fun onBackspace(): Boolean = consume()

    /** Disarms when a letter or digit is committed after the phantom space. */
    fun onLetterOrDigit() {
        isArmed = false
    }

    /** Disarms immediately when the caret moves externally or via scrub. */
    fun onCaretMoved() {
        isArmed = false
    }

    /** Disarms immediately when input focus switches to a new editor or session ends. */
    fun onEditorSwitched() {
        isArmed = false
    }

    /** Resets all state back to disarmed. */
    fun reset() {
        isArmed = false
    }

    private fun disarm() {
        isArmed = false
    }

    companion object {
        private const val EAT_PUNCTUATION = ".,!?;:)]}\"'"

        /** Whether [ch] should swallow an armed automatic trailing space. */
        fun shouldEatOnPunctuation(ch: Char): Boolean = ch in EAT_PUNCTUATION
    }
}
