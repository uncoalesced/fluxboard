// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.layout

import androidx.compose.runtime.Immutable
import com.uncoalesced.stickykeys.keyboardcore.ime.KeyboardLayouts
import org.json.JSONArray
import org.json.JSONObject

/**
 * Represents a single key on the keyboard with its output behavior,
 * display appearance, and relative sizing within a row.
 *
 * [hint] is the small secondary token drawn in the key's corner and reached by holding it --
 * `%` on `q`, `@` on `a`. It is a key-output token rather than free text, so it renders
 * through the same [KeyGlyph] table as a primary label and an icon hint (the mic over the
 * comma key) needs no special case. Keeping it on the key rather than in a lookup beside the
 * layout is what lets a custom layout move a letter without its hint going stale.
 */
@Immutable
data class KeyDefinition(
    val id: String,
    val output: String,
    val displayLabel: String? = null,
    val weight: Float = 1.0f,
    val hint: String? = null,
    /**
     * What holding this key offers, when it is more than the [hint] alone.
     *
     * Carried on the key rather than looked up from a table keyed on [output], and that is the
     * whole point. An output-keyed table cannot tell two keys apart that happen to type the
     * same character: `"1"` is the output of a key on both the number row and row 1 of the
     * symbols page, so a digit table keyed that way silently gave the symbols page a strip it
     * was never designed to have. The currency key has the same exposure -- `$` is also digit
     * 4's shifted symbol -- and would have collided the moment it was added.
     *
     * Null means "fall back to the shared behaviour", so keys that want the punctuation
     * alternates or a plain hint-derived hold are unaffected.
     */
    val alternates: List<String>? = null,
    /**
     * Which cell of [alternates] is selected when the strip opens, and therefore what a
     * release without any drag commits. Defaults to the first.
     */
    val alternatesDefaultIndex: Int = 0,
) {
    fun toJson(): JSONObject {
        val json = JSONObject()
        json.put("id", id)
        json.put("output", output)
        if (displayLabel != null) {
            json.put("displayLabel", displayLabel)
        }
        if (hint != null) {
            json.put("hint", hint)
        }
        if (alternates != null) {
            json.put("alternates", JSONArray(alternates))
            if (alternatesDefaultIndex != 0) {
                json.put("alternatesDefaultIndex", alternatesDefaultIndex)
            }
        }
        json.put("weight", weight.toDouble())
        return json
    }

    companion object {
        fun fromJson(json: JSONObject): KeyDefinition =
            KeyDefinition(
                id = json.getString("id"),
                output = json.getString("output"),
                displayLabel =
                    if (json.has(
                            "displayLabel",
                        )
                    ) {
                        json.getString("displayLabel")
                    } else {
                        null
                    },
                weight = json.optDouble("weight", 1.0).toFloat(),
                hint = if (json.has("hint")) json.getString("hint") else null,
                alternates =
                    json.optJSONArray("alternates")?.let { array ->
                        List(array.length()) { array.getString(it) }
                    },
                alternatesDefaultIndex = json.optInt("alternatesDefaultIndex", 0),
            )
    }
}

/**
 * Outputs the keyboard reads as commands rather than as text to type.
 *
 * One list, because two would disagree. The layout editor needs it to refuse a remap that
 * would produce a key whose output is literally the word "SPACE" -- a key that looks ordinary,
 * types nothing, and gives the user no way to tell why. `keyGlyph` branches on exactly these
 * strings, and `LayoutValidator` requires a subset of them to be present.
 */
val CONTROL_OUTPUTS =
    setOf(
        "SPACE",
        "DEL",
        "ENTER",
        "SHIFT",
        "SYMBOLS",
        "SYMBOLS_SHIFT",
        "ABC",
        "NUMPAD",
        "EMOJI",
        "STICKERS",
        "CLIPBOARD",
        "MIC",
    )

/**
 * The control outputs a key may be remapped *to*.
 *
 * Destinations only. Every one of these opens a panel and can sit anywhere on any page without
 * making a class of input unreachable, which is what separates them from the rest of
 * [CONTROL_OUTPUTS] -- `SPACE`, `SHIFT`, `ABC` and the like are structural, and `LayoutValidator`
 * has rules about where they must appear. `MIC` is absent because voice input is still a stub and
 * a remap target for a feature that does nothing is the same broken promise the comma key's mic
 * hint was.
 */
