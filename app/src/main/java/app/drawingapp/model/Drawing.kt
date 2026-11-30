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

/** What a layer holds. Each tool works on its own kind of layer. */
enum class LayerKind {
    /** Pen lines ([Layer.strokes]). */
    Lines,

    /** Pieces of text ([Layer.texts]). */
    Text,

    /** Filled areas made with the Fill tool ([Layer.shapes]). */
    Shapes,

    /** One picture to trace over ([Layer.image]). Can't be drawn on or erased. */
    Picture,
}

/**
 * A layer holds lines ([strokes]), text ([texts]), filled areas ([shapes]) or one [image],
 * depending on its [kind].
 * Picture layers can't be drawn on, which keeps a tracing picture from being changed by accident.
 *
 * Style belongs to the layer: everything on it has the same [color], every line the same
 * [lineWidth], every piece of text the same [textStyle]. A different style goes on a different layer.
 */
data class Layer(
    val name: String,
    val strokes: List<Stroke> = emptyList(),
    val visible: Boolean = true,
    val opacity: Float = 1f,
    val id: Long = Ids.next(),
    val image: LayerImage? = null,
    /** ARGB colour of everything on this layer. */
    val color: Int = DEFAULT_COLOR,
    /** Thickness of every line on this layer, in world units. */
    val lineWidth: Float = DEFAULT_LINE_WIDTH,
    val kind: LayerKind = if (image != null) LayerKind.Picture else LayerKind.Lines,
    val texts: List<TextItem> = emptyList(),
    val textStyle: TextStyle = TextStyle.Default,
    val shapes: List<Shape> = emptyList(),
) {
    init {
        require((kind == LayerKind.Picture) == (image != null)) { "Picture layers (and only they) have an image" }
        require(kind == LayerKind.Lines || strokes.isEmpty()) { "Only Lines layers hold lines" }
        require(kind == LayerKind.Text || texts.isEmpty()) { "Only Text layers hold text" }
        require(kind == LayerKind.Shapes || shapes.isEmpty()) { "Only Shapes layers hold filled areas" }
    }

    val isPicture: Boolean get() = kind == LayerKind.Picture
    val isText: Boolean get() = kind == LayerKind.Text
    val isLines: Boolean get() = kind == LayerKind.Lines
    val isShapes: Boolean get() = kind == LayerKind.Shapes

    val isEmpty: Boolean get() = strokes.isEmpty() && texts.isEmpty() && shapes.isEmpty() && image == null

    /** Bounds of one of this layer's lines, including its thickness. */
    fun strokeBounds(stroke: Stroke): Bounds = stroke.pointBounds.inflate(lineWidth / 2f)

    /** Bounds of one of this layer's pieces of text. */
    fun textBounds(item: TextItem): Bounds = TextLayout.bounds(item, textStyle)

    /** Bounds of everything on this layer, or null if it's empty. */
    fun contentBounds(): Bounds? = when (kind) {
        LayerKind.Picture -> image?.bounds
        LayerKind.Text -> texts.asSequence().map { textBounds(it) }.reduceOrNull { a, b -> a.union(b) }
        LayerKind.Shapes -> shapes.asSequence().map { it.bounds }.reduceOrNull { a, b -> a.union(b) }
        LayerKind.Lines ->
            strokes.asSequence().map { it.pointBounds }.reduceOrNull { a, b -> a.union(b) }?.inflate(lineWidth / 2f)
    }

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

    // ---- Fills ----

    /** Adds a filled area to a Shapes layer. */
    fun addShape(shape: Shape, layerId: Long = activeLayerId): Drawing =
        updateLayer(layerId) { if (it.isShapes) it.copy(shapes = it.shapes + shape) else it }

    // ---- Text ----

    /** Adds a piece of text to a Text layer. Blank text isn't added. */
    fun addText(item: TextItem, layerId: Long = activeLayerId): Drawing {
        if (item.text.isBlank()) return this
        return updateLayer(layerId) { if (it.isText) it.copy(texts = it.texts + item) else it }
    }

    /**
     * Replaces the piece of text with the same id as [item] (changed words or position).
     * Blank text removes it, since empty text can't be seen.
     */
    fun updateText(layerId: Long, item: TextItem): Drawing {
        if (item.text.isBlank()) return removeText(layerId, item.id)
        return updateLayer(layerId) { layer ->
            if (layer.texts.none { it.id == item.id }) return@updateLayer layer
            val old = layer.texts.first { it.id == item.id }
            if (old.text == item.text && old.x == item.x && old.y == item.y) return@updateLayer layer
            layer.copy(texts = layer.texts.map { if (it.id == item.id) item else it })
        }
    }

    fun removeText(layerId: Long, textId: Long): Drawing =
        updateLayer(layerId) { layer -> layer.copy(texts = layer.texts.filterNot { it.id == textId }) }

    /** The topmost piece of text on a visible Text layer within [slop] of (x, y), with its layer. */
    fun textAt(x: Float, y: Float, slop: Float = 0f): Pair<Layer, TextItem>? {
        for (layer in layers.asReversed()) {
            if (!layer.visible || !layer.isText) continue
            for (item in layer.texts.asReversed()) {
                val b = layer.textBounds(item).inflate(slop)
                if (x >= b.left && x <= b.right && y >= b.top && y <= b.bottom) return layer to item
            }
        }
        return null
    }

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

    /** Adds a new empty Lines layer just above the active one, in the given style, and makes it active. */
    fun addLayer(color: Int = activeLayer.color, lineWidth: Float = activeLayer.lineWidth): Drawing =
        insertAboveActive(Layer(name = "Layer ${nextNumber("Layer")}", color = color, lineWidth = lineWidth))

    /** Adds a new empty Text layer just above the active one, in the given style, and makes it active. */
    fun addTextLayer(color: Int, style: TextStyle): Drawing =
        insertAboveActive(
            Layer(name = "Text ${nextNumber("Text")}", kind = LayerKind.Text, color = color, textStyle = style),
        )

    /**
     * Adds a new empty Shapes (fill) layer and makes it active: just below the active layer if
     * [below] (so fills sit under the lines), otherwise just above it.
     */
    fun addShapesLayer(color: Int, below: Boolean = false): Drawing {
        val layer = Layer(name = "Fill ${nextNumber("Fill")}", kind = LayerKind.Shapes, color = color)
        return if (below) insertAt(layers.indexOfFirst { it.id == activeLayerId }, layer) else insertAboveActive(layer)
    }

    private fun insertAboveActive(layer: Layer): Drawing = insertAt(layers.indexOfFirst { it.id == activeLayerId } + 1, layer)

    /** Adds [newLayers] (bottom first) just above the active layer; the top one becomes active. */
    fun addLayers(newLayers: List<Layer>): Drawing {
        if (newLayers.isEmpty()) return this
        val index = layers.indexOfFirst { it.id == activeLayerId } + 1
        val combined = layers.toMutableList().apply { addAll(index, newLayers) }
        return copy(layers = combined, activeLayerId = newLayers.last().id)
    }

    private fun insertAt(index: Int, layer: Layer): Drawing {
        val newLayers = layers.toMutableList().apply { add(index.coerceIn(0, size), layer) }
        return copy(layers = newLayers, activeLayerId = layer.id)
    }

    /**
     * The nearest visible layer of [kind] to the active one (looking up the stack first, then
     * down), or null if there's none. The active layer counts if it's that kind.
     */
    fun nearestLayer(kind: LayerKind): Layer? {
        val index = layers.indexOfFirst { it.id == activeLayerId }
        if (layers[index].kind == kind) return layers[index]
        val above = (index + 1 until layers.size).map { layers[it] }
        val below = (index - 1 downTo 0).map { layers[it] }
        return (above + below).firstOrNull { it.kind == kind && it.visible }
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

    /** Recolours everything on a layer. */
    fun setLayerColor(id: Long, color: Int) = updateLayer(id) { if (it.isPicture) it else it.copy(color = color) }

    /** Changes the thickness of every line on a Lines layer (the lines keep their shape). */
    fun setLayerLineWidth(id: Long, width: Float) =
        updateLayer(id) { if (!it.isLines || width <= 0f) it else it.copy(lineWidth = width) }

    /** Changes the font, size or boldness of every piece of text on a Text layer. */
    fun setLayerTextStyle(id: Long, style: TextStyle) =
        updateLayer(id) { if (!it.isText || style.size <= 0f) it else it.copy(textStyle = style) }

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

    /**
     * The number for a new layer called "[prefix] N": one more than the highest in use, and more
     * than the number of layers of that kind, so new names don't repeat.
     */
    private fun nextNumber(prefix: String): Int {
        val pattern = Regex("""^${Regex.escape(prefix)} (\d+)$""")
        val highest = layers.mapNotNull { pattern.find(it.name)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        val sameKind = when (prefix) {
            "Text" -> layers.count { it.isText }
            "Fill" -> layers.count { it.isShapes }
            else -> layers.count { it.isLines }
        }
        return maxOf(highest, sameKind) + 1
    }

    companion object {
        fun new(color: Int = Layer.DEFAULT_COLOR, lineWidth: Float = Layer.DEFAULT_LINE_WIDTH): Drawing {
            val layer = Layer(name = "Layer 1", color = color, lineWidth = lineWidth)
            return Drawing(layers = listOf(layer), activeLayerId = layer.id)
        }
    }
}
