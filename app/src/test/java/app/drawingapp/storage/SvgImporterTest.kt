package app.drawingapp.storage

import app.drawingapp.model.Bounds
import app.drawingapp.model.Drawing
import app.drawingapp.model.Layer
import app.drawingapp.model.LayerKind
import app.drawingapp.model.Placement
import app.drawingapp.model.Stroke
import app.drawingapp.model.TextFont
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgImporterTest {

    private fun import(svg: String, name: String = "test") = SvgImporter.import(svg.trimIndent().byteInputStream(), name)

    private fun svg(body: String, attrs: String = """viewBox="0 0 200 200"""") =
        """<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink"
            xmlns:inkscape="http://www.inkscape.org/namespaces/inkscape" $attrs>$body</svg>"""

    @Test
    fun inkscapeLayersBecomeLayersWithTheirNamesAndVisibility() {
        val result = import(
            svg(
                """
                <g inkscape:groupmode="layer" inkscape:label="Sky" opacity="0.5">
                  <rect x="0" y="0" width="100" height="50" fill="#87ceeb"/>
                </g>
                <g inkscape:groupmode="layer" inkscape:label="Sketch" style="display:none">
                  <path d="M10 10 L90 90" stroke="black" stroke-width="2" fill="none"/>
                </g>
                """,
            ),
        )
        assertEquals(listOf("Sky", "Sketch"), result.layers.map { it.name })
        val sky = result.layers[0]
        assertTrue(sky.isShapes)
        assertEquals(0.5f, sky.opacity, 1e-3f)
        assertEquals(0xFF87CEEB.toInt(), sky.color)
        assertEquals(Bounds(0f, 0f, 100f, 50f), sky.shapes.single().bounds)
        val sketch = result.layers[1]
        assertTrue(sketch.isLines)
        assertFalse(sketch.visible)
        assertEquals(2f, sketch.lineWidth, 1e-3f)
        assertNull(result.note)
    }

    @Test
    fun aShapeWithFillAndOutlineBecomesOneOfEach() {
        val result = import(svg("""<rect x="10" y="20" width="30" height="40" fill="red" stroke="blue" stroke-width="4"/>"""), "box")
        assertEquals(listOf("box", "box (2)"), result.layers.map { it.name })
        assertEquals(listOf(LayerKind.Shapes, LayerKind.Lines), result.layers.map { it.kind })
        assertEquals(0xFFFF0000.toInt(), result.layers[0].color)
        val outline = result.layers[1]
        assertEquals(0xFF0000FF.toInt(), outline.color)
        assertEquals(4f, outline.lineWidth, 1e-3f)
        // The outline is closed, and keeps its sharp corners (extra points just either side of each).
        val p = outline.strokes.single().points
        assertEquals(p[0], p[p.size - 2], 1e-3f)
        assertEquals(p[1], p[p.size - 1], 1e-3f)
        assertTrue(p.size / 2 > 5)
        assertEquals(Bounds(10f, 20f, 40f, 60f), outline.strokes.single().pointBounds)
    }

    @Test
    fun iconsWithDefaultBlackFillAndCurvesComeOutRound() {
        // A Material-style icon: a circle drawn with relative curves, filled black by default.
        val result = import(
            svg(
                """<path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2z"/>""",
                attrs = """viewBox="0 0 24 24" width="24" height="24"""",
            ),
        )
        val layer = result.layers.single()
        assertTrue(layer.isShapes)
        assertEquals(0xFF000000.toInt(), layer.color)
        val shape = layer.shapes.single()
        assertEquals(Bounds(2f, 2f, 22f, 22f).left, shape.bounds.left, 0.05f)
        assertEquals(22f, shape.bounds.right, 0.05f)
        // Plenty of points, so it's a circle and not a diamond.
        assertTrue(shape.loops.single().size / 2 > 40)
        assertTrue(shape.contains(12f, 12f))
        assertFalse(shape.contains(3f, 3f))
        // Opened as a new drawing, an icon is enlarged to a comfortable size.
        val big = Placement.forNewDrawing(result.layers)
        assertEquals(1000f, big.single().shapes.single().bounds.width, 1f)
    }

    @Test
    fun circlesEllipsesArcsAndRoundedRectangles() {
        val result = import(
            svg(
                """
                <circle cx="50" cy="50" r="10" fill="#00ff00"/>
                <ellipse cx="100" cy="50" rx="20" ry="5" fill="#00ff00"/>
                <rect x="10" y="100" width="40" height="20" rx="5" fill="#00ff00"/>
                <path d="M150 150 a10 10 0 1 0 20 0 a10 10 0 1 0 -20 0" fill="#00ff00"/>
                """,
            ),
        )
        val shapes = result.layers.single().shapes
        assertEquals(4, shapes.size)
        fun near(expected: Bounds, actual: Bounds) {
            assertEquals(expected.left, actual.left, 0.2f)
            assertEquals(expected.top, actual.top, 0.2f)
            assertEquals(expected.right, actual.right, 0.2f)
            assertEquals(expected.bottom, actual.bottom, 0.2f)
        }
        near(Bounds(40f, 40f, 60f, 60f), shapes[0].bounds)
        near(Bounds(80f, 45f, 120f, 55f), shapes[1].bounds)
        near(Bounds(10f, 100f, 50f, 120f), shapes[2].bounds)
        // Rounded corners: the very corner isn't filled.
        assertFalse(shapes[2].contains(10.5f, 100.5f))
        assertTrue(shapes[2].contains(30f, 110f))
        near(Bounds(150f, 140f, 170f, 160f), shapes[3].bounds)
    }

    @Test
    fun compactPathDataIsRead() {
        // No spaces between numbers, signs and dots as separators, arc flags run together.
        val result = import(svg("""<path d="M10-20L.5.5l10,0h5v5H0V0zM50 50a5 5 0 0110 0" stroke="#000" fill="none"/>"""))
        val strokes = result.layers.single().strokes
        assertEquals(2, strokes.size)
        assertEquals(10f, strokes[0].points[0], 1e-3f)
        assertEquals(-20f, strokes[0].points[1], 1e-3f)
        assertEquals(60f, strokes[1].pointBounds.right, 0.05f)
        assertEquals(45f, strokes[1].pointBounds.top, 0.05f)
    }

    @Test
    fun transformsAndUseAreApplied() {
        val result = import(
            svg(
                """
                <defs><rect id="r" width="10" height="10"/></defs>
                <g transform="translate(100 0) scale(2)">
                  <use xlink:href="#r" x="5" y="5" fill="#123456"/>
                </g>
                <g transform="rotate(90 50 50)"><line x1="40" y1="50" x2="60" y2="50" stroke="#000"/></g>
                """,
            ),
        )
        val fill = result.layers.first { it.isShapes }
        assertEquals(Bounds(110f, 10f, 130f, 30f), fill.shapes.single().bounds)
        assertEquals(0xFF123456.toInt(), fill.color)
        val line = result.layers.first { it.isLines }.strokes.single().pointBounds
        assertEquals(50f, line.left, 1e-3f)
        assertEquals(40f, line.top, 1e-3f)
        assertEquals(60f, line.bottom, 1e-3f)
    }

    @Test
    fun styleSheetsStyleAttributesAndInheritance() {
        val result = import(
            svg(
                """
                <style>.cls-1{fill:#f00;} .cls-2{fill:none;stroke:#00f;stroke-width:3px} #special{fill:rgb(0,255,0)}</style>
                <rect class="cls-1" width="10" height="10"/>
                <rect class="cls-2" x="20" width="10" height="10"/>
                <rect id="special" class="cls-1" x="40" width="10" height="10"/>
                <g fill="#ff00ff" fill-opacity="0.5"><rect x="60" width="10" height="10" style="opacity:0.5"/></g>
                """,
            ),
        )
        val colors = result.layers.map { it.kind to it.color }
        assertTrue(LayerKind.Shapes to 0xFFFF0000.toInt() in colors)
        assertTrue(LayerKind.Lines to 0xFF0000FF.toInt() in colors)
        assertTrue(LayerKind.Shapes to 0xFF00FF00.toInt() in colors)
        // 50% fill opacity times 50% opacity = 25%.
        val faint = result.layers.first { it.color and 0xFFFFFF == 0xFF00FF }
        assertEquals(64f, (faint.color ushr 24).toFloat(), 1f)
        assertEquals(3f, result.layers.first { it.isLines }.lineWidth, 1e-3f)
    }

    @Test
    fun textBecomesATextLayer() {
        val result = import(
            svg(
                """
                <text x="100" y="50" font-family="Georgia, serif" font-size="20" font-weight="bold" fill="#333">
                  <tspan x="100" y="50">Hello</tspan><tspan x="100" dy="24">world</tspan>
                </text>
                """,
            ),
        )
        val layer = result.layers.single()
        assertTrue(layer.isText)
        assertEquals(TextFont.Serif, layer.textStyle.font)
        assertEquals(20f, layer.textStyle.size, 1e-3f)
        assertTrue(layer.textStyle.bold)
        val item = layer.texts.single()
        assertEquals("Hello\nworld", item.text)
        assertEquals(100f, item.x, 1e-3f)
        assertTrue(item.y < 50f) // the top of the text is above its baseline
    }

    @Test
    fun unsupportedThingsAreSimplifiedOrLeftOutWithANote() {
        val result = import(
            svg(
                """
                <defs><linearGradient id="g"><stop offset="0" stop-color="#000"/><stop offset="1" stop-color="#fff"/></linearGradient></defs>
                <rect width="10" height="10" fill="url(#g)"/>
                <image href="photo.png" width="10" height="10"/>
                <path d="M0 0 L10 10" stroke="#000" stroke-dasharray="2 2"/>
                """,
            ),
        )
        // The gradient became its average colour.
        val fill = result.layers.first { it.isShapes }
        assertEquals(0x7F, (fill.color shr 16) and 0xFF)
        val note = result.note!!
        assertTrue(note, "gradients" in note)
        assertTrue(note, "pictures" in note)
        assertTrue(note, "dashed" in note)
    }

    @Test
    fun hiddenAndInvisibleThingsAreSkipped() {
        val result = import(
            svg(
                """
                <rect width="10" height="10" display="none"/>
                <rect width="10" height="10" visibility="hidden"/>
                <rect width="10" height="10" fill="none"/>
                <rect width="10" height="10" fill-opacity="0"/>
                """,
            ),
        )
        assertTrue(result.layers.all { it.isEmpty })
    }

    @Test
    fun openingOurOwnFilesIsExact() {
        val original = Drawing.new(lineWidth = 3f).addStroke(Stroke(floatArrayOf(1.5f, 2.25f, 30f, 40f, 50f, 10f)))
        val bytes = SvgFormat.write(original, "Mine").toByteArray()
        val opened = SvgImporter.open(bytes, "fallback")
        assertEquals("Mine", opened.title)
        assertEquals(3, opened.drawing.activeLayer.strokes.single().pointCount)
        assertNull(opened.note)
    }

    @Test
    fun emptyFilesOpenAsAnEmptyDrawingWithANote() {
        val opened = SvgImporter.open(svg("").toByteArray(), "nothing")
        assertEquals(1, opened.drawing.layers.size)
        assertTrue(opened.note!!.contains("Nothing"))
    }

    @Test
    fun addingIntoADrawingFitsTheView() {
        val layers = listOf(Layer("L", strokes = listOf(Stroke(floatArrayOf(0f, 0f, 10f, 10f))), lineWidth = 1f))
        val placed = Placement.intoView(layers, Bounds(100f, 100f, 300f, 200f))
        // Everything, line thickness included, fills 80% of the view's height (100), centred on (200, 150).
        val b = placed.single().contentBounds()!!
        assertEquals(160f, b.left, 1e-3f)
        assertEquals(110f, b.top, 1e-3f)
        assertEquals(240f, b.right, 1e-3f)
        assertEquals(190f, b.bottom, 1e-3f)
        // The line was 11 units across including its thickness, so everything scaled by 80 / 11.
        assertEquals(80f / 11f, placed.single().lineWidth, 1e-3f)
        val d = Drawing.new().addLayers(placed)
        assertEquals(2, d.layers.size)
        assertEquals(placed.single().id, d.activeLayerId)
    }

    private fun sample(name: String): ByteArray = javaClass.getResourceAsStream("/svg/$name")!!.readBytes()

    @Test
    fun sampleHouseFromInkscape() {
        val opened = SvgImporter.open(sample("house.svg"), "house")
        val d = opened.drawing
        assertEquals("House (test)", opened.title)
        // Background: two fills of different colours and the sun = 3 fill layers.
        // House: fills (wall, roof, door, windows) and one outline style each per width.
        // Label: one text layer.
        assertEquals("Background", d.layers.first().name)
        assertTrue(d.layers.count { it.isText } == 1)
        assertEquals("Home sweet home", d.layers.first { it.isText }.texts.single().text)
        assertTrue(d.layers.any { it.isLines && it.name.startsWith("House") })
        assertEquals(800f, Placement.forNewDrawing(d.layers).let { boundsWidth(it) }, 1f) // kept its size
        assertNull(opened.note)
    }

    @Test
    fun sampleIconIsEnlarged() {
        val opened = SvgImporter.open(sample("heart.svg"), "heart icon")
        val shape = opened.drawing.layers.single().shapes.single()
        assertEquals(1000f, maxOf(shape.bounds.width, shape.bounds.height), 1f)
        assertEquals("heart icon", opened.title)
    }

    @Test
    fun sampleWithExtrasExplainsWhatChanged() {
        val opened = SvgImporter.open(sample("extras.svg"), "extras")
        val note = opened.note!!
        assertTrue(note, "gradients" in note && "dashed" in note && "pictures" in note && "rotated" in note)
        val layers = opened.drawing.layers
        assertTrue(layers.any { it.isText && it.textStyle.font == TextFont.Mono })
        assertTrue(layers.any { it.isLines && it.color == 0xFF1E88E5.toInt() && it.lineWidth == 4f })
        assertTrue(layers.any { it.isShapes && it.color == 0xFF8E24AA.toInt() })
    }

    private fun boundsWidth(layers: List<Layer>): Float {
        val b = layers.mapNotNull { it.contentBounds() }.reduce { a, c -> a.union(c) }
        return b.width
    }

    @Test
    fun colourFormats() {
        assertEquals(0xFFFF0000.toInt(), SvgImporter.parseColor("#F00"))
        assertEquals(0x80FF0000.toInt(), SvgImporter.parseColor("#ff000080"))
        assertEquals(0xFF0A141E.toInt(), SvgImporter.parseColor("rgb(10, 20, 30)"))
        assertEquals(0xFFFF8000.toInt(), SvgImporter.parseColor("rgb(100%,50%,0%)"))
        assertEquals(0xFF4682B4.toInt(), SvgImporter.parseColor("SteelBlue"))
        assertNull(SvgImporter.parseColor("nonsense"))
    }
}
