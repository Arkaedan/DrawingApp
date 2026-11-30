package app.drawingapp.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.View
import app.drawingapp.model.Bounds
import app.drawingapp.model.Drawing
import app.drawingapp.model.Stroke
import app.drawingapp.model.Tool
import androidx.input.motionprediction.MotionEventPredictor
import kotlin.math.hypot

/**
 * The infinite canvas. Shows a [Drawing] and turns input into new strokes.
 *
 * Input rules:
 *  - The S Pen (or a mouse) draws.
 *  - One finger pans, two fingers pinch-zoom.
 *  - Fingers are ignored while the pen is hovering near the screen, so a resting palm
 *    doesn't move the canvas.
 */
@SuppressLint("ViewConstructor")
class DrawingView(context: Context) : View(context) {

    /** What to show. Setting a new drawing also removes the just-finished stroke overlay. */
    var drawing: Drawing = Drawing.new()
        set(value) {
            if (field === value) return
            field = value
            pendingStroke = null
            invalidate()
        }

    /** ARGB colour new lines are drawn in: the active layer's colour (set from outside). */
    var penColor: Int = Color.BLACK

    /**
     * Pen width in canvas units: how many pixels thick the line looks at 100% zoom.
     * It doesn't depend on the current zoom, so lines keep a consistent thickness in the
     * finished drawing however far you zoom in or out while working.
     */
    var penWidth: Float = 8f

    /** Which tool the pen uses. The pen's eraser end or side button always erase. */
    var tool: Tool = Tool.Pen
        set(value) {
            field = value
            if (value != Tool.Eraser) hideEraserCursor()
        }

    /** Eraser diameter in screen pixels. The eraser is sized to the screen, so zooming in gives finer erasing. */
    var eraserSizePx: Float = 60f

    /**
     * Called when the pen lifts, with the finished stroke in world coordinates.
     * It belongs on the active layer (or a new layer above it, if that's a picture).
     */
    var onStrokeFinished: (Stroke) -> Unit = {}

    /** Erasing: start, each movement (world coordinates and eraser radius), end. */
    var onEraseStart: () -> Unit = {}
    var onErase: (x0: Float, y0: Float, x1: Float, y1: Float, radius: Float) -> Unit = { _, _, _, _, _ -> }
    var onEraseEnd: () -> Unit = {}

    /**
     * Text tool: the pen pressed at (x, y) in world coordinates. Return true if that grabbed a piece
     * of text (so dragging moves it).
     */
    var onTextPress: (x: Float, y: Float) -> Boolean = { _, _ -> false }

    /** Text tool: the grabbed text has been dragged by (dx, dy) world units since the press. */
    var onTextDrag: (dx: Float, dy: Float) -> Unit = { _, _ -> }

    /** Text tool: the pen lifted. [moved] is false for a tap (edit or place text at (x, y)). */
    var onTextRelease: (moved: Boolean, x: Float, y: Float) -> Unit = { _, _, _ -> }

    /** Fill tool: the pen tapped at (x, y) in world coordinates. */
    var onFillTap: (x: Float, y: Float) -> Unit = { _, _ -> }

    /** The piece of text being edited on top of the canvas, left out of the drawing meanwhile. */
    var editingTextId: Long? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Called when the pen touches down but can't draw or erase: the layer is hidden, or erasing a picture. */
    var onDrawBlocked: () -> Unit = {}

    /**
     * When set, the canvas is in "adjust picture" mode for this picture layer: a finger or the pen
     * moves the picture, and pinching resizes it, instead of drawing or panning.
     */
    var adjustingPictureId: Long? = null
        set(value) {
            field = value
            adjustIds.clear()
            invalidate()
        }

    /** Adjusting a picture: start, each change (new rectangle in world coordinates), end. */
    var onPictureAdjustStart: () -> Unit = {}
    var onPictureAdjust: (layerId: Long, x: Float, y: Float, width: Float, height: Float) -> Unit = { _, _, _, _, _ -> }
    var onPictureAdjustEnd: () -> Unit = {}

    /** Called whenever the user pans or zooms. */
    var onViewportChanged: (Viewport) -> Unit = {}

    var viewport = Viewport()
        private set(value) {
            if (field == value) return
            field = value
            onViewportChanged(value)
            invalidate()
        }

    private val density = resources.displayMetrics.density

