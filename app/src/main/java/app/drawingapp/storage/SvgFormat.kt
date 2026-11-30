package app.drawingapp.storage

import app.drawingapp.model.Bounds
import app.drawingapp.model.Drawing
import app.drawingapp.model.Layer
import app.drawingapp.model.LayerImage
import java.util.Base64
import app.drawingapp.model.LayerKind
import app.drawingapp.model.LayerSplitter
import app.drawingapp.model.Shape
import app.drawingapp.model.Stroke
import app.drawingapp.model.StyledStroke
import app.drawingapp.model.TextFont
import app.drawingapp.model.TextItem
import app.drawingapp.model.TextLayout
import app.drawingapp.model.TextStyle
import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Reads and writes drawings as SVG.
 *
 * - Each layer is a `<g>` marked as a layer the way Inkscape does it, so files open with
 *   their layers in Inkscape and display correctly in any browser.
 * - The layer's line style (colour, thickness, round ends) is set once on its `<g>`, which
 *   every line inside inherits.
 * - Each line is a smooth `<path>`. It also carries its exact pen points in a `da:points`
 *   attribute, so the app can reopen the file without any loss.
 * - Text layers hold `<text>` (one `<tspan>` per line); fill layers hold filled `<path>`s
 *   (straight-sided outlines, holes by the even-odd rule). Their style is on the `<g>` too.
 * - Reading also accepts a style on each `<path>` (files from before layer styles). Lines
 *   with different styles on one layer are split into one layer per style.
 */
object SvgFormat {
    const val NS_SVG = "http://www.w3.org/2000/svg"
    const val NS_INKSCAPE = "http://www.inkscape.org/namespaces/inkscape"
    const val NS_APP = "urn:drawingapp:v1"
    const val NS_XLINK = "http://www.w3.org/1999/xlink"

    private const val MARGIN = 16f

    // ------------------------------------------------------------------ Writing

    /**
     * The area a saved or exported file covers: everything drawn plus a small margin.
     * PNG export uses the same area, so SVG and PNG exports line up exactly.
     */
    fun pageBounds(drawing: Drawing, includeHidden: Boolean, includePictures: Boolean = true): Bounds =
        drawing.contentBounds(includeHidden = includeHidden, includePictures = includePictures)?.inflate(MARGIN)
            ?: Bounds(0f, 0f, 100f, 100f)

    /**
     * @param includeHidden write hidden layers too (hidden in the SVG with display:none).
     * @param includeAppData write the app's extra data (exact points, active layer).
     * @param background an ARGB colour to fill the page with, or null for transparent.
     * @param includePictures write picture layers (embedded in the file).
     */
    fun write(
        drawing: Drawing,
        title: String,
        includeHidden: Boolean = true,
        includeAppData: Boolean = true,
        background: Int? = null,
        includePictures: Boolean = true,
    ): String {
        val layers = drawing.layers.filter { (includeHidden || it.visible) && (includePictures || !it.isPicture) }
        val content = pageBounds(drawing, includeHidden, includePictures)

        val sb = StringBuilder(4096)
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("<svg xmlns=\"").append(NS_SVG).append('"')
        sb.append(" xmlns:xlink=\"").append(NS_XLINK).append('"')
        sb.append(" xmlns:inkscape=\"").append(NS_INKSCAPE).append('"')
        if (includeAppData) sb.append(" xmlns:da=\"").append(NS_APP).append("\" da:version=\"1\"")
        sb.append(" width=\"").num(content.width).append('"')
        sb.append(" height=\"").num(content.height).append('"')
        sb.append(" viewBox=\"").num(content.left).append(' ').num(content.top).append(' ')
            .num(content.width).append(' ').num(content.height).append("\">\n")
        sb.append("  <title>").append(escape(title)).append("</title>\n")
        if (background != null) {
            sb.append("  <rect x=\"").num(content.left).append("\" y=\"").num(content.top)
                .append("\" width=\"").num(content.width).append("\" height=\"").num(content.height)
                .append("\" fill=\"").append(hexColor(background)).append("\"/>\n")
        }

        for ((index, layer) in layers.withIndex()) {
            sb.append("  <g id=\"layer").append(index + 1).append('"')
            sb.append(" inkscape:groupmode=\"layer\" inkscape:label=\"").append(escape(layer.name)).append('"')
            if (layer.opacity < 1f) sb.append(" opacity=\"").num(layer.opacity, 3).append('"')
            if (!layer.visible) sb.append(" style=\"display:none\"")
            if (includeAppData && layer.id == drawing.activeLayerId) sb.append(" da:active=\"true\"")
            if (layer.isLines) writeLineStyle(sb, layer)
            if (layer.isText) writeTextStyle(sb, layer, includeAppData)
            if (layer.isShapes) writeFillStyle(sb, layer, includeAppData)
            sb.append(">\n")
            layer.image?.let { writeImage(sb, it) }
            for (stroke in layer.strokes) writeStroke(sb, stroke, includeAppData)
            for (item in layer.texts) writeText(sb, item, layer.textStyle, includeAppData)
            for (shape in layer.shapes) writeShape(sb, shape)
            sb.append("  </g>\n")
        }
        sb.append("</svg>\n")
        return sb.toString()
    }

