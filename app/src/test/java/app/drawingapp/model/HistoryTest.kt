package app.drawingapp.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {

    @Test
    fun undoAndRedoWalkBackAndForth() {
        val history = History<String>()
        var state = "a"
        history.record(state); state = "b"
        history.record(state); state = "c"

        state = history.undo(state)!!
        assertEquals("b", state)
        state = history.undo(state)!!
        assertEquals("a", state)
        assertNull(history.undo(state))

        state = history.redo(state)!!
        assertEquals("b", state)
        state = history.redo(state)!!
        assertEquals("c", state)
        assertNull(history.redo(state))
    }

    @Test
    fun newChangeClearsRedo() {
        val history = History<String>()
        history.record("a")
        val back = history.undo("b")!!
        assertTrue(history.canRedo)
        history.record(back)
        assertFalse(history.canRedo)
    }

    @Test
    fun oldestStepsAreDroppedPastTheLimit() {
        val history = History<Int>(maxSteps = 3)
        for (i in 0 until 5) history.record(i)
        var state = 5
        val seen = mutableListOf<Int>()
        while (true) {
            state = history.undo(state) ?: break
            seen += state
        }
        assertEquals(listOf(4, 3, 2), seen)
    }
}
