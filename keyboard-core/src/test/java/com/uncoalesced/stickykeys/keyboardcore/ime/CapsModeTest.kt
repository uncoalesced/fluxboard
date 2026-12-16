// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.text.InputType
import android.text.TextUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [capsModeAt] against the platform it was ported from, and [capsFlagsFor].
 *
 * Robolectric runs the real `TextUtils.getCapsMode`, so the platform is the oracle: a row that
 * disagrees is a porting mistake, not a judgement call.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class CapsModeTest {
    private val texts =
        listOf(
            "",
            " ",
            "Hello",
            "Hello ",
            "Hello.",
            "Hello. ",
            "Hello.  ",
            "Hello! ",
            "Hi? ",
            "Hello\n",
            "Hello.\n",
            "Hello\n  ",
            "google.com",
            "google.com ",
            "e.g.",
            "e.g. ",
            "i.e. ",
            "U.S. ",
            "a.m. ",
            "Wait... ",
            "Mr. ",
            "3.5",
            "3.5 ",
            "3.5. ",
            "\"Hi.\" ",
            "ok.\" ",
            "x.) ",
            "(Hi. ",
            "end. (",
            "end. \"",
            "Hello.\t",
            "it's. ",
        )

    private val modes =
        listOf(
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            InputType.TYPE_TEXT_FLAG_CAP_WORDS,
            InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS,
            InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            CAPS_FLAGS,
            0,
        )

    @Test
    fun `the port answers as the platform does`() {
        for (text in texts) {
            for (mode in modes) {
                assertEquals(
                    "[$text] mode $mode",
                    TextUtils.getCapsMode(text, text.length, mode),
                    capsModeAt(text, mode),
                )
            }
        }
    }

    @Test
    fun `the cases that were wrong are now lower case`() {
        // The two halves of the caps complaint, in the platform's words.
        val sentences = InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        listOf("google.com", "Hello.", "e.g. ", "Wait... ", "3.5 ").forEach {
            assertEquals("[$it]", 0, capsModeAt(it, sentences))
        }
        listOf("", "Hello. ", "Mr. ", "Hello\n").forEach {
            assertEquals("[$it]", true, capsModeAt(it, sentences) != 0)
        }
    }

    @Test
    fun `only a text field's own caps bits count`() {
        val text = InputType.TYPE_CLASS_TEXT
        assertEquals(0, capsFlagsFor(text))
        assertEquals(0, capsFlagsFor(text or InputType.TYPE_TEXT_VARIATION_URI))
        assertEquals(
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
            capsFlagsFor(text or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES),
        )
        assertEquals(
            InputType.TYPE_TEXT_FLAG_CAP_WORDS,
            capsFlagsFor(
                text or InputType.TYPE_TEXT_VARIATION_PERSON_NAME or
                    InputType.TYPE_TEXT_FLAG_CAP_WORDS,
            ),
        )
        // SIGNED and DECIMAL share bits with CAP_CHARACTERS and CAP_WORDS.
        assertEquals(
            0,
            capsFlagsFor(
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL,
            ),
        )
        assertEquals(0, capsFlagsFor(InputType.TYPE_CLASS_PHONE))
    }
}