    // ---- Rendering ----
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFD3D3DB.toInt()
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.5f * density
    }
    private var gridPoints = FloatArray(0)

    // ---- Stroke in progress ----
    private var strokePointerId = NO_POINTER
    private var points = FloatArray(512)
    private var pointsSize = 0
    private var currentColor = Color.BLACK
    private var currentWidth = 1f
    private val currentPath = Path()

    /** The stroke just finished, drawn until the updated [drawing] arrives so nothing flickers. */
    private var pendingStroke: Stroke? = null

    // ---- Text tool press in progress ----
    private var textTouch = false
    private var textDownX = 0f
    private var textDownY = 0f
    private var textMoved = false
    private var textGrabbed = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // ---- Eraser in progress ----
    /** True when the active pen pointer is erasing rather than drawing. */
    private var erasing = false
    private var lastEraseX = 0f
    private var lastEraseY = 0f
    private var cursorVisible = false
    private var cursorX = 0f
    private var cursorY = 0f
    private val cursorOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xCC424242.toInt()
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private val cursorInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xCCFFFFFF.toInt()
        strokeWidth = 1.5f * resources.displayMetrics.density
    }

    // ---- Finger pan/zoom ----
    private val fingerIds = ArrayList<Int>(4)
    private var lastCentroidX = 0f
    private var lastCentroidY = 0f
    private var lastSpan = 0f

    // ---- Palm rejection ----
    private var penHovering = false
    private var penLastNearTime = 0L

    init {
        isFocusable = true
        contentDescription = "Drawing canvas"
    }

    // ------------------------------------------------------------------ View commands

    fun restoreViewport(value: Viewport) {
        viewport = value
    }

    /** Zoom so the whole drawing is visible (or back to the start if it's empty). */
    fun showWholeDrawing() {
        if (width == 0 || height == 0) {
            // Not laid out yet: do it as soon as the view knows its size.
            fitWhenSized = true
            return
        }
        val content = drawing.contentBounds()
        viewport = if (content == null) {
            Viewport()
        } else {
            Viewport.fit(content, width.toFloat(), height.toFloat(), padding = 48f * density)
        }
    }

    private var fitWhenSized = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (fitWhenSized && w > 0 && h > 0) {
            fitWhenSized = false
            showWholeDrawing()
        }
    }

    /** Back to 100% zoom, keeping the centre of the screen where it is. */
    fun zoomToActualSize() {
        viewport = viewport.zoomBy(1f / viewport.scale, width / 2f, height / 2f)
    }

    /**
     * Pans up or down (no zoom) so the world height [worldY] is in the upper part of the screen,
     * where the on-screen keyboard won't cover it.
     */
    fun keepAboveKeyboard(worldY: Float) {
        val y = viewport.toScreenY(worldY)
        val top = 140f * density
        val bottom = height * 0.4f
        if (y in top..bottom) return
        viewport = viewport.panBy(0f, (if (y < top) top else bottom) - y)
    }

    // ------------------------------------------------------------------ Drawing

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        drawGrid(canvas)

        if (isHeavy()) {
            drawFromCache(canvas)
        } else {
            layerCache.clear()
            drawDirectly(canvas)
        }

        drawAdjustOutline(canvas)

        if (cursorVisible) {
            val r = eraserSizePx / 2f
            canvas.drawCircle(cursorX, cursorY, r, cursorOuterPaint)
            canvas.drawCircle(cursorX, cursorY, r - cursorOuterPaint.strokeWidth, cursorInnerPaint)
        }
    }

    // ---- Big drawings: draw from ready-made pictures instead of every line, every frame ----

    private val layerCache = LayerCache()
    private var heavyCheckedFor: Drawing? = null
    private var heavy = false

    /** Big drawings (lots of pen points) are drawn from [layerCache]; small ones directly, which is simpler. */
    private fun isHeavy(): Boolean {
        if (heavyCheckedFor !== drawing) {
            heavyCheckedFor = drawing
            heavy = drawing.layers.sumOf { layer -> layer.strokes.sumOf { it.pointCount } } > HEAVY_POINTS
        }
        return heavy
    }

    private fun drawFromCache(canvas: Canvas) {
        val cachedAt = layerCache.viewport
        if (fingerIds.isNotEmpty() && cachedAt != null && cachedAt != viewport) {
            // Mid pan/zoom: move the existing pictures; redraw sharply when the fingers lift.
            layerCache.drawMoved(canvas, viewport)
            return
        }
        layerCache.update(drawing, viewport, width, height, hiddenText = editingTextId)
        layerCache.drawBelow(canvas)

        val drawingLive = strokePointerId != NO_POINTER && !erasing
        if (drawingLive || pendingStroke != null) {
            canvas.save()
            canvas.translate(viewport.offsetX, viewport.offsetY)
            canvas.scale(viewport.scale, viewport.scale)
            // A line drawn on a picture or text layer goes on a new layer just above it, at full opacity.
            val active = drawing.activeLayer
            val opacity = if (active.isLines) active.opacity else 1f
            if (opacity < 1f) canvas.saveLayerAlpha(null, (opacity * 255).toInt())
            drawLiveLine(canvas)
            if (opacity < 1f) canvas.restore()
            canvas.restore()
        }
        layerCache.drawAbove(canvas)
    }

    private fun drawDirectly(canvas: Canvas) {
        val vp = viewport
        val visible = Bounds(vp.toWorldX(0f), vp.toWorldY(0f), vp.toWorldX(width.toFloat()), vp.toWorldY(height.toFloat()))

        canvas.save()
        canvas.translate(vp.offsetX, vp.offsetY)
        canvas.scale(vp.scale, vp.scale)

        val drawingLive = strokePointerId != NO_POINTER && !erasing
        for (layer in drawing.layers) {
            if (!layer.visible) continue
            val isActive = layer.id == drawing.activeLayerId
            // The line being drawn belongs to the active layer, so draw it there:
            // under the layers above, and with this layer's opacity. A line drawn on a picture or
            // text layer goes on a new layer just above it instead, at full opacity.
            val hasLive = isActive && (drawingLive || pendingStroke != null)
            val liveHere = hasLive && layer.isLines
            val image = layer.image
            if (image != null) {
                if (intersects(image.bounds, visible)) StrokeRenderer.Main.drawPicture(canvas, image, layer.opacity)
            } else if (!layer.isEmpty || liveHere) {
                val translucent = layer.opacity < 1f
                if (translucent) canvas.saveLayerAlpha(null, (layer.opacity * 255).toInt())
                StrokeRenderer.Main.drawContent(canvas, layer, visible, hiddenTextId = editingTextId)
                if (liveHere) drawLiveLine(canvas)
                if (translucent) canvas.restore()
            }
            if (hasLive && !liveHere) drawLiveLine(canvas)
        }
        canvas.restore()
    }

    /** The line being drawn (or just finished), in the style it's being drawn with. Canvas is in world coordinates. */
    private fun drawLiveLine(canvas: Canvas) {
        pendingStroke?.let { StrokeRenderer.Main.drawStroke(canvas, it, currentColor, currentWidth) }
        if (strokePointerId != NO_POINTER && !erasing) {
            val size = livePointsWithPrediction()
            StrokeRenderer.Main.drawLive(canvas, points, size, currentColor, currentWidth, currentPath)
        }
    }

    /** A light dot grid so you can see the canvas move. Spacing doubles/halves to stay comfortable. */
    private fun drawGrid(canvas: Canvas) {
        var spacing = GRID_WORLD_SPACING * viewport.scale
        val minSpacing = 22f * density
        val maxSpacing = 44f * density
        while (spacing < minSpacing) spacing *= 2f
        while (spacing > maxSpacing) spacing /= 2f

        val startX = ((viewport.offsetX % spacing) + spacing) % spacing
        val startY = ((viewport.offsetY % spacing) + spacing) % spacing
        val cols = ((width - startX) / spacing).toInt() + 1
        val rows = ((height - startY) / spacing).toInt() + 1
        val needed = cols * rows * 2
        if (gridPoints.size < needed) gridPoints = FloatArray(needed)
        var k = 0
        for (r in 0 until rows) {
            val y = startY + r * spacing
            for (c in 0 until cols) {
                gridPoints[k++] = startX + c * spacing
                gridPoints[k++] = y
            }
        }
        canvas.drawPoints(gridPoints, 0, k, gridPaint)
    }

    // ------------------------------------------------------------------ Input

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (adjustingPictureId != null) {
            handlePictureAdjust(event)
            return true
        }
        // The predictor learns from the pen's movement; finger events would only confuse it.
        if (isPen(event.getToolType(event.actionIndex))) predictor?.record(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                if (isPen(event.getToolType(index))) {
                    if (strokePointerId == NO_POINTER) {
                        stopFingerGesture()
                        val active = drawing.activeLayer
                        val erase = shouldErase(event, index)
                        if ((tool == Tool.Text || tool == Tool.Fill) && !erase) {
                            // Text and fills find (or make) their own layer, so they aren't blocked here.
                            startTextTouch(event, index)
                        } else if (!active.visible || (active.isPicture && erase)) {
                            // Drawing on a hidden layer would be invisible and confusing, and
                            // picture layers can't be erased. (Drawing on a picture or text layer
                            // puts the line on a new layer above it.)
                            onDrawBlocked()
                        } else if (erase) {
                            startErase(event, index)
                        } else {
                            startStroke(event, index)
                        }
                    }
                } else if (strokePointerId == NO_POINTER && !palmLikely()) {
                    fingerIds += event.getPointerId(index)
                    resetGestureBaseline(event)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (strokePointerId != NO_POINTER) {
                    when {
                        erasing -> continueErase(event)
                        textTouch -> continueTextTouch(event)
                        else -> continueStroke(event)
                    }
                }
                if (fingerIds.isNotEmpty()) updateGesture(event)
            }

            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                if (id == strokePointerId) {
                    if (textTouch) {
                        continueTextTouch(event)
                        finishTextTouch(event, cancelled = wasCanceled(event))
                    } else if (erasing) {
                        continueErase(event)
                        finishErase()
                    } else if (wasCanceled(event)) {
                        cancelStroke()
                    } else {
                        continueStroke(event)
                        finishStroke()
                    }
                } else if (fingerIds.remove(id)) {
                    resetGestureBaseline(event, excludingIndex = index)
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) stopFingerGesture()
            }

            MotionEvent.ACTION_CANCEL -> {
                when {
                    erasing -> finishErase()
                    textTouch -> finishTextTouch(event, cancelled = true)
                    else -> cancelStroke()
                }
                stopFingerGesture()
            }
        }
        return true
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        val toolType = event.getToolType(0)
        if (isPen(toolType)) {
            val isStylus = toolType != MotionEvent.TOOL_TYPE_MOUSE
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                    if (isStylus) penHovering = true
                    // Show where the eraser will land before it touches.
                    if (tool == Tool.Eraser || toolType == MotionEvent.TOOL_TYPE_ERASER) {
                        showEraserCursor(event.x, event.y)
                    } else {
                        hideEraserCursor()
                    }
                }
                MotionEvent.ACTION_HOVER_EXIT -> {
                    if (isStylus) {
                        penHovering = false
                        penLastNearTime = SystemClock.uptimeMillis()
                    }
                    if (strokePointerId == NO_POINTER) hideEraserCursor()
                }
            }
        }
        return super.onHoverEvent(event)
    }

    private fun shouldErase(event: MotionEvent, index: Int) =
        tool == Tool.Eraser ||
            event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER ||
            (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0

    private fun showEraserCursor(x: Float, y: Float) {
        cursorVisible = true
        cursorX = x
        cursorY = y
        invalidate()
    }

    private fun hideEraserCursor() {
        if (!cursorVisible) return
        cursorVisible = false
        invalidate()
    }

    private fun isPen(toolType: Int) =
        toolType == MotionEvent.TOOL_TYPE_STYLUS ||
            toolType == MotionEvent.TOOL_TYPE_ERASER ||
            toolType == MotionEvent.TOOL_TYPE_MOUSE

    private fun palmLikely() =
        penHovering || SystemClock.uptimeMillis() - penLastNearTime < PALM_GRACE_MS

    /** Android 13+ marks a pointer as cancelled when it decides the touch was a palm. */
    private fun wasCanceled(event: MotionEvent) =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (event.flags and MotionEvent.FLAG_CANCELED) != 0

    // ---- Text and Fill tools: a tap (Text: or a drag of existing text) ----

    private fun startTextTouch(event: MotionEvent, index: Int) {
        strokePointerId = event.getPointerId(index)
        textTouch = true
        textMoved = false
        textDownX = event.getX(index)
        textDownY = event.getY(index)
        textGrabbed = tool == Tool.Text && onTextPress(viewport.toWorldX(textDownX), viewport.toWorldY(textDownY))
    }

    private fun continueTextTouch(event: MotionEvent) {
        val index = event.findPointerIndex(strokePointerId)
        if (index < 0) return
        val dx = event.getX(index) - textDownX
        val dy = event.getY(index) - textDownY
        if (!textMoved && dx * dx + dy * dy > touchSlop * touchSlop) textMoved = true
        if (textMoved && textGrabbed) onTextDrag(dx / viewport.scale, dy / viewport.scale)
    }

    private fun finishTextTouch(event: MotionEvent, cancelled: Boolean) {
        val index = event.findPointerIndex(strokePointerId)
        val x = if (index >= 0) event.getX(index) else textDownX
        val y = if (index >= 0) event.getY(index) else textDownY
        // A cancelled touch (e.g. a palm) counts as "moved", so it never places text or fills.
        if (tool == Tool.Fill) {
            if (!textMoved && !cancelled) onFillTap(viewport.toWorldX(x), viewport.toWorldY(y))
        } else {
            onTextRelease(textMoved || cancelled, viewport.toWorldX(x), viewport.toWorldY(y))
        }
        strokePointerId = NO_POINTER
        textTouch = false
        textGrabbed = false
        penLastNearTime = SystemClock.uptimeMillis()
    }

    // ---- Pen ----

    private fun startStroke(event: MotionEvent, index: Int) {
        strokePointerId = event.getPointerId(index)
        // Deliver pen movement as soon as it happens rather than once per screen refresh.
        requestUnbufferedDispatch(event)
        pointsSize = 0
        hasPrediction = false
        pendingStroke = null
        currentColor = penColor
        currentWidth = penWidth
        addScreenPoint(event.getX(index), event.getY(index), force = true)
        invalidate()
    }

    private fun continueStroke(event: MotionEvent) {
        val index = event.findPointerIndex(strokePointerId)
        if (index < 0) return
        for (h in 0 until event.historySize) {
            addScreenPoint(event.getHistoricalX(index, h), event.getHistoricalY(index, h))
        }
        addScreenPoint(event.getX(index), event.getY(index))
        updatePrediction()
        invalidate()
    }

    // ---- Motion prediction: draw slightly ahead of the pen so the line keeps up with the tip ----

    private val predictor: MotionEventPredictor? =
        try {
            MotionEventPredictor.newInstance(this)
        } catch (_: Exception) {
            null // Prediction is a nice-to-have; drawing works without it.
        }
    private var hasPrediction = false
    private var predictedX = 0f
    private var predictedY = 0f

    /** Asks where the pen will be by the time this frame reaches the screen. Display only: never saved. */
    private fun updatePrediction() {
        hasPrediction = false
        val predicted = predictor?.predict() ?: return
        try {
            val i = predicted.findPointerIndex(strokePointerId).takeIf { it >= 0 } ?: 0
            predictedX = viewport.toWorldX(predicted.getX(i))
            predictedY = viewport.toWorldY(predicted.getY(i))
            hasPrediction = true
        } finally {
            predicted.recycle()
        }
    }

    /** The live line's points, plus the predicted point at the end (if any). Returns how many floats to draw. */
    private fun livePointsWithPrediction(): Int {
        if (!hasPrediction) return pointsSize
        if (pointsSize + 2 > points.size) points = points.copyOf(points.size * 2)
        points[pointsSize] = predictedX
        points[pointsSize + 1] = predictedY
        return pointsSize + 2
    }

    private fun addScreenPoint(sx: Float, sy: Float, force: Boolean = false) {
        val wx = viewport.toWorldX(sx)
        val wy = viewport.toWorldY(sy)
        if (!force && pointsSize >= 2) {
            val dx = (wx - points[pointsSize - 2]) * viewport.scale
            val dy = (wy - points[pointsSize - 1]) * viewport.scale
            if (hypot(dx, dy) < MIN_POINT_DISTANCE_PX) return
        }
        if (pointsSize + 2 > points.size) points = points.copyOf(points.size * 2)
        points[pointsSize++] = wx
        points[pointsSize++] = wy
    }

    private fun finishStroke() {
        if (pointsSize >= 2) {
            val stroke = Stroke(points.copyOf(pointsSize))
            pendingStroke = stroke
            onStrokeFinished(stroke)
        }
        strokePointerId = NO_POINTER
        pointsSize = 0
        hasPrediction = false
        penLastNearTime = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun cancelStroke() {
        if (strokePointerId == NO_POINTER) return
        strokePointerId = NO_POINTER
        pointsSize = 0
        hasPrediction = false
        invalidate()
    }

    // ---- Eraser ----

    private fun startErase(event: MotionEvent, index: Int) {
        strokePointerId = event.getPointerId(index)
        erasing = true
        requestUnbufferedDispatch(event)
        val sx = event.getX(index)
        val sy = event.getY(index)
        lastEraseX = viewport.toWorldX(sx)
        lastEraseY = viewport.toWorldY(sy)
        onEraseStart()
        onErase(lastEraseX, lastEraseY, lastEraseX, lastEraseY, eraserRadiusWorld())
        showEraserCursor(sx, sy)
    }

    private fun continueErase(event: MotionEvent) {
        val index = event.findPointerIndex(strokePointerId)
        if (index < 0) return
        for (h in 0 until event.historySize) {
            eraseTo(event.getHistoricalX(index, h), event.getHistoricalY(index, h))
        }
        eraseTo(event.getX(index), event.getY(index))
        showEraserCursor(event.getX(index), event.getY(index))
    }

    private fun eraseTo(sx: Float, sy: Float) {
        val wx = viewport.toWorldX(sx)
        val wy = viewport.toWorldY(sy)
        onErase(lastEraseX, lastEraseY, wx, wy, eraserRadiusWorld())
        lastEraseX = wx
        lastEraseY = wy
    }

    private fun finishErase() {
        erasing = false
        strokePointerId = NO_POINTER
        onEraseEnd()
        penLastNearTime = SystemClock.uptimeMillis()
        // Keep the circle showing only if the eraser tool is still hovering.
        if (!(tool == Tool.Eraser && penHovering)) hideEraserCursor()
    }

    private fun eraserRadiusWorld() = (eraserSizePx / 2f) / viewport.scale

    // ---- Adjusting a picture ----

    private val adjustIds = ArrayList<Int>(4)
    private var adjustLastX = 0f
    private var adjustLastY = 0f
    private var adjustLastSpan = 0f
    private val adjustRect = RectF()

    private fun handlePictureAdjust(event: MotionEvent) {
        val layerId = adjustingPictureId ?: return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (adjustIds.isEmpty()) {
                    val image = drawing.layer(layerId)?.image ?: return
                    adjustRect.set(image.x, image.y, image.x + image.width, image.y + image.height)
                    onPictureAdjustStart()
                }
                adjustIds += event.getPointerId(event.actionIndex)
                resetAdjustBaseline(event, -1)
            }
            MotionEvent.ACTION_MOVE -> {
                if (adjustIds.isEmpty()) return
                val m = measurePointers(event, adjustIds, -1) ?: return
                val cx = m[0]
                val cy = m[1]
                val span = m[2]
                // Move by how far the fingers moved, in canvas units.
                val dx = (cx - adjustLastX) / viewport.scale
                val dy = (cy - adjustLastY) / viewport.scale
                adjustRect.offset(dx, dy)
                // Two fingers: resize around the point between them, keeping the picture's shape.
                if (span > 0f && adjustLastSpan > 0f) {
                    val factor = (span / adjustLastSpan).coerceIn(0.5f, 2f)
                    val fx = viewport.toWorldX(cx)
                    val fy = viewport.toWorldY(cy)
                    val newWidth = adjustRect.width() * factor
                    if (newWidth * viewport.scale >= MIN_PICTURE_SCREEN_PX) {
                        adjustRect.set(
                            fx - (fx - adjustRect.left) * factor,
                            fy - (fy - adjustRect.top) * factor,
                            fx + (adjustRect.right - fx) * factor,
                            fy + (adjustRect.bottom - fy) * factor,
                        )
                    }
                }
                adjustLastX = cx
                adjustLastY = cy
                adjustLastSpan = span
                onPictureAdjust(layerId, adjustRect.left, adjustRect.top, adjustRect.width(), adjustRect.height())
                invalidate()
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                adjustIds.remove(event.getPointerId(index))
                if (event.actionMasked == MotionEvent.ACTION_UP || adjustIds.isEmpty()) {
                    adjustIds.clear()
                    onPictureAdjustEnd()
                } else {
                    resetAdjustBaseline(event, index)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (adjustIds.isNotEmpty()) onPictureAdjustEnd()
                adjustIds.clear()
            }
        }
    }

    private fun resetAdjustBaseline(event: MotionEvent, excludingIndex: Int) {
        val m = measurePointers(event, adjustIds, excludingIndex) ?: return
        adjustLastX = m[0]
        adjustLastY = m[1]
        adjustLastSpan = m[2]
    }

    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        color = 0xFF6750A4.toInt()
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6750A4.toInt() }

    /** A dashed frame with corner dots around the picture being adjusted. */
    private fun drawAdjustOutline(canvas: Canvas) {
        val id = adjustingPictureId ?: return
        val image = drawing.layer(id)?.image ?: return
        val l = viewport.toScreenX(image.x)
        val t = viewport.toScreenY(image.y)
        val r = viewport.toScreenX(image.x + image.width)
        val b = viewport.toScreenY(image.y + image.height)
        canvas.drawRect(l, t, r, b, outlinePaint)
        val radius = 6f * resources.displayMetrics.density
        for ((x, y) in listOf(l to t, r to t, l to b, r to b)) canvas.drawCircle(x, y, radius, handlePaint)
    }

    // ---- Fingers ----

    private fun stopFingerGesture() {
        if (fingerIds.isNotEmpty()) invalidate() // a big drawing redraws sharply once the fingers lift
        fingerIds.clear()
        lastSpan = 0f
    }

    private fun resetGestureBaseline(event: MotionEvent, excludingIndex: Int = -1) {
        val m = measurePointers(event, fingerIds, excludingIndex) ?: return
        lastCentroidX = m[0]
        lastCentroidY = m[1]
        lastSpan = m[2]
    }

    private fun updateGesture(event: MotionEvent) {
        val m = measurePointers(event, fingerIds, -1) ?: return
        val cx = m[0]
        val cy = m[1]
        val span = m[2]
        var vp = viewport
        if (span > 0f && lastSpan > 0f) vp = vp.zoomBy(span / lastSpan, lastCentroidX, lastCentroidY)
        vp = vp.panBy(cx - lastCentroidX, cy - lastCentroidY)
        viewport = vp
        lastCentroidX = cx
        lastCentroidY = cy
        lastSpan = span
    }

    private val measureResult = FloatArray(3)

    /** Centroid x, centroid y, and average distance from the centroid (0 for one finger). */
    private fun measurePointers(event: MotionEvent, ids: List<Int>, excludingIndex: Int): FloatArray? {
        var sumX = 0f
        var sumY = 0f
        var count = 0
        for (id in ids) {
            val i = event.findPointerIndex(id)
            if (i < 0 || i == excludingIndex) continue
            sumX += event.getX(i)
            sumY += event.getY(i)
            count++
        }
        if (count == 0) return null
        val cx = sumX / count
        val cy = sumY / count
        var span = 0f
        if (count >= 2) {
            for (id in ids) {
                val i = event.findPointerIndex(id)
                if (i < 0 || i == excludingIndex) continue
                span += hypot(event.getX(i) - cx, event.getY(i) - cy)
            }
            span /= count
        }
        measureResult[0] = cx
        measureResult[1] = cy
        measureResult[2] = span
        return measureResult
    }

    private fun intersects(a: Bounds, b: Bounds) =
        a.left <= b.right && a.right >= b.left && a.top <= b.bottom && a.bottom >= b.top

    /** Which part of the canvas is on screen, in world coordinates. */
    fun visibleWorldBounds(): Bounds =
        Bounds(viewport.toWorldX(0f), viewport.toWorldY(0f), viewport.toWorldX(width.toFloat()), viewport.toWorldY(height.toFloat()))

    private companion object {
        /** Above this many pen points, the drawing is drawn from cached pictures (see [LayerCache]). */
        const val HEAVY_POINTS = 20_000

        /** Pictures can't be pinched smaller than this on screen, so they can't vanish. */
        const val MIN_PICTURE_SCREEN_PX = 48f
        const val NO_POINTER = -1
        const val MIN_POINT_DISTANCE_PX = 1.5f
        const val GRID_WORLD_SPACING = 32f
        const val PALM_GRACE_MS = 400L
    }
}
