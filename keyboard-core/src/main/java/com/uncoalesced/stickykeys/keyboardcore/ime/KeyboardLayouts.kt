// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import com.uncoalesced.stickykeys.keyboardcore.layout.KeyDefinition

/**
 * The built-in QWERTY layout, as key definitions rather than bare strings.
 *
 * Strings alone could not carry the corner hints (`%` on `q`), the per-key weights or the
 * row indents, so the letter pages are defined here in full and the legacy
 * `List<List<String>>` form survives only for the symbol pages.
 */
object KeyboardLayouts {
    /** Output token for a gap that occupies width but is not a key. */
    const val SPACER = "SPACER"

    /** Weight of Delete, Space and Enter on the number pad: wider than a digit, by design. */
    private const val NUMPAD_CONTROL_WEIGHT = 1.2f

    private fun key(
        output: String,
        hint: String? = null,
        weight: Float = 1f,
        displayLabel: String? = null,
        alternates: List<String>? = null,
        alternatesDefaultIndex: Int = 0,
        id: String? = null,
    ) = KeyDefinition(
        id = id ?: "key_${output.lowercase().replace(" ", "_")}",
        output = output,
        displayLabel = displayLabel,
        weight = weight,
        hint = hint,
        alternates = alternates,
        alternatesDefaultIndex = alternatesDefaultIndex,
    )

    // Keyed by name, not by weight: two half-width spacers derived their id from the weight
    // alone and so collided, which LayoutValidator rejects as duplicate IDs -- and which
    // would have made the layout editor select both ends of the home row at once.
    private fun spacer(
        name: String,
        weight: Float,
    ) = KeyDefinition(id = "spacer_$name", output = SPACER, weight = weight)

    /**
     * Each digit paired with the symbol shift produces from it, in row order.
     *
     * One table, used two ways: the corner hint on the unshifted key and the key itself while
     * shift is armed, which have to agree. The long-press strip deliberately does not lead
     * with the shifted symbol, since it is already one shift-tap away; see `DIGIT_ALTERNATES`
     * in `KeyAlternates`.
     */
    val digitShiftPairs: List<Pair<String, String>> =
        listOf(
            "1" to "!",
            "2" to "@",
            "3" to "#",
            "4" to "$",
            "5" to "%",
            "6" to "^",
            "7" to "&",
            "8" to "*",
            "9" to "(",
            "0" to ")",
        )

    /**
     * The optional always-visible digit row.
     *
     * Separate from the letter keys' corner hints on purpose: those carry symbols (`%`, `@`,
     * `_`), so a user who wants digits without holding anything is not served by them at all.
     * Kept as its own row so the toggle is a list concatenation rather than a second layout.
     *
     * The hint shows the shifted symbol, which is what arming shift will produce. It is
     * **not** what a hold commits: the hold strip is superscripts and fractions, and the
     * shifted symbol was removed from it because the same character is one shift-tap away and
     * the cell was pushing the strip's actual content along the row.
     *
     * The strip is attached to each key rather than looked up by output, so the digits on the
     * symbols page -- which type the same characters -- do not inherit it.
     */
    val numberRow: List<KeyDefinition> =
        digitShiftPairs.map { (digit, shifted) ->
            key(
                digit,
                hint = shifted,
                alternates = DIGIT_ALTERNATES[digit],
                // Zero for every digit but 4, whose strip is the currencies and opens on `$`
                // rather than on its first cell. See DIGIT_ALTERNATES_DEFAULT_INDEX.
                alternatesDefaultIndex = DIGIT_ALTERNATES_DEFAULT_INDEX[digit] ?: 0,
            )
        }

    /**
     * The digit row while shift is armed.
     *
     * Substituted for [numberRow] rather than transformed in place, so the shifted symbols are
     * real keys with their own ids rather than a rendering trick. One-shot shift is consumed by
     * pressing one of them exactly as it is by any other non-special key, with no extra code.
     */
    val shiftedNumberRow: List<KeyDefinition> =
        digitShiftPairs.map { (_, shifted) -> key(shifted) }

