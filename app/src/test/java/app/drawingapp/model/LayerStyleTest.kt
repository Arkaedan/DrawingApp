package app.drawingapp.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LayerStyleTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    @Test
    fun recolouringChangesTheWholeLayerOnly() {
        val d = Drawing.new().addStroke(Stroke(floatArrayOf(0f, 0f))).addLayer()
        val bottom = d.layers[0]
        val after = d.setLayerColor(d.activeLayerId, red)
        assertEquals(red, after.activeLayer.color)
        assertSame(bottom, after.layers[0])
        // Same colour again: nothing changes, so it isn't an undo step.
        assertSame(after, after.setLayerColor(after.activeLayerId, red))
    }

    @Test
    fun lineWidthChangesKeepTheLinesThemselves() {
        val s = Stroke(floatArrayOf(0f, 0f, 10f, 0f))
        val d = Drawing.new().addStroke(s)
        val after = d.setLayerLineWidth(d.activeLayerId, 20f)
        assertEquals(20f, after.activeLayer.lineWidth)
        assertSame(s, after.activeLayer.strokes.single())
        assertSame(after, after.setLayerLineWidth(after.activeLayerId, 0f))
    }

    @Test
    fun picturesHaveNoLineStyle() {
        val image = LayerImage(ByteArray(1), "image/png", 0f, 0f, 10f, 10f)
        val (d, id) = Drawing.new().addPicture(image)
        assertSame(d, d.setLayerColor(id, red))
        assertSame(d, d.setLayerLineWidth(id, 30f))
    }

    @Test
    fun newLayersTakeTheStyleTheyAreGiven() {
        val d = Drawing.new(color = blue, lineWidth = 6f)
        assertEquals(blue, d.activeLayer.color)
        val copied = d.addLayer()
        assertEquals(blue, copied.activeLayer.color)
        assertEquals(6f, copied.activeLayer.lineWidth)
        val thinRed = d.addLayer(red, 3f)
        assertEquals(red, thinRed.activeLayer.color)
        assertEquals(3f, thinRed.activeLayer.lineWidth)
    }

    @Test
    fun splittingGroupsLinesByStyleInOrderOfFirstAppearance() {
        val template = Layer(name = "Mixed", opacity = 0.7f, visible = false)
        val a = Stroke(floatArrayOf(0f, 0f))
        val b = Stroke(floatArrayOf(1f, 1f))
        val c = Stroke(floatArrayOf(2f, 2f))
        val d = Stroke(floatArrayOf(3f, 3f))
        val layers = LayerSplitter.split(
            template,
            listOf(StyledStroke(a, red, 2f), StyledStroke(b, blue, 2f), StyledStroke(c, red, 2f), StyledStroke(d, red, 5f)),
        )
        assertEquals(listOf("Mixed", "Mixed (2)", "Mixed (3)"), layers.map { it.name })
        assertEquals(listOf(listOf(a, c), listOf(b), listOf(d)), layers.map { it.strokes })
        assertEquals(listOf(red, blue, red), layers.map { it.color })
        assertEquals(listOf(2f, 2f, 5f), layers.map { it.lineWidth })
        assertEquals(template.id, layers[0].id)
        assertEquals(3, layers.map { it.id }.toSet().size)
        layers.forEach {
            assertEquals(0.7f, it.opacity)
            assertEquals(false, it.visible)
        }
    }

    @Test
    fun oneStyleMeansOneLayerAndNoLinesKeepsTheTemplate() {
        val template = Layer(name = "Ink")
        val s = Stroke(floatArrayOf(0f, 0f))
        val one = LayerSplitter.split(template, listOf(StyledStroke(s, blue, 3f)))
        assertEquals(1, one.size)
        assertEquals("Ink", one[0].name)
        assertEquals(blue, one[0].color)
        assertSame(template, LayerSplitter.split(template, emptyList()).single())
    }
}
