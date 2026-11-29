package app.drawingapp.model

import java.util.concurrent.atomic.AtomicLong

/** Unique ids for strokes and layers within a running app. */
object Ids {
    private val counter = AtomicLong(System.currentTimeMillis())
    fun next(): Long = counter.incrementAndGet()
}

/** An axis-aligned rectangle in world (canvas) coordinates. */
data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f

    fun union(other: Bounds) = Bounds(
        minOf(left, other.left), minOf(top, other.top),
        maxOf(right, other.right), maxOf(bottom, other.bottom),
    )

    fun inflate(amount: Float) = Bounds(left - amount, top - amount, right + amount, bottom + amount)
}

/**
 * One pen line. Points are stored as x0,y0,x1,y1,... in world coordinates.
 * Strokes are immutable, so they can be shared freely between undo steps.
 * Identity (not contents) is what matters, so this is deliberately not a data class.
 */
class Stroke(
    val points: FloatArray,
    /** ARGB colour. */
    val color: Int,
    /** Line width in world units. */
    val width: Float,
    val id: Long = Ids.next(),
) {
    init {
        require(points.size >= 2 && points.size % 2 == 0) { "A stroke needs at least one x,y point" }
    }

    val pointCount: Int get() = points.size / 2

    /** Bounds including the line thickness. */
    val bounds: Bounds by lazy {
        var l = Float.POSITIVE_INFINITY
        var t = Float.POSITIVE_INFINITY
        var r = Float.NEGATIVE_INFINITY
        var b = Float.NEGATIVE_INFINITY
        for (i in points.indices step 2) {
            val x = points[i]
            val y = points[i + 1]
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            if (y > b) b = y
        }
        Bounds(l, t, r, b).inflate(width / 2f)
    }
}

data class Layer(
    val name: String,
    val strokes: List<Stroke> = emptyList(),
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val id: Long = Ids.next(),
)

/** The whole document: an ordered list of layers (first = bottom). */
data class Drawing(
    val layers: List<Layer>,
    val activeLayerId: Long,
) {
    init {
        require(layers.any { it.id == activeLayerId }) { "Active layer must be one of the layers" }
    }

    val activeLayer: Layer get() = layers.first { it.id == activeLayerId }

    fun addStroke(stroke: Stroke, layerId: Long = activeLayerId): Drawing =
        copy(layers = layers.map { if (it.id == layerId) it.copy(strokes = it.strokes + stroke) else it })

    /** Bounds of everything drawn on visible layers, or null if nothing is drawn. */
    fun contentBounds(): Bounds? =
        layers.asSequence()
            .filter { it.visible }
            .flatMap { it.strokes.asSequence() }
            .map { it.bounds }
            .reduceOrNull { a, b -> a.union(b) }

    companion object {
        fun new(): Drawing {
            val layer = Layer(name = "Layer 1")
            return Drawing(layers = listOf(layer), activeLayerId = layer.id)
        }
    }
}