    /** The digit row to draw above the letters in [mode]. See [showsShiftedDigits]. */
    fun numberRowFor(
        mode: KeyboardMode,
        autoCapitalizeArmed: Boolean,
    ): List<KeyDefinition> =
        if (showsShiftedDigits(mode, autoCapitalizeArmed)) shiftedNumberRow else numberRow

    /**
     * Whether the digit row shows its shifted symbols.
     *
     * Only when the *user* armed shift. Auto-capitalize arms the same [KeyboardMode.LETTERS_UPPER]
     * at every sentence start, and letting that swap the row meant a sentence could not begin
     * with a number: `1` typed `!`, `3` typed `#`, on every line. Capitals are for letters.
     *
     * The two are told apart without a second flag. While auto-capitalize is armed, upper case
     * can only have come from it -- a shift tap at that moment turns shift *off*
     * ([nextShiftMode]) -- so `LETTERS_UPPER` plus [autoCapitalizeArmed] always means automatic.
     * Caps lock is always deliberate and keeps the shifted row.
     */
    fun showsShiftedDigits(
        mode: KeyboardMode,
        autoCapitalizeArmed: Boolean,
    ): Boolean =
        when (mode) {
            KeyboardMode.LETTERS_CAPS_LOCK -> true
            KeyboardMode.LETTERS_UPPER -> !autoCapitalizeArmed
            else -> false
        }

    private val topRow =
        listOf(
            key("q", "%"),
            key("w", "^"),
            key("e", "~"),
            key("r", "|"),
            key("t", "["),
            key("y", "]"),
            key("u", "<"),
            key("i", ">"),
            key("o", "{"),
            key("p", "}"),
        )

    private val homeRow =
        listOf(spacer("home_left", 0.5f)) +
            listOf(
                key("a", "@"),
                key("s", "#"),
                key("d", "&"),
                key("f", "*"),
                key("g", "-"),
                key("h", "+"),
                key("j", "="),
                key("k", "("),
                key("l", ")"),
            ) +
            listOf(spacer("home_right", 0.5f))

    private val bottomLetterRow =
        listOf(key("SHIFT", weight = 1.5f)) +
            listOf(
                key("z", "_"),
                key("x", "£"),
                key("c", "\""),
                key("v", "'"),
                key("b", ":"),
                key("n", ";"),
                key("m", "/"),
            ) +
            listOf(key("DEL", weight = 1.5f))

    /**
     * The bottom row, per the reference.
     *
     * The comma key carries the mic as its hint rather than the other way round: the mic is
     * a placeholder for a feature that does not exist yet, and putting an unimplemented stub
     * on the tap target next to the space bar would cost a real keystroke every time it was
     * hit by accident.
     */
    private val actionRow =
        listOf(
            key("SYMBOLS", weight = 1.5f),
            // `EMOJI`, not `STICKERS`, and the behaviour is unchanged by the rename: this key
            // has always opened the unified picker on Recent emoji. `STICKERS` now names the
            // door that lands on the sticker tab, so the two are separable when a user remaps
            // a key to one of them -- which is the whole point of having two tokens.
            key("EMOJI"),
            // No mic hint. It advertised voice input that this key never produced --
            // longPressFor consults PUNCTUATION_ALTERNATES before the hint, and "," is in
            // that map, so holding it has always given ". ? !" and never the mic. Removing
            // the glyph leaves the behaviour untouched and stops the key promising something
            // it does not do; the key picks up the small corner dot that marks a hold instead.
            key(","),
            key("SPACE", weight = 4f),
            key(".", hint = ",!?"),
            key("ENTER", weight = 1.5f),
        )

    /**
     * The digits-only pad for a numeric secret.
     *
     * Deliberately bare. No fraction strips, no corner hints, no letters, no symbols page --
     * on a PIN every one of those is either input the field will reject or a route to
     * something that should not be near a secret. The blank cell keeps `0` centred under `8`
     * so the pad reads like every other PIN pad rather than shifting the digits left.
     *
     * No `alternates` anywhere on it, which matters: these keys type the same characters as the
     * number row, and an output-keyed table would have given a PIN pad the fraction strips.
     */
    val pinRows: List<List<KeyDefinition>> =
        listOf(
            listOf("1", "2", "3").map { key(it) },
            listOf("4", "5", "6").map { key(it) },
            listOf("7", "8", "9").map { key(it) },
            listOf(spacer("pin_blank", 1f), key("0"), key("DEL")),
        )

