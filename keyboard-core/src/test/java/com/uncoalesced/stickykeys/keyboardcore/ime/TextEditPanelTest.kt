// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.uncoalesced.stickykeys.keyboardcore.ime.ic.InputConnectionController
import com.uncoalesced.stickykeys.keyboardcore.ime.ic.RecordingInputConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class TextEditPanelTest {
    private class FakeKeyboardController : KeyboardController {
        val moves = mutableListOf<Pair<CursorMove, Boolean>>()
        val editActions = mutableListOf<Int>()
        var deleteCount = 0
        var refreshCount = 0

        override fun commitText(text: String) = Unit

        override fun setComposingText(text: String) = Unit

        override fun finishComposingText() = Unit

        override fun textBeforeCursor(maxChars: Int): String = ""

        override fun replaceTextBeforeCursor(
            charCount: Int,
            replacement: String,
        ) = Unit

        override fun sendDelete() {
            deleteCount++
        }

        override fun deleteBefore(charCount: Int) = Unit

        override fun sendEnter() = Unit

        override fun switchMode(mode: AppMode) = Unit

        override fun moveCursor(
            move: CursorMove,
            extend: Boolean,
        ) {
            moves.add(move to extend)
        }

        override fun performEditAction(actionId: Int) {
            editActions.add(actionId)
        }

        override fun refreshEditState() {
            refreshCount++
        }

        override fun showInputMethodPicker() = Unit
    }

    @Test
    fun `arrow actions pass extend matching select toggle`() {
        val fake = FakeKeyboardController()

        dispatchTextEditAction(
            action = TextEditAction.MOVE_LEFT,
            controller = fake,
            selecting = false,
            hasSelection = false,
            hasClipboardContent = false,
        )
        dispatchTextEditAction(
            action = TextEditAction.MOVE_RIGHT,
            controller = fake,
            selecting = true,
            hasSelection = false,
            hasClipboardContent = false,
        )
        dispatchTextEditAction(
            action = TextEditAction.MOVE_UP,
            controller = fake,
            selecting = true,
            hasSelection = true,
            hasClipboardContent = false,
        )
        dispatchTextEditAction(
            action = TextEditAction.MOVE_DOWN,
            controller = fake,
            selecting = false,
            hasSelection = true,
            hasClipboardContent = false,
        )

        assertEquals(
            listOf(
                CursorMove.LEFT to false,
                CursorMove.RIGHT to true,
                CursorMove.UP to true,
                CursorMove.DOWN to false,
            ),
            fake.moves,
        )
    }

    @Test
    fun `select all fires action and refreshes edit state`() {
        val fake = FakeKeyboardController()

        val handled =
            dispatchTextEditAction(
                action = TextEditAction.SELECT_ALL,
                controller = fake,
                selecting = false,
                hasSelection = false,
                hasClipboardContent = false,
            )

        assertTrue(handled)
        assertEquals(listOf(android.R.id.selectAll), fake.editActions)
        assertEquals(1, fake.refreshCount)
    }

    @Test
    fun `copy is no-op without selection and fires with selection`() {
        val fake = FakeKeyboardController()

        val ignored =
            dispatchTextEditAction(
                action = TextEditAction.COPY,
                controller = fake,
                selecting = false,
                hasSelection = false,
                hasClipboardContent = false,
            )
        assertFalse(ignored)
        assertTrue(fake.editActions.isEmpty())
        assertEquals(0, fake.refreshCount)

        val handled =
            dispatchTextEditAction(
                action = TextEditAction.COPY,
                controller = fake,
                selecting = false,
                hasSelection = true,
                hasClipboardContent = false,
            )
        assertTrue(handled)
        assertEquals(listOf(android.R.id.copy), fake.editActions)
        assertEquals(1, fake.refreshCount)
    }

    @Test
    fun `paste is no-op without clipboard content and fires when clipboard has content`() {
        val fake = FakeKeyboardController()

        val ignored =
            dispatchTextEditAction(
                action = TextEditAction.PASTE,
                controller = fake,
                selecting = false,
                hasSelection = false,
                hasClipboardContent = false,
            )
        assertFalse(ignored)
        assertTrue(fake.editActions.isEmpty())

        val handled =
            dispatchTextEditAction(
                action = TextEditAction.PASTE,
                controller = fake,
                selecting = false,
                hasSelection = false,
                hasClipboardContent = true,
            )
        assertTrue(handled)
        assertEquals(listOf(android.R.id.paste), fake.editActions)
    }

    @Test
    fun `home end and backspace dispatch expected controller calls`() {
        val fake = FakeKeyboardController()

        dispatchTextEditAction(
            action = TextEditAction.MOVE_HOME,
            controller = fake,
            selecting = false,
            hasSelection = false,
            hasClipboardContent = false,
        )
        dispatchTextEditAction(
            action = TextEditAction.MOVE_END,
            controller = fake,
            selecting = true,
            hasSelection = false,
            hasClipboardContent = false,
        )
        dispatchTextEditAction(
            action = TextEditAction.BACKSPACE,
            controller = fake,
            selecting = false,
            hasSelection = true,
            hasClipboardContent = false,
        )

        assertEquals(
            listOf(
                CursorMove.DOC_START to false,
                CursorMove.DOC_END to true,
            ),
            fake.moves,
        )
        assertEquals(1, fake.deleteCount)
    }

    @Test
    fun `input connection controller tracks hasSelection across lifecycle and edits`() {
        val ic =
            RecordingInputConnection(
                initialText = "hello world",
                initialSelStart = 2,
                initialSelEnd = 5,
            )
        val controller = InputConnectionController()

        val withSelection =
            EditorInfo().apply {
                packageName = "com.example.notes"
                inputType = InputType.TYPE_CLASS_TEXT
                initialSelStart = 2
                initialSelEnd = 5
            }
        controller.onStartInput(withSelection)
        assertTrue(controller.hasSelection.value)

        // External collapse via onUpdateSelection
        controller.onUpdateSelection(2, 5, 5, 5, -1, -1)
        assertFalse(controller.hasSelection.value)

        // Extending cursor move establishes selection
        ic.setSelection(5, 5)
        assertTrue(controller.moveCursor(ic, CursorMove.RIGHT, extend = true))
        assertTrue(controller.hasSelection.value)

        // Non-extending cursor move clears selection
        assertTrue(controller.moveCursor(ic, CursorMove.LEFT, extend = false))
        assertFalse(controller.hasSelection.value)

        // selectAll sets hasSelection immediately even before onUpdateSelection arrives
        assertTrue(controller.performContextMenuAction(ic, android.R.id.selectAll))
        assertTrue(controller.hasSelection.value)

        // cut clears hasSelection
        assertTrue(controller.performContextMenuAction(ic, android.R.id.cut))
        assertFalse(controller.hasSelection.value)

        // sendDelete on active selection clears hasSelection
        controller.onUpdateSelection(0, 0, 1, 4, -1, -1)
        ic.setSelection(1, 4)
        assertTrue(controller.hasSelection.value)
        assertTrue(controller.sendDelete(ic))
        assertFalse(controller.hasSelection.value)

        // onFinishInput clears hasSelection
        controller.onUpdateSelection(1, 1, 0, 3, -1, -1)
        assertTrue(controller.hasSelection.value)
        controller.onFinishInput()
        assertFalse(controller.hasSelection.value)
    }

    @Test
    fun `selectAll on empty editor leaves hasSelection false`() {
        val emptyIc =
            RecordingInputConnection(
                initialText = "",
                initialSelStart = 0,
                initialSelEnd = 0,
            )
        val controller = InputConnectionController()
        controller.onStartInput(
            EditorInfo().apply {
                packageName = "com.example.notes"
                inputType = InputType.TYPE_CLASS_TEXT
                initialSelStart = 0
                initialSelEnd = 0
            },
        )
        assertTrue(controller.performContextMenuAction(emptyIc, android.R.id.selectAll))
        assertFalse(controller.hasSelection.value)
    }

    @Test
    fun `refreshSelection syncs from live InputConnection`() {
        val ic =
            RecordingInputConnection(
                initialText = "abc",
                initialSelStart = 0,
                initialSelEnd = 2,
            )
        val controller = InputConnectionController()
        controller.onStartInput(
            EditorInfo().apply {
                packageName = "com.example.notes"
                inputType = InputType.TYPE_CLASS_TEXT
                initialSelStart = 0
                initialSelEnd = 0
            },
        )
        assertFalse(controller.hasSelection.value)

        controller.refreshSelection(ic)
        assertTrue(controller.hasSelection.value)

        controller.refreshSelection(null)
        assertFalse(controller.hasSelection.value)
    }
}
