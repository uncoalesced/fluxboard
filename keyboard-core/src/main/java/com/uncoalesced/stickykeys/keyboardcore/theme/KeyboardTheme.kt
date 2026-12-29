// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.json.JSONArray
import org.json.JSONObject

@Immutable
data class BackgroundGradient(
    val colors: List<Color> = emptyList(),
    val angleDegrees: Float = 135f,
)

@Immutable
data class KeyRoleColors(
    val shiftBg: Color? = null,
    val shiftFg: Color? = null,
    val backspaceBg: Color? = null,
    val backspaceFg: Color? = null,
    val enterBg: Color? = null,
    val enterFg: Color? = null,
    val spacebarBg: Color? = null,
    val spacebarFg: Color? = null,
    val spacebarGradientEnd: Color? = null,
    val modifierBg: Color? = null,
    val modifierFg: Color? = null,
    val toolbarSurface: Color? = null,
    val toolbarFg: Color? = null,
    val toolbarAccent: Color? = null,
) {
    fun toJson(): JSONObject =
        JSONObject().apply {
            shiftBg?.let { put("shiftBg", hexOf(it)) }
            shiftFg?.let { put("shiftFg", hexOf(it)) }
            backspaceBg?.let { put("backspaceBg", hexOf(it)) }
            backspaceFg?.let { put("backspaceFg", hexOf(it)) }
            enterBg?.let { put("enterBg", hexOf(it)) }
            enterFg?.let { put("enterFg", hexOf(it)) }
            spacebarBg?.let { put("spacebarBg", hexOf(it)) }
            spacebarFg?.let { put("spacebarFg", hexOf(it)) }
            spacebarGradientEnd?.let { put("spacebarGradientEnd", hexOf(it)) }
            modifierBg?.let { put("modifierBg", hexOf(it)) }
            modifierFg?.let { put("modifierFg", hexOf(it)) }
            toolbarSurface?.let { put("toolbarSurface", hexOf(it)) }
            toolbarFg?.let { put("toolbarFg", hexOf(it)) }
            toolbarAccent?.let { put("toolbarAccent", hexOf(it)) }
        }

    companion object {
        fun fromJson(json: JSONObject?): KeyRoleColors {
            if (json == null) return KeyRoleColors()
            return KeyRoleColors(
                shiftBg = json.optHexColor("shiftBg"),
                shiftFg = json.optHexColor("shiftFg"),
                backspaceBg = json.optHexColor("backspaceBg"),
                backspaceFg = json.optHexColor("backspaceFg"),
                enterBg = json.optHexColor("enterBg"),
                enterFg = json.optHexColor("enterFg"),
                spacebarBg = json.optHexColor("spacebarBg"),
                spacebarFg = json.optHexColor("spacebarFg"),
                spacebarGradientEnd = json.optHexColor("spacebarGradientEnd"),
                modifierBg = json.optHexColor("modifierBg"),
                modifierFg = json.optHexColor("modifierFg"),
                toolbarSurface = json.optHexColor("toolbarSurface"),
                toolbarFg = json.optHexColor("toolbarFg"),
                toolbarAccent = json.optHexColor("toolbarAccent"),
            )
        }

        private fun JSONObject.optHexColor(key: String): Color? =
            optString(key).takeIf { it.isNotEmpty() }?.let {
                Color(android.graphics.Color.parseColor(it))
            }

        private fun hexOf(color: Color): String =
            String.format("#%08X", (0xFFFFFFFF and color.toArgb().toLong()))
    }
}

