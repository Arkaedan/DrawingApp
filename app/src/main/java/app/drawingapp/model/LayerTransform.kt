package app.drawingapp.model

/**
 * Scales everything on a layer by [scale] (about the origin), then moves it by ([dx], [dy]).
 * Line thickness and text size scale too, so it all looks the same, just bigger or smaller.
 */
fun Layer.transformed(scale: Float, dx: Float, dy: Float): Layer {
    if (scale == 1f && dx == 0f && dy == 0f) return this
    fun map(points: FloatArray) = FloatArray(points.size) { i ->
        if (i % 2 == 0) points[i] * scale + dx else points[i] * scale + dy
    }
    return copy(
        strokes = strokes.map { Stroke(map(it.points)) },
        lineWidth = lineWidth * scale,
        texts = texts.map { TextItem(it.text, it.x * scale + dx, it.y * scale + dy) },
        textStyle = textStyle.copy(size = textStyle.size * scale),
        shapes = shapes.map { shape -> Shape(shape.loops.map { map(it) }) },
        image = image?.let { it.movedTo(it.x * scale + dx, it.y * scale + dy, it.width * scale, it.height * scale) },
    )
}

/** Bounds of everything on [layers] (hidden ones too), or null if they're all empty. */
fun boundsOf(layers: List<Layer>): Bounds? = layers.mapNotNull { it.contentBounds() }.reduceOrNull { a, b -> a.union(b) }

/** Where imported layers go: how much to scale them and where to move them. */
object Placement {

    /**
     * For a new drawing: tiny files (icons are often 24 units across) are enlarged so their
     * longer side is [comfortable] units, so pen sizes and zoom feel normal. Others keep their size.
     */
    fun forNewDrawing(layers: List<Layer>, comfortable: Float = 1000f): List<Layer> {
        val b = boundsOf(layers) ?: return layers
        val longest = maxOf(b.width, b.height)
        if (longest <= 0f || longest >= 200f) return layers
        val scale = comfortable / longest
        return layers.map { it.transformed(scale, 0f, 0f) }
    }

    /** For adding to a drawing: scaled to fill most of [view] (what's on screen) and centred in it. */
    fun intoView(layers: List<Layer>, view: Bounds, fraction: Float = 0.8f): List<Layer> {
        val b = boundsOf(layers) ?: return layers
        val scale = minOf(
            view.width * fraction / b.width.coerceAtLeast(1e-3f),
            view.height * fraction / b.height.coerceAtLeast(1e-3f),
        )
        val dx = view.centerX - b.centerX * scale
        val dy = view.centerY - b.centerY * scale
        return layers.map { it.transformed(scale, dx, dy) }
    }
}
