// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime

import android.view.KeyEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.uncoalesced.stickykeys.keyboardcore.theme.FluxMono
import com.uncoalesced.stickykeys.keyboardcore.theme.StickyKeysTheme

const val TERMUX_PACKAGE_NAME = "com.termux"

/**
 * Pure gate for the Termux CLI extra key row.
 *
 * Active only when Developer Mode is enabled, the Termux CLI row toggle is on, and either the
 * host editor belongs to Termux (`com.termux`) or the user explicitly opted into showing the row
 * across all apps. Never shown on PIN fields or the emoji search bar.
 */
internal fun shouldShowTermuxCliRow(
    developerModeEnabled: Boolean,
    termuxCliRowEnabled: Boolean,
    termuxCliRowAllApps: Boolean,
    editorPackageName: String?,
    isEmojiSearchKeyboard: Boolean,
    fieldKind: FieldKind,
): Boolean {
    if (!developerModeEnabled || !termuxCliRowEnabled || isEmojiSearchKeyboard) return false
    if (fieldKind == FieldKind.PIN) return false
    if (termuxCliRowAllApps) return true
    return editorPackageName == TERMUX_PACKAGE_NAME
}

/**
 * Converts a single printable key into its ASCII control character when `CTRL` is armed
 * (e.g., `c` -> `0x03` SIGINT, `d` -> `0x04` EOF, `l` -> `0x0C` clear, `z` -> `0x1A` suspend).
 * Returns null for keys without a standard POSIX control mapping.
 */
internal fun ctrlControlCharFor(output: String): String? {
    if (output.length != 1) return null
    val ch = output[0]
    val code =
        when {
            ch in 'a'..'z' -> ch.code - 'a'.code + 1
            ch in 'A'..'Z' -> ch.code - 'A'.code + 1
            ch == '@' || ch == ' ' -> 0
            ch == '[' -> 27
            ch == '\\' -> 28
            ch == ']' -> 29
            ch == '^' -> 30
            ch == '_' -> 31
            else -> return null
        }
    return code.toChar().toString()
}

/**
 * Converts a single printable ASCII character into a Meta/Alt escape sequence (`ESC` + char)
 * understood by Termux, bash/zsh readline, vim, and tmux (e.g., `b`, `f`, `d`, `.`).
 */
internal fun altEscapeSequenceFor(output: String): String? {
    if (output.length != 1) return null
    val ch = output[0]
    if (ch.code !in 0x20..0x7E) return null
    return "\u001B$ch"
}

private data class CliKeySpec(
    val label: String,
    val keyCode: Int? = null,
    val text: String? = null,
    val isCtrl: Boolean = false,
    val isAlt: Boolean = false,
)

private val TERMUX_CLI_KEYS =
    listOf(
        CliKeySpec(label = "ESC", keyCode = KeyEvent.KEYCODE_ESCAPE),
        CliKeySpec(label = "TAB", keyCode = KeyEvent.KEYCODE_TAB),
        CliKeySpec(label = "CTRL", isCtrl = true),
        CliKeySpec(label = "ALT", isAlt = true),
        CliKeySpec(label = "←", keyCode = KeyEvent.KEYCODE_DPAD_LEFT),
        CliKeySpec(label = "↓", keyCode = KeyEvent.KEYCODE_DPAD_DOWN),
        CliKeySpec(label = "↑", keyCode = KeyEvent.KEYCODE_DPAD_UP),
        CliKeySpec(label = "→", keyCode = KeyEvent.KEYCODE_DPAD_RIGHT),
        CliKeySpec(label = "HOME", keyCode = KeyEvent.KEYCODE_MOVE_HOME),
        CliKeySpec(label = "END", keyCode = KeyEvent.KEYCODE_MOVE_END),
        CliKeySpec(label = "/", text = "/"),
        CliKeySpec(label = "-", text = "-"),
        CliKeySpec(label = "|", text = "|"),
        CliKeySpec(label = "~", text = "~"),
    )

@Composable
internal fun TerminalCliRow(
    ctrlArmed: Boolean,
    altArmed: Boolean,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onKeyCode: (Int) -> Unit,
    onText: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    Row(
        modifier =
            modifier
                .height(36.dp)
                .horizontalScroll(scrollState)
                .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TERMUX_CLI_KEYS.forEach { spec ->
            val armed = (spec.isCtrl && ctrlArmed) || (spec.isAlt && altArmed)
            val bg =
                if (armed) {
                    StickyKeysTheme.colors.primary
                } else {
                    StickyKeysTheme.colors.surfaceVariant
                }
            val fg =
                if (armed) {
                    StickyKeysTheme.colors.onPrimary
                } else {
                    StickyKeysTheme.colors.onSurface
                }
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = bg,
                border =
                    BorderStroke(
                        1.dp,
                        if (armed) {
                            StickyKeysTheme.colors.primary
                        } else {
                            StickyKeysTheme.colors.outline.copy(alpha = 0.4f)
                        },
                    ),
                modifier =
                    Modifier
                        .fillMaxHeight()
                        .widthIn(min = 38.dp)
                        .clickable(role = Role.Button) {
                            when {
                                spec.isCtrl -> onToggleCtrl()
                                spec.isAlt -> onToggleAlt()
                                spec.keyCode != null -> onKeyCode(spec.keyCode)
                                spec.text != null -> onText(spec.text)
                            }
                        },
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    Text(
                        text = spec.label,
                        fontFamily = FluxMono,
                        fontSize = 11.sp,
                        fontWeight = if (armed) FontWeight.Bold else FontWeight.Medium,
                        color = fg,
                    )
                }
            }
        }
    }
}
