// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.uncoalesced.stickykeys.keyboardcore.clipboard.ClipChipTracker
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.haptics.HapticsManager
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ClipChipStripTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun buildViewModel(tracker: ClipChipTracker): TypingViewModel {
        val engine = mockk<PredictionEngine>(relaxed = true)
        coEvery { engine.getSuggestions("hel") } returns listOf("hello", "help", "held")
        val prefs = mockk<KeyboardPreferences>(relaxed = true)
        every { prefs.autoCapitalizeEnabled } returns MutableStateFlow(true)
        every { prefs.autoCorrectEnabled } returns MutableStateFlow(true)
        every { prefs.privateModeEnabled } returns MutableStateFlow(false)
        every { prefs.showNumberRow } returns MutableStateFlow(false)
        every { prefs.showArrowRow } returns MutableStateFlow(false)
        every { prefs.suggestEmojisEnabled } returns MutableStateFlow(true)
        every { prefs.oneHandedMode } returns
            MutableStateFlow(com.uncoalesced.stickykeys.keyboardcore.data.local.OneHandedMode.OFF)
        every { prefs.oneHandedWidthFraction } returns MutableStateFlow(0.82f)
        every { prefs.volumeControlsOnLeft } returns MutableStateFlow(false)
        every { prefs.glideTypingEnabled } returns MutableStateFlow(false)
        every { prefs.keySizePercent } returns MutableStateFlow(100)
        every { prefs.keyboardHeightPercent } returns MutableStateFlow(100)
        every { prefs.keyboardBottomPaddingDp } returns MutableStateFlow(12)
        every { prefs.showKeyHints } returns MutableStateFlow(true)
        val layoutManager = mockk<LayoutManager>(relaxed = true)
        every { layoutManager.activeLayout } returns
            MutableStateFlow(LayoutManager.buildDefaultLayout())
        val themeManager = mockk<ThemeManager>(relaxed = true)
        every { themeManager.activeTheme } returns MutableStateFlow(null)
        return TypingViewModel(
            engine,
            prefs,
            themeManager,
            layoutManager,
            mockk<HapticsManager>(relaxed = true),
            IncognitoState(),
            mockk(relaxed = true),
            mockk(relaxed = true),
            tracker,
        )
    }

    @Test
    fun `tapping clip chip mid-word commits verbatim without deleting typed prefix`() {
        val tracker = ClipChipTracker()
        tracker.onCaptured("sample\ntext", nowMs = System.currentTimeMillis())
        val vm = buildViewModel(tracker)
        vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.NORMAL)
        val controller = RecordingController("hel")

        composeRule.setContent {
            StickyKeysTheme {
                TypingKeyboardView(keyboardController = controller, typingViewModel = vm)
            }
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithContentDescription("Paste from clipboard: sample text")
        node.assertIsDisplayed()
        node.performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("sample\ntext"), controller.committed)
        assertEquals(0, controller.replaceCount)
        assertEquals("helsample\ntext", controller.text)
        assertNull(tracker.clip.value)
    }

    @Test
    fun `while typing, clip chip shares the strip with up to two suggestions`() {
        val tracker = ClipChipTracker()
        tracker.onCaptured("copied text", nowMs = System.currentTimeMillis())
        val vm = buildViewModel(tracker)
        vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.NORMAL)
        val controller = RecordingController("")

        composeRule.setContent {
            StickyKeysTheme {
                TypingKeyboardView(keyboardController = controller, typingViewModel = vm)
            }
        }
        "hel".forEach { vm.onKeyPressed(it.toString()) }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Suggestion: hello").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Suggestion: help").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Suggestion: held").assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription("Paste from clipboard: copied text")
            .assertIsDisplayed()
    }

    @Test
    fun `clip chip is hidden in password fields`() {
        val tracker = ClipChipTracker()
        tracker.onCaptured("secret", nowMs = System.currentTimeMillis())
        val vm = buildViewModel(tracker)
        vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.PASSWORD)
        val controller = RecordingController("")

        composeRule.setContent {
            StickyKeysTheme {
                TypingKeyboardView(keyboardController = controller, typingViewModel = vm)
            }
        }
        composeRule.waitForIdle()

        composeRule
            .onNodeWithContentDescription("Paste from clipboard: secret")
            .assertDoesNotExist()
    }

    @Test
    fun `backspacing typed word back to empty expands clip chip full-width`() {
        val tracker = ClipChipTracker()
        tracker.onCaptured("copied text", nowMs = System.currentTimeMillis())
        val vm = buildViewModel(tracker)
        vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.NORMAL)
        val controller = RecordingController("")

        composeRule.setContent {
            StickyKeysTheme {
                TypingKeyboardView(keyboardController = controller, typingViewModel = vm)
            }
        }
        "hel".forEach {
            controller.commitText(it.toString())
            vm.onKeyPressed(it.toString())
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Suggestion: hello").assertIsDisplayed()

        repeat(3) {
            vm.onDelete(controller.text)
            controller.text = controller.text.dropLast(1)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Suggestion: hello").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Suggestion: hel").assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription("Paste from clipboard: copied text")
            .assertIsDisplayed()
    }
}

private class RecordingController(
    var text: String,
) : KeyboardController {
    val committed = mutableListOf<String>()
    var replaceCount = 0

    override fun commitText(text: String) {
        committed += text
        this.text += text
    }

    override fun setComposingText(text: String) {
        committed += text
    }

    override fun finishComposingText() = Unit

    override fun textBeforeCursor(maxChars: Int): String = text.takeLast(maxChars)

    override fun replaceTextBeforeCursor(
        charCount: Int,
        replacement: String,
    ) {
        replaceCount++
        text = text.dropLast(charCount) + replacement
    }

    override fun sendDelete() = Unit

    override fun deleteBefore(charCount: Int) = Unit

    override fun sendEnter() = Unit

    override fun switchMode(mode: AppMode) = Unit

    override fun moveCursor(
        move: CursorMove,
        extend: Boolean,
    ) = Unit

    override fun performEditAction(actionId: Int) = Unit

    override fun showInputMethodPicker() = Unit
}
