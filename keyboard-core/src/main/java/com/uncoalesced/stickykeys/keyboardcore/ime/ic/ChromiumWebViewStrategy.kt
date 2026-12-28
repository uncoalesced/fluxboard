// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

/**
 * Strategy tuned for Chromium and WebView editors.
 *
 * Flushes active composition before backward replacements, avoids `setComposingRegion`
 * replacement (which can duplicate spans in Chromium), skips redundant `setSelection`
 * calls when the caret is already aligned, and guards every multi-step edit with a
 * `try/finally` batch edit.
 */
class ChromiumWebViewStrategy :
    BaseComposingStrategy(
        ComposingStrategyConfig(
            allowComposingRegion = false,
            alwaysFinishComposingOnReplace = false,
            finishComposingInBatch = false,
            alignSelectionBeforeInsert = false,
            alignSelectionBeforeReplace = false,
            alignSelectionBeforeApi34Replace = false,
        ),
    ) {
    override val quirkClass: EditorQuirkClass = EditorQuirkClass.CHROMIUM_WEBVIEW
}
