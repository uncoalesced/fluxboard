// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

import android.os.Build
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.TextAttribute
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.domain.policy.PhantomSpaceController
import com.uncoalesced.stickykeys.keyboardcore.haptics.HapticsManager
import com.uncoalesced.stickykeys.keyboardcore.ime.AppMode
import com.uncoalesced.stickykeys.keyboardcore.ime.CursorMove
import com.uncoalesced.stickykeys.keyboardcore.ime.IncognitoState
import com.uncoalesced.stickykeys.keyboardcore.ime.KeyboardController
import com.uncoalesced.stickykeys.keyboardcore.ime.KeyboardMode
import com.uncoalesced.stickykeys.keyboardcore.ime.TypingViewModel
import com.uncoalesced.stickykeys.keyboardcore.ime.handleKeyPress
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class InputConnectionControllerTest {
    @Test
    fun `api 33+ uses 3-arg setComposingText when TextAttribute is provided`() {
        val ic = RecordingInputConnection()
        val controller = InputConnectionController(sdkInt = Build.VERSION_CODES.TIRAMISU)
        controller.onStartInput(textEditor("com.example.notes"))

        val attr = TextAttribute.Builder().build()
        val result =
            controller.setComposingText(
                ic = ic,
                text = "hel",
                newCursorPosition = 1,
                textAttribute = attr,
            )

        assertTrue(result.succeeded)
        assertTrue(controller.isComposing)
        assertEquals("hel", controller.composingText)
        assertTrue(ic.textAttributeSawNonNull)
        assertTrue(ic.calls.any { it.startsWith("setComposingText3(") })
    }

    @Test
    fun `api below 33 falls back to 2-arg setComposingText`() {
        val ic = RecordingInputConnection()
        val controller = InputConnectionController(sdkInt = Build.VERSION_CODES.S_V2)
        controller.onStartInput(textEditor("com.example.notes"))

        val attr = TextAttribute.Builder().build()
        val result =
            controller.setComposingText(
                ic = ic,
                text = "hel",
                newCursorPosition = 1,
                textAttribute = attr,
            )

        assertTrue(result.succeeded)
        assertFalse(ic.textAttributeSawNonNull)
        assertTrue(ic.calls.contains("setComposingText('hel',1)"))
    }

    @Test
    fun `setComposingText retries once with plain string at cursor 0 on RuntimeException`() {
        val ic = RecordingInputConnection()
        ic.setComposingTextThrowsOnce = IllegalStateException("host rejected span")
        val controller = InputConnectionController(sdkInt = Build.VERSION_CODES.TIRAMISU)
        controller.onStartInput(textEditor("com.example.notes"))

        val result = controller.setComposingText(ic, "hello", newCursorPosition = 1)

        assertTrue(result.succeeded)
        assertTrue(result.usedFallback)
        assertEquals(DIAGNOSTIC_COMPOSING_FALLBACK, result.diagnosticEvent)
        assertEquals(1, controller.composingRuntimeFallbackCount)
        assertEquals("hello", ic.text)
        assertEquals(
            listOf("setComposingText('hello',1)", "setComposingText('hello',0)"),
            ic.calls,
        )
    }

    @Test
    fun `api 34 replaceRange uses replaceText fast path and emits CorrectionInfo after`() {
        val ic = RecordingInputConnection(initialText = "teh")
        val controller =
            InputConnectionController(
                sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                enableReplaceTextApi34 = true,
            )
        controller.onStartInput(textEditor("com.example.notes", selStart = 3, selEnd = 3))

        val result =
            controller.replaceRange(
                ic = ic,
                start = 0,
                end = 3,
                text = "the",
                oldText = "teh",
            )

        assertTrue(result.succeeded)
        assertTrue(result.correctionNotified)
        assertEquals("the", ic.text)
        assertEquals(DIAGNOSTIC_API34_REPLACE_TEXT, result.diagnosticEvent)
        assertEquals(0, ic.batchDepth)
        assertEquals(1, ic.corrections.size)
        val replaceIdx = ic.calls.indexOfFirst { it.startsWith("replaceText(") }
        val corrIdx = ic.calls.indexOfFirst { it.startsWith("commitCorrection(") }
        assertTrue(replaceIdx in 0 until corrIdx)
    }

    @Test
    fun `legacy replaceRange uses setComposingRegion and falls back to deleteSurroundingText`() {
        val icRegion = RecordingInputConnection(initialText = "teh")
        val controller =
            InputConnectionController(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                enableReplaceTextApi34 = false,
            )
        controller.onStartInput(textEditor("com.example.notes", selStart = 3, selEnd = 3))

        val r1 = controller.replaceRange(icRegion, 0, 3, "the", oldText = "teh")
        assertTrue(r1.succeeded)
        assertEquals("the", icRegion.text)
        assertEquals(DIAGNOSTIC_COMPOSING_REGION_REPLACE, r1.diagnosticEvent)
        assertTrue(icRegion.calls.any { it.startsWith("setComposingRegion(0,3)") })
        assertEquals(0, icRegion.batchDepth)

        val icDelete = RecordingInputConnection(initialText = "teh")
        icDelete.allowComposingRegion = false
        controller.onStartInput(textEditor("com.example.notes", selStart = 3, selEnd = 3))
        val r2 = controller.replaceRange(icDelete, 0, 3, "the", oldText = "teh")
        assertTrue(r2.succeeded)
        assertEquals("the", icDelete.text)
        assertEquals(DIAGNOSTIC_DELETE_SURROUNDING_REPLACE, r2.diagnosticEvent)
        assertTrue(icDelete.calls.any { it.startsWith("deleteSurroundingText(3,0)") })
        assertEquals(0, icDelete.batchDepth)
    }

    @Test
    fun `zero-length insertion finishes composing, aligns selection, and commits text`() {
        val ic =
            RecordingInputConnection(
                initialText = "ab",
                initialSelStart = 1,
                initialSelEnd = 1,
            )
        val controller = InputConnectionController(sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        controller.onStartInput(textEditor("com.example.notes", selStart = 1, selEnd = 1))

        val result = controller.replaceRange(ic, start = 1, end = 1, text = "X")

        assertTrue(result.succeeded)
        assertEquals("aXb", ic.text)
        assertEquals(DIAGNOSTIC_ZERO_LENGTH_INSERT, result.diagnosticEvent)
        assertEquals(
            listOf(
                "beginBatchEdit",
                "finishComposingText",
                "setSelection(1,1)",
                "commitText('X',1)",
                "endBatchEdit",
            ),
            ic.calls,
        )
    }

    @Test
    fun `batch edit always closes in finally even when commitText throws`() {
        val ic = RecordingInputConnection(initialText = "abc")
        ic.commitTextThrows = RuntimeException("binder died")
        val controller = InputConnectionController()
        controller.onStartInput(textEditor("com.example.notes", selStart = 3, selEnd = 3))

        var caught = false
        try {
            controller.commitText(ic, "!")
        } catch (_: RuntimeException) {
            caught = true
        }

        assertTrue(caught)
        assertEquals(1, ic.beginBatchCount)
        assertEquals(1, ic.endBatchCount)
        assertEquals(0, ic.batchDepth)
    }

    @Test
    fun `chromium flushes composing before backward replacement and skips redundant selection`() {
        val ic = RecordingInputConnection(initialText = "")
        val controller = InputConnectionController(sdkInt = Build.VERSION_CODES.TIRAMISU)
        controller.onStartInput(textEditor("com.android.chrome", selStart = 0, selEnd = 0))
        controller.setComposingText(ic, "teh")
        ic.calls.clear()

        val result = controller.replaceRange(ic, 0, 3, "the", oldText = "teh")

        assertTrue(result.succeeded)
        assertEquals("the", ic.text)
        val finishIdx = ic.calls.indexOf("finishComposingText")
        val deleteIdx = ic.calls.indexOfFirst { it.startsWith("deleteSurroundingText(") }
        assertTrue(finishIdx in 0 until deleteIdx)
        assertFalse(ic.calls.any { it.startsWith("setSelection(") })
        assertFalse(ic.calls.any { it.startsWith("setComposingRegion(") })
    }

    @Test
    fun `chat strategy finishes composing inside batch edit before committing trailing space`() {
        val ic = RecordingInputConnection(initialText = "")
        val controller = InputConnectionController(sdkInt = Build.VERSION_CODES.TIRAMISU)
        controller.onStartInput(textEditor("com.whatsapp", selStart = 0, selEnd = 0))
        controller.setComposingText(ic, "hello")
        ic.calls.clear()

        val result =
            controller.commit(
                ic,
                CommitPayload(
                    replacementText = "hello",
                    trailingSeparator = " ",
                    usePhantomSpace = true,
                    finalizeComposing = true,
                ),
            )

        assertTrue(result.succeeded)
        assertTrue(controller.phantomSpace.isArmed)
        assertEquals(
            listOf(
                "beginBatchEdit",
                "finishComposingText",
                "commitText('hello ',1)",
                "endBatchEdit",
            ),
            ic.calls,
        )
    }

    @Test
    fun `terminal sends synthesized key events and falls back to commitText when unmapped`() {
        val mappedEvent = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_L)
        val mappedStrategy =
            TerminalLiteralStrategy(
                keyEventSynthesizer = { text ->
                    if (text == "l") arrayOf(mappedEvent) else null
                },
            )
        val selector = CommitStrategySelector(terminalStrategy = mappedStrategy)
        val ic = RecordingInputConnection()
        val controller = InputConnectionController(selector = selector, uptimeMillis = { 1234L })
        controller.onStartInput(textEditor("com.termux", inputType = InputType.TYPE_CLASS_TEXT))

        val mapped =
            controller.commit(
                ic,
                CommitPayload(replacementText = "l", usePhantomSpace = true),
            )
        assertTrue(mapped.succeeded)
        assertEquals(DIAGNOSTIC_KEY_EVENT_COMMIT, mapped.diagnosticEvent)
        assertEquals(1, ic.sentKeyEvents.size)
        assertEquals(1234L, ic.sentKeyEvents[0].eventTime)
        assertFalse(controller.phantomSpace.isArmed)
        assertFalse(ic.calls.any { it.startsWith("setComposingText") })

        ic.calls.clear()
        val unmapped = controller.setComposingText(ic, "lambda")
        assertTrue(unmapped.succeeded)
        assertTrue(unmapped.usedFallback)
        assertFalse(controller.isComposing)
        assertEquals(DIAGNOSTIC_KEY_EVENT_FALLBACK_COMMIT, unmapped.diagnosticEvent)
        assertTrue(ic.calls.contains("commitText('lambda',1)"))
    }

    @Test
    fun `kill switch useComposingMode false commits deltas without calling setComposingText`() {
        val ic = RecordingInputConnection()
        val controller = InputConnectionController()
        controller.onStartInput(textEditor("com.example.notes"))
        controller.useComposingMode = false

        controller.setComposingText(ic, "he")
        controller.setComposingText(ic, "hel")
        controller.setComposingText(ic, "hi")

        assertFalse(ic.calls.any { it.startsWith("setComposingText") })
        assertEquals("hi", ic.text)
        assertFalse(controller.isComposing)
    }

    @Test
    fun `password and PIN fields enforce strict privacy isolation`() {
        val ic = RecordingInputConnection()
        val controller = InputConnectionController()
        controller.onStartInput(
            textEditor(
                pkg = "com.example.bank",
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            ),
        )

        assertTrue(controller.isPrivacyIsolated)
        assertFalse(controller.allowsSuggestions)
        assertFalse(controller.allowsAutoCorrect)
        assertFalse(controller.allowsAutoSpace)
        assertFalse(controller.allowsLearning)
        assertFalse(controller.allowsGlide)
        assertFalse(controller.allowsClipboardCapture)

        controller.commitText(ic, "secret", armPhantomSpace = true)
        assertFalse(controller.phantomSpace.isArmed)
    }

    @Test
    fun `external caret move disarms phantom space and clears composing state`() {
        val ic = RecordingInputConnection()
        val controller = InputConnectionController()
        controller.onStartInput(textEditor("com.example.notes", selStart = 0, selEnd = 0))
        controller.commitText(ic, "hi ", armPhantomSpace = true)
        assertTrue(controller.phantomSpace.isArmed)

        // Matching predicted caret (3, 3) is internal and keeps phantom space armed.
        val internal = controller.onUpdateSelection(0, 0, 3, 3, -1, -1)
        assertFalse(internal)
        assertTrue(controller.phantomSpace.isArmed)

        // Unexpected caret jump (1, 1) is external and disarms phantom space.
        val external = controller.onUpdateSelection(3, 3, 1, 1, -1, -1)
        assertTrue(external)
        assertFalse(controller.phantomSpace.isArmed)
        assertFalse(controller.isComposing)
    }

    @Test
    fun `null InputConnection safely returns failure without throwing`() {
        val controller = InputConnectionController()
        controller.onStartInput(textEditor("com.example.notes"))

        assertFalse(controller.commitText(null, "hi").succeeded)
        assertFalse(controller.setComposingText(null, "hi").succeeded)
        assertFalse(controller.finishComposingText(null).succeeded)
        assertFalse(controller.replaceTextBeforeCursor(null, 1, "x").succeeded)
        assertFalse(controller.sendDelete(null))
        assertFalse(controller.deleteBefore(null, 1))
        assertFalse(controller.sendEnter(null, null))
        assertFalse(controller.moveCursor(null, CursorMove.LEFT))
        assertFalse(controller.performContextMenuAction(null, android.R.id.copy))
    }

    @Test
    fun `multiline moveCursor UP and DOWN dispatches DPAD events on soft-wrapped text`() {
        val ic =
            RecordingInputConnection(
                initialText = "One two three four five six seven eight",
                initialSelStart = 18,
                initialSelEnd = 18,
            )
        val controller = InputConnectionController()
        controller.onStartInput(
            textEditor(
                pkg = "com.example.notes",
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                selStart = 18,
            ),
        )

        assertTrue(controller.moveCursor(ic, CursorMove.UP))
        assertTrue(controller.moveCursor(ic, CursorMove.DOWN))
        assertEquals(
            listOf(
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_DOWN,
            ),
            ic.sentKeyEvents.map { it.keyCode },
        )
    }

    @Test
    fun `vertical moveCursor refuses at doc start and doc end without sending DPAD`() {
        val atStart = RecordingInputConnection("hello world", initialSelStart = 0)
        val atEnd = RecordingInputConnection("hello world", initialSelStart = 11)
        val controller = InputConnectionController()
        controller.onStartInput(
            textEditor(
                pkg = "com.example.notes",
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                selStart = 0,
            ),
        )
        var refused = 0

        assertFalse(controller.moveCursor(atStart, CursorMove.UP) { refused++ })
        assertTrue(atStart.sentKeyEvents.isEmpty())
        assertEquals(1, refused)

        controller.onStartInput(
            textEditor(
                pkg = "com.example.notes",
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                selStart = 11,
            ),
        )
        assertFalse(controller.moveCursor(atEnd, CursorMove.DOWN) { refused++ })
        assertTrue(atEnd.sentKeyEvents.isEmpty())
        assertEquals(2, refused)
    }

    @Test
    fun `single-line and sensitive fields never dispatch DPAD for vertical moves`() {
        val singleLineIc = RecordingInputConnection("hello world", initialSelStart = 5)
        val passwordIc = RecordingInputConnection("secret text", initialSelStart = 5)
        val controller = InputConnectionController()

        controller.onStartInput(textEditor("com.example.notes", selStart = 5))
        assertFalse(controller.moveCursor(singleLineIc, CursorMove.UP))
        assertTrue(singleLineIc.sentKeyEvents.isEmpty())

        controller.onStartInput(
            textEditor(
                pkg = "com.example.bank",
                inputType =
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_VARIATION_PASSWORD or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                selStart = 5,
            ),
        )
        assertFalse(controller.moveCursor(passwordIc, CursorMove.UP))
        assertTrue(passwordIc.sentKeyEvents.isEmpty())
    }

    @Test
    fun `composing updates predict caret for normal and cursor-0 retry round-trips`() {
        val ic =
            RecordingInputConnection(
                initialText = "hi ",
                initialSelStart = 3,
                initialSelEnd = 3,
            )
        val controller = InputConnectionController(sdkInt = Build.VERSION_CODES.TIRAMISU)
        controller.onStartInput(textEditor("com.example.notes", selStart = 3, selEnd = 3))

        controller.setComposingText(ic, "he", newCursorPosition = 1)
        assertEquals(5, controller.selStart)
        assertEquals(5, ic.selStart)
        assertFalse(controller.onUpdateSelection(3, 3, 5, 5, 3, 5))

        controller.setComposingText(ic, "hel", newCursorPosition = 1)
        assertEquals(6, controller.selStart)
        assertEquals(6, ic.selStart)
        assertFalse(controller.onUpdateSelection(5, 5, 6, 6, 3, 6))

        ic.setComposingTextThrowsOnce = IllegalStateException("reject span")
        controller.setComposingText(ic, "hell", newCursorPosition = 1)
        assertEquals(3, controller.selStart)
        assertEquals(3, ic.selStart)
        assertFalse(controller.onUpdateSelection(6, 6, 3, 3, 3, 7))
        assertTrue(controller.isComposing)
    }

    @Test
    fun `kill switch toggled mid-word finishes composing and avoids composing region`() {
        val ic = RecordingInputConnection()
        val controller = InputConnectionController()
        controller.onStartInput(textEditor("com.example.notes", selStart = 0, selEnd = 0))
        controller.setComposingText(ic, "hel")
        controller.phantomSpace.arm()
        ic.calls.clear()

        controller.useComposingMode = false
        val res = controller.setComposingText(ic, "hi")

        assertTrue(res.succeeded)
        assertFalse(controller.isComposing)
        assertFalse(controller.phantomSpace.isArmed)
        assertTrue(ic.calls.first() == "finishComposingText")
        assertFalse(ic.calls.any { it.startsWith("setComposingText") })
        assertFalse(ic.calls.any { it.startsWith("setComposingRegion") })
        assertEquals("hi", ic.text)
    }

    @Test
    fun `terminal failing on second sendKeyEvent does not duplicate text via commitText`() {
        val events =
            arrayOf(
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A),
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A),
            )
        var calls = 0
        val strategy =
            TerminalLiteralStrategy(keyEventSynthesizer = { events })
        val selector = CommitStrategySelector(terminalStrategy = strategy)
        val ic =
            object : RecordingInputConnection() {
                override fun sendKeyEvent(event: KeyEvent): Boolean {
                    calls++
                    return if (calls == 1) {
                        super.sendKeyEvent(event)
                    } else {
                        false
                    }
                }
            }
        val controller = InputConnectionController(selector = selector)
        controller.onStartInput(textEditor("com.termux", inputType = InputType.TYPE_CLASS_TEXT))

        val result = controller.commit(ic, CommitPayload(replacementText = "a"))

        assertFalse(result.succeeded)
        assertFalse(result.usedFallback)
        assertFalse(ic.calls.any { it.startsWith("commitText") })
    }

    @Test
    fun `terminal replaceRange aligns selection before delete and handles zero-length commit`() {
        val strategy = TerminalLiteralStrategy(keyEventSynthesizer = { null })
        val selector = CommitStrategySelector(terminalStrategy = strategy)
        val ic =
            RecordingInputConnection(
                initialText = "abcd",
                initialSelStart = 0,
                initialSelEnd = 0,
            )
        val controller = InputConnectionController(selector = selector)
        controller.onStartInput(textEditor("com.termux", selStart = 0, selEnd = 0))

        val replaced = controller.replaceRange(ic, start = 1, end = 3, text = "Z")
        assertTrue(replaced.succeeded)
        assertEquals("aZd", ic.text)
        val selIdx = ic.calls.indexOf("setSelection(3,3)")
        val delIdx = ic.calls.indexOf("deleteSurroundingText(2,0)")
        assertTrue(selIdx in 0 until delIdx)

        ic.calls.clear()
        val inserted =
            controller.commit(
                ic,
                CommitPayload(replacementText = "!", replaceStartOffset = 2, replaceEndOffset = 2),
            )
        assertTrue(inserted.succeeded)
        assertEquals("aZ!d", ic.text)
    }

    @Test
    fun `onStartInputView keeps fresher selection caret for the same editor session`() {
        val controller = InputConnectionController()
        val info = textEditor("com.example.notes", selStart = 0, selEnd = 0)
        controller.onStartInput(info, restarting = false)
        controller.onUpdateSelection(0, 0, 5, 5, -1, -1)

        controller.onStartInputView(info, restarting = false)

        assertEquals(5, controller.selStart)
        assertEquals(5, controller.selEnd)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `handleKeyPress glide followed by DEL DEL undoes whole glide without over-deleting`() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val vm = buildTestViewModel()
                val phantom = PhantomSpaceController()
                val controller = SimpleBufferController("hi hello ", phantom)
                vm.onGlideCommitted("hello", listOf("hello"))
                phantom.arm()

                handleKeyPress(
                    "DEL",
                    controller,
                    KeyboardMode.LETTERS_LOWER,
                    vm,
                    this,
                    null,
                    false,
                    phantom,
                ) {}
                assertEquals("hi ", controller.text)
                assertFalse(phantom.isArmed)

                handleKeyPress(
                    "DEL",
                    controller,
                    KeyboardMode.LETTERS_LOWER,
                    vm,
                    this,
                    null,
                    false,
                    phantom,
                ) {}
                assertEquals("hi", controller.text)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `handleKeyPress punctuation eats armed phantom trailing space`() {
        val dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val vm = buildTestViewModel()
                val phantom = PhantomSpaceController()
                val controller = SimpleBufferController("hello ", phantom)
                phantom.arm()

                handleKeyPress(
                    ".",
                    controller,
                    KeyboardMode.LETTERS_LOWER,
                    vm,
                    this,
                    null,
                    false,
                    phantom,
                ) {}
                assertEquals("hello.", controller.text)
                assertFalse(phantom.isArmed)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun buildTestViewModel(): TypingViewModel {
        val prefs = mockk<KeyboardPreferences>(relaxed = true)
        every { prefs.autoCapitalizeEnabled } returns MutableStateFlow(true)
        every { prefs.autoCorrectEnabled } returns MutableStateFlow(true)
        every { prefs.privateModeEnabled } returns MutableStateFlow(false)
        every { prefs.doubleSpacePeriodEnabled } returns MutableStateFlow(false)
        return TypingViewModel(
            mockk<PredictionEngine>(relaxed = true),
            prefs,
            mockk<ThemeManager>(relaxed = true),
            mockk<LayoutManager>(relaxed = true),
            mockk<HapticsManager>(relaxed = true),
            IncognitoState(),
            mockk(relaxed = true),
            mockk(relaxed = true),
        )
    }

    private fun textEditor(
        pkg: String,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        selStart: Int = 0,
        selEnd: Int = selStart,
    ): EditorInfo =
        EditorInfo().apply {
            packageName = pkg
            this.inputType = inputType
            initialSelStart = selStart
            initialSelEnd = selEnd
        }
}

private class SimpleBufferController(
    initial: String,
    override val phantomSpace: PhantomSpaceController,
) : KeyboardController {
    private val buffer = StringBuilder(initial)
    val text: String get() = buffer.toString()

    override fun commitText(text: String) {
        buffer.append(text)
    }

    override fun setComposingText(text: String) = Unit

    override fun finishComposingText() = Unit

    override fun textBeforeCursor(maxChars: Int): String = buffer.toString().takeLast(maxChars)

    override fun replaceTextBeforeCursor(
        charCount: Int,
        replacement: String,
    ) {
        val del = charCount.coerceAtMost(buffer.length)
        buffer.delete(buffer.length - del, buffer.length)
        buffer.append(replacement)
    }

    override fun sendDelete() {
        if (buffer.isNotEmpty()) buffer.deleteCharAt(buffer.length - 1)
    }

    override fun deleteBefore(charCount: Int) {
        val del = charCount.coerceAtMost(buffer.length)
        buffer.delete(buffer.length - del, buffer.length)
    }

    override fun sendEnter() = Unit

    override fun switchMode(mode: AppMode) = Unit

    override fun moveCursor(
        move: CursorMove,
        extend: Boolean,
    ) = Unit

    override fun performEditAction(actionId: Int) = Unit

    override fun showInputMethodPicker() = Unit
}
