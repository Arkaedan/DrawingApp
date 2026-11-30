package app.drawingapp.model

/** A line read from a file, with the colour and thickness it was drawn in. */
class StyledStroke(val stroke: Stroke, val color: Int, val width: Float)

/**
 * Every layer has one line style, but files can mix styles on one layer (drawings from before
 * layer styles, and SVGs from other apps). This sorts such lines into one layer per style.
 */
object LayerSplitter {

    /**
     * Returns layers (bottom first) that between them hold all of [lines], one layer per
     * colour + thickness, in the order each style first appears.
     *
     * [template] gives the name, visibility and opacity. The first layer keeps the template's
     * name and id; the others get the name with a number added, e.g. "Sky (2)".
     * With no lines at all, the template is returned as it is.
     *
     * Where lines of different styles crossed, which one is on top may change: lines on
     * later layers now cover all lines on earlier ones.
     */
    fun split(template: Layer, lines: List<StyledStroke>): List<Layer> {
        if (lines.isEmpty()) return listOf(template)
        val groups = LinkedHashMap<Pair<Int, Float>, MutableList<Stroke>>()
        for (line in lines) groups.getOrPut(line.color to line.width) { ArrayList() } += line.stroke

        return groups.entries.mapIndexed { index, (style, strokes) ->
            template.copy(
                name = if (index == 0) template.name else "${template.name} (${index + 1})",
                id = if (index == 0) template.id else Ids.next(),
                strokes = strokes,
                color = style.first,
                lineWidth = style.second,
            )
        }
    }
}
