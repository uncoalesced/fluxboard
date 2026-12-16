// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.text.InputType
import android.text.TextUtils
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.TypingStatsStore
import com.uncoalesced.stickykeys.keyboardcore.diagnostics.UsageRecorder
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PredictionEngine
import com.uncoalesced.stickykeys.keyboardcore.haptics.HapticsManager
import com.uncoalesced.stickykeys.keyboardcore.layout.LayoutManager
import com.uncoalesced.stickykeys.keyboardcore.theme.ThemeManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Auto-capitalize follows the field's own CAP_* flags and the platform's sentence rules.
 *
 * The two reported halves: an empty URL, email or search field opened with shift armed
 * ("Google.com"), and a full stop armed shift before any space ("google.Com", "e.G."). Typing
 * key by key must give the platform's answer, the same one a resync that reads the field gives.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class CapsFieldTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var viewModel: TypingViewModel

    private val text = InputType.TYPE_CLASS_TEXT
    private val sentences = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    private val words = InputType.TYPE_TEXT_FLAG_CAP_WORDS

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        val prefs = mockk<KeyboardPreferences>(relaxed = true)
        every { prefs.autoCapitalizeEnabled } returns MutableStateFlow(true)
        every { prefs.autoCorrectEnabled } returns MutableStateFlow(true)
        every { prefs.privateModeEnabled } returns MutableStateFlow(false)
        viewModel =
            TypingViewModel(
                mockk<PredictionEngine>(relaxed = true),
                prefs,
                mockk<ThemeManager>(relaxed = true),
                mockk<LayoutManager>(relaxed = true),
                mockk<HapticsManager>(relaxed = true),
                IncognitoState(),
                mockk<UsageRecorder>(relaxed = true),
                mockk<TypingStatsStore>(relaxed = true),
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** Opens a field of [inputType] the way the IME does: start, then one read of the field. */
    private fun open(
        inputType: Int,
        before: String = "",
    ) {
        val flags = capsFlagsFor(inputType)
        viewModel.onInputStarted(
            initialCapsMode = TextUtils.getCapsMode(before, before.length, flags),
            capsFlags = flags,
            fieldKind = fieldKindFor(inputType),
            literalField = isLiteralField(inputType),
        )
        viewModel.onEditorContextChanged(before)
    }

    /** Types [typed] through the same entry points the key handlers use. */
    private fun type(typed: String) {
        typed.forEach { c ->
            when {
                c.isLetter() -> viewModel.onKeyPressed(c.toString())
                c == ' ' -> viewModel.onSpacePressed()
                c == '\n' -> viewModel.onSentenceStarted()
                else -> viewModel.onSymbolCommitted(c.toString())
            }
        }
    }

    private val armed get() = viewModel.shouldAutoCapitalize.value

    @Test
    fun `typed key by key, a sentence field capitalizes where the platform does`() {
        listOf(
            "Hello. ",
            "Hello.",
            "Hello",
            "Hello ",
            "google.com",
            "google.com ",
            "e.g.",
            "e.g. ",
            "i.e. ",
            "Wait... ",
            "3.5",
            "3.5 ",
            "Mr. ",
            "Hello\n",
            "Hello! ",
            "Hi? ",
            "\"Hi.\" ",
            "x.) ",
            "U.S. ",
        ).forEach { typed ->
            open(text or sentences)
            type(typed)
            val expected = TextUtils.getCapsMode(typed, typed.length, sentences) != 0
            assertEquals("[$typed]", expected, armed)
        }
    }

    @Test
    fun `a field that declares no caps flag never arms shift`() {
        listOf(
            text,
            text or InputType.TYPE_TEXT_VARIATION_URI,
            text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            text or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            text or InputType.TYPE_TEXT_VARIATION_FILTER,
            text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED,
            InputType.TYPE_CLASS_PHONE,
        ).forEach { type ->
            open(type)
            assertFalse("empty $type", armed)
            type("Done. ")
            assertFalse("after a sentence in $type", armed)
            viewModel.onSentenceStarted()
            assertFalse("after Enter in $type", armed)
        }
    }

    @Test
    fun `a sentence field opens armed and arms again after Enter`() {
        open(text or sentences)
        assertTrue(armed)
        type("hi")
        assertFalse(armed)
        viewModel.onSentenceStarted()
        assertTrue(armed)
    }

    @Test
    fun `a name field capitalizes every word`() {
        open(text or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or words)
        assertTrue(armed)
        type("John")
        assertFalse(armed)
        type(" ")
        assertTrue(armed)
    }

    @Test
    fun `a name field arms again after a glide and after a suggestion tap`() {
        open(text or words)
        viewModel.onGlideCommitted("john", listOf("john"))
        assertTrue(armed)
        type("sm")
        viewModel.onSuggestionSelected("smith")
        assertTrue(armed)
    }

    @Test
    fun `a capitals-only field opens in caps lock, not on a one-shot shift`() {
        open(text or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        assertTrue(viewModel.capsCharacters.value)
        assertFalse(armed)
        open(text or sentences)
        assertFalse(viewModel.capsCharacters.value)
    }

    @Test
    fun `a password field that declares caps still never arms`() {
        open(text or InputType.TYPE_TEXT_VARIATION_PASSWORD or sentences)
        assertFalse(armed)
    }

    @Test
    fun `a paste or caret move is judged by the platform's rules`() {
        open(text or sentences)
        type("x")
        viewModel.onEditorContextChanged("Done. ")
        assertTrue(armed)
        viewModel.onEditorContextChanged("See e.g. ")
        assertFalse(armed)
        viewModel.onEditorContextChanged("google.com")
        assertFalse(armed)
    }

    @Test
    fun `a read the host did not answer keeps the caps state`() {
        open(text or sentences, before = "Middle of a sentence ")
        assertFalse(armed)
        viewModel.onEditorContextChanged(null)
        assertFalse(armed)

        open(text or sentences)
        assertTrue(armed)
        viewModel.onEditorContextChanged(null)
        assertTrue(armed)
    }

    @Test
    fun `tapping a suggestion at a sentence start ends it`() {
        open(text or sentences, before = "Hi. ")
        assertTrue(armed)
        viewModel.onSuggestionSelected("Wrold")
        assertFalse(armed)
    }

    @Test
    fun `a scrub that stops mid-word resyncs to lower case`() {
        // The scrub handler resyncs once when the scrub ends, with the text at the caret.
        open(text or sentences)
        type("Done. ")
        assertTrue(armed)
        viewModel.onWordAbandoned()
        viewModel.onEditorContextChanged("Do")
        assertFalse(armed)
    }
}
