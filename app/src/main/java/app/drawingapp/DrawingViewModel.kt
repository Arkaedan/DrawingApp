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
                    showDrawing(repo.nextName(), Drawing.new())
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
            showDrawing(repo.nextName(), Drawing.new())
            onReady(id)
        }
    }

    /** Saves and closes the drawing, then calls [onClosed]. */
    fun close(onClosed: () -> Unit) {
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

    /** ARGB colour of the pen. */
    var penColor by mutableIntStateOf(prefs.getInt(KEY_PEN_COLOR, Palette.colors.first()))

    /** Pen thickness in dp at 100% zoom. Fixed on the drawing, whatever the zoom level. */
    var penSizeDp by mutableFloatStateOf(prefs.getFloat(KEY_PEN_SIZE, 4f))

    var tool by mutableStateOf(Tool.Pen)
    var eraseMode by mutableStateOf(
        if (prefs.getString(KEY_ERASE_MODE, null) == EraseMode.WholeLines.name) EraseMode.WholeLines else EraseMode.RubOut,
    )

    /** Eraser diameter in dp on screen. */
    var eraserSizeDp by mutableFloatStateOf(prefs.getFloat(KEY_ERASER_SIZE, 30f))

    /** The drawing as it was when the current gesture began, so the gesture undoes as one step. */
    private var beforeGesture: Drawing? = null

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
                listOf(penColor, penSizeDp, eraserSizeDp, eraseMode, recentColors.joinToString(","))
            }.collect {
                prefs.edit()
                    .putInt(KEY_PEN_COLOR, penColor)
                    .putFloat(KEY_PEN_SIZE, penSizeDp)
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

    fun addLayer() = change(drawing.addLayer())
    fun deleteLayer(id: Long) = change(drawing.deleteLayer(id))
    fun renameLayer(id: Long, name: String) = change(drawing.renameLayer(id, name))
    fun moveLayerUp(id: Long) = change(drawing.moveLayer(id, +1))
    fun moveLayerDown(id: Long) = change(drawing.moveLayer(id, -1))

    fun toggleLayerVisible(id: Long) {
        val layer = drawing.layer(id) ?: return
        change(drawing.setLayerVisible(id, !layer.visible))
    }

    /** Choosing which layer to draw on isn't an edit, so it isn't an undo step. */
    fun selectLayer(id: Long) {
        drawing = drawing.selectLayer(id)
    }

    /** Called continuously while the opacity slider moves; [commitLayerOpacity] ends the change. */
    fun previewLayerOpacity(id: Long, opacity: Float) {
        beginGesture()
        drawing = drawing.setLayerOpacity(id, opacity)
    }

    fun commitLayerOpacity() = endGesture()

    /**
     * Shown briefly when the pen touches a layer it can't draw on (hidden, or a picture).
     * Counts up so the same message can re-trigger.
     */
    var hiddenLayerNotice by mutableIntStateOf(0)
        private set

    fun onDrawBlocked() {
        hiddenLayerNotice++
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