    /** A picture, embedded in the file as a data URI so the SVG is self-contained. */
    private fun writeImage(sb: StringBuilder, image: LayerImage) {
        sb.append("    <image x=\"").num(image.x).append("\" y=\"").num(image.y)
            .append("\" width=\"").num(image.width).append("\" height=\"").num(image.height)
            .append("\" preserveAspectRatio=\"none\" xlink:href=\"data:").append(image.mimeType).append(";base64,")
            .append(Base64.getEncoder().encodeToString(image.bytes))
            .append("\"/>\n")
    }

    /** The layer's line style, as attributes on its `<g>` that every line inside inherits. */
    private fun writeLineStyle(sb: StringBuilder, layer: Layer) {
        sb.append(" fill=\"none\" stroke=\"").append(hexColor(layer.color)).append('"')
        val alpha = (layer.color ushr 24) and 0xFF
        if (alpha < 255) sb.append(" stroke-opacity=\"").num(alpha / 255f, 3).append('"')
        sb.append(" stroke-width=\"").num(layer.lineWidth).append('"')
        sb.append(" stroke-linecap=\"round\" stroke-linejoin=\"round\"")
    }

    /** A fill layer's colour on its `<g>`, inherited by every filled `<path>` inside. */
    private fun writeFillStyle(sb: StringBuilder, layer: Layer, includeAppData: Boolean) {
        if (includeAppData) sb.append(" da:kind=\"shapes\"")
        sb.append(" fill=\"").append(hexColor(layer.color)).append('"')
        val alpha = (layer.color ushr 24) and 0xFF
        if (alpha < 255) sb.append(" fill-opacity=\"").num(alpha / 255f, 3).append('"')
        sb.append(" fill-rule=\"evenodd\" stroke=\"none\"")
    }

    /** A filled area: each outline as "M x y L x y x y ... Z". */
    private fun writeShape(sb: StringBuilder, shape: Shape) {
        sb.append("    <path d=\"")
        for ((index, loop) in shape.loops.withIndex()) {
            if (index > 0) sb.append(' ')
            sb.append('M').num(loop[0]).append(' ').num(loop[1]).append(" L")
            for (i in 2 until loop.size step 2) sb.append(' ').num(loop[i]).append(' ').num(loop[i + 1])
            sb.append(" Z")
        }
        sb.append("\"/>\n")
    }

    /** The layer's text style on its `<g>`, inherited by every `<text>` inside. */
    private fun writeTextStyle(sb: StringBuilder, layer: Layer, includeAppData: Boolean) {
        if (includeAppData) sb.append(" da:kind=\"text\"")
        sb.append(" fill=\"").append(hexColor(layer.color)).append('"')
        val alpha = (layer.color ushr 24) and 0xFF
        if (alpha < 255) sb.append(" fill-opacity=\"").num(alpha / 255f, 3).append('"')
        val style = layer.textStyle
        sb.append(" font-family=\"").append(escape(style.font.svgFamily)).append('"')
        sb.append(" font-size=\"").num(style.size).append('"')
        if (style.bold) sb.append(" font-weight=\"bold\"")
    }

