// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

/**
 * Default composing strategy for standard native Android text editors.
 *
 * Uses API 33+ `TextAttribute` composing with single-shot `RuntimeException` recovery,
 * API 34+ `replaceText` fast path for range replacements, legacy `setComposingRegion` /
 * `deleteSurroundingText` fallback, post-replacement `commitCorrection`, and strictly
 * `try/finally`-balanced batch edits.
 */
class StandardComposingStrategy :
    BaseComposingStrategy(
        ComposingStrategyConfig(
            allowComposingRegion = true,
            alwaysFinishComposingOnReplace = true,
            finishComposingInBatch = false,
            alignSelectionBeforeInsert = true,
            alignSelectionBeforeReplace = true,
            alignSelectionBeforeApi34Replace = true,
        ),
    ) {
    override val quirkClass: EditorQuirkClass = EditorQuirkClass.STANDARD
}
