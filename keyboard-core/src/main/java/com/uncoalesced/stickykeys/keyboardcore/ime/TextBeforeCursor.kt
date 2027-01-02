// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.text.InputType

// Pure reads of the text before the caret: word boundaries, sentence starts, double-space
// handling. Kept out of TypingViewModel so each can be tested without a keyboard.

/**
 * The word the caret is sitting at the end of, given the text before it.
 *
 * Pure, and separate from the ViewModel, because it is the length used to size a destructive
 * edit: the suggestion strip replaces exactly this many characters of the user's text. An
 * off-by-one here does not show up as a wrong suggestion, it shows up as a letter of the
 * previous word being eaten, so it is worth being able to assert without a keyboard.
 *
 * Letters and interior apostrophes only, matching what the keyboard's own tracker accumulates
 * (`onKeyPressed` is called for letters and nothing else). Apostrophes count because "don't"
 * and "it's" are common enough that treating them as two words would make a suggestion tap
 * replace just the "t".
 */
internal fun wordUnderCaret(textBeforeCursor: String): String =
    textBeforeCursor
        .takeLastWhile { it.isLetter() || it == '\'' }
        // A leading apostrophe is a quotation mark, not part of the word. Keeping it would
        // add one to the replacement length and swallow the quote the user typed.
        .dropWhile { it == '\'' }

/**
 * Pure trailing digit run under the caret (e.g. `"100"` in `"score 100"`), used strictly for
 * inline emoji suggestions like `"100"` -> U+1F4AF. Kept separate from [wordUnderCaret] so
 * pure numbers never enter autocorrect or personal dictionary learning.
 */
internal fun numericTokenUnderCaret(textBeforeCursor: String): String =
    textBeforeCursor.takeLastWhile { it.isDigit() }

/**
 * Character length before the caret that tapping an inline emoji suggestion should replace.
 * Prefers a letter word when present, otherwise a trailing digit token such as `"100"`.
 */
internal fun emojiSuggestionSpan(textBeforeCursor: String): Int {
    val wordLen = wordUnderCaret(textBeforeCursor).length
    if (wordLen > 0) return wordLen
    return numericTokenUnderCaret(textBeforeCursor).length
}

/**
 * Whether the word at the end of [textBeforeCursor] opens a clause: it is the first thing in
 * the field, or the last thing before it (spaces aside) is a comma, a colon or semicolon, a
 * sentence end, an opening bracket or a line break.
 *
 * Used to tell "ill" the contraction from "ill" the adjective. "Okay, ill call" and
 * "(ill be late)" open a clause, where the adjective cannot stand; "I am ill" does not.
 */
internal fun startsClause(textBeforeCursor: String): Boolean {
    val word = wordUnderCaret(textBeforeCursor)
    val before = textBeforeCursor.dropLast(word.length).trimEnd(' ', '\t')
    return before.isEmpty() || before.last() in CLAUSE_OPENERS
}

private const val CLAUSE_OPENERS = ",;:.!?(\n"

/**
 * How many characters a word-wise backspace should remove, given the text before the caret.
 *
 * Trailing whitespace first, then the run of non-whitespace before it -- so a caret just after
 * "hello world " takes back "world " whole, and one sitting mid-word takes back the part that
 * has been typed. That is what ctrl-backspace does in every editor, and matching it is the
 * point: the gesture is new, what counts as a word should not be.
 *
 * Sized from text read at the moment of the edit rather than from `currentWord`. That mirror is
 * built by appending on each key press and is correct only while this keyboard is the sole
 * editor -- a caret tap, a paste or a host-side edit leaves it describing text that is gone, and
 * a destructive edit trusting it would delete the wrong span.
 *
 * Whitespace rather than letters decides the boundary, unlike [wordUnderCaret]. A backspace
 * swipe over "don't" or "e-mail" should take the whole thing, and over ", and" should take the
 * punctuation with it, because that is what the finger passed over.
 *
 * Pure, so the boundary walk is assertable without an InputConnection.
 */
internal fun wordDeleteLength(textBeforeCursor: String): Int {
    val trailingSpace = textBeforeCursor.takeLastWhile { it.isWhitespace() }.length
    val word =
        textBeforeCursor
            .dropLast(trailingSpace)
            .takeLastWhile { !it.isWhitespace() }
            .length
    return trailingSpace + word
}

/**
 * The finished word before the one the caret is in, or null when there is none.
 *
 * Pure and separate for the same reason [wordUnderCaret] is, though for a gentler failure: an
 * off-by-one here mis-ranks a suggestion rather than eating a character. Null is returned
 * across a sentence boundary as well as at the start of the text, because a word on the far
 * side of a full stop is not context for this one -- see the reset in `onSentenceStarted`,
 * which this has to agree with or a caret tap would resurrect context that typing had dropped.
 */
internal fun precedingWord(textBeforeCursor: String): String? {
    val beforeCurrent = textBeforeCursor.dropLast(wordUnderCaret(textBeforeCursor).length)
    val trimmed = beforeCurrent.trimEnd { it == ' ' }
    if (trimmed.isEmpty()) return null
    // Checked before any further trimming, or the terminator would be stripped as ordinary
    // punctuation and the sentence boundary would vanish along with it.
    if (trimmed.last() in SENTENCE_ENDINGS || trimmed.last() == '\n') return null
    // A comma, a bracket or a quote ends a word without ending a sentence, so the word it
    // follows is still context. wordUnderCaret stops at the first non-letter, so without this
    // "well, th" would report no previous word at all.
    val word = wordUnderCaret(trimmed.trimEnd { !it.isLetter() && it != '\'' })
    return word.ifEmpty { null }?.lowercase()
}