@Immutable
data class KeyboardTheme(
    val id: String,
    val name: String,
    val isLight: Boolean,
    val colors: StickyKeysColors,
    val typeScale: TypeScale,
    val backgroundImagePath: String? = null,
    val imageOverlayOpacity: Float = 0.4f,
    /** Per-key presentation overrides. Defaults to the shipped look. */
    val keyStyle: KeyStyle = KeyStyle.Default,
    /** Gallery grouping category (e.g., Essentials, Inspired, Neon, Retro, Pastel & Minimal). */
    val category: String = "Essentials",
    /** Optional procedural gradient stops rendered behind keys when no image is set. */
    val backgroundGradientColors: List<Color> = emptyList(),
    /** Gradient angle in degrees. */
    val backgroundGradientAngle: Float = 135f,
    /** Optional role-specific accents for enter, shift, spacebar, modifiers, and chrome. */
    val roleColors: KeyRoleColors = KeyRoleColors(),
    /** Optional preset decoration hook (omitted in JSON when null). */
    val decorationId: String? = null,
) {
    fun toJson(): JSONObject {
        val json = JSONObject()
        json.put("id", id)
        json.put("name", name)
        json.put("isLight", isLight)
        json.put("typeScale", typeScale.name)
        json.put("category", category)
        if (backgroundImagePath != null) {
            json.put("backgroundImagePath", backgroundImagePath)
        }
        json.put("imageOverlayOpacity", imageOverlayOpacity.toDouble())
        if (backgroundGradientColors.isNotEmpty()) {
            json.put(
                "backgroundGradientColors",
                JSONArray().apply {
                    backgroundGradientColors.forEach { put(colorToHex(it)) }
                },
            )
        }
        json.put("backgroundGradientAngle", backgroundGradientAngle.toDouble())
        val roleJson = roleColors.toJson()
        if (roleJson.length() > 0) {
            json.put("roleColors", roleJson)
        }
        if (!decorationId.isNullOrBlank()) {
            json.put("decorationId", decorationId)
        }

        val colorsJson = JSONObject()
        colorsJson.put("primary", colorToHex(colors.primary))
        colorsJson.put("primaryVariant", colorToHex(colors.primaryVariant))
        colorsJson.put("secondary", colorToHex(colors.secondary))
        colorsJson.put("background", colorToHex(colors.background))
        colorsJson.put("surface", colorToHex(colors.surface))
        colorsJson.put("surfaceVariant", colorToHex(colors.surfaceVariant))
        colorsJson.put("error", colorToHex(colors.error))
        colorsJson.put("onPrimary", colorToHex(colors.onPrimary))
        colorsJson.put("onSecondary", colorToHex(colors.onSecondary))
        colorsJson.put("onBackground", colorToHex(colors.onBackground))
        colorsJson.put("onSurface", colorToHex(colors.onSurface))
        colorsJson.put("onSurfaceVariant", colorToHex(colors.onSurfaceVariant))
        colorsJson.put("onError", colorToHex(colors.onError))
        colorsJson.put("accentText", colorToHex(colors.accentText))
        colorsJson.put("onAccentText", colorToHex(colors.onAccentText))
        colorsJson.put("outline", colorToHex(colors.outline))

        json.put("colors", colorsJson)
        json.put("keyStyle", keyStyle.toJson())
        return json
    }

    /**
     * The same theme with any combination that would render an unreadable keyboard removed.
     *
     * This is the last line of defence behind the blank-canvas failure. Every control in the
     * customization screen is individually legitimate -- a user may want translucent keys, or
     * key text tinted to match a background photo -- but some *combinations* of them paint
     * keys that cannot be seen, and once such a theme is saved and made active it is loaded
     * again on every launch. Force-stopping, clearing cache and rebooting all leave it in
     * place, because it lives in `filesDir` and in the active-theme preference; only
     * uninstalling clears those. That is precisely the reported symptom.
     *
     * Only the offending override is dropped, not the whole theme, so a user who made one bad
     * choice keeps every other customization they made.
     */
    fun sanitized(): KeyboardTheme {
        var safe = keyStyle
        // An invisible glyph is the one opacity that blanks a keyboard on its own. An invisible
        // fill is not: the panel behind the key still shows, the glyph is still drawn, and
        // borderless translucent keys are a look people deliberately choose.
        //
        // Repairing the glyph is therefore the whole job, and it has to be *all* that happens.
        // There used to be a second reset here, firing when fill and text were both below the
        // threshold, on the theory that a barely-there glyph over no key at all still reads as
        // broken. It tested the values captured before the repair, so a low fill the user had
        // set in an earlier, separately-accepted edit was wiped the instant a later drag took
        // the text below 12% -- two sliders snapping to 100% when only one had been touched.
        //
        // Re-deriving those values after the repair would not have salvaged it: resolveText
        // sets alpha from textOpacity, so a repaired glyph is opaque by construction and the
        // second condition could never be true again. It is removed rather than corrected. The
        // contrast check below is what still catches a glyph that is present but indistinguish-
        // able from its key.
        if (keyStyle.resolveText(colors.onSurface).alpha < MIN_VISIBLE_ALPHA) {
            safe = safe.copy(textColor = null, textOpacity = 1f)
        }
        // Glyph and key the same colour is the other way to get a blank board, and it is easy
        // to reach by accident with two colour pickers that default to the same swatch.
        //
        // Dropped one override at a time, glyph first, and re-checked in between. Resetting
        // both in one step is the same class of mistake the opacity check above was fixed for:
        // fill and text come from two separate controls, so wiping the fill because the *text*
        // clashed with it destroys a choice the user made in an earlier, separately-accepted
        // edit and has not touched since. Reported as "I tap one colour for text and it resets
        // the field above it", which is exactly what it did.
        //
        // The fill is still dropped when it has to be -- a user can pick a fill that the
        // palette's own glyph colour cannot be seen against, and one reset would not converge.
        // Both dropped, glyph and key are onSurface over surface, which the palette check
        // below guarantees is legible.
        if (clashes(safe)) {
            safe = safe.copy(textColor = null, textOpacity = 1f)
            if (clashes(safe)) {
                safe = safe.copy(fillColor = null, fillOpacity = 1f)
            }
        }

        // The palette itself can express the same mistake without any key override at all.
        val safeColors =
            if (contrastRatio(colors.onSurface, colors.surface) < MIN_KEY_CONTRAST) {
                if (isLight) lightStickyKeysColors() else darkStickyKeysColors()
            } else {
                colors
            }

        // A background image whose file has been deleted leaves the renderer drawing nothing
        // over an overlay that is still applied.
        val safeImage = backgroundImagePath?.takeIf { java.io.File(it).exists() }

        return if (safe == keyStyle && safeColors === colors && safeImage == backgroundImagePath) {
            this
        } else {
            copy(keyStyle = safe, colors = safeColors, backgroundImagePath = safeImage)
        }
    }

    /** Whether [style] paints a glyph that cannot be told apart from the key under it. */
    private fun clashes(style: KeyStyle): Boolean =
        contrastRatio(style.resolveText(colors.onSurface), style.resolveFill(colors.surface)) <
            MIN_KEY_CONTRAST

    companion object {
        /**
         * Below this a colour is transparent enough to read as absent.
         *
         * Public because the customization screen floors the text-opacity slider here. A
         * control that lets the user reach a value this function will immediately rewrite is
         * a control that fights back, which is what the "sliders bug out" report described.
         */
        const val MIN_VISIBLE_ALPHA = 0.12f

        /**
         * Minimum glyph-against-key contrast. Deliberately far below the WCAG 4.5:1 text
         * bar: this is not an accessibility gate, it is the line between "low contrast, and
         * the user's own choice" and "nothing is drawn at all".
         */
        private const val MIN_KEY_CONTRAST = 1.15f

        /** WCAG relative-luminance contrast, composited onto the theme's own background. */
        private fun contrastRatio(
            a: Color,
            b: Color,
        ): Float {
            val la = relativeLuminance(a)
            val lb = relativeLuminance(b)
            return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
        }

        private fun relativeLuminance(color: Color): Float {
            fun channel(v: Float): Float =
                if (v <= 0.03928f) {
                    v / 12.92f
                } else {
                    Math
                        .pow(((v + 0.055f) / 1.055f).toDouble(), 2.4)
                        .toFloat()
                }
            // Alpha folded in rather than ignored: a fully transparent glyph has no luminance
            // difference from anything, which is the case this exists to catch.
            val a = color.alpha
            return (
                0.2126f * channel(color.red) +
                    0.7152f * channel(color.green) +
                    0.0722f * channel(color.blue)
            ) * a
        }

        /**
         * The theme used when nothing else can be resolved.
         *
         * Built from the Kotlin colour tokens rather than read from `assets/themes`, because
         * this has to work in exactly the situation where asset or file loading has already
         * failed.
         */
        fun fallback(isLight: Boolean = false): KeyboardTheme =
            KeyboardTheme(
                id = if (isLight) FALLBACK_LIGHT_ID else FALLBACK_DARK_ID,
                name = if (isLight) "Default Light" else "Default Dark",
                isLight = isLight,
                colors = if (isLight) lightStickyKeysColors() else darkStickyKeysColors(),
                typeScale = TypeScale.MEDIUM,
            )

        const val FALLBACK_DARK_ID = "preset_default_dark"
        const val FALLBACK_LIGHT_ID = "preset_default_light"

        fun fromJson(jsonStr: String): KeyboardTheme {
            val json = JSONObject(jsonStr)
            val colorsJson = json.getJSONObject("colors")

            val isLight = json.getBoolean("isLight")

            val colors =
                StickyKeysColors(
                    primary = hexToColor(colorsJson.getString("primary")),
                    primaryVariant = hexToColor(colorsJson.getString("primaryVariant")),
                    secondary = hexToColor(colorsJson.getString("secondary")),
                    background = hexToColor(colorsJson.getString("background")),
                    surface = hexToColor(colorsJson.getString("surface")),
                    surfaceVariant = hexToColor(colorsJson.getString("surfaceVariant")),
                    error = hexToColor(colorsJson.getString("error")),
                    onPrimary = hexToColor(colorsJson.getString("onPrimary")),
                    onSecondary = hexToColor(colorsJson.getString("onSecondary")),
                    onBackground = hexToColor(colorsJson.getString("onBackground")),
                    onSurface = hexToColor(colorsJson.getString("onSurface")),
                    onSurfaceVariant = hexToColor(colorsJson.getString("onSurfaceVariant")),
                    onError = hexToColor(colorsJson.getString("onError")),
                    isLight = isLight,
                ).let { base ->
                    // Optional: absent from every theme saved before the accent was split into
                    // a fill and a text tone, and those keep their single-accent behaviour.
                    base.copy(
                        accentText = colorsJson.optColor("accentText") ?: base.accentText,
                        onAccentText = colorsJson.optColor("onAccentText") ?: base.onAccentText,
                        outline = colorsJson.optColor("outline") ?: base.outline,
                    )
                }

            val typeScaleStr = json.optString("typeScale", "MEDIUM")
            val typeScale =
                try {
                    TypeScale.valueOf(typeScaleStr)
                } catch (e: Exception) {
                    TypeScale.MEDIUM
                }

            val backgroundImagePath =
                if (json.has(
                        "backgroundImagePath",
                    )
                ) {
                    json.getString("backgroundImagePath")
                } else {
                    null
                }
            // Clamped like every KeyStyle opacity: Color.copy(alpha) throws outside 0..1, and a
            // stored theme would then crash the IME on every show.
            val imageOverlayOpacity =
                json.optDouble("imageOverlayOpacity", 0.4).toFloat().coerceIn(0f, 1f)
            val category = json.optString("category", "Essentials").ifBlank { "Essentials" }
            val gradientArray = json.optJSONArray("backgroundGradientColors")
            val gradientColors =
                if (gradientArray != null) {
                    buildList {
                        for (i in 0 until gradientArray.length()) {
                            val raw = gradientArray.optString(i)
                            if (raw.isNotEmpty()) {
                                runCatching { hexToColor(raw) }.onSuccess(::add)
                            }
                        }
                    }
                } else {
                    emptyList()
                }
            val gradientAngle =
                json
                    .optDouble("backgroundGradientAngle", 135.0)
                    .toFloat()
                    .let { if (it.isFinite()) it else 135f }

            val decorationId = json.optString("decorationId").takeIf { it.isNotBlank() }

            return KeyboardTheme(
                id = json.getString("id"),
                name = json.getString("name"),
                isLight = isLight,
                colors = colors,
                typeScale = typeScale,
                backgroundImagePath = backgroundImagePath,
                imageOverlayOpacity = imageOverlayOpacity,
                // Absent in every theme written before per-key styling existed, including
                // the shipped presets in assets/themes. Those must keep loading as the
                // untouched default rather than as a blank keyboard.
                keyStyle = KeyStyle.fromJson(json.optJSONObject("keyStyle")),
                category = category,
                backgroundGradientColors = gradientColors,
                backgroundGradientAngle = gradientAngle,
                roleColors = KeyRoleColors.fromJson(json.optJSONObject("roleColors")),
                decorationId = decorationId,
            )
        }

        private fun colorToHex(color: Color): String =
            String.format("#%08X", (0xFFFFFFFF and color.toArgb().toLong()))

        private fun hexToColor(hex: String): Color = Color(android.graphics.Color.parseColor(hex))

        private fun JSONObject.optColor(key: String): Color? =
            optString(key).takeIf { it.isNotEmpty() }?.let(::hexToColor)
    }
}
