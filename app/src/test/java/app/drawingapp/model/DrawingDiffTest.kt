package app.drawingapp.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawingDiffTest {
    private fun line(x: Float) = Stroke(floatArrayOf(x, 0f, x + 10f, 0f))

    @Test
    fun sameDrawingIsNoChange() {
        val d = Drawing.new()
        assertEquals(DrawingChange.None, DrawingDiff.compare(d, d))
    }

    @Test
    fun addingAStrokeIsJustItsArea() {
        val d = Drawing.new(lineWidth = 2f).addStroke(line(0f))
        val s = line(100f)
        // The stroke's bounds (with the layer's line thickness), padded by one unit for anti-aliasing.
        assertEquals(DrawingChange.Region(d.activeLayer.strokeBounds(s).inflate(1f)), DrawingDiff.compare(d, d.addStroke(s)))
    }

    @Test
    fun rubbingOutOnlyMarksTheAreaAroundTheCut() {
        // A long line with a point every 10 units, from x=0 to x=1000.
        val long = Stroke(FloatArray(202) { i -> if (i % 2 == 0) (i / 2) * 10f else 0f })
        val d = Drawing.new(lineWidth = 2f).addStroke(long)
        val after = Eraser.erase(d, d.activeLayerId, 500f, 0f, 500f, 0f, radius = 5f, mode = EraseMode.RubOut)
        val change = DrawingDiff.compare(d, after) as DrawingChange.Region
        // Only a small area around x=500 changed, not the whole 1000-unit line.
        assertTrue(change.bounds.left > 450f && change.bounds.right < 550f)
        assertTrue(change.bounds.left <= 494f && change.bounds.right >= 506f)
    }

    @Test
    fun erasingAWholeLineMarksAllOfIt() {
        val whole = Stroke(floatArrayOf(0f, 0f, 100f, 0f))
        val d = Drawing.new(lineWidth = 2f).addStroke(whole)
        val after = Eraser.erase(d, d.activeLayerId, 50f, 0f, 50f, 0f, radius = 5f, mode = EraseMode.WholeLines)
        val change = DrawingDiff.compare(d, after) as DrawingChange.Region
        assertTrue(change.bounds.left <= 0f && change.bounds.right >= 100f)
    }

    @Test
    fun renamingChangesNothingVisible() {
        val d = Drawing.new().addStroke(line(0f))
        assertEquals(DrawingChange.None, DrawingDiff.compare(d, d.renameLayer(d.activeLayerId, "Sky")))
    }

    @Test
    fun layerChangesRedrawEverything() {
        val d = Drawing.new().addStroke(line(0f))
        assertEquals(DrawingChange.Everything, DrawingDiff.compare(d, d.setLayerOpacity(d.activeLayerId, 0.5f)))
        assertEquals(DrawingChange.Everything, DrawingDiff.compare(d, d.setLayerVisible(d.activeLayerId, false)))
        assertEquals(DrawingChange.Everything, DrawingDiff.compare(d, d.addLayer()))
        assertEquals(DrawingChange.Everything, DrawingDiff.compare(d, d.setLayerColor(d.activeLayerId, 0xFFFF0000.toInt())))
        assertEquals(DrawingChange.Everything, DrawingDiff.compare(d, d.setLayerLineWidth(d.activeLayerId, 20f)))
        val two = d.addLayer()
        assertEquals(DrawingChange.Everything, DrawingDiff.compare(two, two.selectLayer(two.layers[0].id)))
    }
}