val REMAPPABLE_ACTIONS = listOf("EMOJI", "STICKERS", "CLIPBOARD")

/** Where secondary corner hints are positioned on keycaps. */
@Immutable
enum class HintPlacement {
    TOP_START,
    TOP_END,
    TOP_CENTER,
    NONE,
}

/**
 * Layout-level visual geometry and chrome hints owned by each [KeyboardLayoutConfig] preset.
 * Always inherits the active FluxBoard theme's colors and palette while letting OEM presets
 * match their reference key proportions, gaps, corner radii, hints, and modifier styling.
 */
@Immutable
data class LayoutStyleProfile(
    val hintPlacement: HintPlacement = HintPlacement.TOP_START,
    val horizontalGapScale: Float = 1.0f,
    val verticalGapScale: Float = 1.0f,
    val cornerRadiusOverrideDp: Float? = null,
    val enterCornerRadiusDp: Float? = null,
    val borderlessSideModifiers: Boolean = false,
    val accentEnterKey: Boolean = false,
    val bottomEdgeLip: Boolean = false,
    val showSpacebarLabel: Boolean = false,
) {
    fun toJson(): JSONObject {
        val json = JSONObject()
        json.put("hintPlacement", hintPlacement.name)
        json.put("horizontalGapScale", horizontalGapScale.toDouble())
        json.put("verticalGapScale", verticalGapScale.toDouble())
        if (cornerRadiusOverrideDp != null) {
            json.put("cornerRadiusOverrideDp", cornerRadiusOverrideDp.toDouble())
        }
        if (enterCornerRadiusDp != null) {
            json.put("enterCornerRadiusDp", enterCornerRadiusDp.toDouble())
        }
        if (borderlessSideModifiers) {
            json.put("borderlessSideModifiers", true)
        }
        if (accentEnterKey) {
            json.put("accentEnterKey", true)
        }
        if (bottomEdgeLip) {
            json.put("bottomEdgeLip", true)
        }
        if (showSpacebarLabel) {
            json.put("showSpacebarLabel", true)
        }
        return json
    }

    companion object {
        val Default = LayoutStyleProfile()

        /** Side/bottom modifier outputs rendered borderless when [borderlessSideModifiers] is on. */
        val BORDERLESS_SIDE_MODIFIERS: Set<String> =
            setOf(
                "SHIFT",
                "DEL",
                "SYMBOLS",
                "SYMBOLS_SHIFT",
                "ABC",
                "NUMPAD",
                "EMOJI",
                "STICKERS",
                "CLIPBOARD",
                "MIC",
                ",",
                ".",
            )

        fun fromJson(json: JSONObject): LayoutStyleProfile {
            val placement =
                runCatching {
                    HintPlacement.valueOf(
                        json.optString("hintPlacement", HintPlacement.TOP_START.name),
                    )
                }.getOrDefault(HintPlacement.TOP_START)
            val corner =
                if (json.has("cornerRadiusOverrideDp") && !json.isNull("cornerRadiusOverrideDp")) {
                    json.getDouble("cornerRadiusOverrideDp").toFloat()
                } else {
                    null
                }
            val enterCorner =
                if (json.has("enterCornerRadiusDp") && !json.isNull("enterCornerRadiusDp")) {
                    json.getDouble("enterCornerRadiusDp").toFloat()
                } else {
                    null
                }
            return LayoutStyleProfile(
                hintPlacement = placement,
                horizontalGapScale = json.optDouble("horizontalGapScale", 1.0).toFloat(),
                verticalGapScale = json.optDouble("verticalGapScale", 1.0).toFloat(),
                cornerRadiusOverrideDp = corner,
                enterCornerRadiusDp = enterCorner,
                borderlessSideModifiers = json.optBoolean("borderlessSideModifiers", false),
                accentEnterKey = json.optBoolean("accentEnterKey", false),
                bottomEdgeLip = json.optBoolean("bottomEdgeLip", false),
                showSpacebarLabel = json.optBoolean("showSpacebarLabel", false),
            )
        }
    }
}

