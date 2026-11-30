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
 * Its colour and thickness come from the layer it's on (see [Layer.color], [Layer.lineWidth]).
 * Strokes are immutable, so they can be shared freely between undo steps.
 * Identity (not contents) is what matters, so this is deliberately not a data class.
 */
class Stroke(
    val points: FloatArray,
    val id: Long = Ids.next(),
) {
    init {
        require(points.size >= 2 && points.size % 2 == 0) { "A stroke needs at least one x,y point" }
    }

    val pointCount: Int get() = points.size / 2

    /** Bounds of the centre line, not counting the line thickness (see [Layer.strokeBounds]). */
    val pointBounds: Bounds by lazy {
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
        Bounds(l, t, r, b)
    }
}

/**
 * A picture placed on the canvas (e.g. a photo to trace over).
 * [bytes] is the encoded image (PNG or JPEG); the rest says where it sits in world coordinates.
 * Moving it makes a new [LayerImage] that shares the same bytes.
 */
class LayerImage(
    val bytes: ByteArray,
    val mimeType: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
) {
    val bounds: Bounds get() = Bounds(x, y, x + width, y + height)

    fun movedTo(x: Float, y: Float, width: Float, height: Float) = LayerImage(bytes, mimeType, x, y, width, height)
}

/**
 * A layer holds either lines ([strokes]) or one [image]. Picture layers can't be drawn on,
 * which keeps a tracing picture from being changed by accident.
 *
 * Style belongs to the layer: every line on it has the same [color] and [lineWidth].
 * A different colour goes on a different layer.
 */
data class Layer(
    val name: String,
    val strokes: List<Stroke> = emptyList(),
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val id: Long = Ids.next(),
    val image: LayerImage? = null,
    /** ARGB colour of every line on this layer. */
    val color: Int = DEFAULT_COLOR,
    /** Thickness of every line on this layer, in world units. */
    val lineWidth: Float = DEFAULT_LINE_WIDTH,
) {
    val isPicture: Boolean get() = image != null

    /** Bounds of one of this layer's lines, including its thickness. */
    fun strokeBounds(stroke: Stroke): Bounds = stroke.pointBounds.inflate(lineWidth / 2f)

    /** Bounds of everything on this layer, or null if it's empty. */
    fun contentBounds(): Bounds? =
        image?.bounds ?: strokes.asSequence().map { it.pointBounds }.reduceOrNull { a, b -> a.union(b) }?.inflate(lineWidth / 2f)

    companion object {
        const val DEFAULT_COLOR = 0xFF000000.toInt()
        const val DEFAULT_LINE_WIDTH = 8f
    }
}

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

    /**
     * Bounds of everything on visible layers (or all layers), or null if there's nothing.
     * Pictures count too, unless [includePictures] is false.
     */
    fun contentBounds(includeHidden: Boolean = false, includePictures: Boolean = true): Bounds? =
        layers.asSequence()
            .filter { includeHidden || it.visible }
            .filter { includePictures || !it.isPicture }
            .mapNotNull { it.contentBounds() }
            .reduceOrNull { a, b -> a.union(b) }

    val hasPictures: Boolean get() = layers.any { it.isPicture }

    fun layer(id: Long): Layer? = layers.firstOrNull { it.id == id }

    // ---- Pictures ----

    /**
     * Adds a picture on its own layer at the bottom of the stack, behind everything, so you can
     * trace over it straight away without it covering any of your lines. The active layer stays
     * the same. (It can be moved up in the Layers panel if wanted.)
     */
    fun addPicture(image: LayerImage, opacity: Float = 0.5f): Pair<Drawing, Long> {
        val number = layers.count { it.isPicture } + 1
        val layer = Layer(name = "Picture $number", image = image, opacity = opacity)
        return copy(layers = listOf(layer) + layers) to layer.id
    }

    fun movePicture(layerId: Long, x: Float, y: Float, width: Float, height: Float): Drawing =
        updateLayer(layerId) { layer ->
            val image = layer.image ?: return@updateLayer layer
            layer.copy(image = image.movedTo(x, y, width, height))
        }

    // ---- Layer operations. Each returns the same instance when nothing changes. ----

    /** Adds a new empty layer just above the active one, in the given style, and makes it active. */
    fun addLayer(color: Int = activeLayer.color, lineWidth: Float = activeLayer.lineWidth): Drawing {
        val layer = Layer(name = "Layer ${nextLayerNumber()}", color = color, lineWidth = lineWidth)
        val index = layers.indexOfFirst { it.id == activeLayerId } + 1
        val newLayers = layers.toMutableList().apply { add(index, layer) }
        return copy(layers = newLayers, activeLayerId = layer.id)
    }

    /**
     * Deletes a layer. The last remaining layer can't be deleted.
     * If the active layer is deleted, the one below it (or above, if it was the bottom) becomes active.
     */
    fun deleteLayer(id: Long): Drawing {
        if (layers.size <= 1) return this
        val index = layers.indexOfFirst { it.id == id }
        if (index < 0) return this
        val remaining = layers.filterNot { it.id == id }
        val newActive = if (id == activeLayerId) remaining[(index - 1).coerceAtLeast(0)].id else activeLayerId
        return Drawing(remaining, newActive)
    }

    /** Moves a layer up (positive [by]) or down (negative) in the stack. */
    fun moveLayer(id: Long, by: Int): Drawing {
        val index = layers.indexOfFirst { it.id == id }
        val target = index + by
        if (index < 0 || target !in layers.indices || by == 0) return this
        val newLayers = layers.toMutableList()
        newLayers.add(target, newLayers.removeAt(index))
        return copy(layers = newLayers)
    }

    fun selectLayer(id: Long): Drawing =
        if (id == activeLayerId || layer(id) == null) this else copy(activeLayerId = id)

    fun renameLayer(id: Long, name: String): Drawing {
        val clean = name.trim()
        if (clean.isEmpty()) return this
        return updateLayer(id) { it.copy(name = clean) }
    }

    fun setLayerVisible(id: Long, visible: Boolean) = updateLayer(id) { it.copy(visible = visible) }

    /** Recolours every line on a layer. */
    fun setLayerColor(id: Long, color: Int) = updateLayer(id) { if (it.isPicture) it else it.copy(color = color) }

    /** Changes the thickness of every line on a layer (the lines keep their shape). */
    fun setLayerLineWidth(id: Long, width: Float) =
        updateLayer(id) { if (it.isPicture || width <= 0f) it else it.copy(lineWidth = width) }

    fun setLayerOpacity(id: Long, opacity: Float) = updateLayer(id) { it.copy(opacity = opacity.coerceIn(0f, 1f)) }

    private fun updateLayer(id: Long, transform: (Layer) -> Layer): Drawing {
        var changed = false
        val newLayers = layers.map {
            if (it.id != id) return@map it
            val updated = transform(it)
            if (updated != it) changed = true
            updated
        }
        return if (changed) copy(layers = newLayers) else this
    }

    /** One more than the highest "Layer N" name in use, so new names don't repeat. */
    private fun nextLayerNumber(): Int {
        val pattern = Regex("""^Layer (\d+)$""")
        val highest = layers.mapNotNull { pattern.find(it.name)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return maxOf(highest, layers.count { !it.isPicture }) + 1
    }

    companion object {
        fun new(color: Int = Layer.DEFAULT_COLOR, lineWidth: Float = Layer.DEFAULT_LINE_WIDTH): Drawing {
            val layer = Layer(name = "Layer 1", color = color, lineWidth = lineWidth)
            return Drawing(layers = listOf(layer), activeLayerId = layer.id)
        }
    }
}
