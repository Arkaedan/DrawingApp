package app.drawingapp.model

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A filled area: one or more closed outlines in world coordinates (x0,y0,x1,y1,...).
 * Outlines inside others are holes (even-odd rule), e.g. the middle of a ring.
 * Its colour is the layer's. Like [Stroke], identity matters, so this isn't a data class.
 */
class Shape(
    val loops: List<FloatArray>,
    val id: Long = Ids.next(),
) {
    init {
        require(loops.isNotEmpty() && loops.all { it.size >= 6 && it.size % 2 == 0 }) { "A shape needs closed outlines" }
    }

    val bounds: Bounds by lazy {
        var l = Float.POSITIVE_INFINITY
        var t = Float.POSITIVE_INFINITY
        var r = Float.NEGATIVE_INFINITY
        var b = Float.NEGATIVE_INFINITY
        for (loop in loops) {
            for (i in loop.indices step 2) {
                l = min(l, loop[i]); r = max(r, loop[i])
                t = min(t, loop[i + 1]); b = max(b, loop[i + 1])
            }
        }
        Bounds(l, t, r, b)
    }

    /** True if (x, y) is inside the filled area (not in a hole). */
    fun contains(x: Float, y: Float): Boolean {
        val b = bounds
        if (x < b.left || x > b.right || y < b.top || y > b.bottom) return false
        var inside = false
        for (p in loops) {
            val n = p.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val xi = p[2 * i]; val yi = p[2 * i + 1]
                val xj = p[2 * j]; val yj = p[2 * j + 1]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
        }
        return inside
    }

    /** True if a circle at (x, y) with [radius] overlaps the filled area. */
    fun touches(x: Float, y: Float, radius: Float): Boolean {
        val b = bounds
        if (x < b.left - radius || x > b.right + radius || y < b.top - radius || y > b.bottom + radius) return false
        if (contains(x, y)) return true
        val r2 = radius * radius
        for (p in loops) {
            val n = p.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                if (segmentDist2(p[2 * i], p[2 * i + 1], p[2 * j], p[2 * j + 1], x, y) < r2) return true
            }
        }
        return false
    }

    private fun segmentDist2(ax: Float, ay: Float, bx: Float, by: Float, px: Float, py: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        val ex = ax + t * dx - px
        val ey = ay + t * dy - py
        return ex * ex + ey * ey
    }
}

/**
 * Works out the area to fill when you tap with the Fill tool.
 *
 * The lines are drawn onto a fine grid covering what's on screen. Then:
 * 1. The lines are thickened by [gap] so small gaps in them close up and colour can't leak through.
 * 2. Starting at the tap, every open grid square that can be reached is found ("flood fill").
 *    Reaching the edge of the screen means the area isn't closed in.
 * 3. The area is grown back by [gap], so it reaches right up to the lines again, plus a little
 *    [overlap] under the lines themselves so no white edge shows between colour and line.
 * 4. Its outline is traced and simplified into a few smooth outlines.
 *
 * Pure Kotlin so it can be tested; run it off the main thread for big screens.
 */
object FillFinder {

    /** One line that counts as an edge: its points and thickness, in world units. */
    class Edge(val points: FloatArray, val width: Float)

    sealed interface Result {
        class Filled(val shape: Shape) : Result

        /** The tap was on a line. */
        data object OnLine : Result

        /** The area is too narrow to fill at this zoom (it's all within [gap] of lines). */
        data object TooSmall : Result

        /** The area runs off the screen, or out through a gap that's too big. */
        data object NotClosed : Result
    }

    /** Most grid squares to use; bigger screens get coarser squares. */
    private const val MAX_CELLS = 3_000_000

