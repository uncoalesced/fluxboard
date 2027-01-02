// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.emoji.EmojiRepository
import com.uncoalesced.stickykeys.keyboardcore.emoji.EmojiSuggestionEngine
import com.uncoalesced.stickykeys.keyboardcore.emoji.parseEmojiData
import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class EmojiSearchFullCoverageTest {
    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun resolveEmojiDataFile(): File {
        val direct = File("src/main/assets/emoji_data.txt")
        if (direct.isFile) return direct
        return File("keyboard-core/src/main/assets/emoji_data.txt")
    }

    private fun emojiFromCodePoint(codePoint: Int): String = String(Character.toChars(codePoint))

    @Test
    fun `every emoji entry in emoji_data asset has at least four keywords`() {
        val groups = parseEmojiData(resolveEmojiDataFile().readLines().asSequence()) { true }
        val allEmoji = groups.flatMap { it.emoji }
        assertTrue("Expected full emoji catalog >= 1800 entries", allEmoji.size >= 1800)
        val missingKeywords = allEmoji.filter { it.keywords.isEmpty() }
        assertTrue(
            "Found ${missingKeywords.size} emojis without keywords",
            missingKeywords.isEmpty(),
        )
        val sparseKeywords = allEmoji.filter { it.keywords.size < 4 }
        val firstSparse = sparseKeywords.firstOrNull()?.name
        assertTrue(
            "Found ${sparseKeywords.size} emojis with fewer than 4 keywords (first=$firstSparse)",
            sparseKeywords.isEmpty(),
        )
    }

    @Test
    fun `canonical numeric and top queries rank expected emoji first`() =
        runTest(testDispatcher) {
            val groups = parseEmojiData(resolveEmojiDataFile().readLines().asSequence()) { true }
            val emojiRepo = mockk<EmojiRepository>()
            coEvery { emojiRepo.groups() } returns groups
            val stickerRepo = mockk<StickerRepository>()
            every { stickerRepo.getAllStickers() } returns flowOf(emptyList())
            val prefs = mockk<KeyboardPreferences>(relaxed = true)
            every { prefs.recentEmoji() } returns emptyList()
            every { prefs.recentEmojiFlow } returns MutableStateFlow(emptyList())

            val vm = EmojiPickerViewModel(stickerRepo, emojiRepo, prefs, null, testDispatcher)
            val collectJob = launch { vm.filteredEmojiGroups.collect() }

            fun firstMatch(query: String): String {
                vm.onSearchQueryChanged(query)
                return vm.filteredEmojiGroups.value
                    .first()
                    .emoji
                    .first()
                    .glyph
            }

            val hundred = emojiFromCodePoint(0x1F4AF)
            val eighteen = emojiFromCodePoint(0x1F51E)
            val numbers = emojiFromCodePoint(0x1F522)
            val fire = emojiFromCodePoint(0x1F525)
            val skull = emojiFromCodePoint(0x1F480)
            val okHand = emojiFromCodePoint(0x1F44C)
            val redHeart = emojiFromCodePoint(0x2764) + "\uFE0F"

            assertEquals(hundred, firstMatch("100"))
            assertEquals(hundred, firstMatch("100%"))
            assertEquals(eighteen, firstMatch("18"))
            assertEquals(eighteen, firstMatch("18+"))
            assertEquals(numbers, firstMatch("1234"))
            for (d in 0..9) {
                assertEquals("$d\uFE0F\u20E3", firstMatch(d.toString()))
            }
            assertEquals(fire, firstMatch("fire"))
            assertEquals(fire, firstMatch("fir"))
            assertEquals(skull, firstMatch("skull"))
            assertEquals(okHand, firstMatch("ok"))
            assertEquals(redHeart, firstMatch("heart"))

            // Verify inline suggestion engine also ranks 100 -> U+1F4AF at index 0
            val engine = EmojiSuggestionEngine(groups)
            assertEquals(hundred, engine.suggestFor("100").firstOrNull())
            assertEquals(eighteen, engine.suggestFor("18").firstOrNull())
            assertEquals(numbers, engine.suggestFor("1234").firstOrNull())
            assertEquals(fire, engine.suggestFor("fire").firstOrNull())
            assertEquals(skull, engine.suggestFor("skull").firstOrNull())

            collectJob.cancel()
        }

    @Test
    fun `conversational synonym queries surface expected emojis using real catalog`() =
        runTest(testDispatcher) {
            val groups = parseEmojiData(resolveEmojiDataFile().readLines().asSequence()) { true }
            val emojiRepo = mockk<EmojiRepository>()
            coEvery { emojiRepo.groups() } returns groups
            val stickerRepo = mockk<StickerRepository>()
            every { stickerRepo.getAllStickers() } returns flowOf(emptyList())
            val prefs = mockk<KeyboardPreferences>(relaxed = true)
            every { prefs.recentEmoji() } returns emptyList()
            every { prefs.recentEmojiFlow } returns MutableStateFlow(emptyList())

            val vm = EmojiPickerViewModel(stickerRepo, emojiRepo, prefs, null, testDispatcher)
            val collectJob = launch { vm.filteredEmojiGroups.collect() }

            vm.onSearchQueryChanged("pleading")
            val pleadingResults =
                vm.filteredEmojiGroups.value
                    .first()
                    .emoji
                    .map { it.glyph }
            assertTrue(pleadingResults.contains(emojiFromCodePoint(0x1F97A)))

            vm.onSearchQueryChanged("pray")
            val prayResults =
                vm.filteredEmojiGroups.value
                    .first()
                    .emoji
                    .map { it.glyph }
            assertTrue(prayResults.contains(emojiFromCodePoint(0x1F64F)))

            collectJob.cancel()
        }

    @Test
    fun `search query keyboard controller never forwards typed text or deletes to host delegate`() {
        var delegateCalls = 0
        var lastSwitchedMode: AppMode? = null
        val delegate =
            object : KeyboardController {
                override fun commitText(text: String) {
                    delegateCalls++
                }

                override fun setComposingText(text: String) {
                    delegateCalls++
                }

                override fun finishComposingText() {
                    delegateCalls++
                }

                override fun textBeforeCursor(maxChars: Int): String = "existing"

                override fun replaceTextBeforeCursor(
                    charCount: Int,
                    replacement: String,
                ) {
                    delegateCalls++
                }

                override fun sendDelete() {
                    delegateCalls++
                }

                override fun deleteBefore(charCount: Int) {
                    delegateCalls++
                }

                override fun sendEnter() {
                    delegateCalls++
                }

                override fun switchMode(mode: AppMode) {
                    lastSwitchedMode = mode
                }

                override fun moveCursor(
                    move: CursorMove,
                    extend: Boolean,
                ) {
                    delegateCalls++
                }

                override fun performEditAction(actionId: Int) {
                    delegateCalls++
                }

                override fun showInputMethodPicker() = Unit
            }

        var query = ""
        val controller =
            SearchQueryKeyboardController(
                delegate = delegate,
                updateQuery = { transform -> query = transform(query) },
                onSwitchMode = { mode -> delegate.switchMode(mode) },
            )

        controller.commitText("h")
        controller.commitText("e")
        controller.commitText("a")
        controller.commitText("r")
        controller.commitText("t")
        assertEquals("heart", query)
        assertEquals("", controller.textBeforeCursor(32))

        controller.sendDelete()
        assertEquals("hear", query)
        assertEquals(0, delegateCalls)

        controller.sendEnter()
        assertEquals(AppMode.TYPING, lastSwitchedMode)
        assertEquals(0, delegateCalls)
    }
}
