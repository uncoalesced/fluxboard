// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyboardResizeBarTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `resize bar exposes Reset and Done actions`() {
        var resetClicked = false
        var doneClicked = false

        composeRule.setContent {
            StickyKeysTheme {
                KeyboardResizeBar(
                    onHeightDelta = {},
                    onReset = { resetClicked = true },
                    onDone = { doneClicked = true },
                )
            }
        }

        composeRule.onNodeWithText(RESET_LABEL).performClick()
        assertTrue(resetClicked)

        composeRule.onNodeWithText(DONE_LABEL).performClick()
        assertTrue(doneClicked)
    }

    @Test
    fun `ResizeCenterHandle accumulates multi-step vertical drags with updated lambda`() {
        var totalHeightDelta = 0
        var callbacks = 0

        composeRule.setContent {
            StickyKeysTheme {
                // Re-create the lambda on each recomposition to verify rememberUpdatedState.
                val liveTotal = totalHeightDelta
                KeyboardResizeOverlay(
                    oneHanded = false,
                    dockRight = false,
                    onHeightDelta = { delta ->
                        totalHeightDelta = liveTotal + delta
                        callbacks++
                    },
                    onWidthDeltaPx = {},
                    onReset = {},
                    onDone = {},
                )
            }
        }

        composeRule
            .onNodeWithContentDescription("Drag to adjust keyboard height")
            .performTouchInput {
                swipe(
                    start = center,
                    end = Offset(center.x, center.y - 160f),
                    durationMillis = 150L,
                )
            }
        composeRule.waitForIdle()
        assertTrue("Expected multiple drag step callbacks, got $callbacks", callbacks >= 2)
        assertTrue(
            "Expected accumulated height delta > 5, got $totalHeightDelta",
            abs(totalHeightDelta) > 5,
        )
    }
}