/**
 * A full keyboard layout configuration: an ordered list of rows,
 * each containing an ordered list of key definitions.
 */
@Immutable
data class KeyboardLayoutConfig(
    val id: String,
    val name: String,
    val rows: List<List<KeyDefinition>>,
    /**
     * Symbols page 1. Defaults to the shipped page, so a layout saved before this field
     * existed keeps working and keeps receiving improvements to the shipped pages.
     */
    val symbolRows: List<List<KeyDefinition>> = KeyboardLayouts.symbolsPrimaryRows,
    /** Symbols page 2, reached by the `SYMBOLS_SHIFT` key. Same defaulting as [symbolRows]. */
    val symbolShiftedRows: List<List<KeyDefinition>> = KeyboardLayouts.symbolsShiftedRows,
    /** Short human-readable summary shown in the layout picker. */
    val description: String = "",
    /** Visual proportions and hint placement profile for this layout preset. */
    val styleProfile: LayoutStyleProfile = LayoutStyleProfile.Default,
) {
    fun toJson(): JSONObject {
        val json = JSONObject()
        json.put("id", id)
        json.put("name", name)
        if (description.isNotEmpty()) {
            json.put("description", description)
        }
        if (styleProfile != LayoutStyleProfile.Default) {
            json.put("styleProfile", styleProfile.toJson())
        }
        json.put("rows", rowsToJson(rows))
        // Written only when the user has actually changed them. Always writing would freeze
        // today's symbol pages into every custom layout, so a user who only reordered a couple
        // of letters would never see a shipped symbol-page fix again.
        if (symbolRows != KeyboardLayouts.symbolsPrimaryRows) {
            json.put("symbolRows", rowsToJson(symbolRows))
        }
        if (symbolShiftedRows != KeyboardLayouts.symbolsShiftedRows) {
            json.put("symbolShiftedRows", rowsToJson(symbolShiftedRows))
        }
        return json
    }

    /** Every page in this layout, so callers can validate or scan all of them uniformly. */
    fun pages(): List<List<List<KeyDefinition>>> = listOf(rows, symbolRows, symbolShiftedRows)

    companion object {
        private fun rowsToJson(rows: List<List<KeyDefinition>>): JSONArray {
            val rowsArray = JSONArray()
            for (row in rows) {
                val rowArray = JSONArray()
                for (key in row) {
                    rowArray.put(key.toJson())
                }
                rowsArray.put(rowArray)
            }
            return rowsArray
        }

        private fun rowsFromJson(rowsArray: JSONArray): List<List<KeyDefinition>> {
            val rows = mutableListOf<List<KeyDefinition>>()
            for (i in 0 until rowsArray.length()) {
                val rowArray = rowsArray.getJSONArray(i)
                val row = mutableListOf<KeyDefinition>()
                for (j in 0 until rowArray.length()) {
                    row.add(KeyDefinition.fromJson(rowArray.getJSONObject(j)))
                }
                rows.add(row)
            }
            return rows
        }

        fun fromJson(jsonStr: String): KeyboardLayoutConfig {
            val json = JSONObject(jsonStr)
            return KeyboardLayoutConfig(
                id = json.getString("id"),
                name = json.getString("name"),
                rows = rowsFromJson(json.getJSONArray("rows")),
                // Absent from every layout written before symbol pages were part of a layout
                // at all, including any a tester already has on disk. Those must load as the
                // shipped pages rather than as an empty symbols plane -- the same defaulting
                // KeyStyle.fromJson uses for themes predating per-key styling.
                symbolRows =
                    json.optJSONArray("symbolRows")?.let { rowsFromJson(it) }
                        ?: KeyboardLayouts.symbolsPrimaryRows,
                symbolShiftedRows =
                    json.optJSONArray("symbolShiftedRows")?.let { rowsFromJson(it) }
                        ?: KeyboardLayouts.symbolsShiftedRows,
                description = json.optString("description", ""),
                styleProfile =
                    json.optJSONObject("styleProfile")?.let { LayoutStyleProfile.fromJson(it) }
                        ?: LayoutStyleProfile.Default,
            )
        }
    }
}
