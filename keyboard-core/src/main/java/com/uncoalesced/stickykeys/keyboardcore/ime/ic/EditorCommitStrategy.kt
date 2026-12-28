// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

import android.os.Build
import android.os.SystemClock
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.TextAttribute
import androidx.annotation.RequiresApi

/**
 * Structured edit request routed into the active [EditorCommitStrategy].
 *
 * Separating payload fields lets staging, finalization, replacement, and trailing-space
 * handling be unit-tested independently across all editor strategies.
 */
data class CommitPayload(
    val replacementText: CharSequence,
    val composingText: CharSequence? = null,
    val replaceStartOffset: Int = -1,
    val replaceEndOffset: Int = -1,
    val oldText: CharSequence? = null,
    val trailingSeparator: String? = null,
    val usePhantomSpace: Boolean = false,
    val finalizeComposing: Boolean = false,
    val newCursorPosition: Int = 1,
    val textAttribute: TextAttribute? = null,
    val allowComposingRegionFallback: Boolean = true,
) {
    /** Replacement text including [trailingSeparator] if not already present. */
    val effectiveText: CharSequence
        get() {
            val sep = trailingSeparator
            return if (sep.isNullOrEmpty() || replacementText.endsWith(sep)) {
                replacementText
            } else {
                replacementText.toString() + sep
            }
        }
}

/**
 * Outcome returned by an [EditorCommitStrategy] call.
 */
data class CommitResult(
    val succeeded: Boolean,
    val committedTextLength: Int = 0,
    val predictedCaret: Int? = null,
    val usedFallback: Boolean = false,
    val armedPhantomSpace: Boolean = false,
    val composingActive: Boolean = false,
    val correctionNotified: Boolean = false,
    val diagnosticEvent: String? = null,
)

/**
 * Environment values supplied to strategies so API 33/34 branches and timestamps are
 * deterministic and unit-testable without mutating static platform fields.
 */
data class StrategyRuntime(
    val sdkInt: Int = Build.VERSION.SDK_INT,
    val enableReplaceTextApi34: Boolean = true,
    val currentSelStart: Int = 0,
    val currentSelEnd: Int = 0,
    val hasActiveComposing: Boolean = false,
    val composingStart: Int = -1,
    val uptimeMillis: () -> Long = { SystemClock.uptimeMillis() },
    val onComposingFallback: (Throwable) -> Unit = {},
)

/**
 * Editor-specific implementation of composing, commit, and range-replacement operations.
 */
interface EditorCommitStrategy {
    val quirkClass: EditorQuirkClass

    fun setComposing(
        ic: InputConnection,
        text: CharSequence,
        newCursorPosition: Int,
        textAttribute: TextAttribute?,
        runtime: StrategyRuntime,
    ): CommitResult

    fun finishComposing(
        ic: InputConnection,
        runtime: StrategyRuntime,
    ): CommitResult

    fun commit(
        ic: InputConnection,
        payload: CommitPayload,
        runtime: StrategyRuntime,
    ): CommitResult

    fun replaceRange(
        ic: InputConnection,
        start: Int,
        end: Int,
        text: CharSequence,
        oldText: CharSequence?,
        newCursorPosition: Int,
        allowComposingRegion: Boolean,
        runtime: StrategyRuntime,
    ): CommitResult
}

internal data class ComposingStrategyConfig(
    val allowComposingRegion: Boolean,
    val alwaysFinishComposingOnReplace: Boolean,
    val finishComposingInBatch: Boolean,
    val alignSelectionBeforeInsert: Boolean,
    val alignSelectionBeforeReplace: Boolean,
    val alignSelectionBeforeApi34Replace: Boolean,
)

/**
 * Shared implementation for composing strategies, parameterized by [ComposingStrategyConfig].
 */
