package app.drawingapp.storage

import app.drawingapp.model.Drawing
import app.drawingapp.model.Layer
import app.drawingapp.model.LayerKind
import app.drawingapp.model.Placement
import app.drawingapp.model.Shape
import app.drawingapp.model.Stroke
import app.drawingapp.model.TextFont
import app.drawingapp.model.TextItem
import app.drawingapp.model.TextLayout
import app.drawingapp.model.TextStyle
import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Turns an SVG from another program into layers this app can work with.
 *
 * Supported: paths (all commands, curves turned into closely spaced points), rect (incl.
 * rounded corners), circle, ellipse, line, polyline, polygon, text (with tspans), groups,
 * `<use>`, transforms, solid colours with opacity, simple `<style>` sheets (tag, .class and #id
 * rules) and Inkscape layers.
 *
 * Outlines become drawing layers, filled areas fill layers and text text layers, one layer per
 * style (colour, thickness, font). Some things are simplified (gradients become their average
 * colour, dashes become solid lines, clipping/masks/filters are ignored, rotated text is placed
 * straight) and some are left out (pictures, arrowheads, anything unknown); the result says how many.
 */
object SvgImporter {

    class Result(
        val title: String,
        /** Bottom first. */
        val layers: List<Layer>,
        /** A short summary of what was simplified or left out, or null if everything came across. */
        val note: String?,
    )

    /** A whole SVG file opened as a new drawing. */
    class Opened(val title: String, val drawing: Drawing, val note: String?)

