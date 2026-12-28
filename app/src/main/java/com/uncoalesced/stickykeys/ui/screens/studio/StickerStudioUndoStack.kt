// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens.studio

/**
 * Pure bounded undo/redo history stack.
 *
 * When a new snapshot is pushed past [maxEntries], the oldest entry is evicted and returned
 * via [onEvict] so callers holding Android `Bitmap` instances can recycle them immediately
 * instead of leaking memory.
 */
class StickerStudioUndoStack<T>(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val onEvict: (T) -> Unit = {},
) {
    private val undoStack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoSize: Int get() = undoStack.size
    val redoSize: Int get() = redoStack.size

    /** Records [previousState] before applying a new edit and discards any stale redo branch. */
    fun pushUndo(previousState: T) {
        while (redoStack.isNotEmpty()) {
            onEvict(redoStack.removeLast())
        }
        undoStack.addLast(previousState)
        while (undoStack.size > maxEntries) {
            onEvict(undoStack.removeFirst())
        }
    }

    /** Moves [currentState] to redo and returns the most recent undo entry, or null. */
    fun undo(currentState: T): T? {
        if (undoStack.isEmpty()) return null
        val restored = undoStack.removeLast()
        redoStack.addLast(currentState)
        return restored
    }

    /** Moves [currentState] to undo and returns the most recent redo entry, or null. */
    fun redo(currentState: T): T? {
        if (redoStack.isEmpty()) return null
        val restored = redoStack.removeLast()
        undoStack.addLast(currentState)
        return restored
    }

    /** Clears both stacks and invokes [onEvict] on every held snapshot. */
    fun clear() {
        while (undoStack.isNotEmpty()) onEvict(undoStack.removeLast())
        while (redoStack.isNotEmpty()) onEvict(redoStack.removeLast())
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 12
    }
}