abstract class BaseComposingStrategy internal constructor(
    private val config: ComposingStrategyConfig,
) : EditorCommitStrategy {
    override fun setComposing(
        ic: InputConnection,
        text: CharSequence,
        newCursorPosition: Int,
        textAttribute: TextAttribute?,
        runtime: StrategyRuntime,
    ): CommitResult = setComposingTextSafely(ic, text, newCursorPosition, textAttribute, runtime)

    override fun finishComposing(
        ic: InputConnection,
        runtime: StrategyRuntime,
    ): CommitResult =
        if (config.finishComposingInBatch) {
            withBatchEdit(ic) {
                CommitResult(succeeded = ic.finishComposingText(), composingActive = false)
            }
        } else {
            CommitResult(succeeded = ic.finishComposingText(), composingActive = false)
        }

    override fun commit(
        ic: InputConnection,
        payload: CommitPayload,
        runtime: StrategyRuntime,
    ): CommitResult =
        withBatchEdit(ic) {
            if (payload.replaceStartOffset >= 0 &&
                payload.replaceEndOffset >= payload.replaceStartOffset
            ) {
                return@withBatchEdit replaceRangeInBatch(
                    ic = ic,
                    start = payload.replaceStartOffset,
                    end = payload.replaceEndOffset,
                    text = payload.effectiveText,
                    oldText = payload.oldText,
                    newCursorPosition = payload.newCursorPosition,
                    allowComposingRegion =
                        config.allowComposingRegion && payload.allowComposingRegionFallback,
                    usePhantomSpace = payload.usePhantomSpace,
                    runtime = runtime,
                )
            }

            if (payload.composingText != null && !payload.finalizeComposing) {
                return@withBatchEdit setComposingTextSafely(
                    ic = ic,
                    text = payload.composingText,
                    newCursorPosition = payload.newCursorPosition,
                    textAttribute = payload.textAttribute,
                    runtime = runtime,
                )
            }

            if (runtime.hasActiveComposing ||
                (payload.finalizeComposing && config.alwaysFinishComposingOnReplace)
            ) {
                ic.finishComposingText()
            }

            val text = payload.effectiveText
            val ok = ic.commitText(text, payload.newCursorPosition)
            val caretBase = minOf(runtime.currentSelStart, runtime.currentSelEnd).coerceAtLeast(0)
            CommitResult(
                succeeded = ok,
                committedTextLength = if (ok) text.length else 0,
                predictedCaret = if (ok) caretBase + text.length else null,
                armedPhantomSpace = ok && payload.usePhantomSpace,
                composingActive = false,
            )
        }

    override fun replaceRange(
        ic: InputConnection,
        start: Int,
        end: Int,
        text: CharSequence,
        oldText: CharSequence?,
        newCursorPosition: Int,
        allowComposingRegion: Boolean,
        runtime: StrategyRuntime,
    ): CommitResult =
        withBatchEdit(ic) {
            replaceRangeInBatch(
                ic = ic,
                start = start,
                end = end,
                text = text,
                oldText = oldText,
                newCursorPosition = newCursorPosition,
                allowComposingRegion = config.allowComposingRegion && allowComposingRegion,
                usePhantomSpace = false,
                runtime = runtime,
            )
        }

    private fun replaceRangeInBatch(
        ic: InputConnection,
        start: Int,
        end: Int,
        text: CharSequence,
        oldText: CharSequence?,
        newCursorPosition: Int,
        allowComposingRegion: Boolean,
        usePhantomSpace: Boolean,
        runtime: StrategyRuntime,
    ): CommitResult {
        val safeStart = start.coerceAtLeast(0)
        val safeEnd = end.coerceAtLeast(safeStart)
        val caretAligned = runtime.currentSelStart == safeEnd && runtime.currentSelEnd == safeEnd

        if (safeStart == safeEnd && text.isEmpty()) {
            return CommitResult(
                succeeded = true,
                committedTextLength = 0,
                predictedCaret = safeStart,
                composingActive = false,
            )
        }

        if (safeStart == safeEnd) {
            if (config.alwaysFinishComposingOnReplace || runtime.hasActiveComposing) {
                ic.finishComposingText()
            }
            if (config.alignSelectionBeforeInsert || !caretAligned) {
                ic.setSelection(safeEnd, safeEnd)
            }
            val ok = ic.commitText(text, newCursorPosition)
            return CommitResult(
                succeeded = ok,
                committedTextLength = if (ok) text.length else 0,
                predictedCaret = if (ok) safeEnd + text.length else null,
                armedPhantomSpace = ok && usePhantomSpace,
                composingActive = false,
                diagnosticEvent = DIAGNOSTIC_ZERO_LENGTH_INSERT,
            )
        }

        if (runtime.enableReplaceTextApi34 &&
            runtime.sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        ) {
            if (config.finishComposingInBatch && config.alwaysFinishComposingOnReplace) {
                ic.finishComposingText()
            } else if (runtime.hasActiveComposing && !config.alwaysFinishComposingOnReplace) {
                ic.finishComposingText()
            }
            if (config.alignSelectionBeforeApi34Replace && !caretAligned) {
                ic.setSelection(safeEnd, safeEnd)
            }
            val ok = replaceTextApi34(ic, safeStart, safeEnd, text, newCursorPosition)
            val notified =
                if (ok) {
                    notifyCorrectionIfChanged(ic, safeStart, oldText, text)
                } else {
                    false
                }
            return CommitResult(
                succeeded = ok,
                committedTextLength = if (ok) text.length else 0,
                predictedCaret = if (ok) safeStart + text.length else null,
                armedPhantomSpace = ok && usePhantomSpace,
                composingActive = false,
                correctionNotified = notified,
                diagnosticEvent = DIAGNOSTIC_API34_REPLACE_TEXT,
            )
        }

        if (config.alwaysFinishComposingOnReplace || runtime.hasActiveComposing) {
            ic.finishComposingText()
        }

        val ok: Boolean
        val diagnostic: String
        if (allowComposingRegion && ic.setComposingRegion(safeStart, safeEnd)) {
            ok = ic.commitText(text, newCursorPosition)
            diagnostic = DIAGNOSTIC_COMPOSING_REGION_REPLACE
        } else {
            if (config.alignSelectionBeforeReplace || !caretAligned) {
                ic.setSelection(safeEnd, safeEnd)
            }
            val deleteLen = safeEnd - safeStart
            if (deleteLen > 0) {
                ic.deleteSurroundingText(deleteLen, 0)
            }
            ok = ic.commitText(text, newCursorPosition)
            diagnostic = DIAGNOSTIC_DELETE_SURROUNDING_REPLACE
        }

        val notified =
            if (ok) {
                notifyCorrectionIfChanged(ic, safeStart, oldText, text)
            } else {
                false
            }
        return CommitResult(
            succeeded = ok,
            committedTextLength = if (ok) text.length else 0,
            predictedCaret = if (ok) safeStart + text.length else null,
            usedFallback = true,
            armedPhantomSpace = ok && usePhantomSpace,
            composingActive = false,
            correctionNotified = notified,
            diagnosticEvent = diagnostic,
        )
    }
}

