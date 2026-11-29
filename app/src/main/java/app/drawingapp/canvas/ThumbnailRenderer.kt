package app.drawingapp.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import app.drawingapp.model.Drawing
import kotlin.math.min

/** Renders a whole drawing (visible layers) into a small picture for the gallery. Safe on any thread. */
object ThumbnailRenderer {
    const val WIDTH = 480
    const val HEIGHT = 320

    fun render(drawing: Drawing): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val bounds = drawing.contentBounds() ?: return bitmap

        val padding = 16f
        val scale = min(
            (WIDTH - 2 * padding) / bounds.width.coerceAtLeast(1f),
            (HEIGHT - 2 * padding) / bounds.height.coerceAtLeast(1f),
        ).coerceAtMost(2f)
        canvas.translate(WIDTH / 2f, HEIGHT / 2f)
        canvas.scale(scale, scale)
        canvas.translate(-bounds.centerX, -bounds.centerY)

        // A private renderer: this may run on a background thread.
        val renderer = StrokeRenderer()
        for (layer in drawing.layers) {
            if (!layer.visible || layer.strokes.isEmpty()) continue
            val translucent = layer.opacity < 1f
            if (translucent) canvas.saveLayerAlpha(null, (layer.opacity * 255).toInt())
            renderer.drawStrokes(canvas, layer.strokes, minWidth = 1f / scale)
            if (translucent) canvas.restore()
        }
        return bitmap
    }
}