    /**
     * The number pad's grid. Fixed rows like [pinRows] rather than a layout page, because the
     * layout validator's rules for a page (a shift, a symbols key) do not describe a pad.
     *
     * Digits carry no alternates and no hint, so none of them waits out a hold window before it
     * commits. `0` sits under `8` with a blank before it, as on [pinRows]: rowCells folds that
     * blank into `0`'s touch target, so a tap there types the digit beside it. `ABC` takes the
     * rest of the bottom row rather than a second blank, because a blank under Enter would be
     * folded into `0` too, and a low tap aimed at Enter in a one-time-code field would type a
     * digit. The control keys are wider than a digit, which is what draws them in the darker
     * key colour. The symbols the field accepts sit in a column beside this grid, not on it,
     * because which ones those are depends on the field.
     */
    val numpadRows: List<List<KeyDefinition>> =
        listOf(
            listOf("1", "2", "3").map { key(it) } + key("DEL", weight = NUMPAD_CONTROL_WEIGHT),
            listOf("4", "5", "6").map { key(it) } + key("SPACE", weight = NUMPAD_CONTROL_WEIGHT),
            listOf("7", "8", "9").map { key(it) } + key("ENTER", weight = NUMPAD_CONTROL_WEIGHT),
            listOf(
                spacer("numpad_blank", 1f),
                key("0"),
                key("ABC", weight = 1f + NUMPAD_CONTROL_WEIGHT),
            ),
        )

    /** Letter pages, with the digit row prepended when the user has asked for it. */
    fun letterRows(
        upper: Boolean,
        showNumberRow: Boolean,
    ): List<List<KeyDefinition>> {
        val letters =
            listOf(topRow, homeRow, bottomLetterRow).map { row ->
                row.map { keyDef ->
                    if (upper && keyDef.output.length == 1 && keyDef.output.first().isLetter()) {
                        keyDef.copy(output = keyDef.output.uppercase())
                    } else {
                        keyDef
                    }
                }
            }
        val body = letters + listOf(actionRow)
        return if (showNumberRow) listOf(numberRow) + body else body
    }

    /**
     * The action row shared by both symbol pages.
     *
     * The second key opens the number pad, where the emoji key used to be. The emoji key stays
     * on the letters page, one tap from here; the pad had no way in at all from a text field.
     */
    private val symbolActionRow =
        listOf(
            key("ABC", weight = 1.5f),
            key("NUMPAD"),
            key(","),
            key("SPACE", weight = 4f),
            key("."),
            key("ENTER", weight = 1.5f),
        )

