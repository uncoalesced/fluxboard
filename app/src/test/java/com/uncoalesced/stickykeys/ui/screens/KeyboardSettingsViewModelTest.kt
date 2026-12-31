// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import com.uncoalesced.stickykeys.data.local.AppPreferences
import com.uncoalesced.stickykeys.keyboardcore.clipboard.ClipChipTracker
import com.uncoalesced.stickykeys.keyboardcore.data.local.ClipboardAutoClearDuration
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.ClipboardDao
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.TypingStatsStore
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.UsageRecorder
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KeyboardSettingsViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `clearClipboardHistory forgets active clip chip and clears Room DAO`() =
        runTest(testDispatcher) {
            val clipChip = ClipChipTracker()
            clipChip.onCaptured("copied snippet", nowMs = 1_000L)
            val dao = mockk<ClipboardDao>(relaxed = true)
            val vm =
                KeyboardSettingsViewModel(
                    preferences = mockk<KeyboardPreferences>(relaxed = true),
                    themeManager = mockk<ThemeManager>(relaxed = true),
                    layoutManager = mockk<LayoutManager>(relaxed = true),
                    clipboardDao = dao,
                    appPreferences = mockk<AppPreferences>(relaxed = true),
                    usageLog = mockk<UsageRecorder>(relaxed = true),
                    typingStats = mockk<TypingStatsStore>(relaxed = true),
                    personalLearningEngine = null,
                    clipChipTracker = clipChip,
                )

            vm.clearClipboardHistory()
            assertNull(clipChip.clip.value)
            advanceUntilIdle()
            coVerify { dao.deleteAll() }
        }

    @Test
    fun `setClipboardAutoClear persists preference and prunes expired rows`() =
        runTest(testDispatcher) {
            val prefs = mockk<KeyboardPreferences>(relaxed = true)
            val dao = mockk<ClipboardDao>(relaxed = true)
            val vm =
                KeyboardSettingsViewModel(
                    preferences = prefs,
                    themeManager = mockk<ThemeManager>(relaxed = true),
                    layoutManager = mockk<LayoutManager>(relaxed = true),
                    clipboardDao = dao,
                    appPreferences = mockk<AppPreferences>(relaxed = true),
                    usageLog = mockk<UsageRecorder>(relaxed = true),
                    typingStats = mockk<TypingStatsStore>(relaxed = true),
                )

            vm.setClipboardAutoClear(ClipboardAutoClearDuration.ONE_DAY)
            advanceUntilIdle()
            coVerify { prefs.setClipboardAutoClear(ClipboardAutoClearDuration.ONE_DAY) }
            coVerify { dao.deleteOlderThan(any()) }
        }
}
