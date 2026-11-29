package app.drawingapp.storage

import app.drawingapp.model.Drawing
import app.drawingapp.model.Layer
import app.drawingapp.model.Stroke
import app.drawingapp.storage.SvgFormat.num
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgFormatTest {

    private fun sample(): Drawing {
        val red = 0xFFE53935.toInt()
        val blue = 0xFF1E88E5.toInt()
        val bottom = Layer(
            name = "Sketch & ideas",
            strokes = listOf(
                Stroke(floatArrayOf(10f, 20f, 30.5f, 40.25f, 60f, 20f), red, 4f),
                Stroke(floatArrayOf(100f, 100f), blue, 12f), // a dot
            ),
            opacity = 0.5f,
        )
        val top = Layer(
            name = "Hidden <draft>",
            strokes = listOf(Stroke(floatArrayOf(-50f, -50f, 0f, 0f), 0x80000000.toInt(), 2f)),
            visible = false,
        )
        return Drawing(listOf(bottom, top), activeLayerId = bottom.id)
    }

    @Test
    fun roundTripKeepsEverything() {
        val original = sample()
        val svg = SvgFormat.write(original, title = "My \"first\" drawing")
        val loaded = SvgFormat.read(svg.byteInputStream())

        assertEquals("My \"first\" drawing", loaded.title)
        val d = loaded.drawing
        assertEquals(listOf("Sketch & ideas", "Hidden <draft>"), d.layers.map { it.name })
        assertEquals(listOf(true, false), d.layers.map { it.visible })
        assertEquals(0.5f, d.layers[0].opacity, 1e-3f)
        assertEquals(1f, d.layers[1].opacity, 1e-3f)
        assertEquals("Sketch & ideas", d.activeLayer.name)

        for ((origLayer, newLayer) in original.layers.zip(d.layers)) {
            assertEquals(origLayer.strokes.size, newLayer.strokes.size)
            for ((a, b) in origLayer.strokes.zip(newLayer.strokes)) {
                assertArrayEquals(a.points, b.points, 0.01f)
                assertEquals(a.width, b.width, 0.01f)
                // Red/green/blue must match exactly. Alpha is stored as a 3-decimal fraction,
                // so allow it to be off by one step.
                assertEquals(a.color and 0xFFFFFF, b.color and 0xFFFFFF)
                assertEquals((a.color ushr 24).toFloat(), (b.color ushr 24).toFloat(), 1f)
            }
        }
    }

    @Test
    fun outputUsesInkscapeLayersAndStandardSvg() {
        val svg = SvgFormat.write(sample(), title = "t")
        assertTrue(svg.contains("""inkscape:groupmode="layer""""))
        assertTrue(svg.contains("""inkscape:label="Sketch &amp; ideas""""))
        assertTrue(svg.contains("""style="display:none""""))
        assertTrue(svg.contains("""stroke-linecap="round""""))
        assertTrue(svg.contains("viewBox="))
    }

    @Test
    fun exportWithoutHiddenLayersOrAppData() {
        val svg = SvgFormat.write(sample(), title = "t", includeHidden = false, includeAppData = false)
        assertFalse(svg.contains("Hidden &lt;draft&gt;"))
        assertFalse(svg.contains("da:"))
        // The view box only covers what's visible (plus margin): left edge 10 - 2 - 16 = -8.
        assertTrue(svg.contains("""viewBox="-8 """))
    }

    @Test
    fun emptyDrawingStillReadsBack() {
        val loaded = SvgFormat.read(SvgFormat.write(Drawing.new(), "Empty").byteInputStream())
        assertEquals(1, loaded.drawing.layers.size)
        assertTrue(loaded.drawing.activeLayer.strokes.isEmpty())
    }

    @Test
    fun peekTitleFindsTitleCheaply() {
        val svg = SvgFormat.write(Drawing.new(), "Tom & Jerry")
        assertEquals("Tom & Jerry", SvgFormat.peekTitle(svg.take(1000)))
    }

    @Test
    fun numbersAreCompactAndNeverScientific() {
        fun f(v: Float, d: Int = 2) = StringBuilder().num(v, d).toString()
        assertEquals("0", f(0f))
        assertEquals("12", f(12f))
        assertEquals("12.5", f(12.5f))
        assertEquals("-3.25", f(-3.25f))
        assertEquals("0.33", f(1f / 3f))
        assertEquals("0.333", f(1f / 3f, 3))
        assertEquals("-0.5", f(-0.5f))
        assertEquals("12345678", f(12345678f))
        assertEquals("0", f(0.001f))
    }

    @Test
    fun colorsParseBothForms() {
        assertEquals(0xFFFF0000.toInt(), SvgFormat.parseHexColor("#ff0000"))
        assertEquals(0xFF112233.toInt(), SvgFormat.parseHexColor("#123"))
        assertEquals(null, SvgFormat.parseHexColor("red"))
        assertEquals("#1e88e5", SvgFormat.hexColor(0xFF1E88E5.toInt()))
    }
}
