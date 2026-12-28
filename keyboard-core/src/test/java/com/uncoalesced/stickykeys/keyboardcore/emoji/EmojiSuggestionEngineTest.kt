// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.emoji

import com.uncoalesced.stickykeys.keyboardcore.clipboard.ClipChipTracker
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EmojiSuggestionEngineTest {
    private val testDispatcher = StandardTestDispatcher()

    private val fireGlyph = "\uD83D\uDD25"
    private val pizzaGlyph = "\uD83C\uDF55"
    private val heartGlyph = "\u2764\uFE0F"
    private val grinGlyph = "\uD83D\uDE00"
    private val smileGlyph = "\uD83D\uDE0A"

    private val sampleEngine =
        EmojiSuggestionEngine(
            listOf(
                EmojiGroup(
                    name = "Smileys & Emotion",
                    emoji =
                        listOf(
                            Emoji(
                                grinGlyph,
                                "1.0",
                                "grinning face",
                                listOf("happy", "smile", "joy"),
                            ),
                            Emoji(smileGlyph, "0.6", "smiling face", listOf("happy", "warm")),
                            Emoji(heartGlyph, "1.1", "red heart", listOf("heart", "love")),
                        ),
                ),
                EmojiGroup(
                    name = "Travel & Places",
                    emoji =
                        listOf(
                            Emoji(fireGlyph, "0.6", "fire", listOf("flame", "lit", "hot")),
                        ),
                ),
                EmojiGroup(
                    name = "Food & Drink",
                    emoji =
                        listOf(
                            Emoji(pizzaGlyph, "0.6", "pizza", listOf("slice", "cheese")),
                        ),
                ),
            ),
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `matches exact keywords for fire pizza heart and happy`() {
        assertEquals(listOf(fireGlyph), sampleEngine.suggestFor("fire"))
        assertEquals(listOf(pizzaGlyph), sampleEngine.suggestFor("pizza"))
        assertEquals(listOf(heartGlyph), sampleEngine.suggestFor("heart"))
        assertEquals(listOf(smileGlyph, grinGlyph), sampleEngine.suggestFor("happy"))
        assertEquals(listOf(fireGlyph), sampleEngine.suggestFor("FIRE"))
    }

    @Test
    fun `ignores single character and non-letter queries`() {
        assertTrue(sampleEngine.suggestFor("f").isEmpty())
        assertTrue(sampleEngine.suggestFor("").isEmpty())
        assertTrue(sampleEngine.suggestFor("123").isEmpty())
        assertTrue(sampleEngine.suggestFor("a@b").isEmpty())
    }

    @Test
    fun `supports prefix fallback for 4+ char queries when no exact match exists`() {
        assertEquals(listOf(pizzaGlyph), sampleEngine.suggestFor("pizz"))
        assertTrue(sampleEngine.suggestFor("piz").isEmpty())
    }

    private fun buildViewModel(
        suggestEmojisFlow: MutableStateFlow<Boolean>,
        autoCorrectFlow: MutableStateFlow<Boolean> = MutableStateFlow(true),
        privateModeFlow: MutableStateFlow<Boolean> = MutableStateFlow(false),
    ): TypingViewModel {
        val predictionEngine = mockk<PredictionEngine>(relaxed = true)
        coEvery { predictionEngine.getSuggestions(any(), any()) } returns
            listOf("firewood", "fireplace")
        coEvery { predictionEngine.getAutoCorrection(any(), any(), any()) } returns null
        val prefs = mockk<KeyboardPreferences>(relaxed = true)
        every { prefs.autoCapitalizeEnabled } returns MutableStateFlow(false)
        every { prefs.autoCorrectEnabled } returns autoCorrectFlow
        every { prefs.privateModeEnabled } returns privateModeFlow
        every { prefs.suggestEmojisEnabled } returns suggestEmojisFlow
        every { prefs.bloomTypeBiomechanicalLearning } returns MutableStateFlow(false)
        every { prefs.personalizedLearningEnabled } returns MutableStateFlow(true)
        every { prefs.englishVariantOverride } returns MutableStateFlow("auto")
        val vm =
            TypingViewModel(
                predictionEngine = predictionEngine,
                keyboardPreferences = prefs,
                themeManager = mockk<ThemeManager>(relaxed = true),
                layoutManager = mockk<LayoutManager>(relaxed = true),
                hapticsManager = mockk<HapticsManager>(relaxed = true),
                incognitoState = IncognitoState(),
                usageLog = mockk<UsageRecorder>(relaxed = true),
                typingStats = mockk<TypingStatsStore>(relaxed = true),
                clipChipTracker = ClipChipTracker(),
            )
        vm.attachEmojiSuggestionEngine(sampleEngine)
        return vm
    }

    @Test
    fun `viewModel surfaces emoji suggestions when toggle enabled and hides when disabled`() =
        runTest(testDispatcher) {
            val toggle = MutableStateFlow(true)
            val vm = buildViewModel(suggestEmojisFlow = toggle)
            vm.onInputStarted(initialCapsMode = 0)
            "fire".forEach { vm.onKeyPressed(it.toString()) }
            advanceUntilIdle()
            assertEquals(listOf(fireGlyph), vm.emojiSuggestions.value)

            toggle.value = false
            vm.onInputStarted(initialCapsMode = 0)
            "fire".forEach { vm.onKeyPressed(it.toString()) }
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())
        }

    @Test
    fun `autocorrect never auto-replaces a word with an emoji on spacebar`() =
        runTest(testDispatcher) {
            val vm = buildViewModel(suggestEmojisFlow = MutableStateFlow(true))
            vm.onInputStarted(initialCapsMode = 0)
            "fire".forEach { vm.onKeyPressed(it.toString()) }
            advanceUntilIdle()
            assertEquals(listOf(fireGlyph), vm.emojiSuggestions.value)

            val autoCorrection = vm.getAutoCorrectionFor("fire")
            assertFalse(autoCorrection == fireGlyph)
        }

    @Test
    fun `suppresses emoji suggestions in password pin private and literal fields`() =
        runTest(testDispatcher) {
            val vm = buildViewModel(suggestEmojisFlow = MutableStateFlow(true))

            // PASSWORD
            vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.PASSWORD)
            "fire".forEach { vm.onKeyPressed(it.toString()) }
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())

            // PIN
            vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.PIN)
            "fire".forEach { vm.onKeyPressed(it.toString()) }
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())

            // PRIVATE
            vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.PRIVATE)
            "fire".forEach { vm.onKeyPressed(it.toString()) }
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())

            // Email / URL / TYPE_TEXT_FLAG_NO_SUGGESTIONS (literalField = true)
            vm.onInputStarted(initialCapsMode = 0, literalField = true)
            "fire".forEach { vm.onKeyPressed(it.toString()) }
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())
        }
}
