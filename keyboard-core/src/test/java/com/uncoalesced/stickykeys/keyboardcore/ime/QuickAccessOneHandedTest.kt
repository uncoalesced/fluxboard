// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import com.uncoalesced.stickykeys.keyboardcore.data.local.OneHandedMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickAccessOneHandedTest {
    @Test
    fun `nextOneHandedMode cycles off to left to right to off`() {
        assertEquals(OneHandedMode.LEFT, nextOneHandedMode(OneHandedMode.OFF))
        assertEquals(OneHandedMode.RIGHT, nextOneHandedMode(OneHandedMode.LEFT))
        assertEquals(OneHandedMode.OFF, nextOneHandedMode(OneHandedMode.RIGHT))
    }

    @Test
    fun `oneHandedStateLabel returns clear TalkBack labels`() {
        assertEquals("Off", oneHandedStateLabel(OneHandedMode.OFF))
        assertEquals("Left-handed", oneHandedStateLabel(OneHandedMode.LEFT))
        assertEquals("Right-handed", oneHandedStateLabel(OneHandedMode.RIGHT))
    }

    @Test
    fun `quickActions includes one-handed toggle`() {
        assertTrue(quickActions.any { it.id == "onehanded" })
    }
}
