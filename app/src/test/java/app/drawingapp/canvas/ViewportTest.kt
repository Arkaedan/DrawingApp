package app.drawingapp.canvas

import app.drawingapp.model.Bounds
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewportTest {
    private val eps = 1e-3f

    @Test
    fun screenAndWorldRoundTrip() {
        val vp = Viewport(scale = 2.5f, offsetX = -40f, offsetY = 120f)
        assertEquals(33f, vp.toWorldX(vp.toScreenX(33f)), eps)
        assertEquals(-7f, vp.toWorldY(vp.toScreenY(-7f)), eps)
    }

    @Test
    fun zoomKeepsFocusPointStill() {
        val vp = Viewport(scale = 1.3f, offsetX = 15f, offsetY = -20f)
        val focusX = 400f
        val focusY = 300f
        val worldX = vp.toWorldX(focusX)
        val worldY = vp.toWorldY(focusY)

        val zoomed = vp.zoomBy(2f, focusX, focusY)

        assertEquals(2.6f, zoomed.scale, eps)
        assertEquals(focusX, zoomed.toScreenX(worldX), eps)
        assertEquals(focusY, zoomed.toScreenY(worldY), eps)
    }

    @Test
    fun zoomIsClamped() {
        val vp = Viewport()
        assertEquals(Viewport.MAX_SCALE, vp.zoomBy(1000f, 0f, 0f).scale, eps)
        assertEquals(Viewport.MIN_SCALE, vp.zoomBy(0.0001f, 0f, 0f).scale, eps)
    }

    @Test
    fun panMovesOffset() {
        val vp = Viewport(scale = 2f).panBy(10f, -5f)
        assertEquals(10f, vp.offsetX, eps)
        assertEquals(-5f, vp.offsetY, eps)
    }

    @Test
    fun fitCentresContentAndNeverZoomsPast100Percent() {
        val small = Viewport.fit(Bounds(0f, 0f, 100f, 50f), viewWidth = 1000f, viewHeight = 800f, padding = 20f)
        assertEquals(1f, small.scale, eps)
        assertEquals(500f, small.toScreenX(50f), eps)
        assertEquals(400f, small.toScreenY(25f), eps)

        val big = Viewport.fit(Bounds(-1000f, -1000f, 3000f, 1000f), viewWidth = 1000f, viewHeight = 800f, padding = 0f)
        assertEquals(0.25f, big.scale, eps)
        assertEquals(500f, big.toScreenX(1000f), eps)
    }
}
