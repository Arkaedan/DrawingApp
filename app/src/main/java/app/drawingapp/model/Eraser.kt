package app.drawingapp.model

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

enum class Tool { Pen, Eraser, Text, Fill }

enum class EraseMode {
    /** Removes only the parts of lines the eraser passes over. */
    RubOut,

    /** Removes any line the eraser touches, all of it. */
    WholeLines,
}

/** Pure geometry for erasing. Everything works in world (canvas) coordinates. */
object Eraser {

    /**
     * Erases along the path from (x0, y0) to (x1, y1) with a round eraser of [radius],
     * on one layer. Returns the same [drawing] instance if nothing was touched.
     */
    fun erase(
        drawing: Drawing,
        layerId: Long,
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        radius: Float,
        mode: EraseMode,
    ): Drawing {
        val layer = drawing.layers.firstOrNull { it.id == layerId } ?: return drawing
        if (!layer.visible) return drawing
        if (layer.isText) return eraseText(drawing, layer, x0, y0, x1, y1, radius)
        if (layer.isShapes) return eraseShapes(drawing, layer, x0, y0, x1, y1, radius)
        if (layer.strokes.isEmpty()) return drawing

        // Move the eraser along the path in small steps so fast movements don't skip lines.
        val length = hypot(x1 - x0, y1 - y0)
        val step = max(radius / 2f, 0.01f)
        val steps = max(1, ceil(length / step).toInt())

        // A line counts as touched when the eraser reaches its edge, not just its centre.
        val reach = radius + layer.lineWidth / 2f
        var strokes = layer.strokes
        var changed = false
        for (k in 0..steps) {
            val t = k.toFloat() / steps
            val cx = x0 + (x1 - x0) * t
            val cy = y0 + (y1 - y0) * t
            val next = ArrayList<Stroke>(strokes.size + 2)
            var changedHere = false
            for (stroke in strokes) {
                if (!nearBounds(stroke.pointBounds, cx, cy, reach)) {
                    next += stroke
                    continue
                }
                when (mode) {
                    EraseMode.WholeLines ->
                        if (touches(stroke, cx, cy, reach)) changedHere = true else next += stroke
                    EraseMode.RubOut -> {
                        val pieces = cut(stroke, cx, cy, reach)
                        if (pieces == null) {
                            next += stroke
                        } else {
                            next += pieces
                            changedHere = true
                        }
                    }
                }
            }
            if (changedHere) {
                strokes = next
                changed = true
            }
        }
        if (!changed) return drawing
        return drawing.copy(layers = drawing.layers.map { if (it.id == layerId) it.copy(strokes = strokes) else it })
    }

    /**
     * Text can't be cut in half, so in either mode the eraser removes any whole piece of text
     * its path (from (x0, y0) to (x1, y1), [radius] wide) touches.
     */
    private fun eraseText(
        drawing: Drawing,
        layer: Layer,
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        radius: Float,
    ): Drawing {
        val remaining = layer.texts.filterNot { item ->
            val b = layer.textBounds(item)
            // The closest point of the box to the eraser's path, checked at each end and along it.
            val length = hypot(x1 - x0, y1 - y0)
            val steps = max(1, ceil(length / max(radius / 2f, 0.01f)).toInt())
            (0..steps).any { k ->
                val t = k.toFloat() / steps
                val cx = x0 + (x1 - x0) * t
                val cy = y0 + (y1 - y0) * t
                val nx = cx.coerceIn(b.left, b.right)
                val ny = cy.coerceIn(b.top, b.bottom)
                dist2(nx, ny, cx, cy) < radius * radius
            }
        }
        if (remaining.size == layer.texts.size) return drawing
        return drawing.copy(layers = drawing.layers.map { if (it.id == layer.id) it.copy(texts = remaining) else it })
    }

    /** Fills are removed whole (in either mode) when the eraser's path touches them. */
    private fun eraseShapes(
        drawing: Drawing,
        layer: Layer,
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        radius: Float,
    ): Drawing {
        val length = hypot(x1 - x0, y1 - y0)
        val steps = max(1, ceil(length / max(radius / 2f, 0.01f)).toInt())
        val remaining = layer.shapes.filterNot { shape ->
            (0..steps).any { k ->
                val t = k.toFloat() / steps
                shape.touches(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, radius)
            }
        }
        if (remaining.size == layer.shapes.size) return drawing
        return drawing.copy(layers = drawing.layers.map { if (it.id == layer.id) it.copy(shapes = remaining) else it })
    }

