package app.drawingapp

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.drawingapp.canvas.Viewport
import app.drawingapp.model.Bounds
import app.drawingapp.model.Drawing
import app.drawingapp.model.LayerImage
import app.drawingapp.model.EraseMode
import app.drawingapp.model.Eraser
import app.drawingapp.model.History
import app.drawingapp.model.Stroke
import app.drawingapp.model.TextFont
import app.drawingapp.model.TextItem
import app.drawingapp.model.TextLayout
import app.drawingapp.model.TextStyle
import app.drawingapp.model.Tool
import app.drawingapp.storage.DrawingRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Holds the open drawing, tool settings and undo history, and autosaves.
 * Survives screen rotation.
 */
class DrawingViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = DrawingRepository.forApp(app)

    // ------------------------------------------------------------------ The open drawing

    private val drawingState = mutableStateOf(Drawing.new())

    /** The drawing being edited. Every change to it is autosaved shortly afterwards. */
    var drawing: Drawing
        get() = drawingState.value
        private set(value) {
            if (value === drawingState.value) return
            drawingState.value = value
            rememberActiveStyle()
            scheduleSave()
        }

    /** Id of the open drawing's file, or null when no drawing is open. */
    var currentId: String? = null
        private set

    var currentName by mutableStateOf("")
        private set

    var isLoading by mutableStateOf(false)
        private set

    /** Set when a drawing file couldn't be read. */
    var loadError by mutableStateOf<String?>(null)
        private set

    /** Goes up each time a drawing is opened, asking the canvas to show the whole drawing. */
    var fitRequest by mutableIntStateOf(0)
        private set
    private var fitHandled = 0

    /** True once per [fitRequest], so the canvas doesn't re-fit after e.g. a screen rotation. */
    fun takeFitRequest(): Boolean {
        if (fitHandled == fitRequest) return false
        fitHandled = fitRequest
        return true
    }

    fun open(id: String) {
        if (id == currentId) return
        saveNow() // anything unsaved in the previous drawing
        currentId = id
        isLoading = true
        loadError = null
        viewModelScope.launch {
            try {
                val loaded = repo.load(id)
                if (loaded != null) {
                    showDrawing(loaded.title.ifBlank { "Untitled" }, loaded.drawing)
                } else {
                    // No file yet (e.g. a new drawing that was never changed): start empty.
                    showDrawing(repo.nextName(), newDrawing())
                }
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't open drawing $id", e)
                currentId = null
                loadError = "This drawing couldn't be opened. The file may be damaged."
            }
            isLoading = false
        }
    }

    /** Starts a new, empty drawing. It's only saved once you change something. */
    fun createNew(onReady: (id: String) -> Unit) {
        saveNow()
        viewModelScope.launch {
            val id = repo.newId()
            currentId = id
            showDrawing(repo.nextName(), newDrawing())
            onReady(id)
        }
    }

    /** Saves and closes the drawing, then calls [onClosed]. */
    fun close(onClosed: () -> Unit) {
        finishEditingText()
        viewModelScope.launch {
            saveNow()?.join()
            currentId = null
            layersPanelOpen = false
            adjustingPictureId = null
            onClosed()
        }
    }

    fun dismissLoadError() {
        loadError = null
    }

    private fun showDrawing(name: String, newDrawing: Drawing) {
        currentName = name
        drawingState.value = newDrawing // not via the setter: loading isn't a change to save
        rememberActiveStyle()
        textEditing = null
        grabbedText = null
        history.clear()
        beforeGesture = null
        refreshHistoryState()
        dirty = false
        saveTimer?.cancel()
        fitRequest++
    }

    // ------------------------------------------------------------------ Autosave

    private var dirty = false
    private var saveTimer: Job? = null
    private var lastSave: Job? = null

    private fun scheduleSave() {
        dirty = true
        saveTimer?.cancel()
        saveTimer = viewModelScope.launch {
            delay(AUTOSAVE_DELAY_MS)
            saveNow()
        }
    }

    /**
     * Saves now if there are unsaved changes. The save keeps running even if the app is
     * closing. Returns the save in progress, if any, so callers can wait for it.
     */
    fun saveNow(): Job? {
        saveTimer?.cancel()
        val id = currentId ?: return lastSave
        if (!dirty) return lastSave
        dirty = false
        val snapshot = drawing
        val name = currentName
        lastSave = DrawingRepository.appScope.launch {
            try {
                repo.save(id, name, snapshot)
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't save drawing $id", e)
            }
        }
        return lastSave
    }

    // ------------------------------------------------------------------ Tools

    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    // Tool settings are remembered between sessions (see rememberToolSettings).
    private val prefs = app.getSharedPreferences("tools", Context.MODE_PRIVATE)

    private val density = app.resources.displayMetrics.density

    /**
     * The last styles used: the style of the most recent Lines / Text layer you were on.
     * New layers start with them, e.g. a line drawn over a picture gets a new layer in the line style.
     * Sizes are in dp at 100% zoom (fixed on the drawing, whatever the zoom).
     */
    private var penColor by mutableIntStateOf(prefs.getInt(KEY_PEN_COLOR, Palette.colors.first()))
    private var penSizeDp by mutableFloatStateOf(prefs.getFloat(KEY_PEN_SIZE, 4f))
    private var textColor by mutableIntStateOf(prefs.getInt(KEY_TEXT_COLOR, Palette.colors.first()))
    private var textFont by mutableStateOf(
        TextFont.entries.firstOrNull { it.name == prefs.getString(KEY_TEXT_FONT, null) } ?: TextFont.Plain,
    )
    private var textSizeDp by mutableFloatStateOf(prefs.getFloat(KEY_TEXT_SIZE, 24f))
    private var textBold by mutableStateOf(prefs.getBoolean(KEY_TEXT_BOLD, false))

    private val linesLayer get() = drawing.activeLayer.takeIf { it.isLines }
    private val textLayer get() = drawing.activeLayer.takeIf { it.isText }

    /** ARGB colour new lines are drawn in: the current Lines layer's colour. */
    val lineColor: Int get() = linesLayer?.color ?: penColor

    /** Thickness of the current layer's lines, in dp at 100% zoom. */
    val lineSizeDp: Float get() = linesLayer?.let { it.lineWidth / density } ?: penSizeDp

    /** Thickness of the current layer's lines in world units (what the canvas uses). */
    val lineWidth: Float get() = linesLayer?.lineWidth ?: (penSizeDp * density)

    /** The current Text layer's style, or the one a new Text layer would get. */
    val textStyle: TextStyle
        get() = textLayer?.textStyle ?: TextStyle(textFont, textSizeDp * density, textBold)

    val textSizeDisplayDp: Float get() = textStyle.size / density

    /** Whether the toolbar's colour and size buttons are about text (true) or lines. */
    val stylingText: Boolean
        get() = tool == Tool.Text || (tool == Tool.Eraser && drawing.activeLayer.isText)

    /** The colour the colour button shows and changes. */
    val currentColor: Int get() = if (stylingText) textLayer?.color ?: textColor else lineColor

    private fun rememberActiveStyle() {
        linesLayer?.let {
            penColor = it.color
            penSizeDp = it.lineWidth / density
        }
        textLayer?.let {
            textColor = it.color
            textFont = it.textStyle.font
            textSizeDp = it.textStyle.size / density
            textBold = it.textStyle.bold
        }
    }

    private fun newDrawing() = Drawing.new(penColor, penSizeDp * density)

    /** Which tool the pen uses. Changing it finishes any text being typed. */
    var tool by mutableStateOf(Tool.Pen)
        private set

    fun selectTool(value: Tool) {
        finishEditingText()
        tool = value
    }

    var eraseMode by mutableStateOf(
        if (prefs.getString(KEY_ERASE_MODE, null) == EraseMode.WholeLines.name) EraseMode.WholeLines else EraseMode.RubOut,
    )

    /** Eraser diameter in dp on screen. */
    var eraserSizeDp by mutableFloatStateOf(prefs.getFloat(KEY_ERASER_SIZE, 30f))

    /** The drawing as it was when the current gesture began, so the gesture undoes as one step. */
    private var beforeGesture: Drawing? = null

    var zoomPercent by mutableIntStateOf(100)
        private set

    /** Last pan/zoom position, kept so it survives the screen rotating (and to place text being typed). */
    var viewport by mutableStateOf(Viewport())
        private set

    private val history = History<Drawing>()

    /**
     * Adds a finished line to the current layer. If that's a picture or text layer, the line goes
     * on a new Lines layer just above it instead (one undo step), so tracing just works.
     */
    fun addStroke(stroke: Stroke) {
        if (drawing.activeLayer.isLines) {
            change(drawing.addStroke(stroke))
            return
        }
        val withLayer = drawing.addLayer(penColor, penSizeDp * density)
        change(withLayer.addStroke(stroke))
        showNotice("Your line went on a new layer, \"${withLayer.activeLayer.name}\".")
    }

    /**
     * Recolours everything on the current layer (lines or text, whichever the toolbar is showing).
     * Picking a colour means you want to draw or write, so the eraser switches back to that tool.
     */
    fun pickColor(color: Int) {
        if (stylingText) {
            textColor = color
            tool = Tool.Text
            textLayer?.let { change(drawing.setLayerColor(it.id, color)) }
        } else {
            penColor = color
            tool = Tool.Pen
            linesLayer?.let { change(drawing.setLayerColor(it.id, color)) }
        }
    }

    /** Called continuously while the size slider moves; [commitLineSize] ends the change. */
    fun previewLineSize(sizeDp: Float) {
        penSizeDp = sizeDp
        val layer = linesLayer ?: return
        beginGesture()
        drawing = drawing.setLayerLineWidth(layer.id, sizeDp * density)
    }

    fun commitLineSize() = endGesture()

    /** Called continuously while the text size slider moves; [commitTextSize] ends the change. */
    fun previewTextSize(sizeDp: Float) {
        textSizeDp = sizeDp
        val layer = textLayer ?: return
        beginGesture()
        drawing = drawing.setLayerTextStyle(layer.id, layer.textStyle.copy(size = sizeDp * density))
    }

    fun commitTextSize() = endGesture()

    fun pickFont(font: TextFont) {
        textFont = font
        textLayer?.let { change(drawing.setLayerTextStyle(it.id, it.textStyle.copy(font = font))) }
    }

    fun setBold(bold: Boolean) {
        textBold = bold
        textLayer?.let { change(drawing.setLayerTextStyle(it.id, it.textStyle.copy(bold = bold))) }
    }

    // ------------------------------------------------------------------ Text

    /**
     * Text being typed: a new piece ([itemId] null) or an existing one. [layerId] is the Text
     * layer it belongs on, or null if a new Text layer will be made for it when it's finished.
     */
    class TextEditing(val layerId: Long?, val itemId: Long?, val x: Float, val y: Float, val initialText: String)

    var textEditing by mutableStateOf<TextEditing?>(null)
        private set

    /** The words typed so far. */
    var editingText by mutableStateOf("")

    /** The style of the text being typed (its layer's, or what a new Text layer would get). */
    val editingStyle: TextStyle
        get() = textEditing?.layerId?.let { drawing.layer(it) }?.takeIf { it.isText }?.textStyle
            ?: TextStyle(textFont, textSizeDp * density, textBold)

    val editingColor: Int
        get() = textEditing?.layerId?.let { drawing.layer(it) }?.takeIf { it.isText }?.color ?: textColor

    private var grabbedText: Pair<Long, TextItem>? = null
    private var pressedWhileEditing = false

    /** Text tool pressed at (x, y). Grabs the piece of text there, if any, so it can be dragged. */
    fun textPress(x: Float, y: Float): Boolean {
        if (textEditing != null) {
            // Tapping away from the text being typed finishes it.
            finishEditingText()
            pressedWhileEditing = true
            return false
        }
        val (layer, item) = drawing.textAt(x, y, slop = 12f * density / viewport.scale) ?: return false
        beginGesture()
        drawing = drawing.selectLayer(layer.id)
        grabbedText = layer.id to item
        return true
    }

    fun textDrag(dx: Float, dy: Float) {
        val (layerId, item) = grabbedText ?: return
        drawing = drawing.updateText(layerId, item.movedTo(item.x + dx, item.y + dy))
    }

    fun textRelease(moved: Boolean, x: Float, y: Float) {
        val grabbed = grabbedText
        grabbedText = null
        endGesture()
        if (pressedWhileEditing) {
            pressedWhileEditing = false
            return
        }
        if (moved) return
        if (grabbed != null) {
            // Tapped a piece of text: edit it.
            val (layerId, item) = grabbed
            startEditing(TextEditing(layerId, item.id, item.x, item.y, item.text))
            return
        }
        // Tapped an empty spot: start new text there, on the current Text layer if it can be seen.
        val target = textLayer?.takeIf { it.visible }
        val style = target?.textStyle ?: TextStyle(textFont, textSizeDp * density, textBold)
        val lineHeight = TextLayout.measurer.metrics(style).lineHeight
        startEditing(TextEditing(target?.id, null, x, y - lineHeight / 2f, ""))
    }

    private fun startEditing(editing: TextEditing) {
        editingText = editing.initialText
        textEditing = editing
        layersPanelOpen = false
    }

    /** Saves the text being typed (one undo step) and stops editing. Blank text is dropped. */
    fun finishEditingText() {
        val editing = textEditing ?: return
        textEditing = null
        val text = editingText.trimEnd()
        val layer = editing.layerId?.let { drawing.layer(it) }?.takeIf { it.isText }
        when {
            editing.itemId != null && layer != null ->
                change(drawing.updateText(layer.id, TextItem(text, editing.x, editing.y, editing.itemId)))
            text.isBlank() -> Unit
            layer != null -> change(drawing.addText(TextItem(text, editing.x, editing.y), layer.id))
            else -> {
                val withLayer = drawing.addTextLayer(textColor, TextStyle(textFont, textSizeDp * density, textBold))
                change(withLayer.addText(TextItem(text, editing.x, editing.y)))
                showNotice("Your text went on a new layer, \"${withLayer.activeLayer.name}\".")
            }
        }
    }

    /** Deletes the text being typed (or just stops, if it's new). */
    fun deleteEditingText() {
        val editing = textEditing ?: return
        textEditing = null
        if (editing.itemId != null && editing.layerId != null) change(drawing.removeText(editing.layerId, editing.itemId))
    }

    /** Colours made with "More colours…", newest first (up to 6), shown under the palette. */
    val recentColors = mutableStateListOf<Int>().apply {
        prefs.getString(KEY_RECENT_COLORS, null)
            ?.split(',')
            ?.mapNotNull { it.toIntOrNull() }
            ?.let { addAll(it.take(6)) }
    }

    init {
        rememberToolSettings()
    }

    /** Saves the tool settings whenever any of them changes, so they're the same next time. */
    private fun rememberToolSettings() {
        viewModelScope.launch {
            snapshotFlow {
                listOf(
                    penColor, penSizeDp, eraserSizeDp, eraseMode, recentColors.joinToString(","),
                    textColor, textFont, textSizeDp, textBold,
                )
            }.collect {
                prefs.edit()
                    .putInt(KEY_PEN_COLOR, penColor)
                    .putFloat(KEY_PEN_SIZE, penSizeDp)
                    .putInt(KEY_TEXT_COLOR, textColor)
                    .putString(KEY_TEXT_FONT, textFont.name)
                    .putFloat(KEY_TEXT_SIZE, textSizeDp)
                    .putBoolean(KEY_TEXT_BOLD, textBold)
                    .putFloat(KEY_ERASER_SIZE, eraserSizeDp)
                    .putString(KEY_ERASE_MODE, eraseMode.name)
                    .putString(KEY_RECENT_COLORS, recentColors.joinToString(","))
                    .apply()
            }
        }
    }

    fun pickCustomColor(color: Int) {
        pickColor(color)
        if (color in Palette.colors) return
        recentColors.remove(color)
        recentColors.add(0, color)
        while (recentColors.size > 6) recentColors.removeAt(recentColors.lastIndex)
    }

    fun eraseStart() = beginGesture()

    fun erase(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float) {
        drawing = Eraser.erase(drawing, drawing.activeLayerId, x0, y0, x1, y1, radius, eraseMode)
    }

    fun eraseEnd() = endGesture()

    // ------------------------------------------------------------------ Layers

    var layersPanelOpen by mutableStateOf(false)

    /** Adds a Lines layer above the current one, and switches to the pen. */
    fun addLayer() {
        finishEditingText()
        change(drawing.addLayer(lineColor, lineWidth))
        if (tool == Tool.Text) tool = Tool.Pen
    }

    /** Adds a Text layer above the current one, and switches to the Text tool. */
    fun addTextLayer() {
        finishEditingText()
        change(drawing.addTextLayer(textColor, TextStyle(textFont, textSizeDp * density, textBold)))
        tool = Tool.Text
    }

    fun deleteLayer(id: Long) = change(drawing.deleteLayer(id))
    fun renameLayer(id: Long, name: String) = change(drawing.renameLayer(id, name))
    fun moveLayerUp(id: Long) = change(drawing.moveLayer(id, +1))
    fun moveLayerDown(id: Long) = change(drawing.moveLayer(id, -1))

    fun toggleLayerVisible(id: Long) {
        val layer = drawing.layer(id) ?: return
        change(drawing.setLayerVisible(id, !layer.visible))
    }

    /**
     * Choosing which layer to draw on isn't an edit, so it isn't an undo step.
     * The pen and Text tools follow the kind of layer chosen.
     */
    fun selectLayer(id: Long) {
        finishEditingText()
        drawing = drawing.selectLayer(id)
        val layer = drawing.activeLayer
        if (layer.isText && tool == Tool.Pen) tool = Tool.Text
        if (layer.isLines && tool == Tool.Text) tool = Tool.Pen
    }

    /** Called continuously while the opacity slider moves; [commitLayerOpacity] ends the change. */
    fun previewLayerOpacity(id: Long, opacity: Float) {
        beginGesture()
        drawing = drawing.setLayerOpacity(id, opacity)
    }

    fun commitLayerOpacity() = endGesture()

    /** A short message shown at the bottom of the screen for a moment, or null. */
    var notice by mutableStateOf<Notice?>(null)
        private set

    private fun showNotice(text: String) {
        notice = Notice(text, (notice?.number ?: 0) + 1)
    }

    /** The pen touched a layer it can't draw or erase on (hidden, or erasing a picture). */
    fun onDrawBlocked() {
        val layer = drawing.activeLayer
        showNotice(
            if (layer.visible) {
                "\"${layer.name}\" is a picture and can't be erased. Choose a drawing layer in Layers."
            } else {
                "\"${layer.name}\" is hidden. Show it in Layers to draw on it."
            },
        )
    }

    // ------------------------------------------------------------------ Pictures

    /** True while a picked picture is being read. */
    var importingPicture by mutableStateOf(false)

    /** The picture layer being moved/resized, or null when not adjusting a picture. */
    var adjustingPictureId by mutableStateOf<Long?>(null)
        private set

    /**
     * Adds a picture centred in [visible] (what's on screen), sized to fit comfortably,
     * then starts adjusting it so it can be moved into place.
     */
    fun addPicture(bytes: ByteArray, mimeType: String, pixelWidth: Int, pixelHeight: Int, visible: Bounds) {
        val scale = minOf(
            visible.width * 0.8f / pixelWidth.coerceAtLeast(1),
            visible.height * 0.8f / pixelHeight.coerceAtLeast(1),
        )
        val w = pixelWidth * scale
        val h = pixelHeight * scale
        val image = LayerImage(bytes, mimeType, visible.centerX - w / 2f, visible.centerY - h / 2f, w, h)
        val (newDrawing, layerId) = drawing.addPicture(image)
        change(newDrawing)
        layersPanelOpen = false
        adjustingPictureId = layerId
    }

    fun startAdjustingPicture(layerId: Long) {
        if (drawing.layer(layerId)?.isPicture != true) return
        layersPanelOpen = false
        adjustingPictureId = layerId
    }

    fun finishAdjustingPicture() {
        adjustingPictureId = null
    }

    fun pictureAdjustStart() = beginGesture()

    fun pictureAdjust(layerId: Long, x: Float, y: Float, width: Float, height: Float) {
        drawing = drawing.movePicture(layerId, x, y, width, height)
    }

    fun pictureAdjustEnd() = endGesture()

    /** Stop adjusting if the picture went away (e.g. its layer was deleted or undone). */
    private fun checkAdjustingPicture() {
        val id = adjustingPictureId ?: return
        if (drawing.layer(id)?.isPicture != true) adjustingPictureId = null
    }

    // ------------------------------------------------------------------ Undo

    /** Multi-step gestures (eraser swipes, slider drags) undo as one step. */
    private fun beginGesture() {
        if (beforeGesture == null) beforeGesture = drawing
    }

    private fun endGesture() {
        val before = beforeGesture ?: return
        beforeGesture = null
        if (before !== drawing) {
            history.record(before)
            refreshHistoryState()
        }
    }

    fun undo() {
        finishEditingText()
        history.undo(drawing)?.let { drawing = it }
        refreshHistoryState()
    }

    fun redo() {
        finishEditingText()
        history.redo(drawing)?.let { drawing = it }
        refreshHistoryState()
    }

    fun onViewportChanged(value: Viewport) {
        viewport = value
        zoomPercent = (value.scale * 100).roundToInt()
    }

    private fun change(newDrawing: Drawing) {
        if (newDrawing === drawing) return
        history.record(drawing)
        drawing = newDrawing
        refreshHistoryState()
    }

    private fun refreshHistoryState() {
        canUndo = history.canUndo
        canRedo = history.canRedo
        checkAdjustingPicture()
    }

    private companion object {
        const val TAG = "DrawingViewModel"
        const val AUTOSAVE_DELAY_MS = 1000L
        const val KEY_PEN_COLOR = "penColor"
        const val KEY_PEN_SIZE = "penSize"
        const val KEY_ERASER_SIZE = "eraserSize"
        const val KEY_ERASE_MODE = "eraseMode"
        const val KEY_RECENT_COLORS = "recentColors"
        const val KEY_TEXT_COLOR = "textColor"
        const val KEY_TEXT_FONT = "textFont"
        const val KEY_TEXT_SIZE = "textSize"
        const val KEY_TEXT_BOLD = "textBold"
    }
}

/** A short message for the user. [number] goes up each time, so the same text can show again. */
data class Notice(val text: String, val number: Int)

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
