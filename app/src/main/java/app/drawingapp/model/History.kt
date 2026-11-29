package app.drawingapp.model

/**
 * Undo/redo for immutable snapshots. Because snapshots share their unchanged
 * parts (strokes, layers), keeping many of them is cheap.
 */
class History<T>(private val maxSteps: Int = 500) {
    private val undoStack = ArrayDeque<T>()
    private val redoStack = ArrayDeque<T>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Call with the state *before* a change. Clears anything that could be redone. */
    fun record(previous: T) {
        undoStack.addLast(previous)
        if (undoStack.size > maxSteps) undoStack.removeFirst()
        redoStack.clear()
    }

    /** Returns the state to go back to, or null if there is nothing to undo. */
    fun undo(current: T): T? {
        val previous = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        return previous
    }

    /** Returns the state to go forward to, or null if there is nothing to redo. */
    fun redo(current: T): T? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        return next
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
