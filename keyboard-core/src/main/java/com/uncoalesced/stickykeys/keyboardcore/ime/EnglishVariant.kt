// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.os.LocaleList
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Supported regional English variants.
 *
 * Resolved automatically from the device's locale list (`en-*`) or forced by the user's manual
 * override in Keyboard settings. Each constant precomputes its cached currency symbol and decimal
 * separator so Compose and the IME hot path never allocate `Currency` or `DecimalFormatSymbols`
 * per frame.
 */
enum class EnglishVariant(
    val tag: String,
    val displayName: String,
    val locale: Locale,
    val dictAsset: String,
    val usesDayMonthOrder: Boolean,
) {
    US("en-US", "English (US)", Locale.US, "base_dict.bin", usesDayMonthOrder = false),
    GB(
        "en-GB",
        "English (UK)",
        Locale.UK,
        "base_dict_en_GB.bin",
        usesDayMonthOrder = true,
    ),
    IN(
        "en-IN",
        "English (India)",
        Locale.forLanguageTag("en-IN"),
        "base_dict_en_GB.bin",
        usesDayMonthOrder = true,
    ),
    AU(
        "en-AU",
        "English (Australia)",
        Locale.forLanguageTag("en-AU"),
        "base_dict_en_AU.bin",
        usesDayMonthOrder = true,
    ),
    CA(
        "en-CA",
        "English (Canada)",
        Locale.CANADA,
        "base_dict_en_CA.bin",
        usesDayMonthOrder = true,
    ),
    NZ(
        "en-NZ",
        "English (New Zealand)",
        Locale.forLanguageTag("en-NZ"),
        "base_dict_en_GB.bin",
        usesDayMonthOrder = true,
    ),
    IE(
        "en-IE",
        "English (Ireland)",
        Locale.forLanguageTag("en-IE"),
        "base_dict_en_GB.bin",
        usesDayMonthOrder = true,
    ),
    ZA(
        "en-ZA",
        "English (South Africa)",
        Locale.forLanguageTag("en-ZA"),
        "base_dict_en_GB.bin",
        usesDayMonthOrder = true,
    ),
    SG(
        "en-SG",
        "English (Singapore)",
        Locale.forLanguageTag("en-SG"),
        "base_dict_en_GB.bin",
        usesDayMonthOrder = true,
    ),
    PH(
        "en-PH",
        "English (Philippines)",
        Locale.forLanguageTag("en-PH"),
        "base_dict.bin",
        usesDayMonthOrder = false,
    ),
    ;

    val currencySymbol: String = currencySymbolFor(locale)
    val decimalSeparator: Char = DecimalFormatSymbols.getInstance(locale).decimalSeparator

    companion object {
        const val OVERRIDE_AUTO = "auto"

        private val byTag: Map<String, EnglishVariant> =
            entries.associateBy { it.tag.lowercase(Locale.ROOT) }

        private val byCountry: Map<String, EnglishVariant> =
            entries.associateBy { it.locale.country.uppercase(Locale.ROOT) }

        fun fromTag(tag: String?): EnglishVariant? {
            if (tag.isNullOrBlank() || tag.equals(OVERRIDE_AUTO, ignoreCase = true)) return null
            return byTag[tag.trim().replace('_', '-').lowercase(Locale.ROOT)]
        }

        fun resolve(
            locales: List<Locale>,
            overrideTag: String? = OVERRIDE_AUTO,
        ): EnglishVariant = resolveFirstEnglish(locales.size, locales::get, overrideTag)

        fun resolve(
            locales: LocaleList,
            overrideTag: String? = OVERRIDE_AUTO,
        ): EnglishVariant = resolveFirstEnglish(locales.size(), locales::get, overrideTag)

        private inline fun resolveFirstEnglish(
            count: Int,
            at: (Int) -> Locale,
            overrideTag: String?,
        ): EnglishVariant {
            fromTag(overrideTag)?.let { return it }
            for (i in 0 until count) {
                val loc = at(i)
                if (loc.language.equals("en", ignoreCase = true)) {
                    val country = loc.country.uppercase(Locale.ROOT)
                    return byCountry[country] ?: US
                }
            }
            return US
        }
    }
}
