package app.drawingapp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.drawingapp.canvas.Viewport
import app.drawingapp.model.Drawing
import app.drawingapp.model.EraseMode
import app.drawingapp.model.Eraser
import app.drawingapp.model.History
import app.drawingapp.model.Stroke
import app.drawingapp.model.Tool
import kotlin.math.roundToInt

/** Holds the open drawing, tool settings and undo history. Survives screen rotation. */
class DrawingViewModel : ViewModel() {

    var drawing by mutableStateOf(Drawing.new())
        private set

    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    /** ARGB colour of the pen. */
    var penColor by mutableIntStateOf(Palette.colors.first())

    /** Pen thickness in dp at 100% zoom. Fixed on the drawing, whatever the zoom level. */
    var penSizeDp by mutableFloatStateOf(4f)

    var tool by mutableStateOf(Tool.Pen)
    var eraseMode by mutableStateOf(EraseMode.RubOut)

    /** Eraser diameter in dp on screen. */
    var eraserSizeDp by mutableFloatStateOf(30f)

    /** The drawing as it was when the current eraser gesture began, so the gesture undoes as one step. */
    private var beforeErase: Drawing? = null

    var zoomPercent by mutableIntStateOf(100)
        private set

    /** Last pan/zoom position, kept so it survives the screen rotating. */
    var viewport = Viewport()
        private set

    private val history = History<Drawing>()

    fun addStroke(stroke: Stroke) = change(drawing.addStroke(stroke))

    /** Picking a colour means you want to draw, so it also switches back to the pen. */
    fun pickColor(color: Int) {
        penColor = color
        tool = Tool.Pen
    }

    fun eraseStart() {
        beforeErase = drawing
    }

    fun erase(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float) {
        drawing = Eraser.erase(drawing, drawing.activeLayerId, x0, y0, x1, y1, radius, eraseMode)
    }

    fun eraseEnd() {
        val before = beforeErase ?: return
        beforeErase = null
        if (before !== drawing) {
            history.record(before)
            refreshHistoryState()
        }
    }

    fun undo() {
        history.undo(drawing)?.let { drawing = it }
        refreshHistoryState()
    }

    fun redo() {
        history.redo(drawing)?.let { drawing = it }
        refreshHistoryState()
    }

    fun onViewportChanged(value: Viewport) {
        viewport = value
        zoomPercent = (value.scale * 100).roundToInt()
    }

    private fun change(newDrawing: Drawing) {
        history.record(drawing)
        drawing = newDrawing
        refreshHistoryState()
    }

    private fun refreshHistoryState() {
        canUndo = history.canUndo
        canRedo = history.canRedo
    }
}

object Palette {
    val colors: List<Int> = listOf(
        0xFF000000, // black
        0xFF757575, // grey
        0xFFFFFFFF, // white
        0xFF6D4C41, // brown
        0xFFE53935, // red
        0xFFFB8C00, // orange
        0xFFFDD835, // yellow
        0xFF43A047, // green
        0xFF00897B, // teal
        0xFF1E88E5, // blue
        0xFF8E24AA, // purple
        0xFFD81B60, // pink
    ).map { it.toInt() }
}
