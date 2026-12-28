// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StickerStudioUndoStackTest {
    @Test
    fun `undo and redo traverse snapshots in LIFO order`() {
        val stack = StickerStudioUndoStack<String>(maxEntries = 5)
        var current = "v0"
        stack.pushUndo(current)
        current = "v1"
        stack.pushUndo(current)
        current = "v2"

        assertTrue(stack.canUndo)
        assertFalse(stack.canRedo)

        current = stack.undo(current)!!
        assertEquals("v1", current)
        assertTrue(stack.canRedo)

        current = stack.undo(current)!!
        assertEquals("v0", current)
        assertFalse(stack.canUndo)

        assertNull(stack.undo(current))

        current = stack.redo(current)!!
        assertEquals("v1", current)
        current = stack.redo(current)!!
        assertEquals("v2", current)
        assertFalse(stack.canRedo)
    }

    @Test
    fun `pushing past maxEntries evicts oldest and drops stale redo branch`() {
        val evicted = mutableListOf<String>()
        val stack = StickerStudioUndoStack<String>(maxEntries = 3, onEvict = { evicted.add(it) })
        stack.pushUndo("a")
        stack.pushUndo("b")
        stack.pushUndo("c")
        stack.pushUndo("d")
        assertEquals(listOf("a"), evicted)
        assertEquals(3, stack.undoSize)

        val restored = stack.undo("e")!!
        assertEquals("d", restored)
        assertEquals(1, stack.redoSize)

        stack.pushUndo("f")
        assertEquals(listOf("a", "e"), evicted)
        assertEquals(0, stack.redoSize)
    }
}