    /**
     * A piece of text: one `<tspan>` per line, each placed on its baseline, so it looks the same
     * in other programs (as far as they have the font) and stays editable there.
     */
    private fun writeText(sb: StringBuilder, item: TextItem, style: TextStyle, includeAppData: Boolean) {
        sb.append("    <text x=\"").num(item.x).append("\" y=\"").num(TextLayout.baseline(item, style, 0))
            .append("\" xml:space=\"preserve\"")
        if (includeAppData) sb.append(" da:top=\"").num(item.y).append('"')
        sb.append('>')
        for ((index, line) in item.lines.withIndex()) {
            sb.append("<tspan x=\"").num(item.x).append("\" y=\"").num(TextLayout.baseline(item, style, index))
                .append("\">").append(escape(line)).append("</tspan>")
        }
        sb.append("</text>\n")
    }

    private fun writeStroke(sb: StringBuilder, stroke: Stroke, includeAppData: Boolean) {
        val p = stroke.points
        val n = stroke.pointCount
        sb.append("    <path d=\"M").num(p[0]).append(' ').num(p[1])
        when {
            // A single tap: a zero-length line with round caps draws as a dot.
            n == 1 -> sb.append(" L").num(p[0]).append(' ').num(p[1])
            n == 2 -> sb.append(" L").num(p[2]).append(' ').num(p[3])
            else -> {
                // Same smoothing as on screen: curves through the midpoints between points.
                for (i in 1 until n - 1) {
                    val x = p[2 * i]
                    val y = p[2 * i + 1]
                    sb.append(" Q").num(x).append(' ').num(y).append(' ')
                        .num((x + p[2 * i + 2]) / 2f).append(' ').num((y + p[2 * i + 3]) / 2f)
                }
                sb.append(" L").num(p[2 * n - 2]).append(' ').num(p[2 * n - 1])
            }
        }
        sb.append('"')
        if (includeAppData) {
            sb.append(" da:points=\"")
            for (i in 0 until n) {
                if (i > 0) sb.append(' ')
                sb.num(p[2 * i]).append(',').num(p[2 * i + 1])
            }
            sb.append('"')
        }
        sb.append("/>\n")
    }

    // ------------------------------------------------------------------ Reading

    class Loaded(val title: String, val drawing: Drawing)

    /** Reads a drawing written by [write]. Throws if the file isn't a readable SVG. */
    fun read(input: InputStream): Loaded {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
            trySetFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val root = factory.newDocumentBuilder().parse(input).documentElement
        require(root.localName == "svg") { "Not an SVG file" }

        var title = ""
        val layers = ArrayList<Layer>()
        var activeId: Long? = null

        for (el in root.childElements()) {
            when (el.localName) {
                "title" -> title = el.textContent.trim()
                "g" -> {
                    val name = el.getAttributeNS(NS_INKSCAPE, "label").ifEmpty { "Layer ${layers.size + 1}" }
                    val visible = !el.getAttribute("style").replace(" ", "").contains("display:none")
                    val opacity = el.getAttribute("opacity").toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f
                    if (el.getAttributeNS(NS_APP, "kind") == "shapes") {
                        val layer = readFillLayer(el, name, visible, opacity)
                        if (el.getAttributeNS(NS_APP, "active") == "true") activeId = layer.id
                        layers += layer
                        continue
                    }
                    val isText = el.getAttributeNS(NS_APP, "kind") == "text" ||
                        el.childElements().any { it.localName == "text" }
                    if (isText) {
                        val layer = readTextLayer(el, name, visible, opacity)
                        if (el.getAttributeNS(NS_APP, "active") == "true") activeId = layer.id
                        layers += layer
                        continue
                    }
                    val layerStyle = readLineStyle(el, inherited = null)
                    val lines = el.childElements()
                        .filter { it.localName == "path" }
                        .mapNotNull { readStroke(it, layerStyle) }
                        .toList()
                    val image = el.childElements().firstOrNull { it.localName == "image" }?.let { readImage(it) }
                    val template = Layer(
                        name = name, visible = visible, opacity = opacity, image = image,
                        color = layerStyle.color, lineWidth = layerStyle.width,
                    )
                    val pieces = if (image != null) listOf(template) else LayerSplitter.split(template, lines)
                    // If the active layer was split, its top piece becomes the active layer.
                    if (el.getAttributeNS(NS_APP, "active") == "true") activeId = pieces.last().id
                    layers += pieces
                }
            }
        }
        if (layers.isEmpty()) layers += Layer(name = "Layer 1")
        return Loaded(title, Drawing(layers, activeId ?: layers.last().id))
    }

