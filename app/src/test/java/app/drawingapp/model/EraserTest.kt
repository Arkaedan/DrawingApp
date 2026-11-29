package app.drawingapp.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EraserTest {
    private val eps = 1e-3f

    /** A horizontal line from x=0 to x=100 at y=0, with points every 10 units, width 2. */
    private fun line() = Stroke(FloatArray(22) { i -> if (i % 2 == 0) (i / 2) * 10f else 0f }, color = 0, width = 2f)

    private fun drawingWith(vararg strokes: Stroke): Drawing {
        var d = Drawing.new()
        for (s in strokes) d = d.addStroke(s)
        return d
    }

    @Test
    fun rubOutSplitsLineIntoTwoPiecesWithEndsOnTheEraserEdge() {
        // Eraser radius 4 + half the line width 1 = reaches 5 units either side of x=50.
        val pieces = Eraser.cut(line(), cx = 50f, cy = 0f, reach = 5f)!!
        assertEquals(2, pieces.size)
        val left = pieces[0].points
        val right = pieces[1].points
        assertEquals(0f, left[0], eps)
        assertEquals(45f, left[left.size - 2], eps)
        assertEquals(55f, right[0], eps)
        assertEquals(100f, right[right.size - 2], eps)
    }

    @Test
    fun rubOutCutsAGapEvenBetweenRecordedPoints() {
        // Points at x=0 and x=100 only; erase the middle.
        val s = Stroke(floatArrayOf(0f, 0f, 100f, 0f), color = 0, width = 2f)
        val pieces = Eraser.cut(s, cx = 50f, cy = 0f, reach = 10f)!!
        assertEquals(2, pieces.size)
        assertEquals(40f, pieces[0].points[2], eps)
        assertEquals(60f, pieces[1].points[0], eps)
    }

    @Test
    fun rubOutAtTheEndShortensTheLine() {
        val pieces = Eraser.cut(line(), cx = 100f, cy = 0f, reach = 15f)!!
        assertEquals(1, pieces.size)
        val p = pieces[0].points
        assertEquals(85f, p[p.size - 2], eps)
    }

    @Test
    fun rubOutCoveringEverythingLeavesNothing() {
        assertTrue(Eraser.cut(line(), cx = 50f, cy = 0f, reach = 80f)!!.isEmpty())
    }

    @Test
    fun untouchedStrokeIsLeftAlone() {
        assertNull(Eraser.cut(line(), cx = 50f, cy = 30f, reach = 5f))
    }

    @Test
    fun eraseReturnsSameDrawingWhenNothingIsTouched() {
        val d = drawingWith(line())
        val after = Eraser.erase(d, d.activeLayerId, 0f, 50f, 100f, 50f, radius = 4f, mode = EraseMode.RubOut)
        assertSame(d, after)
    }

    @Test
    fun wholeLinesRemovesOnlyTouchedStrokes() {
        val touched = line()
        val farAway = Stroke(floatArrayOf(0f, 500f, 100f, 500f), color = 0, width = 2f)
        val d = drawingWith(touched, farAway)
        val after = Eraser.erase(d, d.activeLayerId, 90f, -20f, 90f, 20f, radius = 3f, mode = EraseMode.WholeLines)
        assertEquals(listOf(farAway), after.activeLayer.strokes)
    }

    @Test
    fun eraserReachesTheEdgeOfAThickLine() {
        // Line is 20 wide, so its edge is 10 from the centre; an eraser of radius 3 centred 12 away touches it.
        val thick = Stroke(floatArrayOf(0f, 0f, 100f, 0f), color = 0, width = 20f)
        val d = drawingWith(thick)
        val after = Eraser.erase(d, d.activeLayerId, 50f, 12f, 50f, 12f, radius = 3f, mode = EraseMode.WholeLines)
        assertTrue(after.activeLayer.strokes.isEmpty())
    }

    @Test
    fun fastEraserMovementDoesNotSkipLines() {
        // A vertical line at x=50; the eraser jumps from x=0 to x=100 in one movement.
        val vertical = Stroke(floatArrayOf(50f, -50f, 50f, 50f), color = 0, width = 2f)
        val d = drawingWith(vertical)
        val after = Eraser.erase(d, d.activeLayerId, 0f, 0f, 100f, 0f, radius = 4f, mode = EraseMode.RubOut)
        assertEquals(2, after.activeLayer.strokes.size)
    }

    @Test
    fun singleDotIsErasedWhenTouched() {
        val dot = Stroke(floatArrayOf(10f, 10f), color = 0, width = 4f)
        assertTrue(Eraser.cut(dot, 12f, 10f, 5f)!!.isEmpty())
        assertNull(Eraser.cut(dot, 30f, 10f, 5f))
    }
}