    /**
     * Opens an SVG file as a new drawing. Files made by this app are read exactly (with their
     * pen points); others are imported, and enlarged if they're icon-sized.
     * Throws if it isn't a readable SVG.
     */
    fun open(bytes: ByteArray, fallbackTitle: String): Opened {
        val start = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8)
        if (SvgFormat.NS_APP in start) {
            val loaded = SvgFormat.read(bytes.inputStream())
            return Opened(loaded.title.ifBlank { fallbackTitle }, loaded.drawing, null)
        }
        val result = import(bytes.inputStream(), fallbackTitle)
        val layers = Placement.forNewDrawing(result.layers)
        if (layers.isEmpty() || layers.all { it.isEmpty }) {
            val empty = Drawing.new()
            return Opened(result.title, empty, listOfNotNull("Nothing in this file could be shown.", result.note).joinToString(" "))
        }
        // Start on the top drawing layer, if there is one.
        val active = layers.lastOrNull { it.isLines } ?: layers.last()
        return Opened(result.title, Drawing(layers, active.id), result.note)
    }

    /** Throws if the input isn't a readable SVG. */
    fun import(input: InputStream, fallbackTitle: String): Result {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            // Many SVGs start with a DOCTYPE, so allow it, but never fetch anything it points to.
            trySetFeature("http://javax.xml.XMLConstants/feature/secure-processing", true)
            trySetFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
            trySetFeature("http://xml.org/sax/features/external-general-entities", false)
            trySetFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        val root = factory.newDocumentBuilder().parse(input).documentElement
        require(root.localName == "svg") { "Not an SVG file" }
        return Reader(root, fallbackTitle).read()
    }

    private fun DocumentBuilderFactory.trySetFeature(name: String, value: Boolean) {
        try {
            setFeature(name, value)
        } catch (_: Exception) {
            // Not every parser supports every feature.
        }
    }

    private const val NS_INKSCAPE = "http://www.inkscape.org/namespaces/inkscape"
    private const val NS_XLINK = "http://www.w3.org/1999/xlink"
    private const val BLACK = 0xFF000000.toInt()

    // ------------------------------------------------------------------ The reader

    /** Something to draw, in world units, with its final colour. */
    private sealed interface Item {
        class Line(val points: FloatArray, val color: Int, val width: Float) : Item
        class Fill(val loops: List<FloatArray>, val color: Int) : Item
        class Text(val item: TextItem, val color: Int, val style: TextStyle) : Item
    }

    /** Items heading for one group of layers (an Inkscape layer, or the whole file). */
    private class Group(val name: String, val visible: Boolean, val opacity: Float) {
        val items = ArrayList<Item>()
    }

    private class Reader(val root: Element, fallbackTitle: String) {
        private val byId = HashMap<String, Element>()
        private val css = ArrayList<CssRule>()
        private val groups = ArrayList<Group>()
        private var looseGroup: Group? = null
        private var current: Group? = null
        private val simplified = LinkedHashMap<String, Int>()
        private val leftOut = LinkedHashMap<String, Int>()
        private var useDepth = 0

        private val title: String = root.children().firstOrNull { it.localName == "title" }?.textContent?.trim()
            ?.ifEmpty { null } ?: fallbackTitle

        /** How closely curves are followed, in world units: finer for small (icon-sized) files. */
        private val tolerance: Float = run {
            val vb = numbers(root.getAttribute("viewBox"))
            val size = if (vb.size == 4) max(vb[2], vb[3]) else max(length(root.getAttribute("width")) ?: 0f, length(root.getAttribute("height")) ?: 0f)
            (if (size > 0f) size else 1000f) / 2000f
        }

        fun read(): Result {
            indexIds(root)
            for (el in root.descendants()) if (el.localName == "style") css += parseCss(el.textContent)
            walk(root, Matrix.IDENTITY, Style(), insideLayer = false)
            val layers = groups.flatMap { buildLayers(it) }
            return Result(title, layers, summary())
        }

        private fun indexIds(el: Element) {
            el.getAttribute("id").takeIf { it.isNotEmpty() }?.let { byId[it] = el }
            for (child in el.children()) indexIds(child)
        }

        private fun count(map: MutableMap<String, Int>, what: String) {
            map[what] = (map[what] ?: 0) + 1
        }

        private fun summary(): String? {
            fun describe(map: Map<String, Int>) = map.entries.joinToString(", ") { (what, n) -> "$n $what" }
            val parts = ArrayList<String>()
            if (simplified.isNotEmpty()) parts += "Simplified: ${describe(simplified)}."
            if (leftOut.isNotEmpty()) parts += "Left out: ${describe(leftOut)}."
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
        }

        private fun target(): Group = current ?: looseGroup ?: Group(title, true, 1f).also {
            looseGroup = it
            groups += it
        }

        // ---- Walking the document

        private fun walk(el: Element, parentMatrix: Matrix, parentStyle: Style, insideLayer: Boolean) {
            val decl = declarations(el)
            if (decl["display"]?.trim() == "none" && !isInkscapeLayer(el)) return
            val style = parentStyle.child(decl, this::resolvePaint)
            var matrix = parentMatrix.times(parseTransform(el.getAttribute("transform")))
            if (decl["clip-path"].isUsable() || decl["mask"].isUsable() || decl["filter"].isUsable()) {
                count(simplified, "clipping or effects ignored")
            }

            when (el.localName) {
                "svg" -> {
                    if (el !== root) matrix = matrix.times(Matrix.translate(num(el, "x"), num(el, "y")))
                    walkChildren(el, matrix, style, insideLayer)
                }
                "g", "a", "switch" -> {
                    if (!insideLayer && isInkscapeLayer(el)) {
                        val label = el.getAttributeNS(NS_INKSCAPE, "label").ifEmpty { el.getAttribute("id").ifEmpty { "Layer ${groups.size + 1}" } }
                        val group = Group(label, visible = decl["display"]?.trim() != "none", opacity = style.ownOpacity)
                        groups += group
                        val before = current
                        current = group
                        // The layer's own opacity goes on the layer, not into its colours.
                        walkChildren(el, matrix, style.copy(opacity = style.opacity / max(style.ownOpacity, 0.001f)), insideLayer = true)
                        current = before
                    } else {
                        walkChildren(el, matrix, style, insideLayer)
                    }
                }
                "use" -> {
                    val href = el.getAttributeNS(NS_XLINK, "href").ifEmpty { el.getAttribute("href") }.removePrefix("#")
                    val ref = byId[href]
                    if (ref == null || useDepth > 8) {
                        count(leftOut, "missing references")
                        return
                    }
                    useDepth++
                    val m = matrix.times(Matrix.translate(num(el, "x"), num(el, "y")))
                    if (ref.localName == "symbol") walkChildren(ref, m, style.child(declarations(ref), this::resolvePaint), insideLayer)
                    else walk(ref, m, style, insideLayer)
                    useDepth--
                }
                "path" -> shape(PathParser(tolerance / max(matrix.scale, 1e-6f)).parse(el.getAttribute("d")), matrix, style)
                "rect" -> shape(rect(el, matrix), matrix, style)
                "circle" -> {
                    val r = num(el, "r")
                    shape(ellipse(num(el, "cx"), num(el, "cy"), r, r, matrix), matrix, style)
                }
                "ellipse" -> shape(ellipse(num(el, "cx"), num(el, "cy"), num(el, "rx"), num(el, "ry"), matrix), matrix, style)
                "line" -> shape(
                    listOf(SubPath(floatArrayOf(num(el, "x1"), num(el, "y1"), num(el, "x2"), num(el, "y2")), closed = false)),
                    matrix, style, fillable = false,
                )
                "polyline", "polygon" -> {
                    val p = numbers(el.getAttribute("points"))
                    val pts = if (p.size % 2 == 0) p else p.copyOf(p.size - 1)
                    if (pts.size >= 4) shape(listOf(SubPath(pts, closed = el.localName == "polygon")), matrix, style)
                }
                "text" -> text(el, matrix, style)
                "image" -> count(leftOut, "pictures")
                "foreignObject", "video", "audio", "iframe", "canvas" -> count(leftOut, "unsupported items")
                // Definitions and other non-drawing elements: drawn only when used.
                "defs", "symbol", "title", "desc", "metadata", "style", "script", "linearGradient", "radialGradient",
                "clipPath", "mask", "pattern", "marker", "filter", "namedview", "font", "font-face", "cursor", "view" -> Unit
                else -> if (el.namespaceURI == "http://www.w3.org/2000/svg") count(leftOut, "unsupported items")
            }
        }

        private fun walkChildren(el: Element, matrix: Matrix, style: Style, insideLayer: Boolean) {
            for (child in el.children()) walk(child, matrix, style, insideLayer)
        }

        private fun isInkscapeLayer(el: Element) = el.localName == "g" && el.getAttributeNS(NS_INKSCAPE, "groupmode") == "layer"

        // ---- Shapes

        /** Adds the fill and/or outline of [paths] (in the element's own units). */
        private fun shape(paths: List<SubPath>, matrix: Matrix, style: Style, fillable: Boolean = true) {
            if (paths.isEmpty() || !style.visible) return
            if (style.markers) count(leftOut, "arrowheads or markers")
            val fillColor = if (fillable) style.fillColor() else null
            if (fillColor != null) {
                val loops = paths.mapNotNull { sub ->
                    val pts = transform(sub.points, matrix).dedupe()
                    pts.takeIf { it.size >= 6 }
                }
                if (loops.isNotEmpty()) target().items += Item.Fill(loops, fillColor)
            }
            val strokeColor = style.strokeColor()
            val width = style.strokeWidth * matrix.scale
            if (strokeColor != null && width > 0f) {
                if (style.dashed) count(simplified, "dashed lines drawn solid")
                for (sub in paths) {
                    var pts = transform(sub.points, matrix).dedupe()
                    if (pts.size < 2) continue
                    if (sub.closed && pts.size >= 4) pts = pts + floatArrayOf(pts[0], pts[1])
                    target().items += Item.Line(sharpCorners(pts, width), strokeColor, width)
                }
            }
        }

        private fun rect(el: Element, matrix: Matrix): List<SubPath> {
            val x = num(el, "x")
            val y = num(el, "y")
            val w = length(el.getAttribute("width")) ?: 0f
            val h = length(el.getAttribute("height")) ?: 0f
            if (w <= 0f || h <= 0f) return emptyList()
            var rx = length(el.getAttribute("rx"))
            var ry = length(el.getAttribute("ry"))
            if (rx == null) rx = ry
            if (ry == null) ry = rx
            val crx = min(rx ?: 0f, w / 2f)
            val cry = min(ry ?: 0f, h / 2f)
            if (crx <= 0f || cry <= 0f) {
                return listOf(SubPath(floatArrayOf(x, y, x + w, y, x + w, y + h, x, y + h), closed = true))
            }
            val p = PathParser(tolerance / max(matrix.scale, 1e-6f))
            return p.parse(
                "M${x + crx},$y H${x + w - crx} A$crx,$cry 0 0 1 ${x + w},${y + cry} V${y + h - cry} " +
                    "A$crx,$cry 0 0 1 ${x + w - crx},${y + h} H${x + crx} A$crx,$cry 0 0 1 $x,${y + h - cry} " +
                    "V${y + cry} A$crx,$cry 0 0 1 ${x + crx},$y Z",
            )
        }

        private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, matrix: Matrix): List<SubPath> {
            if (rx <= 0f || ry <= 0f) return emptyList()
            return PathParser(tolerance / max(matrix.scale, 1e-6f)).parse(
                "M${cx + rx},$cy A$rx,$ry 0 0 1 $cx,${cy + ry} A$rx,$ry 0 0 1 ${cx - rx},$cy " +
                    "A$rx,$ry 0 0 1 $cx,${cy - ry} A$rx,$ry 0 0 1 ${cx + rx},$cy Z",
            )
        }

        private fun transform(points: FloatArray, m: Matrix): FloatArray {
            val out = FloatArray(points.size)
            for (i in points.indices step 2) {
                out[i] = m.x(points[i], points[i + 1])
                out[i + 1] = m.y(points[i], points[i + 1])
            }
            return out
        }

        // ---- Text

        private fun text(el: Element, matrix: Matrix, style: Style) {
            if (!style.visible) return
            val color = style.fillColor() ?: style.strokeColor() ?: return
            val baseX = numbers(el.getAttribute("x")).firstOrNull() ?: 0f
            val baseY = numbers(el.getAttribute("y")).firstOrNull() ?: 0f
            // Lines: each tspan with its own x/y/dy starts a new line; other text joins the current one.
            val lines = ArrayList<StringBuilder>().apply { add(StringBuilder()) }
            for (i in 0 until el.childNodes.length) {
                val node = el.childNodes.item(i)
                if (node is Element && node.localName == "tspan") {
                    val newLine = node.hasAttribute("y") || node.hasAttribute("dy")
                    if (newLine && lines.last().isNotBlank()) lines += StringBuilder()
                    lines.last().append(node.textContent)
                } else if (node !is Element) {
                    lines.last().append(node.textContent)
                }
            }
            val content = lines.map { it.toString().replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
            if (content.isEmpty()) return
            if (abs(matrix.b) > 1e-4f || abs(matrix.c) > 1e-4f) count(simplified, "rotated text placed straight")
            val textStyle = TextStyle(
                font = TextFont.fromSvgFamily(style.fontFamily),
                size = (style.fontSize * matrix.scale * 10f).roundToInt() / 10f,
                bold = style.bold,
            )
            val x = matrix.x(baseX, baseY)
            val baseline = matrix.y(baseX, baseY)
            val firstLine = content.substringBefore('\n')
            val width = TextLayout.measurer.width(firstLine, textStyle)
            val left = when (style.anchor) {
                "middle" -> x - width / 2f
                "end" -> x - width
                else -> x
            }
            val top = baseline - TextLayout.measurer.metrics(textStyle).ascent
            target().items += Item.Text(TextItem(content, left, top), color, textStyle)
        }

        // ---- Styles

        private fun declarations(el: Element): Map<String, String> {
            val out = HashMap<String, String>()
            for (name in Style.PROPERTIES) el.getAttribute(name).takeIf { it.isNotBlank() }?.let { out[name] = it }
            css.filter { it.matches(el) }.sortedBy { it.specificity }.forEach { out.putAll(it.declarations) }
            out.putAll(parseDeclarations(el.getAttribute("style")))
            return out
        }

        /** Gradients become the average of their colours; patterns can't be shown. */
        private fun resolvePaint(id: String): Int? {
            var el = byId[id] ?: return null
            if (el.localName == "pattern") {
                count(leftOut, "patterns")
                return null
            }
            if (el.localName != "linearGradient" && el.localName != "radialGradient") return null
            // A gradient may borrow its colours from another one.
            var guard = 0
            while (el.children().none { it.localName == "stop" } && guard++ < 8) {
                val href = el.getAttributeNS(NS_XLINK, "href").ifEmpty { el.getAttribute("href") }.removePrefix("#")
                el = byId[href] ?: break
            }
            val stops = el.children().filter { it.localName == "stop" }.mapNotNull { stop ->
                val d = HashMap<String, String>()
                stop.getAttribute("stop-color").takeIf { it.isNotBlank() }?.let { d["stop-color"] = it }
                stop.getAttribute("stop-opacity").takeIf { it.isNotBlank() }?.let { d["stop-opacity"] = it }
                d.putAll(parseDeclarations(stop.getAttribute("style")))
                val rgb = parseColor(d["stop-color"] ?: "black") ?: return@mapNotNull null
                val a = (d["stop-opacity"]?.trim()?.toFloatOrNull() ?: 1f).coerceIn(0f, 1f)
                rgb to a
            }.toList()
            if (stops.isEmpty()) return null
            count(simplified, "gradients shown as one colour")
            val r = stops.sumOf { (it.first shr 16) and 0xFF } / stops.size
            val g = stops.sumOf { (it.first shr 8) and 0xFF } / stops.size
            val b = stops.sumOf { it.first and 0xFF } / stops.size
            val a = (stops.map { it.second }.average() * 255).roundToInt()
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        // ---- Turning items into layers

        private fun buildLayers(group: Group): List<Layer> {
            val byStyle = LinkedHashMap<Any, MutableList<Item>>()
            for (item in group.items) {
                val key: Any = when (item) {
                    is Item.Line -> Triple("lines", item.color, (item.width * 100f).roundToInt())
                    is Item.Fill -> Pair("fill", item.color)
                    is Item.Text -> Triple("text", item.color, item.style)
                }
                byStyle.getOrPut(key) { ArrayList() } += item
            }
            if (byStyle.isEmpty()) {
                return listOf(Layer(name = group.name, visible = group.visible, opacity = group.opacity))
            }
            return byStyle.values.mapIndexed { index, items ->
                val name = if (index == 0) group.name else "${group.name} (${index + 1})"
                when (val first = items.first()) {
                    is Item.Line -> Layer(
                        name = name, visible = group.visible, opacity = group.opacity,
                        color = first.color, lineWidth = first.width,
                        strokes = items.map { Stroke((it as Item.Line).points) },
                    )
                    is Item.Fill -> Layer(
                        name = name, visible = group.visible, opacity = group.opacity, kind = LayerKind.Shapes,
                        color = first.color, shapes = items.map { Shape((it as Item.Fill).loops) },
                    )
                    is Item.Text -> Layer(
                        name = name, visible = group.visible, opacity = group.opacity, kind = LayerKind.Text,
                        color = first.color, textStyle = first.style, texts = items.map { (it as Item.Text).item },
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------ Geometry helpers

    private class SubPath(val points: FloatArray, val closed: Boolean)

    /**
     * Lines in this app are drawn as smooth curves through their points, which would round off
     * sharp corners (a rectangle would look like a cushion). Adding a point just either side of
     * each corner keeps it sharp, hidden inside the round line join.
     */
    private fun sharpCorners(points: FloatArray, width: Float): FloatArray {
        val n = points.size / 2
        if (n < 2) return points
        val out = ArrayList<Float>(points.size * 2)
        for (i in 0 until n - 1) {
            val ax = points[2 * i]; val ay = points[2 * i + 1]
            val bx = points[2 * i + 2]; val by = points[2 * i + 3]
            val len = hypot(bx - ax, by - ay)
            out += ax; out += ay
            val eps = min(width * 0.4f, len / 3f)
            if (eps > 0f && len > 3f * eps) {
                val ux = (bx - ax) / len
                val uy = (by - ay) / len
                out += ax + ux * eps; out += ay + uy * eps
                out += bx - ux * eps; out += by - uy * eps
            }
        }
        out += points[2 * n - 2]; out += points[2 * n - 1]
        return out.toFloatArray()
    }

    /** Drops repeated points (they add nothing and upset some geometry). */
    private fun FloatArray.dedupe(): FloatArray {
        if (size < 4) return this
        val out = ArrayList<Float>(size)
        out += this[0]; out += this[1]
        for (i in 2 until size step 2) {
            if (abs(this[i] - out[out.size - 2]) < 1e-4f && abs(this[i + 1] - out[out.size - 1]) < 1e-4f) continue
            out += this[i]; out += this[i + 1]
        }
        return out.toFloatArray()
    }

    /** An SVG transform: x' = a x + c y + e, y' = b x + d y + f. */
    private class Matrix(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
        /** This transform applied after [o]. */
        fun times(o: Matrix) = Matrix(
            a * o.a + c * o.b, b * o.a + d * o.b,
            a * o.c + c * o.d, b * o.c + d * o.d,
            a * o.e + c * o.f + e, b * o.e + d * o.f + f,
        )

        fun x(px: Float, py: Float) = a * px + c * py + e
        fun y(px: Float, py: Float) = b * px + d * py + f

        /** How much it scales lengths, on average. */
        val scale: Float get() = sqrt(abs(a * d - b * c))

        companion object {
            val IDENTITY = Matrix(1f, 0f, 0f, 1f, 0f, 0f)
            fun translate(x: Float, y: Float) = Matrix(1f, 0f, 0f, 1f, x, y)
        }
    }

    private fun parseTransform(text: String): Matrix {
        var m = Matrix.IDENTITY
        for (match in Regex("""(matrix|translate|scale|rotate|skewX|skewY)\s*\(([^)]*)\)""").findAll(text)) {
            val v = numbers(match.groupValues[2])
            val t = when (match.groupValues[1]) {
                "matrix" -> if (v.size >= 6) Matrix(v[0], v[1], v[2], v[3], v[4], v[5]) else Matrix.IDENTITY
                "translate" -> Matrix.translate(v.getOrElse(0) { 0f }, v.getOrElse(1) { 0f })
                "scale" -> {
                    val sx = v.getOrElse(0) { 1f }
                    Matrix(sx, 0f, 0f, v.getOrElse(1) { sx }, 0f, 0f)
                }
                "rotate" -> {
                    val r = v.getOrElse(0) { 0f } * PI.toFloat() / 180f
                    val rot = Matrix(cos(r), sin(r), -sin(r), cos(r), 0f, 0f)
                    if (v.size >= 3) Matrix.translate(v[1], v[2]).times(rot).times(Matrix.translate(-v[1], -v[2])) else rot
                }
                "skewX" -> Matrix(1f, 0f, tan(v.getOrElse(0) { 0f } * PI.toFloat() / 180f), 1f, 0f, 0f)
                else -> Matrix(1f, tan(v.getOrElse(0) { 0f } * PI.toFloat() / 180f), 0f, 1f, 0f, 0f)
            }
            m = m.times(t)
        }
        return m
    }

    /** Reads path data ("M 10 10 L 20 20 C ..."), turning curves into points [tolerance] apart from the true curve. */
    private class PathParser(tolerance: Float) {
        private val tol = max(tolerance, 1e-4f)
        private val paths = ArrayList<SubPath>()
        private val current = ArrayList<Float>()
        private var startX = 0f
        private var startY = 0f
        private var x = 0f
        private var y = 0f

        fun parse(d: String): List<SubPath> {
            val s = Scanner(d)
            var cmd = ' '
            var lastCtrlX = 0f
            var lastCtrlY = 0f
            var lastCmd = ' '
            while (true) {
                s.skipSeparators()
                if (s.atEnd()) break
                if (s.peekIsCommand()) cmd = s.next() else if (cmd == ' ') break
                val rel = cmd.isLowerCase()
                val ox = if (rel) x else 0f
                val oy = if (rel) y else 0f
                when (cmd.uppercaseChar()) {
                    'M' -> {
                        val nx = s.number() ?: break
                        val ny = s.number() ?: break
                        finish(closed = false)
                        x = ox + nx; y = oy + ny
                        startX = x; startY = y
                        add(x, y)
                        cmd = if (rel) 'l' else 'L' // further pairs are lines
                    }
                    'L' -> {
                        val nx = s.number() ?: break
                        val ny = s.number() ?: break
                        lineTo(ox + nx, oy + ny)
                    }
                    'H' -> lineTo((s.number() ?: break) + ox, y)
                    'V' -> lineTo(x, (s.number() ?: break) + oy)
                    'C' -> {
                        val v = s.numbers(6) ?: break
                        cubic(ox + v[0], oy + v[1], ox + v[2], oy + v[3], ox + v[4], oy + v[5])
                        lastCtrlX = ox + v[2]; lastCtrlY = oy + v[3]
                    }
                    'S' -> {
                        val v = s.numbers(4) ?: break
                        val c1x = if (lastCmd in "CcSs") 2 * x - lastCtrlX else x
                        val c1y = if (lastCmd in "CcSs") 2 * y - lastCtrlY else y
                        cubic(c1x, c1y, ox + v[0], oy + v[1], ox + v[2], oy + v[3])
                        lastCtrlX = ox + v[0]; lastCtrlY = oy + v[1]
                    }
                    'Q' -> {
                        val v = s.numbers(4) ?: break
                        quad(ox + v[0], oy + v[1], ox + v[2], oy + v[3])
                        lastCtrlX = ox + v[0]; lastCtrlY = oy + v[1]
                    }
                    'T' -> {
                        val v = s.numbers(2) ?: break
                        val cx = if (lastCmd in "QqTt") 2 * x - lastCtrlX else x
                        val cy = if (lastCmd in "QqTt") 2 * y - lastCtrlY else y
                        quad(cx, cy, ox + v[0], oy + v[1])
                        lastCtrlX = cx; lastCtrlY = cy
                    }
                    'A' -> {
                        val rx = s.number() ?: break
                        val ry = s.number() ?: break
                        val rot = s.number() ?: break
                        val large = s.flag() ?: break
                        val sweep = s.flag() ?: break
                        val ex = s.number() ?: break
                        val ey = s.number() ?: break
                        arc(rx, ry, rot, large, sweep, ox + ex, oy + ey)
                    }
                    'Z' -> {
                        finish(closed = true)
                        x = startX; y = startY
                    }
                    else -> break
                }
                lastCmd = cmd
            }
            finish(closed = false)
            return paths
        }

        private fun add(px: Float, py: Float) {
            current += px; current += py
        }

        private fun ensureStarted() {
            if (current.isEmpty()) add(x, y)
        }

        private fun lineTo(nx: Float, ny: Float) {
            ensureStarted()
            x = nx; y = ny
            add(x, y)
        }

        private fun cubic(c1x: Float, c1y: Float, c2x: Float, c2y: Float, ex: Float, ey: Float) {
            ensureStarted()
            val len = hypot(c1x - x, c1y - y) + hypot(c2x - c1x, c2y - c1y) + hypot(ex - c2x, ey - c2y)
            val n = ceil(sqrt(len / tol)).toInt().coerceIn(1, 200)
            for (i in 1..n) {
                val t = i.toFloat() / n
                val u = 1 - t
                add(
                    u * u * u * x + 3 * u * u * t * c1x + 3 * u * t * t * c2x + t * t * t * ex,
                    u * u * u * y + 3 * u * u * t * c1y + 3 * u * t * t * c2y + t * t * t * ey,
                )
            }
            x = ex; y = ey
        }

        private fun quad(cx: Float, cy: Float, ex: Float, ey: Float) {
            ensureStarted()
            val len = hypot(cx - x, cy - y) + hypot(ex - cx, ey - cy)
            val n = ceil(sqrt(len / tol)).toInt().coerceIn(1, 200)
            for (i in 1..n) {
                val t = i.toFloat() / n
                val u = 1 - t
                add(u * u * x + 2 * u * t * cx + t * t * ex, u * u * y + 2 * u * t * cy + t * t * ey)
            }
            x = ex; y = ey
        }

        /** An elliptical arc to (ex, ey), as in the SVG spec (endpoint to centre form). */
        private fun arc(rxIn: Float, ryIn: Float, rotationDeg: Float, large: Boolean, sweep: Boolean, ex: Float, ey: Float) {
            ensureStarted()
            var rx = abs(rxIn)
            var ry = abs(ryIn)
            if (rx == 0f || ry == 0f || (ex == x && ey == y)) {
                lineTo(ex, ey)
                return
            }
            val phi = rotationDeg * PI / 180.0
            val cosP = cos(phi)
            val sinP = sin(phi)
            val dx = (x - ex) / 2.0
            val dy = (y - ey) / 2.0
            val x1 = cosP * dx + sinP * dy
            val y1 = -sinP * dx + cosP * dy
            var rxd = rx.toDouble()
            var ryd = ry.toDouble()
            val lambda = (x1 * x1) / (rxd * rxd) + (y1 * y1) / (ryd * ryd)
            if (lambda > 1) {
                rxd *= sqrt(lambda); ryd *= sqrt(lambda)
            }
            val num = rxd * rxd * ryd * ryd - rxd * rxd * y1 * y1 - ryd * ryd * x1 * x1
            val den = rxd * rxd * y1 * y1 + ryd * ryd * x1 * x1
            var coef = if (den == 0.0) 0.0 else sqrt(max(0.0, num / den))
            if (large == sweep) coef = -coef
            val cxp = coef * rxd * y1 / ryd
            val cyp = -coef * ryd * x1 / rxd
            val cx = cosP * cxp - sinP * cyp + (x + ex) / 2.0
            val cy = sinP * cxp + cosP * cyp + (y + ey) / 2.0
            val theta1 = atan2((y1 - cyp) / ryd, (x1 - cxp) / rxd)
            var dTheta = atan2((-y1 - cyp) / ryd, (-x1 - cxp) / rxd) - theta1
            if (sweep && dTheta < 0) dTheta += 2 * PI
            if (!sweep && dTheta > 0) dTheta -= 2 * PI
            val r = max(rxd, ryd)
            val step = 2 * acos(max(-1.0, 1 - tol / r)).coerceAtLeast(1e-3)
            val n = ceil(abs(dTheta) / step).toInt().coerceIn(1, 400)
            for (i in 1..n) {
                val t = theta1 + dTheta * i / n
                val px = cx + rxd * cos(t) * cosP - ryd * sin(t) * sinP
                val py = cy + rxd * cos(t) * sinP + ryd * sin(t) * cosP
                add(px.toFloat(), py.toFloat())
            }
            x = ex; y = ey
        }

        private fun finish(closed: Boolean) {
            if (current.size >= 4 || (current.size >= 2 && closed)) paths += SubPath(current.toFloatArray(), closed)
            current.clear()
        }
    }

    /** Reads numbers, commands and arc flags from path data. */
    private class Scanner(private val s: String) {
        private var i = 0

        fun atEnd() = i >= s.length
        fun skipSeparators() {
            while (i < s.length && (s[i].isWhitespace() || s[i] == ',')) i++
        }

        fun peekIsCommand(): Boolean = i < s.length && s[i] in "MmLlHhVvCcSsQqTtAaZz"
        fun next(): Char = s[i++]

        fun number(): Float? {
            skipSeparators()
            val start = i
            if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
            var digits = false
            while (i < s.length && s[i].isDigit()) { i++; digits = true }
            if (i < s.length && s[i] == '.') {
                i++
                while (i < s.length && s[i].isDigit()) { i++; digits = true }
            }
            if (!digits) {
                i = start
                return null
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                val save = i
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i < s.length && s[i].isDigit()) while (i < s.length && s[i].isDigit()) i++ else i = save
            }
            return s.substring(start, i).toFloatOrNull()
        }

        fun numbers(count: Int): FloatArray? {
            val out = FloatArray(count)
            for (k in 0 until count) out[k] = number() ?: return null
            return out
        }

        /** Arc flags are a single 0 or 1, which may be written without separators ("a1 1 0 011 1"). */
        fun flag(): Boolean? {
            skipSeparators()
            if (i >= s.length) return null
            return when (s[i]) {
                '0' -> { i++; false }
                '1' -> { i++; true }
                else -> null
            }
        }
    }

    // ------------------------------------------------------------------ Styles

    private sealed interface Paint {
        data object None : Paint
        data object CurrentColor : Paint
        class Solid(val argb: Int) : Paint
    }

    private data class Style(
        val fill: Paint = Paint.Solid(BLACK),
        val stroke: Paint = Paint.None,
        val strokeWidth: Float = 1f,
        val fillOpacity: Float = 1f,
        val strokeOpacity: Float = 1f,
        /** Opacity of this element times all its parents'. */
        val opacity: Float = 1f,
        /** This element's own opacity. */
        val ownOpacity: Float = 1f,
        val visible: Boolean = true,
        val color: Int = BLACK,
        val fontFamily: String = "sans-serif",
        val fontSize: Float = 16f,
        val bold: Boolean = false,
        val anchor: String = "start",
        val dashed: Boolean = false,
        val markers: Boolean = false,
    ) {
        fun child(d: Map<String, String>, resolve: (String) -> Int?): Style {
            var s = copy(ownOpacity = 1f, markers = false)
            fun value(name: String) = d[name]?.trim()?.takeIf { it.isNotEmpty() && it != "inherit" }
            value("color")?.let { v -> parseColor(v)?.let { s = s.copy(color = it) } }
            value("fill")?.let { s = s.copy(fill = parsePaint(it, resolve)) }
            value("stroke")?.let { s = s.copy(stroke = parsePaint(it, resolve)) }
            value("stroke-width")?.let { v -> length(v)?.let { s = s.copy(strokeWidth = it) } }
            value("fill-opacity")?.let { v -> opacityValue(v)?.let { s = s.copy(fillOpacity = it) } }
            value("stroke-opacity")?.let { v -> opacityValue(v)?.let { s = s.copy(strokeOpacity = it) } }
            value("opacity")?.let { v -> opacityValue(v)?.let { s = s.copy(opacity = s.opacity * it, ownOpacity = it) } }
            value("visibility")?.let { s = s.copy(visible = it != "hidden" && it != "collapse") }
            value("font-family")?.let { s = s.copy(fontFamily = it) }
            value("font-size")?.let { v -> length(v)?.let { s = s.copy(fontSize = it) } }
            value("font-weight")?.let { s = s.copy(bold = it == "bold" || it == "bolder" || (it.toIntOrNull() ?: 400) >= 600) }
            value("text-anchor")?.let { s = s.copy(anchor = it) }
            value("stroke-dasharray")?.let { s = s.copy(dashed = it != "none" && numbers(it).any { n -> n > 0f }) }
            if (listOf("marker-start", "marker-mid", "marker-end", "marker").any { value(it).isUsable() }) s = s.copy(markers = true)
            return s
        }

        fun fillColor(): Int? = paintColor(fill, fillOpacity)
        fun strokeColor(): Int? = paintColor(stroke, strokeOpacity)

        private fun paintColor(paint: Paint, paintOpacity: Float): Int? {
            val argb = when (paint) {
                Paint.None -> return null
                Paint.CurrentColor -> color
                is Paint.Solid -> paint.argb
            }
            val alpha = ((argb ushr 24) / 255f) * paintOpacity * opacity
            if (alpha <= 0.004f) return null
            return ((alpha * 255).roundToInt().coerceIn(0, 255) shl 24) or (argb and 0x00FFFFFF)
        }

        companion object {
            val PROPERTIES = listOf(
                "fill", "stroke", "stroke-width", "fill-opacity", "stroke-opacity", "opacity", "display",
                "visibility", "color", "font-family", "font-size", "font-weight", "text-anchor",
                "stroke-dasharray", "clip-path", "mask", "filter", "marker-start", "marker-mid", "marker-end",
            )
        }
    }

    private fun String?.isUsable() = this != null && this.isNotBlank() && this.trim() != "none"

    private fun parsePaint(text: String, resolve: (String) -> Int?): Paint {
        val t = text.trim()
        if (t == "none" || t == "transparent") return Paint.None
        if (t == "currentColor") return Paint.CurrentColor
        if (t.startsWith("url(")) {
            val id = t.substringAfter("#").substringBefore(")").trim().trim('"', '\'')
            resolve(id)?.let { return Paint.Solid(it) }
            // A fallback colour may follow the url.
            val fallback = t.substringAfter(")").trim()
            return if (fallback.isNotEmpty()) parsePaint(fallback, resolve) else Paint.None
        }
        return parseColor(t)?.let { Paint.Solid(it) } ?: Paint.Solid(BLACK)
    }

    private fun opacityValue(text: String): Float? {
        val t = text.trim()
        val v = if (t.endsWith("%")) t.dropLast(1).toFloatOrNull()?.div(100f) else t.toFloatOrNull()
        return v?.coerceIn(0f, 1f)
    }

    /** "#rgb", "#rrggbb", "#rrggbbaa", "rgb(...)", "rgba(...)" or a colour name. ARGB, or null if not a colour. */
    fun parseColor(text: String): Int? {
        val t = text.trim().lowercase()
        if (t.startsWith("#")) {
            val hex = t.substring(1)
            val full = when (hex.length) {
                3 -> hex.map { "$it$it" }.joinToString("") + "ff"
                4 -> hex.map { "$it$it" }.joinToString("")
                6 -> hex + "ff"
                8 -> hex
                else -> return null
            }
            val v = full.toLongOrNull(16) ?: return null
            return (((v and 0xFF) shl 24) or (v ushr 8)).toInt()
        }
        if (t.startsWith("rgb")) {
            val parts = t.substringAfter("(").substringBefore(")").split(',', ' ', '/').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.size < 3) return null
            fun channel(p: String) = (if (p.endsWith("%")) (p.dropLast(1).toFloatOrNull() ?: 0f) * 2.55f else p.toFloatOrNull() ?: 0f)
                .roundToInt().coerceIn(0, 255)
            val a = parts.getOrNull(3)?.let { opacityValue(it) } ?: 1f
            return ((a * 255).roundToInt() shl 24) or (channel(parts[0]) shl 16) or (channel(parts[1]) shl 8) or channel(parts[2])
        }
        return NAMED_COLORS[t]?.let { it or (0xFF shl 24) }
    }

    private val NAMED_COLORS = mapOf(
        "black" to 0x000000, "white" to 0xFFFFFF, "red" to 0xFF0000, "green" to 0x008000, "blue" to 0x0000FF,
        "yellow" to 0xFFFF00, "orange" to 0xFFA500, "purple" to 0x800080, "pink" to 0xFFC0CB, "brown" to 0xA52A2A,
        "gray" to 0x808080, "grey" to 0x808080, "lightgray" to 0xD3D3D3, "lightgrey" to 0xD3D3D3,
        "darkgray" to 0xA9A9A9, "darkgrey" to 0xA9A9A9, "silver" to 0xC0C0C0, "navy" to 0x000080, "teal" to 0x008080,
        "maroon" to 0x800000, "olive" to 0x808000, "lime" to 0x00FF00, "aqua" to 0x00FFFF, "cyan" to 0x00FFFF,
        "fuchsia" to 0xFF00FF, "magenta" to 0xFF00FF, "gold" to 0xFFD700, "skyblue" to 0x87CEEB,
        "lightblue" to 0xADD8E6, "darkblue" to 0x00008B, "darkgreen" to 0x006400, "lightgreen" to 0x90EE90,
        "darkred" to 0x8B0000, "coral" to 0xFF7F50, "salmon" to 0xFA8072, "tomato" to 0xFF6347,
        "crimson" to 0xDC143C, "indigo" to 0x4B0082, "violet" to 0xEE82EE, "beige" to 0xF5F5DC, "tan" to 0xD2B48C,
        "khaki" to 0xF0E68C, "turquoise" to 0x40E0D0, "steelblue" to 0x4682B4, "royalblue" to 0x4169E1,
        "forestgreen" to 0x228B22, "chocolate" to 0xD2691E, "sienna" to 0xA0522D, "orchid" to 0xDA70D6,
        "plum" to 0xDDA0DD, "lavender" to 0xE6E6FA, "ivory" to 0xFFFFF0, "whitesmoke" to 0xF5F5F5,
        "dimgray" to 0x696969, "dimgrey" to 0x696969, "slategray" to 0x708090, "hotpink" to 0xFF69B4,
    )

    private fun parseDeclarations(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (part in text.split(';')) {
            val name = part.substringBefore(':', "").trim().lowercase()
            val value = part.substringAfter(':', "").replace("!important", "").trim()
            if (name.isNotEmpty() && value.isNotEmpty()) out[name] = value
        }
        return out
    }

    /** One rule from a `<style>` sheet. Only simple selectors: tag, .class, #id, tag.class. */
    private class CssRule(val selector: String, val declarations: Map<String, String>) {
        private val tag = selector.substringBefore('.').substringBefore('#').takeIf { it.isNotEmpty() && it != "*" }
        private val cls = selector.substringAfter('.', "").substringBefore('#').takeIf { it.isNotEmpty() }
        private val id = selector.substringAfter('#', "").substringBefore('.').takeIf { it.isNotEmpty() }
        val specificity = (if (id != null) 100 else 0) + (if (cls != null) 10 else 0) + (if (tag != null) 1 else 0)

        fun matches(el: Element): Boolean =
            (tag == null || el.localName == tag) &&
                (cls == null || el.getAttribute("class").split(' ').any { it == cls }) &&
                (id == null || el.getAttribute("id") == id)
    }

    private fun parseCss(text: String): List<CssRule> {
        val clean = text.replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
        val rules = ArrayList<CssRule>()
        for (match in Regex("""([^{}@]+)\{([^}]*)\}""").findAll(clean)) {
            val decl = parseDeclarations(match.groupValues[2])
            for (sel in match.groupValues[1].split(',')) {
                val s = sel.trim()
                // Only simple selectors; anything with spaces, > or : is skipped.
                if (s.isNotEmpty() && s.none { it.isWhitespace() || it in ">+~:[" }) rules += CssRule(s, decl)
            }
        }
        return rules
    }

    // ------------------------------------------------------------------ Small helpers

    /** All the numbers in a string, e.g. "10,20 30 40" or a viewBox. */
    private fun numbers(text: String): FloatArray =
        Regex("""[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""").findAll(text).mapNotNull { it.value.toFloatOrNull() }.toList().toFloatArray()

    /** A length like "12", "12px", "9pt" or "1.5em" (em as 16 px), in user units. Percentages aren't supported. */
    private fun length(text: String): Float? {
        val t = text.trim()
        if (t.isEmpty() || t.endsWith("%")) return null
        val v = Regex("""^[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""").find(t)?.value?.toFloatOrNull() ?: return null
        return when (t.substring(t.indexOfFirst { it.isLetter() }.takeIf { it >= 0 } ?: t.length)) {
            "pt" -> v * 4f / 3f
            "pc" -> v * 16f
            "mm" -> v * 96f / 25.4f
            "cm" -> v * 96f / 2.54f
            "in" -> v * 96f
            "em", "rem" -> v * 16f
            else -> v
        }
    }

    private fun num(el: Element, name: String): Float = length(el.getAttribute(name)) ?: 0f

    private fun Element.children(): Sequence<Element> = sequence {
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element) yield(node)
        }
    }

    private fun Element.descendants(): Sequence<Element> = sequence {
        for (child in children()) {
            yield(child)
            yieldAll(child.descendants())
        }
    }
}
