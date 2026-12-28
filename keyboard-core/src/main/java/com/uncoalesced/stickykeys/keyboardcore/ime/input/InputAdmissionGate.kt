// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.input

/**
 * Upfront admission predicate deciding whether an incoming pointer gesture may enter composing
 * or glide decoding.
 */
object InputAdmissionGate {
    /**
     * Returns `true` only when composing is allowed, the active field is not sensitive, and
     * [pointerId] is non-negative (valid).
     */
    fun canAdmit(
        isComposingAllowed: Boolean,
        isSensitive: Boolean,
        pointerId: Int,
    ): Boolean = isComposingAllowed && !isSensitive && pointerId >= 0
}