    /**
     * @param area what's on screen, in world units. The fill can't go outside it.
     * @param cell grid square size in world units (about 2 screen pixels is plenty).
     * @param gap gaps up to about twice this wide are closed, in world units.
     * @param overlap how far the colour reaches under the edge lines, in world units.
     */
    fun find(edges: List<Edge>, area: Bounds, cell: Float, gap: Float, overlap: Float, x: Float, y: Float): Result {
        var size = cell
        while (ceil(area.width / size) * ceil(area.height / size) > MAX_CELLS) size *= 1.25f
        val w = max(1, ceil(area.width / size).toInt())
        val h = max(1, ceil(area.height / size).toInt())
        val grid = Grid(w, h, area.left, area.top, size)

        val sx = floor((x - area.left) / size).toInt()
        val sy = floor((y - area.top) / size).toInt()
        if (sx !in 0 until w || sy !in 0 until h) return Result.NotClosed
        val seed = sy * w + sx

        // The lines, as solid grid squares.
        val wall = BooleanArray(w * h)
        for (edge in edges) grid.drawLine(wall, edge.points, max(edge.width / 2f, size * 0.75f))
        if (wall[seed]) return Result.OnLine

        // 1. Thicken the lines to close small gaps.
        val gapCells = gap / size
        val toWall = grid.distances(wall)
        if (toWall[seed] <= gapCells) return Result.TooSmall

        // 2. Flood fill from the tap through squares clear of the thickened lines.
        val filled = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var top = 0
        filled[seed] = true
        stack[top++] = seed
        while (top > 0) {
            val i = stack[--top]
            val cx = i % w
            val cy = i / w
            if (cx == 0 || cy == 0 || cx == w - 1 || cy == h - 1) return Result.NotClosed
            for (k in 0 until 4) {
                val n = when (k) {
                    0 -> i - 1
                    1 -> i + 1
                    2 -> i - w
                    else -> i + w
                }
                if (!filled[n] && toWall[n] > gapCells) {
                    filled[n] = true
                    stack[top++] = n
                }
            }
        }

        // 3. Grow back up to the lines (stepping square by square, so it reaches right into
        //    corners but never jumps across a line), then a little way under the lines.
        val region = filled.copyOf()
        grid.grow(region, stack, steps = ceil(gapCells).toInt() + 1) { !wall[it] }
        grid.grow(region, stack, steps = max(1, ceil(overlap / size).toInt())) { wall[it] }

        // 4. Outline.
        val loops = grid.trace(region)
            .map { simplify(it, size * 0.7f) }
            .filter { it.size >= 6 && abs(area(it)) >= size * size * 4f }
        if (loops.isEmpty()) return Result.TooSmall
        return Result.Filled(Shape(loops))
    }

    /** A grid of squares over part of the world. Square (cx, cy) is index cy * w + cx. */
    private class Grid(val w: Int, val h: Int, val left: Float, val top: Float, val size: Float) {

        /** Marks every square whose centre is within [radius] of the line through [points]. */
        fun drawLine(target: BooleanArray, points: FloatArray, radius: Float) {
            val n = points.size / 2
            if (n == 1) {
                drawSegment(target, points[0], points[1], points[0], points[1], radius)
                return
            }
            for (i in 1 until n) {
                drawSegment(target, points[2 * i - 2], points[2 * i - 1], points[2 * i], points[2 * i + 1], radius)
            }
        }

        private fun drawSegment(target: BooleanArray, ax: Float, ay: Float, bx: Float, by: Float, r: Float) {
            val x0 = max(0, floor((min(ax, bx) - r - left) / size).toInt())
            val x1 = min(w - 1, floor((max(ax, bx) + r - left) / size).toInt())
            val y0 = max(0, floor((min(ay, by) - r - top) / size).toInt())
            val y1 = min(h - 1, floor((max(ay, by) + r - top) / size).toInt())
            if (x0 > x1 || y0 > y1) return
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val r2 = r * r
            for (cy in y0..y1) {
                val py = top + (cy + 0.5f) * size
                for (cx in x0..x1) {
                    val idx = cy * w + cx
                    if (target[idx]) continue
                    val px = left + (cx + 0.5f) * size
                    val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
                    val ex = ax + t * dx - px
                    val ey = ay + t * dy - py
                    if (ex * ex + ey * ey <= r2) target[idx] = true
                }
            }
        }