    private fun readImage(el: Element): LayerImage? {
        val href = el.getAttributeNS(NS_XLINK, "href").ifEmpty { el.getAttribute("href") }
        val match = Regex("""^data:([\w/+.-]+);base64,(.*)$""", RegexOption.DOT_MATCHES_ALL).find(href.trim()) ?: return null
        val bytes = try {
            Base64.getMimeDecoder().decode(match.groupValues[2])
        } catch (_: IllegalArgumentException) {
            return null
        }
        fun num(name: String) = el.getAttribute(name).toFloatOrNull()
        val width = num("width") ?: return null
        val height = num("height") ?: return null
        return LayerImage(bytes, match.groupValues[1], num("x") ?: 0f, num("y") ?: 0f, width, height)
    }

    /** A fill layer written by [writeFillStyle] and [writeShape]. */
    private fun readFillLayer(el: Element, name: String, visible: Boolean, opacity: Float): Layer {
        val rgb = parseHexColor(el.getAttribute("fill")) ?: Layer.DEFAULT_COLOR
        val alpha = el.getAttribute("fill-opacity").toFloatOrNull()
            ?.let { (it.coerceIn(0f, 1f) * 255).roundToInt() } ?: (rgb ushr 24)
        val shapes = el.childElements().filter { it.localName == "path" }.mapNotNull { readShape(it.getAttribute("d")) }.toList()
        return Layer(
            name = name, visible = visible, opacity = opacity, kind = LayerKind.Shapes,
            color = (alpha shl 24) or (rgb and 0x00FFFFFF), shapes = shapes,
        )
    }

    /** Reads outlines made only of absolute M, L and Z commands (as [writeShape] writes them). */
    private fun readShape(d: String): Shape? {
        val loops = ArrayList<FloatArray>()
        var current = ArrayList<Float>()
        fun close() {
            if (current.size >= 6) loops += current.toFloatArray()
            current = ArrayList()
        }
        for (token in Regex("[MLZmlz]|-?[0-9]*[.]?[0-9]+(?:[eE][-+]?[0-9]+)?").findAll(d).map { it.value }) {
            when (token) {
                "M", "m" -> close()
                "L", "l" -> Unit
                "Z", "z" -> close()
                else -> current += token.toFloat()
            }
        }
        close()
        return if (loops.isEmpty() || loops.any { it.size % 2 != 0 }) null else Shape(loops)
    }

    /** A Text layer: style from the `<g>`, one [TextItem] per `<text>` (one line per `<tspan>`). */
    private fun readTextLayer(el: Element, name: String, visible: Boolean, opacity: Float): Layer {
        val rgb = parseHexColor(el.getAttribute("fill")) ?: Layer.DEFAULT_COLOR
        val alpha = el.getAttribute("fill-opacity").toFloatOrNull()
            ?.let { (it.coerceIn(0f, 1f) * 255).roundToInt() } ?: (rgb ushr 24)
        val weight = el.getAttribute("font-weight")
        val style = TextStyle(
            font = TextFont.fromSvgFamily(el.getAttribute("font-family")),
            size = el.getAttribute("font-size").removeSuffix("px").toFloatOrNull()?.takeIf { it > 0f } ?: TextStyle.DEFAULT_SIZE,
            bold = weight == "bold" || (weight.toIntOrNull() ?: 400) >= 600,
        )
        val ascent = TextLayout.measurer.metrics(style).ascent
        val texts = el.childElements().filter { it.localName == "text" }.mapNotNull { t ->
            val spans = t.childElements().filter { it.localName == "tspan" }.toList()
            val content = if (spans.isEmpty()) t.textContent else spans.joinToString("\n") { it.textContent }
            if (content.isBlank()) return@mapNotNull null
            val x = t.getAttribute("x").trim().split(' ', ',').first().toFloatOrNull() ?: 0f
            val baseline = t.getAttribute("y").trim().split(' ', ',').first().toFloatOrNull() ?: ascent
            val top = t.getAttributeNS(NS_APP, "top").toFloatOrNull() ?: (baseline - ascent)
            TextItem(content, x, top)
        }.toList()
        return Layer(
            name = name, visible = visible, opacity = opacity, kind = LayerKind.Text,
            color = (alpha shl 24) or (rgb and 0x00FFFFFF), textStyle = style, texts = texts,
        )
    }

