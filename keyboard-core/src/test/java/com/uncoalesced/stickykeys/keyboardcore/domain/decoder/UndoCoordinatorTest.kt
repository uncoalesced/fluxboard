// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.decoder

import com.uncoalesced.stickykeys.keyboardcore.domain.policy.UndoCoordinator
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.UndoEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UndoCoordinatorTest {
    @Test
    fun `record and pendingToRevert match exact corrected plus suffix`() {
        val coordinator = UndoCoordinator()
        val entry =
            coordinator.record(
                original = "teh",
                corrected = "the",
                priorWord = "said",
                suffix = " ",
            )

        assertEquals(entry, coordinator.current())
        assertEquals(entry, coordinator.pendingToRevert("said the "))
        assertNull(coordinator.pendingToRevert("said the x"))
        assertNull(coordinator.pendingToRevert("said teh "))
    }

    @Test
    fun `extendSuffixOnSpace extends punctuation suffix and clears space suffix`() {
        val coordinator = UndoCoordinator()
        coordinator.record(original = "teh", corrected = "the", suffix = ".")

        val extended = coordinator.extendSuffixOnSpace { it == "." }
        assertEquals(UndoEntry("teh", "the", suffix = ". "), extended)
        assertEquals(extended, coordinator.pendingToRevert("the. "))

        val cleared = coordinator.extendSuffixOnSpace { it == "." }
        assertNull(cleared)
        assertNull(coordinator.current())
    }

    @Test
    fun `consume returns entry once and clear drops pending state`() {
        val coordinator = UndoCoordinator()
        val entry = coordinator.record(original = "zorbly", corrected = "only")

        assertEquals(entry, coordinator.consume())
        assertNull(coordinator.consume())
        assertNull(coordinator.current())

        coordinator.record(original = "alot", corrected = "a lot")
        coordinator.clear()
        assertNull(coordinator.current())
    }
}
