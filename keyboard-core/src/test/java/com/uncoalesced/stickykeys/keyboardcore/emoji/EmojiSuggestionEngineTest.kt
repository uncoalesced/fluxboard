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
import com.uncoalesced.stickykeys.keyboardcore.ime.emojiSuggestionSpan
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
    private val hundredGlyph = String(Character.toChars(0x1F4AF))
    private val eighteenGlyph = String(Character.toChars(0x1F51E))
    private val numbersGlyph = String(Character.toChars(0x1F522))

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
                            Emoji(
                                hundredGlyph,
                                "0.6",
                                "hundred points",
                                listOf("100", "perfect", "facts"),
                            ),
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
                EmojiGroup(
                    name = "Symbols",
                    emoji =
                        listOf(
                            Emoji(
                                eighteenGlyph,
                                "0.6",
                                "no one under eighteen",
                                listOf("18", "age", "eighteen"),
                            ),
                            Emoji(
                                numbersGlyph,
                                "0.6",
                                "input numbers",
                                listOf("1234", "input", "numbers"),
                            ),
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
    fun `matches numeric queries such as 100 18 and 1234`() {
        assertEquals(listOf(hundredGlyph), sampleEngine.suggestFor("100"))
        assertEquals(listOf(eighteenGlyph), sampleEngine.suggestFor("18"))
        assertEquals(listOf(numbersGlyph), sampleEngine.suggestFor("1234"))
    }

    @Test
    fun `ignores single character and non-alphanumeric queries`() {
        assertTrue(sampleEngine.suggestFor("f").isEmpty())
        assertTrue(sampleEngine.suggestFor("1").isEmpty())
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
        prefsOut: MutableList<KeyboardPreferences>? = null,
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
        prefsOut?.add(prefs)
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

    @Test
    fun `inline emoji suggestion tap records recent emoji immediately outside incognito`() =
        runTest(testDispatcher) {
            val prefsHolder = mutableListOf<KeyboardPreferences>()
            val vm =
                buildViewModel(
                    suggestEmojisFlow = MutableStateFlow(true),
                    prefsOut = prefsHolder,
                )
            val prefs = prefsHolder.single()

            vm.onInputStarted(initialCapsMode = 0)
            "fire".forEach { vm.onKeyPressed(it.toString()) }
            advanceUntilIdle()
            vm.onEmojiSuggestionSelected(fireGlyph)

            verify(exactly = 1) { prefs.recordEmojiUse(fireGlyph, freezeOrder = false) }
        }

    @Test
    fun `inline emoji suggestion tap is suppressed in incognito and sensitive fields`() =
        runTest(testDispatcher) {
            val prefsHolder = mutableListOf<KeyboardPreferences>()
            val vm =
                buildViewModel(
                    suggestEmojisFlow = MutableStateFlow(true),
                    prefsOut = prefsHolder,
                )
            val prefs = prefsHolder.single()

            // Incognito field
            vm.onInputStarted(initialCapsMode = 0, noPersonalizedLearning = true)
            vm.onEmojiSuggestionSelected(fireGlyph)

            // Password field
            vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.PASSWORD)
            vm.onEmojiSuggestionSelected(fireGlyph)

            // Manual private mode
            vm.onInputStarted(initialCapsMode = 0, fieldKind = FieldKind.PRIVATE)
            vm.onEmojiSuggestionSelected(fireGlyph)

            verify(exactly = 0) { prefs.recordEmojiUse(any(), any()) }
        }

    @Test
    fun `typing 100 via onSymbolCommitted surfaces U+1F4AF without learning or word suggestions`() =
        runTest(testDispatcher) {
            val prefsHolder = mutableListOf<KeyboardPreferences>()
            val predictionEngine = mockk<PredictionEngine>(relaxed = true)
            val prefs = mockk<KeyboardPreferences>(relaxed = true)
            every { prefs.autoCapitalizeEnabled } returns MutableStateFlow(false)
            every { prefs.autoCorrectEnabled } returns MutableStateFlow(true)
            every { prefs.privateModeEnabled } returns MutableStateFlow(false)
            every { prefs.suggestEmojisEnabled } returns MutableStateFlow(true)
            every { prefs.bloomTypeBiomechanicalLearning } returns MutableStateFlow(false)
            every { prefs.personalizedLearningEnabled } returns MutableStateFlow(true)
            every { prefs.englishVariantOverride } returns MutableStateFlow("auto")
            prefsHolder.add(prefs)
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

            vm.onInputStarted(initialCapsMode = 0)
            vm.onSymbolCommitted("1")
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())

            vm.onSymbolCommitted("0")
            advanceUntilIdle()
            assertTrue(vm.suggestions.value.isEmpty())

            vm.onSymbolCommitted("0")
            advanceUntilIdle()
            assertEquals(
                listOf(hundredGlyph),
                kotlinx.coroutines.withTimeout(2_000L) {
                    var value = vm.emojiSuggestions.value
                    while (value.isEmpty()) {
                        kotlinx.coroutines.yield()
                        Thread.sleep(5)
                        value = vm.emojiSuggestions.value
                    }
                    value
                },
            )
            assertTrue(vm.suggestions.value.isEmpty())

            vm.onEmojiSuggestionSelected(hundredGlyph)
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())
            verify(exactly = 1) { prefs.recordEmojiUse(hundredGlyph, freezeOrder = false) }
            io.mockk.coVerify(exactly = 0) { predictionEngine.learnEmojiAffinity(any(), any()) }
            io.mockk.coVerify(exactly = 0) { predictionEngine.learnWord(any()) }
        }

    @Test
    fun `emojiSuggestionSpan handles numeric tokens words and punctuation boundaries`() {
        assertEquals(3, emojiSuggestionSpan("100"))
        assertEquals(3, emojiSuggestionSpan("score 100"))
        assertEquals(5, emojiSuggestionSpan("hello"))
        assertEquals(0, emojiSuggestionSpan("100."))
        assertEquals(0, emojiSuggestionSpan("100 "))
    }

    @Test
    fun `backspace and punctuation update or clear numeric emoji suggestions`() =
        runTest(testDispatcher) {
            val vm = buildViewModel(suggestEmojisFlow = MutableStateFlow(true))
            vm.onInputStarted(initialCapsMode = 0)

            vm.onSymbolCommitted("1")
            vm.onSymbolCommitted("0")
            vm.onSymbolCommitted("0")
            advanceUntilIdle()
            assertEquals(
                listOf(hundredGlyph),
                awaitEmojiSuggestions(vm),
            )

            vm.onDelete("100")
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())

            vm.onDelete("10")
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())

            vm.onDelete("1")
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())

            vm.onSymbolCommitted("1")
            vm.onSymbolCommitted("8")
            advanceUntilIdle()
            assertEquals(
                listOf(eighteenGlyph),
                awaitEmojiSuggestions(vm),
            )

            vm.onSymbolCommitted(".")
            advanceUntilIdle()
            assertTrue(vm.emojiSuggestions.value.isEmpty())
        }

    private fun awaitEmojiSuggestions(
        vm: TypingViewModel,
        timeoutMs: Long = 2_000L,
    ): List<String> {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (vm.emojiSuggestions.value.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(5)
        }
        return vm.emojiSuggestions.value
    }
}
