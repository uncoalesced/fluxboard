// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

/**
 * Strategy for rich-text messaging editors (WhatsApp, Discord, Telegram, Signal, Slack, etc.).
 *
 * Keeps default `setComposingText` enabled while enforcing strict `beginBatchEdit` ->
 * `finishComposingText` -> edit -> `endBatchEdit` ordering so markdown and mention spans
 * do not strip trailing spaces or jump the caret.
 */
class ChatEditorStrategy :
    BaseComposingStrategy(
        ComposingStrategyConfig(
            allowComposingRegion = false,
            alwaysFinishComposingOnReplace = true,
            finishComposingInBatch = true,
            alignSelectionBeforeInsert = false,
            alignSelectionBeforeReplace = false,
            alignSelectionBeforeApi34Replace = true,
        ),
    ) {
    override val quirkClass: EditorQuirkClass = EditorQuirkClass.CHAT_RICH_TEXT
}