    private class LineStyle(val color: Int, val width: Float)

    /**
     * The line style set on [el], with anything it doesn't set taken from [inherited]
     * (or the defaults, for a layer's `<g>`).
     */
    private fun readLineStyle(el: Element, inherited: LineStyle?): LineStyle {
        // Colour and its opacity are separate attributes in SVG, and each is inherited on its own.
        val inheritedColor = inherited?.color ?: Layer.DEFAULT_COLOR
        val rgb = (parseHexColor(el.getAttribute("stroke")) ?: inheritedColor) and 0x00FFFFFF
        val alpha = el.getAttribute("stroke-opacity").toFloatOrNull()
            ?.let { (it.coerceIn(0f, 1f) * 255).roundToInt() }
            ?: (inheritedColor ushr 24)
        val color = (alpha shl 24) or rgb
        val width = el.getAttribute("stroke-width").toFloatOrNull()?.takeIf { it > 0f }
            ?: inherited?.width ?: Layer.DEFAULT_LINE_WIDTH
        return LineStyle(color, width)
    }

    private fun readStroke(el: Element, layerStyle: LineStyle): StyledStroke? {
        val pointsText = el.getAttributeNS(NS_APP, "points")
        if (pointsText.isBlank()) return null
        val values = pointsText.trim().split(' ', ',').filter { it.isNotEmpty() }.map { it.toFloat() }
        if (values.size < 2 || values.size % 2 != 0) return null
        val style = readLineStyle(el, inherited = layerStyle)
        return StyledStroke(Stroke(values.toFloatArray()), style.color, style.width)
    }

    // ------------------------------------------------------------------ Helpers

    /** The drawing's title, read cheaply from the start of the file (for the gallery). */
    fun peekTitle(start: String): String? {
        val match = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).find(start) ?: return null
        return unescape(match.groupValues[1].trim())
    }

    private fun Element.childElements(): Sequence<Element> = sequence {
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element) yield(node)
        }
    }

    private fun DocumentBuilderFactory.trySetFeature(name: String, value: Boolean) {
        try {
            setFeature(name, value)
        } catch (_: Exception) {
            // Not every XML parser supports every feature; that's fine.
        }
    }

    fun hexColor(argb: Int): String = "#%06x".format(argb and 0xFFFFFF)

    fun parseHexColor(text: String): Int? {
        val t = text.trim()
        if (!t.startsWith("#")) return null
        val hex = when (t.length) {
            7 -> t.substring(1)
            4 -> t.substring(1).map { "$it$it" }.joinToString("")
            else -> return null
        }
        return hex.toIntOrNull(16)?.let { it or (0xFF shl 24) }
    }

    fun escape(text: String): String = buildString(text.length) {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(c)
            }
        }
    }

    private fun unescape(text: String): String =
        text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    /** Appends a number with at most [decimals] decimals, no trailing zeros, never in scientific notation. */
    internal fun StringBuilder.num(value: Float, decimals: Int = 2): StringBuilder {
        val factor = when (decimals) {
            3 -> 1000L
            else -> 100L
        }
        val scaled = (value.toDouble() * factor).roundToLong()
        if (scaled < 0) append('-')
        val whole = abs(scaled) / factor
        var frac = abs(scaled) % factor
        append(whole)
        if (frac != 0L) {
            append('.')
            var digits = decimals
            var f = factor / 10
            // Write the fraction digits, then drop trailing zeros.
            val sb = StringBuilder()
            while (digits > 0) {
                sb.append(frac / f)
                frac %= f
                f /= 10
                digits--
            }
            append(sb.trimEnd('0'))
        }
        return this
    }
}
