package app.drawingapp.model

import app.drawingapp.storage.SvgFormat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureTest {
    private val bytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
    private fun image() = LayerImage(bytes, "image/png", x = 10f, y = 20f, width = 300f, height = 200f)

    @Test
    fun pictureGoesToTheBottomAndTheActiveLayerStaysActive() {
        val start = Drawing.new().addLayer() // Layer 1, Layer 2 (active)
        val (d, pictureId) = start.addPicture(image())
        assertEquals(listOf("Picture 1", "Layer 1", "Layer 2"), d.layers.map { it.name })
        assertEquals(start.activeLayerId, d.activeLayerId)
        assertTrue(d.layer(pictureId)!!.isPicture)
        assertEquals(0.5f, d.layer(pictureId)!!.opacity, 1e-6f)
    }

    @Test
    fun movingAPictureKeepsItsBytes() {
        val (d, id) = Drawing.new().addPicture(image())
        val moved = d.movePicture(id, 50f, 60f, 600f, 400f)
        val img = moved.layer(id)!!.image!!
        assertEquals(Bounds(50f, 60f, 650f, 460f), img.bounds)
        assertSame(bytes, img.bytes)
    }

    @Test
    fun contentBoundsCanLeaveOutPictures() {
        val (d, _) = Drawing.new().addPicture(image())
        assertEquals(Bounds(10f, 20f, 310f, 220f), d.contentBounds())
        assertEquals(null, d.contentBounds(includePictures = false))
    }

    @Test
    fun newDrawingLayersAreNumberedIgnoringPictures() {
        val (d, _) = Drawing.new().addPicture(image())
        assertEquals("Layer 2", d.addLayer().activeLayer.name)
    }

    @Test
    fun picturesSurviveSavingAndLoading() {
        val (d, id) = Drawing.new().addPicture(image())
        val loaded = SvgFormat.read(SvgFormat.write(d, "With picture").byteInputStream()).drawing
        val picture = loaded.layers.first { it.isPicture }
        assertEquals("Picture 1", picture.name)
        assertEquals(0.5f, picture.opacity, 1e-3f)
        assertNotNull(picture.image)
        val img = picture.image!!
        assertArrayEquals(bytes, img.bytes)
        assertEquals("image/png", img.mimeType)
        assertEquals(d.layer(id)!!.image!!.bounds, img.bounds)
        // The drawing layer is still the active one.
        assertEquals("Layer 1", loaded.activeLayer.name)
    }

    @Test
    fun exportsCanLeavePicturesOut() {
        val (d, _) = Drawing.new()
            .addStroke(Stroke(floatArrayOf(0f, 0f, 5f, 5f), 0xFF000000.toInt(), 2f))
            .addPicture(image())
        val without = SvgFormat.write(d, "t", includeAppData = false, includePictures = false)
        assertFalse(without.contains("<image"))
        val with = SvgFormat.write(d, "t", includeAppData = false, includePictures = true)
        assertTrue(with.contains("""<image x="10" y="20" width="300" height="200""""))
        assertTrue(with.contains("xlink:href=\"data:image/png;base64,"))
    }
}
