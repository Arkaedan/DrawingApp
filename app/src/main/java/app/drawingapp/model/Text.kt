package app.drawingapp.model

/** The fonts text can use. [svgFamily] is what SVG files name it, with a fallback for other programs. */
enum class TextFont(val label: String, val svgFamily: String) {
    Plain("Plain", "Roboto, sans-serif"),
    Serif("Serif", "'Noto Serif', serif"),
    Handwriting("Handwriting", "'Coming Soon', cursive"),
    Mono("Monospace", "'Droid Sans Mono', monospace"),
    ;

    companion object {
        /** Works out the font from an SVG `font-family` (ours, or a reasonable guess for others). */
        fun fromSvgFamily(family: String): TextFont {
            val f = family.lowercase()
            return when {
                entries.any { it.svgFamily.lowercase() == f } -> entries.first { it.svgFamily.lowercase() == f }
                "mono" in f || "courier" in f -> Mono
                "cursive" in f || "coming soon" in f || "comic" in f || "hand" in f -> Handwriting
                ("serif" in f && "sans" !in f) || "times" in f || "georgia" in f -> Serif
                else -> Plain
            }
        }
    }
}

/** How every piece of text on a Text layer looks (colour is the layer's [Layer.color]). */
data class TextStyle(
    val font: TextFont = TextFont.Plain,
    /** Font size in world units (like line thickness, fixed on the drawing whatever the zoom). */
    val size: Float = DEFAULT_SIZE,
    val bold: Boolean = false,
) {
    companion object {
        const val DEFAULT_SIZE = 48f
        val Default = TextStyle()
    }
}

/**
 * One piece of text, possibly several lines (split by '\n').
 * ([x], [y]) is the top-left corner of the first line, in world coordinates.
 * Like [Stroke], identity matters, so this is deliberately not a data class.
 */
class TextItem(
    val text: String,
    val x: Float,
    val y: Float,
    val id: Long = Ids.next(),
) {
    val lines: List<String> get() = text.split('\n')

    fun withText(text: String) = TextItem(text, x, y, id)
    fun movedTo(x: Float, y: Float) = TextItem(text, x, y, id)
}

/** Vertical measurements of a font at a size: distance from the top of a line to its baseline, and line spacing. */
data class FontMetrics(val ascent: Float, val lineHeight: Float)

/** Measures text. The app installs one that uses the real fonts; tests use the rough default. */
interface TextMeasurer {
    fun metrics(style: TextStyle): FontMetrics
    fun width(line: String, style: TextStyle): Float
}

/** Where text sits. Shared by drawing, hit-testing, erasing, saving and export so they all agree. */
object TextLayout {

    /** Rough measurements (average letter widths), good enough for tests and before the app sets a real one. */
    object Estimate : TextMeasurer {
        override fun metrics(style: TextStyle) = FontMetrics(ascent = style.size * 0.93f, lineHeight = style.size * 1.17f)
        override fun width(line: String, style: TextStyle) =
            line.length * style.size * (if (style.font == TextFont.Mono) 0.6f else 0.55f) * (if (style.bold) 1.05f else 1f)
    }

    @Volatile
    var measurer: TextMeasurer = Estimate

    /** The box the text covers. Empty text still gets a narrow box so it can be found and tapped. */
    fun bounds(item: TextItem, style: TextStyle): Bounds {
        val m = measurer
        val lines = item.lines
        val width = lines.maxOf { m.width(it, style) }.coerceAtLeast(style.size * 0.3f)
        val height = lines.size * m.metrics(style).lineHeight
        return Bounds(item.x, item.y, item.x + width, item.y + height)
    }

    /** The baseline of line [index] (0 = first line). */
    fun baseline(item: TextItem, style: TextStyle, index: Int): Float {
        val metrics = measurer.metrics(style)
        return item.y + metrics.ascent + index * metrics.lineHeight
    }
}