/**
 * The word two positions before the caret (before [precedingWord]), or null across a sentence
 * boundary or when fewer than two completed words precede the caret.
 */
internal fun twoWordsBackOf(textBeforeCursor: String): String? {
    val beforeCurrent = textBeforeCursor.dropLast(wordUnderCaret(textBeforeCursor).length)
    val trimmedPrev = beforeCurrent.trimEnd { it == ' ' }
    if (trimmedPrev.isEmpty()) return null
    if (trimmedPrev.last() in SENTENCE_ENDINGS || trimmedPrev.last() == '\n') return null
    val withoutTrailPunct = trimmedPrev.trimEnd { !it.isLetter() && it != '\'' }
    val prevWord = wordUnderCaret(withoutTrailPunct)
    if (prevWord.isEmpty()) return null
    val beforePrev = withoutTrailPunct.dropLast(prevWord.length)
    return precedingWord(beforePrev)
}

/** Marks that close a sentence, so the next letter is capitalized. */
internal const val SENTENCE_ENDINGS = ".!?"

/**
 * The caps mode, out of [reqModes], that applies at the end of [text].
 *
 * Android's `TextUtils.getCapsMode`, ported line for line so it can run on this keyboard's own
 * copy of the recent text on every key -- a blocking read of the host per keystroke is what
 * this codebase forbids -- and in plain JVM tests, where the framework method is a stub.
 * `CapsModeOracleTest` holds it to the platform's answers. Its rules are the platform's: a
 * sentence starts after `.`, `!` or `?` *and a space*, so `google.com` and `3.5` stay lower
 * case; a period after a word that already holds one is an abbreviation (`e.g. `, `U.S. `,
 * and `Wait... `); quotes and brackets on either side are looked through.
 */
internal fun capsModeAt(
    text: CharSequence,
    reqModes: Int,
): Int {
    var mode = 0
    if (reqModes and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0) {
        mode = mode or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
    }
    val wordsOrSentences =
        InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    if (reqModes and wordsOrSentences == 0) return mode
    // Back over opening punctuation.
    var i = text.length
    while (i > 0) {
        val c = text[i - 1]
        if (c != '"' && c != '\'' && c.category != CharCategory.START_PUNCTUATION) break
        i--
    }
    // Start of a paragraph, with optional whitespace.
    var j = i
    while (j > 0 && (text[j - 1] == ' ' || text[j - 1] == '\t')) j--
    if (j == 0 || text[j - 1] == '\n') return mode or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    // Or the start of a word, for a field that wants every word.
    if (reqModes and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES == 0) {
        if (i != j) mode = mode or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        return mode
    }
    // A sentence needs a space after its terminator.
    if (i == j) return mode
    // Back over closing punctuation.
    while (j > 0) {
        val c = text[j - 1]
        if (c != '"' && c != '\'' && c.category != CharCategory.END_PUNCTUATION) break
        j--
    }
    if (j == 0) return mode
    val end = text[j - 1]
    if (end != '.' && end != '?' && end != '!') return mode
    if (end == '.') {
        // A word ending in a period that also contains one is an abbreviation.
        var k = j - 2
        while (k >= 0) {
            val c = text[k]
            if (c == '.') return mode
            if (!c.isLetter()) break
            k--
        }
    }
    return mode or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
}

/**
 * How close together two taps must be to count as one gesture.
 *
 * `ViewConfiguration.getDoubleTapTimeout()` is 300ms on every Android build and is what the
 * platform itself uses, so this matches every other double tap on the device. Named once here
 * because the caps-lock retap will want the same number, and two constants that mean "a double
 * tap" is exactly how they drift apart.
 */
internal const val DOUBLE_TAP_WINDOW_MS = 300L

/**
 * What a second space should replace, or null when it should just be a space.
 *
 * Pure, and that is the whole defence against the plausible-looking version of this feature.
 * The naive implementation watches for two taps inside a time window and inserts a period
 * without ever reading the text. It demonstrates perfectly and then produces ".. " after a
 * sentence that already ended, ". " at the start of an empty field, and a stray period after
 * a line break -- none of which show up until someone is actually writing something.
 *
 * [textBeforeCursor] is the text *including* the first space, as it stands when the second
 * space arrives. Returns the replacement for that single trailing space.
 */
internal fun doubleSpaceReplacement(textBeforeCursor: String): String? {
    // The first space must actually be there. If it is not, the two taps were not consecutive
    // in the text even if they were consecutive in time -- something else was committed in
    // between, and that something is not ours to overwrite.
    if (!textBeforeCursor.endsWith(" ")) return null

    val beforeSpace = textBeforeCursor.dropLast(1)
    if (beforeSpace.isEmpty()) return null

    val previous = beforeSpace.last()
    // Only ever after something a sentence can end on. A letter or a digit qualifies; a
    // closing bracket or quote does too, since "(like this) " is a real sentence ending.
    val endsAClause = previous.isLetterOrDigit() || previous in ")]}\"'"
    if (!endsAClause) return null

    return ". "
}

/**
 * How much text is read back when re-deriving the word under the caret.
 *
 * One constant, referenced by both the IME service and the typing view, because the two sides
 * must agree: the service uses it to resync the tracker and the view uses it to size a
 * replacement, and a mismatch would silently truncate long words on one path only. Small on
 * purpose -- this crosses a binder transaction, and only the current word is wanted.
 */
internal const val WORD_CONTEXT_CHARS = 48
