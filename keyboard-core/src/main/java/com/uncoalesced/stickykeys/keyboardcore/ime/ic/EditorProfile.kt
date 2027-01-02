// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.uncoalesced.stickykeys.keyboardcore.ime.FieldKind
import com.uncoalesced.stickykeys.keyboardcore.ime.fieldKindFor
import com.uncoalesced.stickykeys.keyboardcore.ime.isNoSuggestionsField
import com.uncoalesced.stickykeys.keyboardcore.ime.isTerminalLike
import com.uncoalesced.stickykeys.keyboardcore.ime.isTypeNull
import com.uncoalesced.stickykeys.keyboardcore.ime.isUriOrEmailOrCode

/**
 * Behavioral quirk bucket used to select an [EditorCommitStrategy] for the active field.
 */
enum class EditorQuirkClass {
    /** Well-behaved native Android text editors using standard composing spans. */
    STANDARD,

    /** Chromium and WebView editors where composing-region replacement can duplicate text. */
    CHROMIUM_WEBVIEW,

    /** Rich-text messaging editors where strict batch/finish ordering protects trailing spaces. */
    CHAT_RICH_TEXT,

    /**
     * `TYPE_NULL`, terminals, SSH clients, code editors, URI/email fields, and credential
     * fields: literal input only, zero composing spans, zero auto-space, zero auto-correct.
     */
    TERMINAL_LITERAL,
}

/**
 * Immutable classification of an editor session derived from [EditorInfo].
 *
 * Produced on `onStartInput` / `onStartInputView` so every keystroke path reads a cached,
 * zero-IPC snapshot rather than re-inspecting host metadata per character.
 */
