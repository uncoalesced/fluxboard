// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.components

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.TextFieldValue
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.navigation.TopLevelDestinations
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class KeyboardTestOverlayTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var backDispatcher: OnBackPressedDispatcher? = null

    private fun mountOverlayHost() {
        composeRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            var visible by remember { mutableStateOf(false) }
            var text by remember { mutableStateOf(TextFieldValue("")) }

            StickyKeysTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    TestKeyboardFab(
                        visible = !visible,
                        onClick = { visible = true },
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                    KeyboardTestOverlay(
                        visible = visible,
                        value = text,
                        onValueChange = { text = it },
                        onDismiss = { visible = false },
                    )
                }
            }
        }
    }

    @Test
    fun `shows fab on keyboard theme and settings routes`() {
        val visibleRoutes =
            listOf(
                TopLevelDestinations.KEYBOARD,
                "theme_editor",
                TopLevelDestinations.SETTINGS,
                "manage_categories",
            )

        visibleRoutes.forEach { route ->
            assertTrue(
                "Expected TestKeyboardFab to show on '$route'",
                shouldShowTestKeyboardFab(route),
            )
        }
    }

    @Test
    fun `hides fab on stickers voice settings layout editor and full keyboard preview`() {
        assertFalse(shouldShowTestKeyboardFab(TopLevelDestinations.STICKERS))
        assertFalse(shouldShowTestKeyboardFab("voice_settings"))
        assertFalse(shouldShowTestKeyboardFab("layout_editor"))
        assertFalse(shouldShowTestKeyboardFab("keyboard_preview"))
    }

    @Test
    fun `hides fab on all image and video editor routes`() {
        val hiddenRoutes =
            listOf(
                "trim_video/{uri}",
                "trim_video/content%3A%2F%2Fmedia%2F1",
                "convert_video/{uri}/{startMs}/{endMs}",
                "edit/{stickerId}",
                "edit/sticker_123",
                "crop/{uri}",
                "crop/content%3A%2F%2Fmedia%2F1",
                "cutout/{uri}",
                "erase/{uri}",
                "save/{uri}",
            )

        hiddenRoutes.forEach { route ->
            assertFalse(
                "Expected TestKeyboardFab to hide on '$route'",
                shouldShowTestKeyboardFab(route),
            )
        }
    }

    @Test
    fun `hides fab on null or unknown routes`() {
        assertFalse(shouldShowTestKeyboardFab(null))
        assertFalse(shouldShowTestKeyboardFab(""))
        assertFalse(shouldShowTestKeyboardFab("filter"))
        assertFalse(shouldShowTestKeyboardFab("unknown_route"))
    }

    @Test
    fun `opens overlay types clears on first close tap and closes on second`() {
        mountOverlayHost()

        composeRule.onNodeWithContentDescription("Test keyboard").performClick()
        composeRule
            .onNodeWithText("Type or glide to test your keyboard...")
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close test keyboard").assertIsDisplayed()

        composeRule.onNode(hasSetTextAction()).performTextInput("hello flux")
        composeRule.onNodeWithText("hello flux").assertIsDisplayed()

        // First tap on X clears text and keeps the overlay open.
        composeRule.onNodeWithContentDescription("Clear test text").performClick()
        composeRule
            .onNodeWithText("Type or glide to test your keyboard...")
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close test keyboard").assertIsDisplayed()

        // Second tap on X (when empty) closes the overlay.
        composeRule.onNodeWithContentDescription("Close test keyboard").performClick()
        composeRule.onNodeWithContentDescription("Close test keyboard").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Test keyboard").assertIsDisplayed()
    }

    @Test
    fun `dismisses overlay and clears text on scrim tap and back press`() {
        mountOverlayHost()

        val dismissScrim =
            SemanticsMatcher("scrim dismiss label") { node ->
                node.config.getOrNull(SemanticsActions.OnClick)?.label == "Dismiss test keyboard"
            }

        composeRule.onNodeWithContentDescription("Test keyboard").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("draft")
        composeRule.onNode(dismissScrim).performClick()
        composeRule.onNodeWithContentDescription("Close test keyboard").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Test keyboard").assertIsDisplayed()

        // Reopening confirms buffer was cleared on scrim close.
        composeRule.onNodeWithContentDescription("Test keyboard").performClick()
        composeRule
            .onNodeWithText("Type or glide to test your keyboard...")
            .assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextInput("back draft")
        composeRule.runOnIdle { backDispatcher?.onBackPressed() }
        composeRule.onNodeWithContentDescription("Close test keyboard").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Test keyboard").assertIsDisplayed()

        // Reopening confirms buffer was cleared on Back close.
        composeRule.onNodeWithContentDescription("Test keyboard").performClick()
        composeRule
            .onNodeWithText("Type or glide to test your keyboard...")
            .assertIsDisplayed()
    }
}