/** Executes [block] inside a strictly `try/finally`-balanced batch edit on [ic]. */
internal inline fun withBatchEdit(
    ic: InputConnection,
    block: () -> CommitResult,
): CommitResult {
    ic.beginBatchEdit()
    try {
        return block()
    } finally {
        ic.endBatchEdit()
    }
}

/**
 * Calls `setComposingText` with API 33+ [TextAttribute] support and single-shot
 * `RuntimeException` recovery using a plain [String] at cursor position `0`.
 */
internal fun setComposingTextSafely(
    ic: InputConnection,
    text: CharSequence,
    newCursorPosition: Int,
    textAttribute: TextAttribute?,
    runtime: StrategyRuntime,
): CommitResult {
    val spanStart =
        if (runtime.hasActiveComposing && runtime.composingStart >= 0) {
            runtime.composingStart
        } else {
            minOf(runtime.currentSelStart, runtime.currentSelEnd).coerceAtLeast(0)
        }
    return try {
        val ok =
            if (runtime.sdkInt >= Build.VERSION_CODES.TIRAMISU && textAttribute != null) {
                setComposingTextApi33(ic, text, newCursorPosition, textAttribute)
            } else {
                ic.setComposingText(text, newCursorPosition)
            }
        val predicted = if (newCursorPosition > 0) spanStart + text.length else spanStart
        CommitResult(
            succeeded = ok,
            predictedCaret = if (ok) predicted else null,
            composingActive = ok && text.isNotEmpty(),
        )
    } catch (e: RuntimeException) {
        runtime.onComposingFallback(e)
        val ok =
            try {
                ic.setComposingText(text.toString(), 0)
            } catch (_: RuntimeException) {
                false
            }
        // Retry passes newCursorPosition = 0, so the caret lands at span start.
        CommitResult(
            succeeded = ok,
            predictedCaret = if (ok) spanStart else null,
            usedFallback = true,
            composingActive = ok && text.isNotEmpty(),
            diagnosticEvent = DIAGNOSTIC_COMPOSING_FALLBACK,
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun setComposingTextApi33(
    ic: InputConnection,
    text: CharSequence,
    newCursorPosition: Int,
    textAttribute: TextAttribute,
): Boolean = ic.setComposingText(text, newCursorPosition, textAttribute)

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
internal fun replaceTextApi34(
    ic: InputConnection,
    start: Int,
    end: Int,
    text: CharSequence,
    newCursorPosition: Int,
): Boolean = ic.replaceText(start, end, text, newCursorPosition, null)

/** Sends a notification-only [CorrectionInfo] after a replacement completes. */
internal fun notifyCorrectionIfChanged(
    ic: InputConnection,
    start: Int,
    oldText: CharSequence?,
    newText: CharSequence,
): Boolean {
    if (oldText == null || oldText == newText) return false
    return runCatching {
        ic.commitCorrection(CorrectionInfo(start, oldText, newText))
    }.getOrDefault(false)
}

internal const val DIAGNOSTIC_COMPOSING_FALLBACK = "setComposingText_runtime_fallback"
internal const val DIAGNOSTIC_API34_REPLACE_TEXT = "replaceText_api34"
internal const val DIAGNOSTIC_ZERO_LENGTH_INSERT = "zero_length_insert"
internal const val DIAGNOSTIC_COMPOSING_REGION_REPLACE = "composing_region_replace"
internal const val DIAGNOSTIC_DELETE_SURROUNDING_REPLACE = "delete_surrounding_replace"
internal const val DIAGNOSTIC_KEY_EVENT_COMMIT = "key_event_commit"
internal const val DIAGNOSTIC_KEY_EVENT_FALLBACK_COMMIT = "key_event_fallback_commit"