data class EditorProfile(
    val packageName: String?,
    val inputType: Int,
    val imeOptions: Int,
    val initialCapsMode: Int,
    val quirkClass: EditorQuirkClass,
    val fieldKind: FieldKind,
    val isTypeNull: Boolean,
    val isUriOrEmailOrCode: Boolean,
    val isNoSuggestions: Boolean = false,
    val noPersonalizedLearning: Boolean,
    val supportsComposing: Boolean,
    val supportsAutoSpace: Boolean,
    val supportsAutoCorrect: Boolean,
    val isSensitive: Boolean,
) {
    /** Whether learning, suggestions, autocorrect, glide, and clipboard capture must be off. */
    fun isPrivacyIsolated(manualPrivateMode: Boolean = false): Boolean =
        isSensitive || noPersonalizedLearning || manualPrivateMode

    /** True when the host editor explicitly permits multiple lines of text. */
    val isMultiline: Boolean
        get() =
            (inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0 ||
                (inputType and InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) != 0

    companion object {
        private val CHROMIUM_PACKAGES =
            setOf(
                "com.android.chrome",
                "com.chrome.beta",
                "com.chrome.dev",
                "com.chrome.canary",
                "org.chromium.chrome",
                "org.bromite.bromite",
                "org.cromite.cromite",
                "app.vanadium.browser",
                "com.brave.browser",
                "com.brave.browser_beta",
                "com.brave.browser_nightly",
                "com.microsoft.emmx",
                "com.opera.browser",
                "com.opera.mini.native",
                "com.vivaldi.browser",
                "com.kiwibrowser.browser",
                "com.duckduckgo.mobile.android",
                "com.sec.android.app.sbrowser",
                "com.sec.android.app.sbrowser.beta",
                "com.google.android.webview",
                "com.android.webview",
            )

        private val CHAT_PACKAGES =
            setOf(
                "com.whatsapp",
                "com.whatsapp.w4b",
                "com.discord",
                "org.telegram.messenger",
                "org.thunderdog.challegram",
                "org.thoughtcrime.securesms",
                "com.slack",
                "com.facebook.orca",
                "com.instagram.android",
                "com.microsoft.teams",
                "im.vector.app",
                "io.element.android.x",
                "com.mattermost.rn",
                "com.zulipmobile",
                "jp.naver.line.android",
                "com.viber.voip",
            )

        /**
         * Builds an [EditorProfile] from [editorInfo].
         *
         * A `null` [editorInfo] (seen transiently during early focus frames) defaults to
         * [EditorQuirkClass.TERMINAL_LITERAL] so no unverified editor ever receives composing
         * spans or autocorrect rewrites.
         */
        fun from(editorInfo: EditorInfo?): EditorProfile {
            if (editorInfo == null) {
                return EditorProfile(
                    packageName = null,
                    inputType = 0,
                    imeOptions = 0,
                    initialCapsMode = 0,
                    quirkClass = EditorQuirkClass.TERMINAL_LITERAL,
                    fieldKind = FieldKind.NORMAL,
                    isTypeNull = true,
                    isUriOrEmailOrCode = false,
                    isNoSuggestions = false,
                    noPersonalizedLearning = false,
                    supportsComposing = false,
                    supportsAutoSpace = false,
                    supportsAutoCorrect = false,
                    isSensitive = false,
                )
            }

            val pkg = editorInfo.packageName
            val inputType = editorInfo.inputType
            val imeOptions = editorInfo.imeOptions
            val fieldKind = fieldKindFor(inputType)
            val typeNull = isTypeNull(inputType)
            val uriEmailCode = isUriOrEmailOrCode(inputType)
            val noSuggestions = isNoSuggestionsField(inputType)
            val noLearning = (imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
            val sensitive = fieldKind.isSensitive
            val quirkClass =
                classifyQuirkClass(
                    packageName = pkg,
                    inputType = inputType,
                    isSensitive = sensitive,
                    isTypeNull = typeNull,
                    isUriOrEmailOrCode = uriEmailCode,
                )
            val allowComposing = quirkClass != EditorQuirkClass.TERMINAL_LITERAL

            return EditorProfile(
                packageName = pkg,
                inputType = inputType,
                imeOptions = imeOptions,
                initialCapsMode = editorInfo.initialCapsMode,
                quirkClass = quirkClass,
                fieldKind = fieldKind,
                isTypeNull = typeNull,
                isUriOrEmailOrCode = uriEmailCode,
                isNoSuggestions = noSuggestions,
                noPersonalizedLearning = noLearning,
                supportsComposing = allowComposing,
                supportsAutoSpace = allowComposing && !sensitive,
                supportsAutoCorrect =
                    allowComposing && !sensitive && !uriEmailCode && !noSuggestions,
                isSensitive = sensitive,
            )
        }

        internal fun classifyQuirkClass(
            packageName: String?,
            inputType: Int,
            isSensitive: Boolean,
            isTypeNull: Boolean,
            isUriOrEmailOrCode: Boolean,
        ): EditorQuirkClass =
            when {
                isSensitive -> EditorQuirkClass.TERMINAL_LITERAL
                isTypeNull -> EditorQuirkClass.TERMINAL_LITERAL
                isUriOrEmailOrCode -> EditorQuirkClass.TERMINAL_LITERAL
                isTerminalLike(packageName, inputType) -> EditorQuirkClass.TERMINAL_LITERAL
                isChromiumOrWebView(packageName) -> EditorQuirkClass.CHROMIUM_WEBVIEW
                isChatRichText(packageName) -> EditorQuirkClass.CHAT_RICH_TEXT
                else -> EditorQuirkClass.STANDARD
            }

        internal fun isChromiumOrWebView(packageName: String?): Boolean {
            if (packageName.isNullOrBlank()) return false
            val lower = packageName.lowercase()
            if (lower in CHROMIUM_PACKAGES) return true
            val segments = lower.split('.')
            return "webview" in segments || "chromium" in segments || "chrome" in segments
        }

        internal fun isChatRichText(packageName: String?): Boolean {
            if (packageName.isNullOrBlank()) return false
            if (packageName in CHAT_PACKAGES) return true
            return packageName.lowercase() in CHAT_PACKAGES
        }
    }
}
