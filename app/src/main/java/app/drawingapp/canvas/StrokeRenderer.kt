package app.drawingapp.canvas

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import app.drawingapp.model.Bounds
import app.drawingapp.model.Drawing
import app.drawingapp.model.Layer
import app.drawingapp.model.LayerImage
import app.drawingapp.model.Shape
import app.drawingapp.model.Stroke
import app.drawingapp.model.TextLayout
import java.util.WeakHashMap

/**
 * Draws strokes onto an Android canvas (already transformed to world coordinates).
 * An instance isn't thread-safe: use [Main] on the main thread (canvas and thumbnails),
 * and a separate instance for background work such as saving thumbnails.
 */
class StrokeRenderer {
    companion object {
        /** The instance for main-thread drawing. */
        val Main = StrokeRenderer()
    }

    private val pathCache = WeakHashMap<Stroke, Path>()

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    /**
     * Draws a layer's lines in the layer's style, skipping any outside [visible] (if given).
     * [minWidth] keeps very thin lines visible when drawn very small, e.g. in thumbnails.
     */
    fun drawStrokes(canvas: Canvas, layer: Layer, visible: Bounds? = null, minWidth: Float = 0f) {
        val width = maxOf(layer.lineWidth, minWidth)
        val pad = width / 2f
        for (stroke in layer.strokes) {
            if (visible != null && !intersects(stroke.pointBounds, pad, visible)) continue
            drawStroke(canvas, stroke, layer.color, width)
        }
    }

    fun drawStroke(canvas: Canvas, stroke: Stroke, color: Int, width: Float) {
        if (stroke.pointCount == 1) {
            dotPaint.color = color
            canvas.drawCircle(stroke.points[0], stroke.points[1], width / 2f, dotPaint)
            return
        }
        val path = pathCache.getOrPut(stroke) { StrokePaths.build(stroke.points, stroke.points.size) }
        strokePaint.color = color
        strokePaint.strokeWidth = width
        canvas.drawPath(path, strokePaint)
    }

    /** Draws all visible layers in order, each with its opacity. */
    fun drawLayers(canvas: Canvas, drawing: Drawing, minWidth: Float = 0f, includePictures: Boolean = true) {
        for (layer in drawing.layers) {
            if (!layer.visible) continue
            val image = layer.image
            if (image != null) {
                if (includePictures) drawPicture(canvas, image, layer.opacity)
                continue
            }
            if (layer.isEmpty) continue
            val translucent = layer.opacity < 1f
            if (translucent) canvas.saveLayerAlpha(null, (layer.opacity * 255).toInt())
            drawContent(canvas, layer, minWidth = minWidth)
            if (translucent) canvas.restore()
        }
    }

    /**
     * Draws a Lines, Text or Shapes layer's content (not its opacity), skipping anything outside
     * [visible]. [hiddenTextId] leaves out one piece of text, e.g. while it's being edited on top.
     */
    fun drawContent(canvas: Canvas, layer: Layer, visible: Bounds? = null, minWidth: Float = 0f, hiddenTextId: Long? = null) {
        when {
            layer.isText -> drawTexts(canvas, layer, visible, hiddenTextId)
            layer.isLines -> drawStrokes(canvas, layer, visible, minWidth)
            layer.isShapes -> drawShapes(canvas, layer, visible)
        }
    }

    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shapePaths = WeakHashMap<Shape, Path>()

    fun drawShapes(canvas: Canvas, layer: Layer, visible: Bounds? = null) {
        shapePaint.color = layer.color
        for (shape in layer.shapes) {
            if (visible != null && !intersects(shape.bounds, 0f, visible)) continue
            val path = shapePaths.getOrPut(shape) {
                Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    for (loop in shape.loops) {
                        moveTo(loop[0], loop[1])
                        for (i in 2 until loop.size step 2) lineTo(loop[i], loop[i + 1])
                        close()
                    }
                }
            }
            canvas.drawPath(path, shapePaint)
        }
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)

    fun drawTexts(canvas: Canvas, layer: Layer, visible: Bounds? = null, hiddenTextId: Long? = null) {
        val style = layer.textStyle
        TextFonts.apply(textPaint, style)
        textPaint.color = layer.color
        for (item in layer.texts) {
            if (item.id == hiddenTextId) continue
            if (visible != null && !intersects(layer.textBounds(item), 0f, visible)) continue
            for ((index, line) in item.lines.withIndex()) {
                canvas.drawText(line, item.x, TextLayout.baseline(item, style, index), textPaint)
            }
        }
    }

    private val picturePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val pictureRect = RectF()

    /** Draws a picture where it's placed, at [opacity]. */
    fun drawPicture(canvas: Canvas, image: LayerImage, opacity: Float) {
        val bitmap = PictureCache.bitmap(image) ?: return
        pictureRect.set(image.x, image.y, image.x + image.width, image.y + image.height)
        picturePaint.alpha = (opacity * 255).toInt().coerceIn(0, 255)
        canvas.drawBitmap(bitmap, null, pictureRect, picturePaint)
    }

    /** Draws an unfinished line straight from its points (not cached, since it changes every frame). */
    fun drawLive(canvas: Canvas, points: FloatArray, size: Int, color: Int, width: Float, scratch: Path) {
        if (size == 2) {
            dotPaint.color = color
            canvas.drawCircle(points[0], points[1], width / 2f, dotPaint)
            return
        }
        StrokePaths.build(points, size, scratch)
        strokePaint.color = color
        strokePaint.strokeWidth = width
        canvas.drawPath(scratch, strokePaint)
    }

    /** True if [a], grown by [pad] on every side, overlaps [b]. */
    private fun intersects(a: Bounds, pad: Float, b: Bounds) =
        a.left - pad <= b.right && a.right + pad >= b.left && a.top - pad <= b.bottom && a.bottom + pad >= b.top
}
