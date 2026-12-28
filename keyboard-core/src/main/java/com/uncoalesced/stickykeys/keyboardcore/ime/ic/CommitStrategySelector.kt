// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

import android.view.inputmethod.EditorInfo

/**
 * Maps an [EditorInfo] to its [EditorProfile] and corresponding [EditorCommitStrategy].
 */
class CommitStrategySelector(
    private val standardStrategy: EditorCommitStrategy = StandardComposingStrategy(),
    private val chromiumStrategy: EditorCommitStrategy = ChromiumWebViewStrategy(),
    private val chatStrategy: EditorCommitStrategy = ChatEditorStrategy(),
    private val terminalStrategy: EditorCommitStrategy = TerminalLiteralStrategy(),
) {
    /** Produces the immutable [EditorProfile] for [editorInfo]. */
    fun selectProfile(editorInfo: EditorInfo?): EditorProfile = EditorProfile.from(editorInfo)

    /** Returns the [EditorCommitStrategy] matching [profile]. */
    fun selectStrategy(profile: EditorProfile): EditorCommitStrategy =
        when (profile.quirkClass) {
            EditorQuirkClass.STANDARD -> standardStrategy
            EditorQuirkClass.CHROMIUM_WEBVIEW -> chromiumStrategy
            EditorQuirkClass.CHAT_RICH_TEXT -> chatStrategy
            EditorQuirkClass.TERMINAL_LITERAL -> terminalStrategy
        }

    /** Convenience method returning both the [EditorProfile] and active strategy. */
    fun select(editorInfo: EditorInfo?): Pair<EditorProfile, EditorCommitStrategy> {
        val profile = selectProfile(editorInfo)
        return profile to selectStrategy(profile)
    }
}
