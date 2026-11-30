package app.drawingapp.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.os.SystemClock
import android.util.Log
import app.drawingapp.model.Bounds
import app.drawingapp.model.Drawing
import app.drawingapp.model.DrawingChange
import app.drawingapp.model.DrawingDiff
import app.drawingapp.model.Layer
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Keeps ready-made pictures of a big drawing so the screen doesn't have to redraw thousands of
 * lines every frame. Two pictures: the layers up to and including the active one ("below"), and
 * the layers above it ("above"), so a line being drawn appears in the right place in the stack.
 *
 * When lines are added or erased, only the area that changed is redrawn.
 * Main thread only.
 */
class LayerCache {
    private var below: Bitmap? = null
    private var above: Bitmap? = null
    private var cachedDrawing: Drawing? = null
    private var hiddenTextId: Long? = null

    /** The pan/zoom the pictures were drawn at, or null if there's nothing cached. */
    var viewport: Viewport? = null
        private set

    private val renderer = StrokeRenderer()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /**
     * Brings the pictures up to date for this drawing, view and size.
     * [hiddenText] is a piece of text to leave out (it's being edited on top).
     */
    fun update(drawing: Drawing, vp: Viewport, width: Int, height: Int, hiddenText: Long? = null) {
        if (width <= 0 || height <= 0) return
        var full = false
        if (below?.width != width || below?.height != height) {
            below = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            above = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            full = true
        }
        val previous = cachedDrawing
        val change = when {
            full || previous == null || viewport != vp || hiddenText != hiddenTextId -> DrawingChange.Everything
            else -> DrawingDiff.compare(previous, drawing)
        }
        hiddenTextId = hiddenText
        when (change) {
            DrawingChange.None -> Unit
            DrawingChange.Everything -> renderAll(drawing, vp)
            is DrawingChange.Region -> renderRegion(drawing, vp, change.bounds)
        }
        cachedDrawing = drawing
        viewport = vp
    }

    fun drawBelow(canvas: Canvas) {
        below?.let { canvas.drawBitmap(it, 0f, 0f, null) }
    }

    fun drawAbove(canvas: Canvas) {
        above?.let { canvas.drawBitmap(it, 0f, 0f, null) }
    }

    /**
     * While panning/zooming, slide and scale the existing pictures instead of redrawing.
     * (Edges may be blank and zoomed lines a little soft until the fingers lift.)
     */
    fun drawMoved(canvas: Canvas, vp: Viewport) {
        val from = viewport ?: return
        val k = vp.scale / from.scale
        canvas.save()
        canvas.translate(vp.offsetX - from.offsetX * k, vp.offsetY - from.offsetY * k)
        canvas.scale(k, k)
        below?.let { canvas.drawBitmap(it, 0f, 0f, bitmapPaint) }
        above?.let { canvas.drawBitmap(it, 0f, 0f, bitmapPaint) }
        canvas.restore()
    }

    /** Frees the pictures (e.g. when the drawing is small enough not to need them). */
    fun clear() {
        below = null
        above = null
        cachedDrawing = null
        viewport = null
    }

    private fun split(drawing: Drawing): Pair<List<Layer>, List<Layer>> {
        val activeIndex = drawing.layers.indexOfFirst { it.id == drawing.activeLayerId }.coerceAtLeast(0)
        return drawing.layers.subList(0, activeIndex + 1) to drawing.layers.subList(activeIndex + 1, drawing.layers.size)
    }

    private fun renderAll(drawing: Drawing, vp: Viewport) {
        val start = SystemClock.uptimeMillis()
        val (lower, upper) = split(drawing)
        val visible = Bounds(vp.toWorldX(0f), vp.toWorldY(0f), vp.toWorldX(below!!.width.toFloat()), vp.toWorldY(below!!.height.toFloat()))
        render(below!!, lower, vp, visible, clip = null)
        render(above!!, upper, vp, visible, clip = null)
        Log.d(TAG, "Full redraw took ${SystemClock.uptimeMillis() - start} ms")
    }

    private fun renderRegion(drawing: Drawing, vp: Viewport, world: Bounds) {
        // A little extra so anti-aliased edges are fully redrawn.
        val area = world.inflate(2f / vp.scale)
        val left = floor(vp.toScreenX(area.left))
        val top = floor(vp.toScreenY(area.top))
        val right = ceil(vp.toScreenX(area.right))
        val bottom = ceil(vp.toScreenY(area.bottom))
        val (lower, upper) = split(drawing)
        val clip = floatArrayOf(left, top, right, bottom)
        render(below!!, lower, vp, area, clip)
        render(above!!, upper, vp, area, clip)
    }

    /** Draws [layers] into [bitmap]; if [clip] (screen rectangle) is given, only that part is cleared and redrawn. */
    private fun render(bitmap: Bitmap, layers: List<Layer>, vp: Viewport, visible: Bounds, clip: FloatArray?) {
        val canvas = Canvas(bitmap)
        if (clip != null) canvas.clipRect(clip[0], clip[1], clip[2], clip[3])
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        canvas.translate(vp.offsetX, vp.offsetY)
        canvas.scale(vp.scale, vp.scale)
        for (layer in layers) {
            if (!layer.visible) continue
            val image = layer.image
            if (image != null) {
                renderer.drawPicture(canvas, image, layer.opacity)
                continue
            }
            if (layer.isEmpty) continue
            val translucent = layer.opacity < 1f
            if (translucent) canvas.saveLayerAlpha(null, (layer.opacity * 255).toInt())
            renderer.drawContent(canvas, layer, visible, hiddenTextId = hiddenTextId)
            if (translucent) canvas.restore()
        }
    }

    private companion object {
        const val TAG = "LayerCache"
    }
}
