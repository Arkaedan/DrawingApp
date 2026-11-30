package app.drawingapp.canvas

import android.graphics.Paint
import android.graphics.Typeface
import app.drawingapp.model.FontMetrics
import app.drawingapp.model.TextFont
import app.drawingapp.model.TextMeasurer
import app.drawingapp.model.TextStyle

/** The Android fonts behind [TextFont]. All four come with Android, so nothing is downloaded. */
object TextFonts {
    private val cache = HashMap<Pair<TextFont, Boolean>, Typeface>()

    @Synchronized
    fun typeface(font: TextFont, bold: Boolean): Typeface = cache.getOrPut(font to bold) {
        val family = when (font) {
            TextFont.Plain -> Typeface.SANS_SERIF
            TextFont.Serif -> Typeface.SERIF
            TextFont.Handwriting -> Typeface.create("casual", Typeface.NORMAL)
            TextFont.Mono -> Typeface.MONOSPACE
        }
        Typeface.create(family, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    /** Sets up [paint] to draw or measure text in [style] (colour not included). */
    fun apply(paint: Paint, style: TextStyle) {
        paint.typeface = typeface(style.font, style.bold)
        paint.textSize = style.size
    }

    /** Measures with the real fonts, so text boxes match what's drawn. Safe on any thread. */
    object Measurer : TextMeasurer {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        @Synchronized
        override fun metrics(style: TextStyle): FontMetrics {
            apply(paint, style)
            val fm = paint.fontMetrics
            return FontMetrics(ascent = -fm.ascent, lineHeight = fm.descent - fm.ascent + fm.leading)
        }

        @Synchronized
        override fun width(line: String, style: TextStyle): Float {
            apply(paint, style)
            return paint.measureText(line)
        }
    }
}