        /**
         * Grows [region] by up to [steps] squares (including diagonal steps) into squares that
         * [allowed] lets it enter. [scratch] must hold w * h entries.
         */
        fun grow(region: BooleanArray, scratch: IntArray, steps: Int, allowed: (Int) -> Boolean) {
            var count = 0
            for (i in region.indices) if (region[i]) scratch[count++] = i
            var start = 0
            repeat(steps) {
                val end = count
                for (q in start until end) {
                    val i = scratch[q]
                    val cx = i % w
                    val cy = i / w
                    for (dy in -1..1) {
                        val ny = cy + dy
                        if (ny !in 0 until h) continue
                        for (dx in -1..1) {
                            val nx = cx + dx
                            if (nx !in 0 until w) continue
                            val n = ny * w + nx
                            if (!region[n] && allowed(n)) {
                                region[n] = true
                                scratch[count++] = n
                            }
                        }
                    }
                }
                start = end
            }
        }

        /** For every square, roughly how many squares away the nearest marked one is (chamfer distance). */
        fun distances(source: BooleanArray): FloatArray {
            val far = Float.MAX_VALUE / 4
            val d = FloatArray(w * h) { if (source[it]) 0f else far }
            val diag = 1.4142135f
            for (cy in 0 until h) {
                for (cx in 0 until w) {
                    val i = cy * w + cx
                    var v = d[i]
                    if (v == 0f) continue
                    if (cx > 0) v = min(v, d[i - 1] + 1f)
                    if (cy > 0) {
                        v = min(v, d[i - w] + 1f)
                        if (cx > 0) v = min(v, d[i - w - 1] + diag)
                        if (cx < w - 1) v = min(v, d[i - w + 1] + diag)
                    }
                    d[i] = v
                }
            }
            for (cy in h - 1 downTo 0) {
                for (cx in w - 1 downTo 0) {
                    val i = cy * w + cx
                    var v = d[i]
                    if (v == 0f) continue
                    if (cx < w - 1) v = min(v, d[i + 1] + 1f)
                    if (cy < h - 1) {
                        v = min(v, d[i + w] + 1f)
                        if (cx < w - 1) v = min(v, d[i + w + 1] + diag)
                        if (cx > 0) v = min(v, d[i + w - 1] + diag)
                    }
                    d[i] = v
                }
            }
            return d
        }

