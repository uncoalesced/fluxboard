// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme
import com.uncoalesced.stickykeys.keyboardcore.theme.darkStickyKeysColors
import org.junit.Assert.assertEquals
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
class QuickAccessRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `quickActions match exact seven icon order without globe`() {
        assertEquals(
            listOf("grid", "resize", "onehanded", "clipboard", "textedit", "private", "settings"),
            quickActions.map { it.id },
        )
        assertEquals(7, quickActions.size)
        assertFalse(quickActions.any { it.id == "switchime" })
    }

    @Test
    fun `repeated volume taps keep controls open and reset idle timeout`() {
        composeRule.mainClock.autoAdvance = false
        var volume = 50
        var calls = 0

        composeRule.setContent {
            StickyKeysTheme {
                MediaRow(
                    palette = darkStickyKeysColors(),
                    onMedia = {},
                    isMediaPlaying = { false },
                    readVolumePercent = { volume },
                    onAdjustVolume = { raise ->
                        calls++
                        volume = (volume + if (raise) 5 else -5).coerceIn(0, 100)
                        volume
                    },
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(100L)

        composeRule.onNodeWithContentDescription("Volume controls").performClick()
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.onNodeWithContentDescription("Increase volume").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Decrease volume").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close volume controls").assertIsDisplayed()

        // Tap + three times rapidly.
        repeat(3) {
            composeRule.onNodeWithContentDescription("Increase volume").performClick()
            composeRule.mainClock.advanceTimeBy(120L)
        }
        assertEquals(3, calls)
        assertEquals(65, volume)
        composeRule.onNodeWithText("65%").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Increase volume").assertIsDisplayed()

        // Tap right edge of + to ensure Close button's touch target never overlaps +.
        composeRule.onNodeWithContentDescription("Increase volume").performTouchInput {
            click(Offset(right - 2f, centerY))
        }
        composeRule.mainClock.advanceTimeBy(120L)
        assertEquals(4, calls)
        assertEquals(70, volume)
        composeRule.onNodeWithText("70%").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Close volume controls").assertIsDisplayed()

        // Wait 3s (< 5s idle timeout), tap - twice -> resets idle timer and stays open.
        composeRule.mainClock.advanceTimeBy(3_000L)
        repeat(2) {
            composeRule.onNodeWithContentDescription("Decrease volume").performClick()
            composeRule.mainClock.advanceTimeBy(120L)
        }
        assertEquals(6, calls)
        assertEquals(60, volume)
        composeRule.onNodeWithText("60%").assertIsDisplayed()

        // 3s after last tap (over 6s since expand) controls are still open.
        composeRule.mainClock.advanceTimeBy(3_000L)
        composeRule.onNodeWithContentDescription("Decrease volume").assertIsDisplayed()

        // Remaining idle duration collapses controls cleanly.
        composeRule.mainClock.advanceTimeBy(2_500L)
        composeRule.onNodeWithContentDescription("Volume controls").assertIsDisplayed()
    }

    @Test
    fun `holding increase and decrease volume steps continuously and resists collapse`() {
        composeRule.mainClock.autoAdvance = false
        var volume = 50
        var upSteps = 0
        var downSteps = 0

        composeRule.setContent {
            StickyKeysTheme {
                MediaRow(
                    palette = darkStickyKeysColors(),
                    onMedia = {},
                    isMediaPlaying = { false },
                    readVolumePercent = { volume },
                    onAdjustVolume = { raise ->
                        if (raise) {
                            upSteps++
                            volume = (volume + 2).coerceIn(0, 100)
                        } else {
                            downSteps++
                            volume = (volume - 2).coerceIn(0, 100)
                        }
                        volume
                    },
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(100L)

        composeRule.onNodeWithContentDescription("Volume controls").performClick()
        composeRule.mainClock.advanceTimeBy(400L)

        // Hold + for 1.1s (initial step + delay 320ms + repeats every 100ms).
        composeRule.onNodeWithContentDescription("Increase volume").performTouchInput {
            down(center)
        }
        composeRule.mainClock.advanceTimeBy(1_100L)
        composeRule.onNodeWithContentDescription("Increase volume").performTouchInput {
            up()
        }
        composeRule.mainClock.advanceTimeBy(100L)
        assertTrue("Expected >= 5 up steps during 1.1s hold, got $upSteps", upSteps >= 5)
        composeRule.onNodeWithContentDescription("Decrease volume").assertIsDisplayed()

        // Hold - past the 5s idle timeout: must remain open while held.
        composeRule.onNodeWithContentDescription("Decrease volume").performTouchInput {
            down(center)
        }
        composeRule.mainClock.advanceTimeBy(5_500L)
        composeRule.onNodeWithContentDescription("Decrease volume").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Decrease volume").performTouchInput {
            up()
        }
        composeRule.mainClock.advanceTimeBy(100L)
        assertTrue("Expected >= 10 down steps during 5.5s hold, got $downSteps", downSteps >= 10)

        // Explicit close collapses immediately without waiting for idle timeout.
        composeRule.onNodeWithContentDescription("Close volume controls").performClick()
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.onNodeWithContentDescription("Volume controls").assertIsDisplayed()
    }
}