    /**
     * Symbols page 1, from the supplied reference.
     *
     * Three things here are the reference's choices rather than carried over from what this
     * page used to hold, and each is a deliberate difference worth knowing about:
     *
     * - `/` is present, on row 3. It previously existed nowhere on either symbol page and was
     *   reachable only by holding the `m` key, which is why it read as missing entirely.
     * - the reference draws `£` in the currency slot. This ships `$` there instead, carrying
     *   the other currencies as its long-press strip (B4). The comment used to say `$` was not
     *   on this page at all, which stopped being true in the same change that added the key
     *   twelve lines below it.
     * - the emoji key is absent from this page, where the letters page keeps it. Its slot in the
     *   action row opens the number pad instead.
     *
     * No corner hints: the reference draws none on this page.
     */
    val symbolsPrimaryRows: List<List<KeyDefinition>> =
        listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { key(it) },
            listOf(
                key("@"),
                key("#"),
                // The reference draws a bare currency slot here. It carries the dollar sign and
                // reaches the others by hold, rather than committing the page to one currency:
                // the alternates and their default cell live on this key alone, so nothing
                // about it touches digit 4 on the number row, which types the same character.
                key(
                    "$",
                    alternates = CURRENCY_ALTERNATES,
                    alternatesDefaultIndex = CURRENCY_DEFAULT_INDEX,
                ),
                key("&"),
                key("_"),
                key("-"),
                key("("),
                key(")"),
                key("="),
                key("%"),
            ),
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f)) +
                listOf("\"", "*", "'", ":", "/", "!", "?", "+").map { key(it) } +
                listOf(key("DEL", weight = 1.5f)),
            symbolActionRow,
        )

    /**
     * Symbols page 2, carried over unchanged.
     *
     * No reference has ever been supplied for this page, so it is migrated to the key-definition
     * form verbatim rather than redesigned. `CLAUDE.md` records the standing instruction not to
     * invent a layout for the symbol pages; page 1 above is now covered by a reference and this
     * one still is not.
     */
    val symbolsShiftedRows: List<List<KeyDefinition>> =
        listOf(
            listOf("~", "`", "|", "•", "√", "π", "÷", "×", "{", "}")
                .map { key(it) },
            listOf("£", "¢", "€", "º", "^", "_", "=", "[", "]").map { key(it) },
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f)) +
                listOf("™", "®", "©", "¶", "\\", "<", ">").map { key(it) } +
                listOf(key("DEL", weight = 1.5f)),
            symbolActionRow,
        )

    fun symbolRowsForMode(
        mode: KeyboardMode,
        config: com.uncoalesced.stickykeys.keyboardcore.layout.KeyboardLayoutConfig,
    ): List<List<KeyDefinition>> =
        when (mode) {
            KeyboardMode.SYMBOLS_SHIFTED -> config.symbolShiftedRows
            else -> config.symbolRows
        }

    private fun currencyKey() =
        key(
            "$",
            alternates = CURRENCY_ALTERNATES,
            alternatesDefaultIndex = CURRENCY_DEFAULT_INDEX,
        )

    private val digitRowBare: List<KeyDefinition> =
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0").map { key(it) }

    // --- OEM preset: Android / Pixel (AOSP LatinIME / Gboard style) ---

    val androidPixelLetterRows: List<List<KeyDefinition>> =
        listOf(
            listOf(
                key("q", "1"),
                key("w", "2"),
                key("e", "3"),
                key("r", "4"),
                key("t", "5"),
                key("y", "6"),
                key("u", "7"),
                key("i", "8"),
                key("o", "9"),
                key("p", "0"),
            ),
            listOf(spacer("android_home_left", 0.5f)) +
                listOf(
                    key("a", "@"),
                    key("s", "#"),
                    key("d", "$"),
                    key("f", "_"),
                    key("g", "&"),
                    key("h", "-"),
                    key("j", "+"),
                    key("k", "("),
                    key("l", ")"),
                ) +
                listOf(spacer("android_home_right", 0.5f)),
            listOf(key("SHIFT", weight = 1.5f)) +
                listOf(
                    key("z", "*"),
                    key("x", "\""),
                    key("c", "'"),
                    key("v", ":"),
                    key("b", ";"),
                    key("n", "!"),
                    key("m", "?"),
                ) +
                listOf(key("DEL", weight = 1.5f)),
            listOf(
                key("SYMBOLS", weight = 1.5f, displayLabel = "?123"),
                key(",", weight = 1f),
                key("EMOJI", weight = 1f),
                key("SPACE", weight = 4f),
                key(".", hint = "?!", weight = 1f),
                key("ENTER", weight = 1.5f),
            ),
        )

    private val androidPixelSymbolActionRow: List<KeyDefinition> =
        listOf(
            key("ABC", weight = 1.5f),
            key(",", weight = 1f),
            key("NUMPAD", weight = 1f),
            key("SPACE", weight = 4f),
            key(".", weight = 1f),
            key("ENTER", weight = 1.5f),
        )

    val androidPixelSymbolRows: List<List<KeyDefinition>> =
        listOf(
            digitRowBare,
            listOf(
                key("@"),
                key("#"),
                currencyKey(),
                key("_"),
                key("&"),
                key("-"),
                key("+"),
                key("("),
                key(")"),
                key("/"),
            ),
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "=\\<")) +
                listOf("*", "\"", "'", ":", ";", "!", "?").map { key(it) } +
                listOf(key("DEL", weight = 1.5f)),
            androidPixelSymbolActionRow,
        )

    val androidPixelSymbolShiftedRows: List<List<KeyDefinition>> =
        listOf(
            listOf(
                "~",
                "`",
                "|",
                "\u2022",
                "\u221A",
                "\u03C0",
                "\u00F7",
                "\u00D7",
                "\u00A7",
                "\u0394",
            ).map { key(it) },
            listOf("\u00A3", "\u00A2", "\u20AC", "\u00A5", "^", "\u00B0", "=", "{", "}", "\\")
                .map { key(it) },
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "?123")) +
                listOf("%", "\u00A9", "\u00AE", "\u2122", "\u2713", "[", "]").map { key(it) } +
                listOf(key("DEL", weight = 1.5f)),
            androidPixelSymbolActionRow,
        )

    // --- OEM preset: Samsung (One UI style) ---

    val samsungLetterRows: List<List<KeyDefinition>> =
        listOf(
            listOf(
                key("q", "+"),
                key("w", "\u00D7"),
                key("e", "\u00F7"),
                key("r", "="),
                key("t", "/"),
                key("y", "_"),
                key("u", "<"),
                key("i", ">"),
                key("o", "["),
                key("p", "]"),
            ),
            listOf(spacer("samsung_home_left", 0.5f)) +
                listOf(
                    key("a", "!"),
                    key("s", "@"),
                    key("d", "#"),
                    key("f", "$"),
                    key("g", "%"),
                    key("h", "^"),
                    key("j", "&"),
                    key("k", "*"),
                    key("l", "("),
                ) +
                listOf(spacer("samsung_home_right", 0.5f)),
            listOf(key("SHIFT", weight = 1.5f)) +
                listOf(
                    key("z", "-"),
                    key("x", "'"),
                    key("c", "\""),
                    key("v", ":"),
                    key("b", ";"),
                    key("n", ","),
                    key("m", "?"),
                ) +
                listOf(key("DEL", weight = 1.5f)),
            listOf(
                key("SYMBOLS", weight = 1.4f, displayLabel = "!#1"),
                key(",", weight = 0.95f),
                key("SPACE", weight = 4.25f),
                key(".", weight = 0.95f),
                key("EMOJI", weight = 0.95f),
                key("ENTER", weight = 1.5f),
            ),
        )

    private val samsungSymbolActionRow: List<KeyDefinition> =
        listOf(
            key("ABC", weight = 1.4f),
            key(",", weight = 0.95f),
            key("SPACE", weight = 4.25f),
            key(".", weight = 0.95f),
            key("NUMPAD", weight = 0.95f),
            key("ENTER", weight = 1.5f),
        )

    val samsungSymbolRows: List<List<KeyDefinition>> =
        listOf(
            digitRowBare,
            listOf(
                key("!"),
                key("@"),
                key("#"),
                currencyKey(),
                key("%"),
                key("^"),
                key("&"),
                key("*"),
                key("("),
                key(")"),
            ),
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "1/2")) +
                listOf(
                    key("-"),
                    key("'"),
                    key("\""),
                    key(":"),
                    key(";"),
                    key(",", id = "key_sym_comma"),
                    key("?"),
                ) +
                listOf(key("DEL", weight = 1.5f)),
            samsungSymbolActionRow,
        )

    val samsungSymbolShiftedRows: List<List<KeyDefinition>> =
        listOf(
            digitRowBare,
            listOf("+", "\u00D7", "\u00F7", "=", "/", "_", "<", ">", "[", "]").map { key(it) },
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "2/2")) +
                listOf("`", "~", "\\", "|", "{", "}", "\u20AC").map { key(it) } +
                listOf(key("DEL", weight = 1.5f)),
            samsungSymbolActionRow,
        )

    // --- OEM preset: Redmi (MIUI / HyperOS & Mint style) ---

    val redmiLetterRows: List<List<KeyDefinition>> =
        listOf(
            listOf(
                key("q", "1"),
                key("w", "2"),
                key("e", "3"),
                key("r", "4"),
                key("t", "5"),
                key("y", "6"),
                key("u", "7"),
                key("i", "8"),
                key("o", "9"),
                key("p", "0"),
            ),
            listOf(spacer("redmi_home_left", 0.5f)) +
                listOf(
                    key("a", "@"),
                    key("s", "#"),
                    key("d", "%"),
                    key("f", "&"),
                    key("g", "-"),
                    key("h", "+"),
                    key("j", "("),
                    key("k", ")"),
                    key("l", "/"),
                ) +
                listOf(spacer("redmi_home_right", 0.5f)),
            listOf(key("SHIFT", weight = 1.35f), spacer("redmi_r3_left", 0.15f)) +
                listOf(
                    key("z", "*"),
                    key("x", "\""),
                    key("c", "'"),
                    key("v", ":"),
                    key("b", ";"),
                    key("n", "!"),
                    key("m", "?"),
                ) +
                listOf(spacer("redmi_r3_right", 0.15f), key("DEL", weight = 1.35f)),
            listOf(
                key("SYMBOLS", weight = 1.35f, displayLabel = "?123"),
                key("EMOJI", weight = 1f),
                key(",", weight = 0.9f),
                key("SPACE", weight = 4.35f),
                key(".", weight = 0.9f),
                key("ENTER", weight = 1.5f),
            ),
        )

    private val redmiSymbolActionRow: List<KeyDefinition> =
        listOf(
            key("ABC", weight = 1.35f),
            key("NUMPAD", weight = 1f),
            key(",", weight = 0.9f),
            key("SPACE", weight = 4.35f),
            key(".", weight = 0.9f),
            key("ENTER", weight = 1.5f),
        )

    val redmiSymbolRows: List<List<KeyDefinition>> =
        listOf(
            digitRowBare,
            listOf(
                key("-"),
                key("/"),
                key(":"),
                key(";"),
                key("("),
                key(")"),
                currencyKey(),
                key("&"),
                key("@"),
                key("\""),
            ),
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "=\\<")) +
                listOf(
                    key(".", id = "key_sym_period"),
                    key(",", id = "key_sym_comma"),
                    key("?"),
                    key("!"),
                    key("'"),
                    key("#"),
                    key("%"),
                ) +
                listOf(key("DEL", weight = 1.5f)),
            redmiSymbolActionRow,
        )

    val redmiSymbolShiftedRows: List<List<KeyDefinition>> =
        listOf(
            listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "=").map { key(it) },
            listOf("_", "\\", "|", "~", "<", ">", "\u20AC", "\u00A3", "\u00A5", "\u20B9")
                .map { key(it) },
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "?123")) +
                listOf("`", "\u00F7", "\u00D7", "\u00A9", "\u00AE", "\u2122", "\u00B0")
                    .map { key(it) } +
                listOf(key("DEL", weight = 1.5f)),
            redmiSymbolActionRow,
        )

    // --- OEM preset: Oppo (ColorOS style) ---

    val oppoLetterRows: List<List<KeyDefinition>> =
        listOf(
            listOf(
                key("q", "1"),
                key("w", "2"),
                key("e", "3"),
                key("r", "4"),
                key("t", "5"),
                key("y", "6"),
                key("u", "7"),
                key("i", "8"),
                key("o", "9"),
                key("p", "0"),
            ),
            listOf(spacer("oppo_home_left", 0.5f)) +
                listOf(
                    key("a", "~"),
                    key("s", "!"),
                    key("d", "@"),
                    key("f", "#"),
                    key("g", "%"),
                    key("h", "&"),
                    key("j", "*"),
                    key("k", "("),
                    key("l", ")"),
                ) +
                listOf(spacer("oppo_home_right", 0.5f)),
            listOf(key("SHIFT", weight = 1.5f)) +
                listOf(
                    key("z", "-"),
                    key("x", "_"),
                    key("c", "="),
                    key("v", "+"),
                    key("b", "/"),
                    key("n", ";"),
                    key("m", "?"),
                ) +
                listOf(key("DEL", weight = 1.5f)),
            listOf(
                key("SYMBOLS", weight = 1.45f, displayLabel = "?123"),
                key(",", weight = 1f),
                key("SPACE", weight = 4.3f),
                key(".", weight = 1f),
                key("EMOJI", weight = 0.95f),
                key("ENTER", weight = 1.3f),
            ),
        )

    private val oppoSymbolActionRow: List<KeyDefinition> =
        listOf(
            key("ABC", weight = 1.45f),
            key(",", weight = 1f),
            key("SPACE", weight = 4.3f),
            key(".", weight = 1f),
            key("NUMPAD", weight = 0.95f),
            key("ENTER", weight = 1.3f),
        )

    val oppoSymbolRows: List<List<KeyDefinition>> =
        listOf(
            digitRowBare,
            listOf(
                key("@"),
                key("#"),
                currencyKey(),
                key("%"),
                key("&"),
                key("-"),
                key("+"),
                key("("),
                key(")"),
                key("/"),
            ),
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "=\\<")) +
                listOf("*", "\"", "'", ":", ";", "!", "?").map { key(it) } +
                listOf(key("DEL", weight = 1.5f)),
            oppoSymbolActionRow,
        )

    val oppoSymbolShiftedRows: List<List<KeyDefinition>> =
        listOf(
            listOf(
                "~",
                "`",
                "|",
                "\u2022",
                "\u221A",
                "\u03C0",
                "\u00F7",
                "\u00D7",
                "{",
                "}",
            ).map { key(it) },
            listOf("\u00A3", "\u00A2", "\u20AC", "\u00A5", "^", "\u00B0", "=", "[", "]", "\\")
                .map { key(it) },
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "?123")) +
                listOf("_", "<", ">", "\u00A9", "\u00AE", "\u2122", "\u00B6").map { key(it) } +
                listOf(key("DEL", weight = 1.5f)),
            oppoSymbolActionRow,
        )

    // --- OEM preset: Apple (iOS style) ---

    val appleLetterRows: List<List<KeyDefinition>> =
        listOf(
            listOf("q", "w", "e", "r", "t", "y", "u", "i", "o", "p").map { key(it) },
            listOf(spacer("apple_home_left", 0.5f)) +
                listOf("a", "s", "d", "f", "g", "h", "j", "k", "l").map { key(it) } +
                listOf(spacer("apple_home_right", 0.5f)),
            listOf(key("SHIFT", weight = 1.3f), spacer("apple_r3_left", 0.2f)) +
                listOf("z", "x", "c", "v", "b", "n", "m").map { key(it) } +
                listOf(spacer("apple_r3_right", 0.2f), key("DEL", weight = 1.3f)),
            listOf(
                key("SYMBOLS", weight = 1.5f, displayLabel = "123"),
                key("EMOJI", weight = 1.25f),
                key("SPACE", weight = 5f),
                key("ENTER", weight = 2.25f),
            ),
        )

    private val appleSymbolActionRow: List<KeyDefinition> =
        listOf(
            key("ABC", weight = 1.5f),
            key("EMOJI", weight = 1.25f),
            key("SPACE", weight = 5f),
            key("ENTER", weight = 2.25f),
        )

    val appleSymbolRows: List<List<KeyDefinition>> =
        listOf(
            digitRowBare,
            listOf(
                key("-"),
                key("/"),
                key(":"),
                key(";"),
                key("("),
                key(")"),
                currencyKey(),
                key("&"),
                key("@"),
                key("\""),
            ),
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "#+=")) +
                listOf(".", ",", "?", "!", "'").map { key(it, weight = 1.4f) } +
                listOf(key("DEL", weight = 1.5f)),
            appleSymbolActionRow,
        )

    val appleSymbolShiftedRows: List<List<KeyDefinition>> =
        listOf(
            listOf("[", "]", "{", "}", "#", "%", "^", "*", "+", "=").map { key(it) },
            listOf("_", "\\", "|", "~", "<", ">", "\u20AC", "\u00A3", "\u00A5", "\u2022")
                .map { key(it) },
            listOf(key("SYMBOLS_SHIFT", weight = 1.5f, displayLabel = "123")) +
                listOf(".", ",", "?", "!", "'").map { key(it, weight = 1.4f) } +
                listOf(key("DEL", weight = 1.5f)),
            appleSymbolActionRow,
        )
}