    /** True if any part of the stroke's centre line is closer than [reach] to (cx, cy). */
    fun touches(stroke: Stroke, cx: Float, cy: Float, reach: Float): Boolean {
        val p = stroke.points
        val r2 = reach * reach
        if (stroke.pointCount == 1) return dist2(p[0], p[1], cx, cy) < r2
        for (i in 1 until stroke.pointCount) {
            if (segmentDist2(p[2 * i - 2], p[2 * i - 1], p[2 * i], p[2 * i + 1], cx, cy) < r2) return true
        }
        return false
    }

    /**
     * Cuts out the part of the stroke within [reach] of (cx, cy).
     * Returns null if the stroke isn't touched, otherwise the remaining pieces (possibly none).
     * Cut points are placed exactly on the eraser's edge.
     */
    fun cut(stroke: Stroke, cx: Float, cy: Float, reach: Float): List<Stroke>? {
        if (!touches(stroke, cx, cy, reach)) return null
        val p = stroke.points
        val n = stroke.pointCount
        if (n == 1) return emptyList()

        val r2 = reach * reach
        val pieces = ArrayList<Stroke>()
        val current = PointList()

        fun flush() {
            if (current.size >= 2 && current.length() > MIN_PIECE_LENGTH) {
                pieces += Stroke(current.toArray())
            }
            current.clear()
        }

        var prevInside = dist2(p[0], p[1], cx, cy) < r2
        if (!prevInside) current.add(p[0], p[1])

        for (i in 1 until n) {
            val ax = p[2 * i - 2]
            val ay = p[2 * i - 1]
            val bx = p[2 * i]
            val by = p[2 * i + 1]
            val inside = dist2(bx, by, cx, cy) < r2
            val roots = circleCrossings(ax, ay, bx, by, cx, cy, reach)

            when {
                !prevInside && !inside -> if (roots != null && roots.first > 0f && roots.second < 1f) {
                    // The segment passes right through the eraser: cut a gap in it.
                    current.add(lerp(ax, bx, roots.first), lerp(ay, by, roots.first))
                    flush()
                    current.add(lerp(ax, bx, roots.second), lerp(ay, by, roots.second))
                }
                !prevInside && inside -> {
                    val t = (roots?.first ?: 1f).coerceIn(0f, 1f)
                    current.add(lerp(ax, bx, t), lerp(ay, by, t))
                    flush()
                }
                prevInside && !inside -> {
                    val t = (roots?.second ?: 0f).coerceIn(0f, 1f)
                    current.add(lerp(ax, bx, t), lerp(ay, by, t))
                }
                // Both ends inside: the whole segment is erased.
            }
            if (!inside) current.add(bx, by)
            prevInside = inside
        }
        flush()
        return pieces
    }

    /**
     * Where the segment A→B crosses the circle, as fractions along the segment (may be outside 0..1),
     * smaller first. Null if the infinite line misses the circle.
     */
    private fun circleCrossings(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, r: Float,
    ): Pair<Float, Float>? {
        val dx = bx - ax
        val dy = by - ay
        val fx = ax - cx
        val fy = ay - cy
        val a = dx * dx + dy * dy
        if (a == 0f) return null
        val b = 2f * (fx * dx + fy * dy)
        val c = fx * fx + fy * fy - r * r
        val disc = b * b - 4f * a * c
        if (disc < 0f) return null
        val s = sqrt(disc)
        return Pair((-b - s) / (2f * a), (-b + s) / (2f * a))
    }

    private fun nearBounds(b: Bounds, cx: Float, cy: Float, radius: Float) =
        cx >= b.left - radius && cx <= b.right + radius && cy >= b.top - radius && cy <= b.bottom + radius

    private fun dist2(ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = ax - bx
        val dy = ay - by
        return dx * dx + dy * dy
    }

    private fun segmentDist2(ax: Float, ay: Float, bx: Float, by: Float, px: Float, py: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        return dist2(ax + t * dx, ay + t * dy, px, py)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    private const val MIN_PIECE_LENGTH = 1e-3f

    /** A small growable list of x,y points. */
    private class PointList {
        private var data = FloatArray(64)
        var size = 0 // number of points
            private set

        fun add(x: Float, y: Float) {
            if (2 * size + 2 > data.size) data = data.copyOf(data.size * 2)
            data[2 * size] = x
            data[2 * size + 1] = y
            size++
        }

        fun clear() {
            size = 0
        }

        fun length(): Float {
            var total = 0f
            for (i in 1 until size) total += hypot(data[2 * i] - data[2 * i - 2], data[2 * i + 1] - data[2 * i - 1])
            return total
        }

        fun toArray(): FloatArray = data.copyOf(2 * size)
    }
}
