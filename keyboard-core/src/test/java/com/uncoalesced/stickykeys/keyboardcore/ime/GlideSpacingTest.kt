// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A glide straight after a tapped word or a full stop starts with its own space. */
class GlideSpacingTest {
    @Test
    fun `a glide after a word, digit or terminator gets a leading space`() {
        listOf("I", "3", "end.", "yes,", "what?").forEach {
            assertTrue("after '$it'", glideNeedsLeadingSpace(it))
        }
    }

    @Test
    fun `a glide after a space, an opening bracket or nothing does not`() {
        listOf("", "I ", "(", "\n", "\"").forEach {
            assertFalse("after '$it'", glideNeedsLeadingSpace(it))
        }
    }
}
