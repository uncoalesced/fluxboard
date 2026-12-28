// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.input

import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.TypingStatsStore
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.UsageRecorder
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.haptics.HapticsManager
import com.uncoalesced.stickykeys.keyboardcore.ime.FieldKind
import com.uncoalesced.stickykeys.keyboardcore.ime.IncognitoState
import com.uncoalesced.stickykeys.keyboardcore.ime.TypingViewModel
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VerbatimOverrideHookTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var engine: PredictionEngine
    private lateinit var viewModel: TypingViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        engine = mockk(relaxed = true)
        val prefs = mockk<KeyboardPreferences>(relaxed = true)
        every { prefs.autoCapitalizeEnabled } returns MutableStateFlow(false)
        every { prefs.autoCorrectEnabled } returns MutableStateFlow(true)
        every { prefs.privateModeEnabled } returns MutableStateFlow(false)
        every { prefs.doubleSpacePeriodEnabled } returns MutableStateFlow(false)
        viewModel =
            TypingViewModel(
                predictionEngine = engine,
                keyboardPreferences = prefs,
                themeManager = mockk<ThemeManager>(relaxed = true),
                layoutManager = mockk<LayoutManager>(relaxed = true),
                hapticsManager = mockk<HapticsManager>(relaxed = true),
                incognitoState = IncognitoState(),
                usageLog = mockk<UsageRecorder>(relaxed = true),
                typingStats = mockk<TypingStatsStore>(relaxed = true),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `verbatim override passes true priorWord rather than overwritten word`() =
        runTest(dispatcher) {
            coEvery { engine.getCorrectionOffers("bhai") } returns listOf("bye")
            var captured: Triple<String, String, String?>? = null
            viewModel.onVerbatimOverrideHook = { typed, offered, prior ->
                captured = Triple(typed, offered, prior)
            }

            viewModel.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.NORMAL)
            viewModel.onWordAccepted("hello")
            advanceUntilIdle()
            viewModel.onSpacePressed()
            viewModel.onWordAccepted("bhai", offerCorrections = true)
            advanceUntilIdle()

            viewModel.consumeOfferedWord()
            viewModel.onSuggestionSelected("bhai")
            advanceUntilIdle()

            assertEquals(Triple("bhai", "bye", "hello"), captured)
        }

    @Test
    fun `stale offered correction after generation bump does not fire override`() =
        runTest(dispatcher) {
            coEvery { engine.getCorrectionOffers("bhai") } returns listOf("bye")
            var captured: Triple<String, String, String?>? = null
            viewModel.onVerbatimOverrideHook = { typed, offered, prior ->
                captured = Triple(typed, offered, prior)
            }

            viewModel.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.NORMAL)
            viewModel.onWordAccepted("hello")
            advanceUntilIdle()
            viewModel.onSpacePressed()
            viewModel.onWordAccepted("bhai", offerCorrections = true)
            advanceUntilIdle()

            // Editing text bumps generation and invalidates the offer.
            viewModel.onKeyPressed("x")
            viewModel.onSuggestionSelected("bhai")
            advanceUntilIdle()

            assertNull(captured)
        }
}
