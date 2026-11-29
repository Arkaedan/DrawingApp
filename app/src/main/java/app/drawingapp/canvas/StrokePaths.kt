package app.drawingapp.canvas

import android.graphics.Path

/** Turns pen points into a smooth curve. */
object StrokePaths {
    /**
     * Builds a smooth path through x,y pairs in [points] (only the first [size] floats are used).
     * Uses the classic midpoint technique: each recorded point becomes the control point of a
     * quadratic curve between the midpoints on either side of it, which removes the
     * "polygon" look without lagging behind the pen.
     */
    fun build(points: FloatArray, size: Int, path: Path = Path()): Path {
        path.rewind()
        val n = size / 2
        if (n == 0) return path
        path.moveTo(points[0], points[1])
        if (n == 1) {
            path.lineTo(points[0], points[1])
            return path
        }
        if (n == 2) {
            path.lineTo(points[2], points[3])
            return path
        }
        for (i in 1 until n - 1) {
            val x = points[2 * i]
            val y = points[2 * i + 1]
            val midX = (x + points[2 * i + 2]) / 2f
            val midY = (y + points[2 * i + 3]) / 2f
            path.quadTo(x, y, midX, midY)
        }
        path.lineTo(points[2 * n - 2], points[2 * n - 1])
        return path
    }
}
