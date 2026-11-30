package app.drawingapp.model

import app.drawingapp.storage.SvgFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTest {
    private val red = 0xFFFF0000.toInt()
    private val style = TextStyle(TextFont.Serif, size = 20f, bold = true)

    /** A drawing with a Lines layer and, above it, an active Text layer. */
    private fun withTextLayer(): Drawing = Drawing.new().addTextLayer(red, style)

    @Test
    fun textLayersAreNamedAndStyled() {
        val d = withTextLayer()
        assertEquals("Text 1", d.activeLayer.name)
        assertTrue(d.activeLayer.isText)
        assertEquals(style, d.activeLayer.textStyle)
        assertEquals(red, d.activeLayer.color)
        assertEquals("Text 2", d.addTextLayer(red, style).activeLayer.name)
        // Drawing layers keep their own numbering.
        assertEquals("Layer 2", d.addLayer().activeLayer.name)
    }

    @Test
    fun addingEditingAndRemovingText() {
        val d = withTextLayer()
        val item = TextItem("Hello", 10f, 20f)
        val added = d.addText(item)
        assertSame(item, added.activeLayer.texts.single())
        // Blank text isn't added.
        assertSame(d, d.addText(TextItem("   ", 0f, 0f)))

        val edited = added.updateText(d.activeLayerId, item.withText("Hello\nthere"))
        assertEquals(listOf("Hello", "there"), edited.activeLayer.texts.single().lines)
        // Same words, same place: nothing changes (no undo step).
        assertSame(added, added.updateText(d.activeLayerId, item.withText("Hello")))
        // Editing down to nothing removes it.
        assertTrue(added.updateText(d.activeLayerId, item.withText("")).activeLayer.texts.isEmpty())

        val moved = added.updateText(d.activeLayerId, item.movedTo(50f, 60f))
        assertEquals(50f, moved.activeLayer.texts.single().x)
        assertTrue(added.removeText(d.activeLayerId, item.id).activeLayer.texts.isEmpty())
    }

    @Test
    fun textOnlyGoesOnTextLayers() {
        val d = Drawing.new()
        assertSame(d, d.addText(TextItem("Hi", 0f, 0f)))
    }

    @Test
    fun findingTextUnderThePen() {
        val item = TextItem("Hello", 100f, 100f)
        val d = withTextLayer().addText(item)
        val b = d.activeLayer.textBounds(item)
        assertEquals(item.id, d.textAt(b.centerX, b.centerY)?.second?.id)
        assertNull(d.textAt(b.right + 10f, b.centerY))
        assertEquals(item.id, d.textAt(b.right + 10f, b.centerY, slop = 12f)?.second?.id)
        // Hidden layers can't be tapped.
        assertNull(d.setLayerVisible(d.activeLayerId, false).textAt(b.centerX, b.centerY))
    }

    @Test
    fun textBoundsCoverEveryLine() {
        val layer = Layer("T", kind = LayerKind.Text, textStyle = style)
        val one = layer.textBounds(TextItem("abc", 0f, 0f))
        val two = layer.textBounds(TextItem("abc\nabcdef", 0f, 0f))
        assertEquals(one.height * 2, two.height, 0.01f)
        assertTrue(two.width > one.width)
    }

    @Test
    fun erasersRemoveWholePiecesOfText() {
        val near = TextItem("Hello", 0f, 0f)
        val far = TextItem("World", 0f, 500f)
        val d = withTextLayer().addText(near).addText(far)
        val b = d.activeLayer.textBounds(near)
        for (mode in EraseMode.entries) {
            // Touching the very edge of the box is enough.
            val after = Eraser.erase(d, d.activeLayerId, b.right + 3f, b.centerY, b.right + 3f, b.centerY, 4f, mode)
            assertEquals(listOf(far), after.activeLayer.texts)
        }
        assertSame(d, Eraser.erase(d, d.activeLayerId, 300f, 300f, 310f, 300f, 4f, EraseMode.RubOut))
    }

    @Test
    fun textStyleChangesAndDiffs() {
        val item = TextItem("Hello", 0f, 0f)
        val d = withTextLayer().addText(item)
        val bigger = d.setLayerTextStyle(d.activeLayerId, style.copy(size = 40f))
        assertEquals(40f, bigger.activeLayer.textStyle.size)
        assertSame(item, bigger.activeLayer.texts.single())
        assertEquals(DrawingChange.Everything, DrawingDiff.compare(d, bigger))
        // Adding text only redraws around the text.
        val more = d.addText(TextItem("More", 0f, 300f))
        assertTrue(DrawingDiff.compare(d, more) is DrawingChange.Region)
        // Lines layers have no text style.
        val lines = Drawing.new()
        assertSame(lines, lines.setLayerTextStyle(lines.activeLayerId, style))
    }

    @Test
    fun layerKindsKeepTheirOwnContent() {
        var threw = false
        try {
            Layer("Bad", strokes = listOf(Stroke(floatArrayOf(0f, 0f))), kind = LayerKind.Text)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun textSavesAndOpensAgain() {
        val item = TextItem("Tom & Jerry <3\n  second line", 12.5f, 40f)
        val original = withTextLayer().addText(item).let { it.setLayerColor(it.activeLayerId, 0x80FF0000.toInt()) }
        val svg = SvgFormat.write(original, "t")
        assertTrue(svg.contains("""font-family="'Noto Serif', serif" font-size="20" font-weight="bold""""))
        assertTrue(svg.contains("<tspan"))
        assertTrue(svg.contains("Tom &amp; Jerry &lt;3"))

        val loaded = SvgFormat.read(svg.byteInputStream()).drawing
        val layer = loaded.activeLayer
        assertTrue(layer.isText)
        assertEquals("Text 1", layer.name)
        assertEquals(style, layer.textStyle)
        assertEquals(0xFF0000, layer.color and 0xFFFFFF)
        assertEquals(0x80.toFloat(), (layer.color ushr 24).toFloat(), 1f)
        val back = layer.texts.single()
        assertEquals(item.text, back.text)
        assertEquals(12.5f, back.x, 0.01f)
        assertEquals(40f, back.y, 0.01f)
    }

    @Test
    fun emptyTextLayersSurviveSaving() {
        val d = withTextLayer()
        val loaded = SvgFormat.read(SvgFormat.write(d, "t").byteInputStream()).drawing
        assertTrue(loaded.activeLayer.isText)
        assertEquals(style, loaded.activeLayer.textStyle)
    }

    @Test
    fun exportedTextIsPlainSvgText() {
        val d = withTextLayer().addText(TextItem("Hi", 0f, 0f))
        val svg = SvgFormat.write(d, "t", includeAppData = false)
        assertFalse(svg.contains("da:"))
        // The page covers the text too.
        val page = SvgFormat.pageBounds(d, includeHidden = false)
        val box = d.activeLayer.textBounds(d.activeLayer.texts.single())
        assertTrue(page.left < box.left && page.right > box.right && page.bottom > box.bottom)
    }

    @Test
    fun fontsAreRecognisedFromOtherPrograms() {
        assertEquals(TextFont.Mono, TextFont.fromSvgFamily("Courier New"))
        assertEquals(TextFont.Serif, TextFont.fromSvgFamily("Times New Roman, serif"))
        assertEquals(TextFont.Plain, TextFont.fromSvgFamily("Arial, sans-serif"))
        assertEquals(TextFont.Handwriting, TextFont.fromSvgFamily("cursive"))
        TextFont.entries.forEach { assertEquals(it, TextFont.fromSvgFamily(it.svgFamily)) }
    }
}