        /**
         * The outlines of the marked squares, as closed loops of corner points in world units.
         * Each boundary edge is followed with the marked squares on its right; where two marked
         * squares only touch at a corner they're kept as separate loops.
         */
        fun trace(region: BooleanArray): List<FloatArray> {
            fun inside(cx: Int, cy: Int) = cx in 0 until w && cy in 0 until h && region[cy * w + cx]
            // Outgoing boundary edges from each corner, as a bit per direction:
            // 1 = +x, 2 = +y, 4 = -x, 8 = -y. Corner (vx, vy) has key vy * (w + 1) + vx.
            val out = HashMap<Int, Int>()
            fun add(vx: Int, vy: Int, dir: Int) {
                val key = vy * (w + 1) + vx
                out[key] = (out[key] ?: 0) or (1 shl dir)
            }
            for (cy in 0 until h) {
                for (cx in 0 until w) {
                    if (!region[cy * w + cx]) continue
                    if (!inside(cx, cy - 1)) add(cx, cy, 0) // top side, going +x
                    if (!inside(cx + 1, cy)) add(cx + 1, cy, 1) // right side, going +y
                    if (!inside(cx, cy + 1)) add(cx + 1, cy + 1, 2) // bottom side, going -x
                    if (!inside(cx - 1, cy)) add(cx, cy + 1, 3) // left side, going -y
                }
            }
            val stepX = intArrayOf(1, 0, -1, 0)
            val stepY = intArrayOf(0, 1, 0, -1)
            val loops = ArrayList<FloatArray>()
            while (out.isNotEmpty()) {
                val startKey = out.keys.first()
                var vx = startKey % (w + 1)
                var vy = startKey / (w + 1)
                var dir = Integer.numberOfTrailingZeros(out.getValue(startKey))
                val points = ArrayList<Float>()
                var prevDir = -1
                while (true) {
                    val key = vy * (w + 1) + vx
                    val mask = out[key] ?: break
                    if (prevDir >= 0) {
                        // Turn right (hugging the marked squares), else straight on, else left.
                        dir = intArrayOf((prevDir + 1) % 4, prevDir, (prevDir + 3) % 4)
                            .firstOrNull { mask and (1 shl it) != 0 } ?: break
                    }
                    val rest = mask and (1 shl dir).inv()
                    if (rest == 0) out.remove(key) else out[key] = rest
                    if (dir != prevDir) {
                        points += left + vx * size
                        points += top + vy * size
                    }
                    prevDir = dir
                    vx += stepX[dir]
                    vy += stepY[dir]
                    if (vx == startKey % (w + 1) && vy == startKey / (w + 1)) break
                }
                if (points.size >= 6) loops += points.toFloatArray()
            }
            return loops
        }
    }

    /** Drops points that hardly change the shape of a closed outline (Douglas–Peucker). */
    internal fun simplify(loop: FloatArray, tolerance: Float): FloatArray {
        val n = loop.size / 2
        if (n <= 4) return loop
        // Split the loop at its first point and the point farthest from it, and simplify each half.
        var far = 0
        var best = -1f
        for (i in 1 until n) {
            val dx = loop[2 * i] - loop[0]
            val dy = loop[2 * i + 1] - loop[1]
            val d = dx * dx + dy * dy
            if (d > best) {
                best = d
                far = i
            }
        }
        val keep = BooleanArray(n)
        keep[0] = true
        keep[far] = true
        mark(loop, 0, far, tolerance * tolerance, keep)
        mark(loop, far, n, tolerance * tolerance, keep)
        val out = ArrayList<Float>()
        for (i in 0 until n) if (keep[i]) {
            out += loop[2 * i]
            out += loop[2 * i + 1]
        }
        return out.toFloatArray()
    }

    /** Keeps the points between [from] and [to] (index [to] may be n, meaning point 0) that matter. */
    private fun mark(loop: FloatArray, from: Int, to: Int, tol2: Float, keep: BooleanArray) {
        val n = loop.size / 2
        if (to - from < 2) return
        val ax = loop[2 * from]; val ay = loop[2 * from + 1]
        val bx = loop[2 * (to % n)]; val by = loop[2 * (to % n) + 1]
        var worst = -1
        var worstD = tol2
        for (i in from + 1 until to) {
            val d = lineDist2(ax, ay, bx, by, loop[2 * i], loop[2 * i + 1])
            if (d > worstD) {
                worstD = d
                worst = i
            }
        }
        if (worst < 0) return
        keep[worst] = true
        mark(loop, from, worst, tol2, keep)
        mark(loop, worst, to, tol2, keep)
    }

    private fun lineDist2(ax: Float, ay: Float, bx: Float, by: Float, px: Float, py: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 == 0f) return (px - ax) * (px - ax) + (py - ay) * (py - ay)
        val cross = dx * (py - ay) - dy * (px - ax)
        return cross * cross / len2
    }

    /** Signed area of a closed outline. */
    internal fun area(loop: FloatArray): Float {
        val n = loop.size / 2
        var sum = 0f
        for (i in 0 until n) {
            val j = (i + 1) % n
            sum += loop[2 * i] * loop[2 * j + 1] - loop[2 * j] * loop[2 * i + 1]
        }
        return sum / 2f
    }
}
