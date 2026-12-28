// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.ime.ic

import android.os.Bundle
import android.os.Handler
import android.view.KeyEvent
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.TextAttribute

/**
 * Recording fake [InputConnection] used to verify call ordering, API 33/34 dispatch,
 * `try/finally` batch-edit balance, and error recovery without mocking platform internals.
 */
internal open class RecordingInputConnection(
    initialText: String = "",
    initialSelStart: Int = initialText.length,
    initialSelEnd: Int = initialSelStart,
) : InputConnection {
    val calls = mutableListOf<String>()
    val sentKeyEvents = mutableListOf<KeyEvent>()
    val corrections = mutableListOf<CorrectionInfo>()
    val buffer = StringBuilder(initialText)

    var selStart: Int = initialSelStart
    var selEnd: Int = initialSelEnd
    var composingStart: Int = -1
    var composingEnd: Int = -1

    var batchDepth: Int = 0
        private set
    var beginBatchCount: Int = 0
        private set
    var endBatchCount: Int = 0
        private set

    var allowComposingRegion: Boolean = true
    var commitTextReturn: Boolean = true
    var sendKeyEventReturn: Boolean = true
    var performEditorActionReturn: Boolean = true
    var setComposingTextThrowsOnce: RuntimeException? = null
    var commitTextThrows: RuntimeException? = null
    var replaceTextThrows: RuntimeException? = null
    var textAttributeSawNonNull: Boolean = false
        private set

    val text: String get() = buffer.toString()

    override fun beginBatchEdit(): Boolean {
        calls.add("beginBatchEdit")
        batchDepth++
        beginBatchCount++
        return true
    }

    override fun endBatchEdit(): Boolean {
        calls.add("endBatchEdit")
        batchDepth--
        endBatchCount++
        return true
    }

    override fun setComposingText(
        text: CharSequence,
        newCursorPosition: Int,
    ): Boolean {
        calls.add("setComposingText('$text',$newCursorPosition)")
        val err = setComposingTextThrowsOnce
        if (err != null) {
            setComposingTextThrowsOnce = null
            throw err
        }
        applyComposing(text, newCursorPosition)
        return true
    }

    override fun setComposingText(
        text: CharSequence,
        newCursorPosition: Int,
        textAttribute: TextAttribute?,
    ): Boolean {
        textAttributeSawNonNull = textAttribute != null
        calls.add("setComposingText3('$text',$newCursorPosition,${textAttribute != null})")
        val err = setComposingTextThrowsOnce
        if (err != null) {
            setComposingTextThrowsOnce = null
            throw err
        }
        applyComposing(text, newCursorPosition)
        return true
    }

    override fun setComposingRegion(
        start: Int,
        end: Int,
    ): Boolean {
        calls.add("setComposingRegion($start,$end)")
        if (!allowComposingRegion) return false
        composingStart = start.coerceIn(0, buffer.length)
        composingEnd = end.coerceIn(composingStart, buffer.length)
        return true
    }

    override fun finishComposingText(): Boolean {
        calls.add("finishComposingText")
        composingStart = -1
        composingEnd = -1
        return true
    }

    override fun commitText(
        text: CharSequence,
        newCursorPosition: Int,
    ): Boolean {
        calls.add("commitText('$text',$newCursorPosition)")
        commitTextThrows?.let { throw it }
        if (composingStart >= 0 && composingEnd >= composingStart) {
            val s = composingStart.coerceIn(0, buffer.length)
            val e = composingEnd.coerceIn(s, buffer.length)
            buffer.replace(s, e, text.toString())
            val caret = (s + text.length).coerceIn(0, buffer.length)
            selStart = caret
            selEnd = caret
            composingStart = -1
            composingEnd = -1
        } else {
            val s = minOf(selStart, selEnd).coerceIn(0, buffer.length)
            val e = maxOf(selStart, selEnd).coerceIn(s, buffer.length)
            buffer.replace(s, e, text.toString())
            val caret = (s + text.length).coerceIn(0, buffer.length)
            selStart = caret
            selEnd = caret
        }
        return commitTextReturn
    }

    override fun replaceText(
        start: Int,
        end: Int,
        text: CharSequence,
        newCursorPosition: Int,
        textAttribute: TextAttribute?,
    ): Boolean {
        calls.add("replaceText($start,$end,'$text',$newCursorPosition)")
        replaceTextThrows?.let { throw it }
        val s = start.coerceIn(0, buffer.length)
        val e = end.coerceIn(s, buffer.length)
        buffer.replace(s, e, text.toString())
        val caret = (s + text.length).coerceIn(0, buffer.length)
        selStart = caret
        selEnd = caret
        composingStart = -1
        composingEnd = -1
        return true
    }

    override fun commitCorrection(correctionInfo: CorrectionInfo): Boolean {
        val offset = correctionInfo.offset
        val oldText = correctionInfo.oldText
        val newText = correctionInfo.newText
        calls.add("commitCorrection($offset,'$oldText','$newText')")
        corrections.add(correctionInfo)
        return true
    }

    override fun deleteSurroundingText(
        beforeLength: Int,
        afterLength: Int,
    ): Boolean {
        calls.add("deleteSurroundingText($beforeLength,$afterLength)")
        val s = minOf(selStart, selEnd).coerceIn(0, buffer.length)
        val e = maxOf(selStart, selEnd).coerceIn(s, buffer.length)
        val delStart = (s - beforeLength.coerceAtLeast(0)).coerceAtLeast(0)
        val delEnd = (e + afterLength.coerceAtLeast(0)).coerceAtMost(buffer.length)
        buffer.delete(delStart, s)
        val shift = s - delStart
        if (delEnd - shift > e - shift) {
            buffer.delete(e - shift, (delEnd - shift).coerceAtMost(buffer.length))
        }
        selStart = delStart
        selEnd = (e - shift).coerceAtMost(buffer.length)
        return true
    }

    override fun deleteSurroundingTextInCodePoints(
        beforeLength: Int,
        afterLength: Int,
    ): Boolean = deleteSurroundingText(beforeLength, afterLength)

    override fun setSelection(
        start: Int,
        end: Int,
    ): Boolean {
        calls.add("setSelection($start,$end)")
        selStart = start.coerceIn(0, buffer.length)
        selEnd = end.coerceIn(0, buffer.length)
        return true
    }

    override fun getTextBeforeCursor(
        n: Int,
        flags: Int,
    ): CharSequence {
        val s = minOf(selStart, selEnd).coerceIn(0, buffer.length)
        val start = (s - n.coerceAtLeast(0)).coerceAtLeast(0)
        return buffer.substring(start, s)
    }

    override fun getTextAfterCursor(
        n: Int,
        flags: Int,
    ): CharSequence {
        val e = maxOf(selStart, selEnd).coerceIn(0, buffer.length)
        val end = (e + n.coerceAtLeast(0)).coerceAtMost(buffer.length)
        return buffer.substring(e, end)
    }

    override fun getSelectedText(flags: Int): CharSequence? {
        if (selStart == selEnd) return null
        val s = minOf(selStart, selEnd).coerceIn(0, buffer.length)
        val e = maxOf(selStart, selEnd).coerceIn(s, buffer.length)
        return buffer.substring(s, e)
    }

    override fun getCursorCapsMode(reqModes: Int): Int = 0

    override fun getExtractedText(
        request: ExtractedTextRequest?,
        flags: Int,
    ): ExtractedText =
        ExtractedText().apply {
            startOffset = 0
            text = buffer.toString()
            selectionStart = selStart
            selectionEnd = selEnd
        }

    override fun commitCompletion(text: CompletionInfo?): Boolean = false

    override fun performEditorAction(editorAction: Int): Boolean {
        calls.add("performEditorAction($editorAction)")
        return performEditorActionReturn
    }

    override fun performContextMenuAction(id: Int): Boolean {
        calls.add("performContextMenuAction($id)")
        return true
    }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        calls.add("sendKeyEvent(${event.action},${event.keyCode})")
        sentKeyEvents.add(event)
        return sendKeyEventReturn
    }

    override fun clearMetaKeyStates(states: Int): Boolean = true

    override fun reportFullscreenMode(enabled: Boolean): Boolean = false

    override fun performPrivateCommand(
        action: String?,
        data: Bundle?,
    ): Boolean = false

    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean = false

    override fun getHandler(): Handler? = null

    override fun closeConnection() = Unit

    override fun commitContent(
        inputContentInfo: InputContentInfo,
        flags: Int,
        opts: Bundle?,
    ): Boolean = false

    private fun applyComposing(
        text: CharSequence,
        newCursorPosition: Int,
    ) {
        val spanStart =
            if (composingStart >= 0 && composingEnd >= composingStart) {
                composingStart.coerceIn(0, buffer.length)
            } else {
                minOf(selStart, selEnd).coerceIn(0, buffer.length)
            }
        val spanEnd =
            if (composingStart >= 0 && composingEnd >= composingStart) {
                composingEnd.coerceIn(spanStart, buffer.length)
            } else {
                maxOf(selStart, selEnd).coerceIn(spanStart, buffer.length)
            }
        buffer.replace(spanStart, spanEnd, text.toString())
        composingStart = spanStart
        composingEnd = spanStart + text.length
        val caret = if (newCursorPosition > 0) composingEnd else spanStart
        selStart = caret
        selEnd = caret
    }
}
