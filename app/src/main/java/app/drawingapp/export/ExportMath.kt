package app.drawingapp.export

import app.drawingapp.model.Bounds
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Pure calculations for exporting, kept apart from Android so they can be unit-tested. */
object ExportMath {
    /** Largest PNG we'll make, in pixels (about 64 MB of memory while rendering). */
    const val MAX_PIXELS = 16_000_000L

    /** Largest PNG side; many apps can't open images wider or taller than this. */
    const val MAX_SIDE = 8192

    data class PngSize(
        val width: Int,
        val height: Int,
        /** The scale actually used (may be smaller than asked for, to stay within the limits). */
        val scale: Float,
        /** True if the requested size was too big and had to be reduced. */
        val reduced: Boolean,
    )

    /** The pixel size of a PNG of [page] at [requestedScale] (1× = 1 pixel per canvas unit). */
    fun pngSize(page: Bounds, requestedScale: Float): PngSize {
        val w = max(page.width, 1f)
        val h = max(page.height, 1f)
        var scale = requestedScale
        scale = min(scale, MAX_SIDE / w)
        scale = min(scale, MAX_SIDE / h)
        scale = min(scale, sqrt(MAX_PIXELS / (w.toDouble() * h)).toFloat())
        val width = max(1, floor(w * scale).toInt())
        val height = max(1, floor(h * scale).toInt())
        return PngSize(width, height, scale, reduced = scale < requestedScale - 1e-4f)
    }

    /** Turns a drawing name into a safe file name, e.g. "Cat / dog?" + "png" → "Cat _ dog_.png". */
    fun fileName(name: String, extension: String): String {
        val cleaned = name
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
            .trim()
            .trimEnd('.')
            .take(100)
            .ifEmpty { "drawing" }
        return "$cleaned.$extension"
    }

    /** "1039 × 869 px" */
    fun describe(size: PngSize) = "${size.width} × ${size.height} px"

    /** Rounds a scale for display, e.g. 1.9999 → "2×". */
    fun scaleLabel(scale: Float): String {
        val rounded = (scale * 10).roundToInt() / 10f
        return if (rounded % 1f == 0f) "${rounded.toInt()}×" else "$rounded×"
    }
}
