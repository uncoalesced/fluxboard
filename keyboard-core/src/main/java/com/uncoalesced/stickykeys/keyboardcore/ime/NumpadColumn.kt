// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.text.InputType
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme

/** Operators shown after the separators and signs on a decimal or signed number field. */
private val NUMBER_OPERATORS = listOf("/", "%", "*", "×", "÷", "(", ")", "=", "^")

/**
 * The symbols beside the number pad for a field, or null when the field is not a number,
 * phone or date field and so should not open on the pad at all.
 *
 * Read from the field's own flags so the column offers only what the field asked for: an
 * unsigned field gets no minus sign, and only a decimal field gets a separator. The separator
 * is passed in rather than read here, so the rules stay testable without a locale; the other
 * separator follows it, because many hosts accept only `.` whatever the locale says.
 *
 * A PIN field returns null: it has its own pad with no column and no way out.
 */
fun numpadColumnFor(
    inputType: Int,
    decimalSeparator: Char,
): List<String>? =
    when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER ->
            if (inputType and InputType.TYPE_MASK_VARIATION ==
                InputType.TYPE_NUMBER_VARIATION_PASSWORD
            ) {
                null
            } else {
                numberColumn(inputType, decimalSeparator)
            }
        InputType.TYPE_CLASS_PHONE ->
            listOf("+", "*", "#", "(", ")", "-", ".", ",", ";", "/", "N")
        InputType.TYPE_CLASS_DATETIME ->
            if (inputType and InputType.TYPE_MASK_VARIATION ==
                InputType.TYPE_DATETIME_VARIATION_TIME
            ) {
                listOf(":", ".", "-", "/")
            } else {
                listOf("/", "-", ".", ":", ",")
            }
        else -> null
    }

/**
 * The column for a pad opened from the `1234` key in a text field: everything a decimal,
 * signed number would get, since a text field refuses none of it.
 */
fun fullNumpadColumn(decimalSeparator: Char): List<String> =
    numberColumn(
        InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED,
        decimalSeparator,
    )

private fun numberColumn(
    inputType: Int,
    decimalSeparator: Char,
): List<String> {
    val decimal = inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0
    val signed = inputType and InputType.TYPE_NUMBER_FLAG_SIGNED != 0
    if (!decimal && !signed) return listOf("/", ":", "+", "%")
    val otherSeparator = if (decimalSeparator == ',') "." else ","
    return buildList {
        if (decimal) add(decimalSeparator.toString())
        if (signed) addAll(listOf("-", "+"))
        if (decimal) add(otherSeparator)
        addAll(NUMBER_OPERATORS)
    }
}

/**
 * The scrollable column of symbols on the left of the number pad.
 *
 * Plain tap targets, not keyboard keys: a key would bring the hold behaviour with it, and `.`
 * and `,` would open the punctuation strip, which a column of single characters has no room
 * for. Each cell is a quarter of the column's height so its rows line up with the pad's.
 */
@Composable
internal fun NumpadSymbolColumn(
    symbols: List<String>,
    onKeyPress: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = StickyKeysTheme.colors
    val shape = StickyKeysTheme.shapes.medium
    LazyColumn(modifier = modifier) {
        items(symbols) { symbol ->
            Box(
                modifier =
                    Modifier
                        .fillParentMaxHeight(0.25f)
                        .fillMaxWidth()
                        .padding(3.dp)
                        .background(palette.surfaceVariant, shape)
                        .clickable { onKeyPress(symbol) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = symbol,
                    color = palette.onSurfaceVariant,
                    style = StickyKeysTheme.typography.bodyLarge,
                )
            }
        }
    }
}
