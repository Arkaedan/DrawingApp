package app.drawingapp.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class LayerOpsTest {

    private fun names(d: Drawing) = d.layers.map { it.name }

    @Test
    fun addLayerGoesAboveActiveAndBecomesActive() {
        val d1 = Drawing.new()
        val d2 = d1.addLayer()
        assertEquals(listOf("Layer 1", "Layer 2"), names(d2))
        assertEquals("Layer 2", d2.activeLayer.name)

        // Adding while the bottom layer is active inserts in the middle.
        val d3 = d2.selectLayer(d2.layers[0].id).addLayer()
        assertEquals(listOf("Layer 1", "Layer 3", "Layer 2"), names(d3))
        assertEquals("Layer 3", d3.activeLayer.name)
    }

    @Test
    fun newLayerNamesDontRepeatAfterDeleting() {
        val d = Drawing.new().addLayer().addLayer() // Layer 1, 2, 3
        val withoutTwo = d.deleteLayer(d.layers[1].id)
        assertEquals("Layer 4", withoutTwo.addLayer().activeLayer.name)
    }

    @Test
    fun cannotDeleteTheOnlyLayer() {
        val d = Drawing.new()
        assertSame(d, d.deleteLayer(d.activeLayerId))
    }

    @Test
    fun deletingActiveLayerSelectsTheOneBelow() {
        val d = Drawing.new().addLayer().addLayer() // active = Layer 3 (top)
        val after = d.deleteLayer(d.activeLayerId)
        assertEquals("Layer 2", after.activeLayer.name)

        val bottomActive = d.selectLayer(d.layers[0].id)
        assertEquals("Layer 2", bottomActive.deleteLayer(bottomActive.activeLayerId).activeLayer.name)
    }

    @Test
    fun moveLayerUpAndDownWithinBounds() {
        val d = Drawing.new().addLayer().addLayer() // 1, 2, 3
        val bottomId = d.layers[0].id
        val moved = d.moveLayer(bottomId, +1)
        assertEquals(listOf("Layer 2", "Layer 1", "Layer 3"), names(moved))
        assertSame(d, d.moveLayer(bottomId, -1)) // already at the bottom
        assertSame(d, d.moveLayer(d.layers[2].id, +1)) // already at the top
    }

    @Test
    fun renameTrimsAndIgnoresBlank() {
        val d = Drawing.new()
        assertEquals("Sky", d.renameLayer(d.activeLayerId, "  Sky ").activeLayer.name)
        assertSame(d, d.renameLayer(d.activeLayerId, "   "))
    }

    @Test
    fun visibilityAndOpacity() {
        val d = Drawing.new()
        val hidden = d.setLayerVisible(d.activeLayerId, false)
        assertFalse(hidden.activeLayer.visible)
        assertSame(d, d.setLayerVisible(d.activeLayerId, true))

        assertEquals(0.4f, d.setLayerOpacity(d.activeLayerId, 0.4f).activeLayer.opacity, 1e-6f)
        assertEquals(1f, d.setLayerOpacity(d.activeLayerId, 3f).activeLayer.opacity, 1e-6f)
    }

    @Test
    fun strokesGoToTheActiveLayer() {
        val d = Drawing.new().addLayer()
        val s = Stroke(floatArrayOf(0f, 0f), color = 0, width = 1f)
        val after = d.addStroke(s)
        assertEquals(0, after.layers[0].strokes.size)
        assertEquals(1, after.layers[1].strokes.size)
    }
}
