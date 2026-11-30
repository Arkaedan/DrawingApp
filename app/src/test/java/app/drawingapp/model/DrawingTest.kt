package app.drawingapp.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawingTest {

    @Test
    fun newDrawingHasOneEmptyActiveLayer() {
        val d = Drawing.new()
        assertEquals(1, d.layers.size)
        assertTrue(d.activeLayer.strokes.isEmpty())
        assertNull(d.contentBounds())
    }

    @Test
    fun addStrokeLeavesOriginalUntouched() {
        val before = Drawing.new()
        val stroke = Stroke(floatArrayOf(0f, 0f, 10f, 10f))
        val after = before.addStroke(stroke)

        assertTrue(before.activeLayer.strokes.isEmpty())
        assertSame(stroke, after.activeLayer.strokes.single())
    }

    @Test
    fun strokeBoundsIncludeTheLayersLineThickness() {
        val s = Stroke(floatArrayOf(10f, 20f, 30f, 5f))
        assertEquals(Bounds(10f, 5f, 30f, 20f), s.pointBounds)
        assertEquals(Bounds(8f, 3f, 32f, 22f), Layer("L", listOf(s), lineWidth = 4f).strokeBounds(s))
    }

    @Test
    fun contentBoundsCoverVisibleLayersOnly() {
        val a = Stroke(floatArrayOf(0f, 0f, 10f, 10f))
        val b = Stroke(floatArrayOf(100f, 100f))
        val d = Drawing.new(lineWidth = 2f).addStroke(a).addStroke(b)
        assertEquals(Bounds(-1f, -1f, 101f, 101f), d.contentBounds())

        val hiddenLayer = Layer(name = "Hidden", strokes = listOf(Stroke(floatArrayOf(500f, 500f))), visible = false, lineWidth = 2f)
        val withHidden = d.copy(layers = d.layers + hiddenLayer)
        assertEquals(Bounds(-1f, -1f, 101f, 101f), withHidden.contentBounds())
    }
}
