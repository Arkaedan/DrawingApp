package app.drawingapp.export

import app.drawingapp.model.Bounds
import app.drawingapp.model.Drawing
import app.drawingapp.model.Layer
import app.drawingapp.model.Stroke
import app.drawingapp.storage.SvgFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportMathTest {

    @Test
    fun pngSizeFollowsScale() {
        val page = Bounds(0f, 0f, 1000f, 500f)
        val one = ExportMath.pngSize(page, 1f)
        assertEquals(1000, one.width)
        assertEquals(500, one.height)
        assertFalse(one.reduced)

        val four = ExportMath.pngSize(page, 4f)
        assertEquals(4000, four.width)
        assertEquals(2000, four.height)
        assertFalse(four.reduced)
    }

    @Test
    fun hugeDrawingsAreReducedToFitLimits() {
        // A very wide drawing: limited by the maximum side.
        val wide = ExportMath.pngSize(Bounds(0f, 0f, 20000f, 100f), 2f)
        assertTrue(wide.reduced)
        assertTrue(wide.width <= ExportMath.MAX_SIDE)

        // A big square drawing: limited by the total pixel count.
        val big = ExportMath.pngSize(Bounds(0f, 0f, 6000f, 6000f), 4f)
        assertTrue(big.reduced)
        assertTrue(big.width.toLong() * big.height <= ExportMath.MAX_PIXELS)
    }

    @Test
    fun fileNamesAreSafe() {
        assertEquals("Cat _ dog_.png", ExportMath.fileName("Cat / dog?", "png"))
        assertEquals("drawing.svg", ExportMath.fileName("   ", "svg"))
        assertEquals("My drawing.svg", ExportMath.fileName("My drawing...", "svg"))
    }

    @Test
    fun scaleLabels() {
        assertEquals("2×", ExportMath.scaleLabel(2f))
        assertEquals("1.5×", ExportMath.scaleLabel(1.5f))
    }

    @Test
    fun svgExportCanHaveAWhiteBackgroundAndSkipsHiddenLayers() {
        val visible = Layer("Ink", listOf(Stroke(floatArrayOf(0f, 0f, 100f, 0f), 0xFF000000.toInt(), 4f)))
        val hidden = Layer("Secret", listOf(Stroke(floatArrayOf(5000f, 5000f), 0xFF000000.toInt(), 4f)), visible = false)
        val drawing = Drawing(listOf(visible, hidden), visible.id)

        val svg = SvgFormat.write(drawing, "t", includeHidden = false, includeAppData = false, background = 0xFFFFFFFF.toInt())
        assertTrue(svg.contains("""fill="#ffffff""""))
        assertFalse(svg.contains("Secret"))
        // The page only covers the visible line (+ line width + margin), not the hidden dot far away.
        val page = SvgFormat.pageBounds(drawing, includeHidden = false)
        assertEquals(Bounds(-18f, -18f, 118f, 18f), page)
    }
}
