package app.drawingapp.storage

import app.drawingapp.model.Bounds
import app.drawingapp.model.Drawing
import app.drawingapp.model.Layer
import app.drawingapp.model.LayerImage
import java.util.Base64
import app.drawingapp.model.Stroke
import org.w3c.dom.Element
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Reads and writes drawings as SVG.
 *
 * - Each layer is a `<g>` marked as a layer the way Inkscape does it, so files open with
 *   their layers in Inkscape and display correctly in any browser.
 * - Each line is a smooth `<path>`. It also carries its exact pen points in a `da:points`
 *   attribute, so the app can reopen the file without any loss.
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
            sb.append(">\n")
            layer.image?.let { writeImage(sb, it) }
            for (stroke in layer.strokes) writeStroke(sb, stroke, includeAppData)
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
        sb.append(" fill=\"none\" stroke=\"").append(hexColor(stroke.color)).append('"')
        val alpha = (stroke.color ushr 24) and 0xFF
        if (alpha < 255) sb.append(" stroke-opacity=\"").num(alpha / 255f, 3).append('"')
        sb.append(" stroke-width=\"").num(stroke.width).append('"')
        sb.append(" stroke-linecap=\"round\" stroke-linejoin=\"round\"")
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
                    val strokes = el.childElements()
                        .filter { it.localName == "path" }
                        .mapNotNull { readStroke(it) }
                        .toList()
                    val image = el.childElements().firstOrNull { it.localName == "image" }?.let { readImage(it) }
                    val layer = Layer(name = name, strokes = strokes, visible = visible, opacity = opacity, image = image)
                    if (el.getAttributeNS(NS_APP, "active") == "true") activeId = layer.id
                    layers += layer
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

    private fun readStroke(el: Element): Stroke? {
        val pointsText = el.getAttributeNS(NS_APP, "points")
        if (pointsText.isBlank()) return null
        val values = pointsText.trim().split(' ', ',').filter { it.isNotEmpty() }.map { it.toFloat() }
        if (values.size < 2 || values.size % 2 != 0) return null
        var color = parseHexColor(el.getAttribute("stroke")) ?: 0xFF000000.toInt()
        el.getAttribute("stroke-opacity").toFloatOrNull()?.let { a ->
            color = (color and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)
        }
        val width = el.getAttribute("stroke-width").toFloatOrNull() ?: 1f
        return Stroke(values.toFloatArray(), color, width)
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
