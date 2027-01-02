// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import android.content.Context
import com.uncoalesced.stickykeys.data.local.AppPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import com.uncoalesced.stickykeys.stickercore.segmentation.OnnxSubjectSegmenter
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationDownloadBridge
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationModelStore
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppSettingsViewModelTest {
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
    fun `resetKeyboardAppearance resets both theme and layout defaults`() =
        runTest(testDispatcher) {
            val themeManager = mockk<ThemeManager>(relaxed = true)
            val layoutManager = mockk<LayoutManager>(relaxed = true)
            val segmenter = mockk<OnnxSubjectSegmenter>(relaxed = true)
            every { segmenter.loadManifest() } throws IllegalStateException("skip manifest")

            val vm =
                AppSettingsViewModel(
                    context = mockk<Context>(relaxed = true),
                    appPreferences = mockk<AppPreferences>(relaxed = true),
                    keyboardPreferences = mockk<KeyboardPreferences>(relaxed = true),
                    segmentationStore = mockk<SegmentationModelStore>(relaxed = true),
                    segmenter = segmenter,
                    segmentationDownloadBridge = mockk<SegmentationDownloadBridge>(relaxed = true),
                    themeManager = themeManager,
                    layoutManager = layoutManager,
                )

            vm.resetKeyboardAppearance()
            advanceUntilIdle()

            coVerify(exactly = 1) { themeManager.resetToDefaults() }
            coVerify(exactly = 1) { layoutManager.resetToDefaults() }
        }
}
