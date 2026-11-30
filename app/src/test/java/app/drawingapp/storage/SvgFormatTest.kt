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
        val bottom = Layer(
            name = "Sketch & ideas",
            strokes = listOf(
                Stroke(floatArrayOf(10f, 20f, 30.5f, 40.25f, 60f, 20f)),
                Stroke(floatArrayOf(100f, 100f)), // a dot
            ),
            opacity = 0.5f,
            color = 0xFFE53935.toInt(),
            lineWidth = 4f,
        )
        val top = Layer(
            name = "Hidden <draft>",
            strokes = listOf(Stroke(floatArrayOf(-50f, -50f, 0f, 0f))),
            visible = false,
            color = 0x80000000.toInt(),
            lineWidth = 2f,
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

        for ((a, b) in original.layers.zip(d.layers)) {
            assertEquals(a.lineWidth, b.lineWidth, 0.01f)
            // Red/green/blue must match exactly. Alpha is stored as a 3-decimal fraction,
            // so allow it to be off by one step.
            assertEquals(a.color and 0xFFFFFF, b.color and 0xFFFFFF)
            assertEquals((a.color ushr 24).toFloat(), (b.color ushr 24).toFloat(), 1f)
            assertEquals(a.strokes.size, b.strokes.size)
            for ((sa, sb) in a.strokes.zip(b.strokes)) assertArrayEquals(sa.points, sb.points, 0.01f)
        }
    }

    @Test
    fun lineStyleIsWrittenOnceOnTheLayer() {
        val svg = SvgFormat.write(sample(), title = "t")
        assertTrue(
            svg.contains(
                """inkscape:label="Sketch &amp; ideas" opacity="0.5" da:active="true" """ +
                    """fill="none" stroke="#e53935" stroke-width="4" stroke-linecap="round"""",
            ),
        )
        // The lines themselves carry no style, so they can't disagree with their layer.
        assertEquals(2, Regex(" stroke=").findAll(svg).count())
    }

    @Test
    fun oldFilesWithAStylePerLineAreSplitIntoOneLayerPerStyle() {
        // Written before layer styles: each line has its own colour and width, mixed on one layer.
        val svg = """<?xml version="1.0" encoding="UTF-8"?>
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:inkscape="http://www.inkscape.org/namespaces/inkscape"
                 xmlns:da="urn:drawingapp:v1" da:version="1" viewBox="0 0 100 100">
              <title>Old</title>
              <g id="layer1" inkscape:groupmode="layer" inkscape:label="Paper">
                <path d="M0 0 L10 0" fill="none" stroke="#ff0000" stroke-width="4" da:points="0,0 10,0"/>
              </g>
              <g id="layer2" inkscape:groupmode="layer" inkscape:label="Ink" opacity="0.5" da:active="true">
                <path d="M0 0 L10 0" fill="none" stroke="#000000" stroke-width="2" da:points="0,0 10,0"/>
                <path d="M0 5 L10 5" fill="none" stroke="#0000ff" stroke-width="2" stroke-opacity="0.5" da:points="0,5 10,5"/>
                <path d="M0 9 L10 9" fill="none" stroke="#000000" stroke-width="2" da:points="0,9 10,9"/>
              </g>
            </svg>"""
        val d = SvgFormat.read(svg.byteInputStream()).drawing
        assertEquals(listOf("Paper", "Ink", "Ink (2)"), d.layers.map { it.name })
        assertEquals(listOf(0xFFFF0000.toInt(), 0xFF000000.toInt(), 0x800000FF.toInt()), d.layers.map { it.color })
        assertEquals(listOf(4f, 2f, 2f), d.layers.map { it.lineWidth })
        assertEquals(listOf(1, 2, 1), d.layers.map { it.strokes.size })
        // The pieces keep the original layer's opacity, and the top piece of the active layer is active.
        assertEquals(0.5f, d.layers[2].opacity, 1e-3f)
        assertEquals("Ink (2)", d.activeLayer.name)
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
