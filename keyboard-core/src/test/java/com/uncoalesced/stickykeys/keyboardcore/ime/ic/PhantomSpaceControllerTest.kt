// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PhantomSpaceController
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhantomSpaceControllerTest {
    @Test
    fun `starts disarmed and arm consume transitions cleanly`() {
        val controller = PhantomSpaceController()
        assertFalse(controller.isArmed)
        assertFalse(controller.consume())

        controller.arm()
        assertTrue(controller.isArmed)
        assertTrue(controller.consume())
        assertFalse(controller.isArmed)
        assertFalse(controller.consume())
    }

    @Test
    fun `eating punctuation swallows armed phantom space and disarms`() {
        listOf('.', ',', '!', '?', ';', ':', ')', ']', '}', '"', '\'').forEach { mark ->
            val controller = PhantomSpaceController()
            controller.arm()
            assertTrue("expected '$mark' to eat phantom space", controller.onPunctuation(mark))
            assertFalse(controller.isArmed)
        }
    }

    @Test
    fun `non-eating punctuation does not swallow space but still disarms`() {
        val controller = PhantomSpaceController()
        controller.arm()
        assertFalse(controller.onPunctuation('('))
        assertFalse(controller.isArmed)
        assertFalse(controller.onPunctuation('.'))
    }

    @Test
    fun `punctuation when disarmed never eats intentional spaces`() {
        val controller = PhantomSpaceController()
        assertFalse(controller.onPunctuation('.'))
        assertFalse(controller.onPunctuation(","))
    }

    @Test
    fun `backspace disarms and reports true once`() {
        val controller = PhantomSpaceController()
        assertFalse(controller.onBackspace())

        controller.arm()
        assertTrue(controller.onBackspace())
        assertFalse(controller.isArmed)
        assertFalse(controller.onBackspace())
    }

    @Test
    fun `letter, caret move, editor switch, and reset all disarm`() {
        val controller = PhantomSpaceController()

        controller.arm()
        controller.onLetterOrDigit()
        assertFalse(controller.isArmed)

        controller.arm()
        controller.onCaretMoved()
        assertFalse(controller.isArmed)

        controller.arm()
        controller.onEditorSwitched()
        assertFalse(controller.isArmed)

        controller.arm()
        controller.reset()
        assertFalse(controller.isArmed)
    }
}
