package app.drawingapp.model

import java.util.Collections
import java.util.IdentityHashMap

/** What changed visually between two versions of a drawing. Used to redraw only what's needed. */
sealed interface DrawingChange {
    /** Nothing visible changed. */
    data object None : DrawingChange

    /** Only lines inside [bounds] (world coordinates) were added or removed. */
    data class Region(val bounds: Bounds) : DrawingChange

    /** Layers were added/removed/reordered, hidden, faded, restyled, etc.: redraw everything. */
    data object Everything : DrawingChange
}

object DrawingDiff {

    fun compare(old: Drawing, new: Drawing): DrawingChange {
        if (old === new) return DrawingChange.None
        // Which layer is active decides where the live line is drawn, so treat it as a big change.
        if (old.activeLayerId != new.activeLayerId) return DrawingChange.Everything
        if (old.layers.size != new.layers.size) return DrawingChange.Everything

        var dirty: Bounds? = null
        for (i in old.layers.indices) {
            val a = old.layers[i]
            val b = new.layers[i]
            if (a === b) continue
            if (a.id != b.id || a.visible != b.visible || a.opacity != b.opacity || a.image !== b.image ||
                a.color != b.color || a.lineWidth != b.lineWidth || a.textStyle != b.textStyle
            ) {
                return DrawingChange.Everything
            }
            if (!b.visible) continue
            if (a.texts !== b.texts || a.shapes !== b.shapes) {
                // Text and fill changes are rare: redraw where the layer's content was and is now.
                val area = listOfNotNull(a.contentBounds(), b.contentBounds()).reduceOrNull { x, y -> x.union(y) }
                area?.inflate(1f)?.let { dirty = dirty?.union(it) ?: it }
            }
            if (a.strokes === b.strokes) continue // e.g. only renamed

            val before = identitySet(a.strokes)
            val after = identitySet(b.strokes)
            val removed = a.strokes.filter { it !in after }
            val added = b.strokes.filter { it !in before }
            changedArea(removed, added, pad = b.lineWidth / 2f + 1f)?.let { dirty = dirty?.union(it) ?: it }
        }
        return dirty?.let { DrawingChange.Region(it) } ?: DrawingChange.None
    }

    /**
     * The area that actually looks different when [removed] lines are replaced by [added] ones.
     *
     * Rubbing out part of a line replaces it with pieces that share most of its points, so only
     * the area around points that appear on one side but not the other really changes (plus the
     * neighbouring points, since the smooth curve between points depends on them). A brand-new
     * line or a fully erased one has no shared points, so its whole area counts.
     */
    private fun changedArea(removed: List<Stroke>, added: List<Stroke>, pad: Float): Bounds? {
        if (removed.isEmpty() && added.isEmpty()) return null
        val removedPoints = pointKeys(removed)
        val addedPoints = pointKeys(added)
        var area: Bounds? = null
        fun mark(strokes: List<Stroke>, others: Set<Long>) {
            for (s in strokes) {
                val p = s.points
                val n = s.pointCount
                for (i in 0 until n) {
                    if (key(p[2 * i], p[2 * i + 1]) in others) continue
                    // This point changed: it and its neighbours shape the visible line.
                    for (j in maxOf(0, i - 1)..minOf(n - 1, i + 1)) {
                        val x = p[2 * j]
                        val y = p[2 * j + 1]
                        val b = Bounds(x - pad, y - pad, x + pad, y + pad)
                        area = area?.union(b) ?: b
                    }
                }
            }
        }
        mark(removed, addedPoints)
        mark(added, removedPoints)
        return area
    }

    private fun pointKeys(strokes: List<Stroke>): Set<Long> {
        val keys = HashSet<Long>()
        for (s in strokes) {
            val p = s.points
            for (i in 0 until s.pointCount) keys += key(p[2 * i], p[2 * i + 1])
        }
        return keys
    }

    private fun key(x: Float, y: Float): Long =
        (x.toRawBits().toLong() shl 32) or (y.toRawBits().toLong() and 0xFFFFFFFFL)

    private fun identitySet(strokes: List<Stroke>): MutableSet<Stroke> =
        Collections.newSetFromMap(IdentityHashMap<Stroke, Boolean>(strokes.size * 2)).apply { addAll(strokes) }
}
