package app.drawingapp.model

import app.drawingapp.storage.SvgFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FillTest {
    private val screen = Bounds(-50f, -50f, 150f, 150f)

    /** A square outline from (x0, y0) to (x1, y1), drawn as four lines. */
    private fun box(x0: Float, y0: Float, x1: Float, y1: Float, width: Float = 4f) = listOf(
        FillFinder.Edge(floatArrayOf(x0, y0, x1, y0), width),
        FillFinder.Edge(floatArrayOf(x1, y0, x1, y1), width),
        FillFinder.Edge(floatArrayOf(x1, y1, x0, y1), width),
        FillFinder.Edge(floatArrayOf(x0, y1, x0, y0), width),
    )

    private fun fill(edges: List<FillFinder.Edge>, x: Float, y: Float, gap: Float = 3f) =
        FillFinder.find(edges, screen, cell = 1f, gap = gap, overlap = 2f, x = x, y = y)

    @Test
    fun fillsTheInsideOfABoxUpToTheMiddleOfItsLines() {
        val result = fill(box(0f, 0f, 100f, 100f), 50f, 50f) as FillFinder.Result.Filled
        val b = result.shape.bounds
        // The colour reaches about halfway under the 4-wide lines (their centre is at 0 and 100).
        assertEquals(0f, b.left, 1.5f)
        assertEquals(0f, b.top, 1.5f)
        assertEquals(100f, b.right, 1.5f)
        assertEquals(100f, b.bottom, 1.5f)
        assertTrue(result.shape.contains(50f, 50f))
        assertFalse(result.shape.contains(110f, 50f))
        // A square needs only a handful of corner points, not one per grid square.
        assertTrue(result.shape.loops.single().size / 2 <= 12)
    }

    @Test
    fun outsideTheBoxRunsOffTheScreen() {
        assertSame(FillFinder.Result.NotClosed, fill(box(0f, 0f, 100f, 100f), -30f, -30f))
    }

    @Test
    fun tappingALineFillsNothing() {
        assertSame(FillFinder.Result.OnLine, fill(box(0f, 0f, 100f, 100f), 0f, 50f))
    }

    @Test
    fun smallGapsAreClosedButBigOnesLeak() {
        fun boxWithGap(gapWidth: Float): List<FillFinder.Edge> {
            val half = gapWidth / 2f
            return box(0f, 0f, 100f, 100f).drop(1) + listOf(
                FillFinder.Edge(floatArrayOf(0f, 0f, 50f - half, 0f), 4f),
                FillFinder.Edge(floatArrayOf(50f + half, 0f, 100f, 0f), 4f),
            )
        }
        // A 6-wide gap between line ends (only 2 clear units, since the lines are 4 wide) closes.
        assertTrue(fill(boxWithGap(6f), 50f, 50f) is FillFinder.Result.Filled)
        assertSame(FillFinder.Result.NotClosed, fill(boxWithGap(30f), 50f, 50f))
    }

    @Test
    fun aRingHasAHole() {
        val edges = box(0f, 0f, 100f, 100f) + box(40f, 40f, 60f, 60f)
        val shape = (fill(edges, 20f, 20f) as FillFinder.Result.Filled).shape
        assertEquals(2, shape.loops.size)
        assertTrue(shape.contains(20f, 20f))
        assertFalse(shape.contains(50f, 50f))
    }

    @Test
    fun areasNarrowerThanTheGapAreTooSmall() {
        val edges = listOf(
            FillFinder.Edge(floatArrayOf(-60f, 0f, 160f, 0f), 2f),
            FillFinder.Edge(floatArrayOf(-60f, 6f, 160f, 6f), 2f),
        )
        assertSame(FillFinder.Result.TooSmall, fill(edges, 50f, 3f))
    }

    @Test
    fun simplifyingKeepsTheCorners() {
        // A 10x10 square with a point every unit along its edges.
        val pts = ArrayList<Float>()
        for (i in 0 until 10) { pts += i.toFloat(); pts += 0f }
        for (i in 0 until 10) { pts += 10f; pts += i.toFloat() }
        for (i in 10 downTo 1) { pts += i.toFloat(); pts += 10f }
        for (i in 10 downTo 1) { pts += 0f; pts += i.toFloat() }
        val simple = FillFinder.simplify(pts.toFloatArray(), 0.5f)
        assertEquals(4, simple.size / 2)
        assertEquals(100f, kotlin.math.abs(FillFinder.area(simple)), 0.01f)
    }

    @Test
    fun fillLayersGoUnderTheCurrentLayer() {
        val d = Drawing.new()
        val lines = d.activeLayer
        val withFill = d.addShapesLayer(0xFFFF0000.toInt(), below = true)
        assertEquals(listOf("Fill 1", "Layer 1"), withFill.layers.map { it.name })
        assertTrue(withFill.activeLayer.isShapes)
        assertEquals(lines.id, withFill.nearestLayer(LayerKind.Lines)?.id)
        assertEquals(withFill.activeLayerId, withFill.nearestLayer(LayerKind.Shapes)?.id)
        assertEquals(null, withFill.nearestLayer(LayerKind.Text))
    }

    @Test
    fun erasersRemoveWholeFills() {
        val shape = (fill(box(0f, 0f, 100f, 100f), 50f, 50f) as FillFinder.Result.Filled).shape
        val d = Drawing.new().addShapesLayer(0xFFFF0000.toInt()).let { it.addShape(shape) }
        for (mode in EraseMode.entries) {
            assertTrue(Eraser.erase(d, d.activeLayerId, 50f, 50f, 51f, 50f, 2f, mode).activeLayer.shapes.isEmpty())
        }
        assertSame(d, Eraser.erase(d, d.activeLayerId, 140f, 140f, 141f, 140f, 2f, EraseMode.RubOut))
    }

    @Test
    fun fillsSaveAndOpenAgain() {
        val shape = (fill(box(0f, 0f, 100f, 100f) + box(40f, 40f, 60f, 60f), 20f, 20f) as FillFinder.Result.Filled).shape
        val d = Drawing.new().addShapesLayer(0x80FF0000.toInt(), below = true).addShape(shape)
        val svg = SvgFormat.write(d, "t")
        assertTrue(svg.contains("""fill-rule="evenodd""""))
        val loaded = SvgFormat.read(svg.byteInputStream()).drawing
        val layer = loaded.layers.first()
        assertTrue(layer.isShapes)
        assertEquals("Fill 1", layer.name)
        assertEquals(0x80.toFloat(), (layer.color ushr 24).toFloat(), 1f)
        val back = layer.shapes.single()
        assertEquals(shape.loops.size, back.loops.size)
        for ((a, b) in shape.loops.zip(back.loops)) org.junit.Assert.assertArrayEquals(a, b, 0.01f)
        assertTrue(back.contains(20f, 20f))
    }
}
