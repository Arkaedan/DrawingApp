package app.drawingapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.drawingapp.DrawingViewModel
import app.drawingapp.Notice
import app.drawingapp.Palette
import app.drawingapp.R
import app.drawingapp.canvas.DrawingView
import app.drawingapp.canvas.PictureImporter
import app.drawingapp.model.Bounds
import app.drawingapp.model.EraseMode
import app.drawingapp.model.LayerKind
import app.drawingapp.model.Tool
import app.drawingapp.storage.Documents
import app.drawingapp.storage.SvgImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun DrawingScreen(vm: DrawingViewModel, drawingId: String, onClose: () -> Unit) {
    var canvasView by remember { mutableStateOf<DrawingView?>(null) }
    var exportOpen by rememberSaveable { mutableStateOf(false) }
    val density = LocalDensity.current.density

    LaunchedEffect(drawingId) { vm.open(drawingId) }
    // When a drawing opens, zoom so all of it is in view.
    LaunchedEffect(vm.fitRequest) {
        if (vm.takeFitRequest()) canvasView?.showWholeDrawing()
    }
    // The system Back gesture saves and goes back to the gallery (or first finishes typing text).
    BackHandler(onBack = onClose)
    BackHandler(enabled = vm.textEditing != null, onBack = vm::finishEditingText)
    // Keep text being typed clear of the on-screen keyboard.
    LaunchedEffect(vm.textEditing) {
        val editing = vm.textEditing ?: return@LaunchedEffect
        canvasView?.keepAboveKeyboard(editing.y + vm.editingStyle.size * 1.5f)
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                DrawingView(context).apply {
                    restoreViewport(vm.viewport)
                    onStrokeFinished = vm::addStroke
                    onEraseStart = vm::eraseStart
                    onErase = vm::erase
                    onEraseEnd = vm::eraseEnd
                    onDrawBlocked = vm::onDrawBlocked
                    onPictureAdjustStart = vm::pictureAdjustStart
                    onPictureAdjust = vm::pictureAdjust
                    onPictureAdjustEnd = vm::pictureAdjustEnd
                    onViewportChanged = vm::onViewportChanged
                    onTextPress = vm::textPress
                    onTextDrag = vm::textDrag
                    onTextRelease = vm::textRelease
                    onFillTap = { x, y -> vm.fillAt(x, y, visibleWorldBounds()) }
                    canvasView = this
                }
            },
            update = { view ->
                view.drawing = vm.drawing
                if (view.adjustingPictureId != vm.adjustingPictureId) view.adjustingPictureId = vm.adjustingPictureId
                view.penColor = vm.lineColor
                view.penWidth = vm.lineWidth
                view.tool = vm.tool
                view.eraserSizePx = vm.eraserSizeDp * density
                view.editingTextId = vm.textEditing?.itemId
            },
        )

        TextEditorOverlay(vm)

        Toolbar(
            vm = vm,
            onClose = onClose,
            onShowWholeDrawing = { canvasView?.showWholeDrawing() },
            onZoomToActualSize = { canvasView?.zoomToActualSize() },
            // Pinned to the left so the tool buttons never move when the toolbar changes width.
            modifier = Modifier
                .align(Alignment.TopStart)
                .safeDrawingPadding()
                .padding(start = 16.dp, top = 8.dp),
        )

        // Layers live on the right: a button showing the current layer, and the panel below it.
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .safeDrawingPadding()
                .padding(end = 16.dp, top = 12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AddButton(vm = vm, visibleBounds = { canvasView?.visibleWorldBounds() })
                ExportButton(onClick = { exportOpen = true })
                LayersButton(
                    activeLayerName = vm.drawing.activeLayer.name,
                    onClick = { vm.layersPanelOpen = !vm.layersPanelOpen },
                )
            }
            if (vm.layersPanelOpen) LayersPanel(vm)
        }

        if (exportOpen) {
            ExportDialog(
                drawing = vm.drawing,
                drawingName = vm.currentName,
                onDismiss = { exportOpen = false },
            )
        }

        NoticeBubble(
            notice = vm.notice,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(bottom = 24.dp),
        )

        vm.textEditing?.let { editing ->
            TextEditBar(
                isNew = editing.itemId == null,
                onDelete = vm::deleteEditingText,
                onDone = vm::finishEditingText,
                // Below the toolbar, where the on-screen keyboard can't cover it.
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 84.dp),
            )
        }

        if (vm.adjustingPictureId != null) {
            AdjustPictureBar(
                onDone = vm::finishAdjustingPicture,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .safeDrawingPadding()
                    .padding(bottom = 24.dp),
            )
        }

        // While a drawing loads, show a spinner and keep the pen from drawing on the old one.
        if (vm.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White)
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }

        vm.loadError?.let { message ->
            AlertDialog(
                onDismissRequest = {},
                title = { Text("Couldn't open drawing") },
                text = { Text(message) },
                confirmButton = {
                    TextButton(onClick = {
                        vm.dismissLoadError()
                        onClose()
                    }) { Text("Back to my drawings") }
                },
            )
        }
    }
}

/**
 * A short message shown for a few seconds, e.g. when the pen touches a layer it can't draw on
 * (so it's clear why nothing appears) or when a new layer was made for you.
 */
@Composable
private fun NoticeBubble(notice: Notice?, modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        visible = true
        // Longer messages stay up longer, so there's time to read them.
        delay(maxOf(3000L, notice.text.length * 70L))
        visible = false
    }
    if (visible) {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shadowElevation = 4.dp,
        ) {
            Text(
                text = notice?.text.orEmpty(),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}

/** Shown while moving/resizing a picture, with a clear way out. */
@Composable
private fun AdjustPictureBar(onDone: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 6.dp,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Column {
                Text("Place your picture", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Drag to move it. Pinch with two fingers to resize.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(onClick = onDone) { Text("Done") }
        }
    }
}

/**
 * "Add": a picture to trace over (photo picker, goes on its own layer), or an SVG drawing from
 * another app (system file picker, comes in as new layers above the current one).
 */
@Composable
private fun AddButton(vm: DrawingViewModel, visibleBounds: () -> Bounds?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            vm.importingPicture = true
            try {
                val picture = PictureImporter.read(context, uri)
                val visible = visibleBounds() ?: Bounds(0f, 0f, 1000f, 700f)
                vm.addPicture(picture.bytes, picture.mimeType, picture.pixelWidth, picture.pixelHeight, visible)
            } catch (e: Exception) {
                Log.e("AddPicture", "Couldn't read picture", e)
                Toast.makeText(context, "Sorry, that picture couldn't be opened.", Toast.LENGTH_LONG).show()
            } finally {
                vm.importingPicture = false
            }
        }
    }
    val svgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            vm.importingPicture = true
            try {
                val name = Documents.displayName(context, uri)
                val bytes = Documents.readBytes(context, uri)
                val result = withContext(Dispatchers.Default) { SvgImporter.import(bytes.inputStream(), name) }
                val visible = visibleBounds() ?: Bounds(0f, 0f, 1000f, 700f)
                vm.addImportedLayers(name, result.layers, result.note, visible)
            } catch (e: Exception) {
                Log.e("AddSvg", "Couldn't import SVG", e)
                Toast.makeText(context, "Sorry, that file couldn't be read as an SVG drawing.", Toast.LENGTH_LONG).show()
            } finally {
                vm.importingPicture = false
            }
        }
    }
    Box {
        FilledTonalButton(enabled = !vm.importingPicture, onClick = { open = true }) {
            if (vm.importingPicture) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null)
            }
            Spacer(Modifier.width(8.dp))
            Text("Add")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text("Picture to trace over…", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "A photo or image, on its own layer",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_image), contentDescription = null) },
                onClick = {
                    open = false
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            )
            DropdownMenuItem(
                text = {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text("SVG drawing…", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "From another app, as new layers you can edit",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_layers), contentDescription = null) },
                onClick = {
                    open = false
                    svgPicker.launch(Documents.SVG_TYPES)
                },
            )
        }
    }
}

@Composable
private fun Toolbar(
    vm: DrawingViewModel,
    onClose: () -> Unit,
    onShowWholeDrawing: () -> Unit,
    onZoomToActualSize: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(percent = 50),
        shadowElevation = 6.dp,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back to my drawings")
            }
            Separator()
            ToolButton(
                selected = vm.tool == Tool.Pen,
                icon = R.drawable.ic_pen,
                description = "Pen",
                onClick = { vm.selectTool(Tool.Pen) },
            )
            ToolButton(
                selected = vm.tool == Tool.Eraser,
                icon = R.drawable.ic_eraser,
                description = "Eraser",
                onClick = { vm.selectTool(Tool.Eraser) },
            )
            ToolButton(
                selected = vm.tool == Tool.Text,
                icon = R.drawable.ic_text,
                description = "Text",
                onClick = { vm.selectTool(Tool.Text) },
            )
            ToolButton(
                selected = vm.tool == Tool.Fill,
                icon = R.drawable.ic_fill,
                description = "Fill",
                onClick = { vm.selectTool(Tool.Fill) },
            )
            if (vm.tool == Tool.Eraser) {
                EraseModeButton(mode = vm.eraseMode, onPick = { vm.eraseMode = it })
            }
            Separator()
            val active = vm.drawing.activeLayer
            ColorButton(
                color = vm.currentColor,
                recentColors = vm.recentColors,
                onPick = vm::pickColor,
                onCustomColor = vm::pickCustomColor,
                note = when (vm.styleKind) {
                    LayerKind.Text ->
                        if (active.isText) "Changes all text on this layer" else "For your next text, which goes on a new text layer"
                    LayerKind.Shapes ->
                        if (active.isShapes) "Changes every fill on this layer" else "For your next fill, which goes on a new fill layer"
                    else ->
                        if (active.isLines) "Changes every line on this layer" else "For your next line, which goes on a new layer"
                },
            )
            if (vm.tool == Tool.Text) {
                val style = vm.textStyle
                val note = if (active.isText) "Changes all text on this layer" else "For your next text"
                FontButton(font = style.font, bold = style.bold, note = note, onPickFont = vm::pickFont, onBold = vm::setBold)
                SizeButton(
                    title = "Text size",
                    note = note,
                    sizeDp = vm.textSizeDisplayDp,
                    range = MIN_TEXT_DP..MAX_TEXT_DP,
                    onChange = vm::previewTextSize,
                    onChangeFinished = vm::commitTextSize,
                    preview = { TextSizePreview(style.font, style.bold, vm.textSizeDisplayDp, vm.currentColor) },
                )
            } else if (vm.tool == Tool.Fill) {
                // Fills have only a colour.
            } else if (vm.tool == Tool.Eraser) {
                SizeButton(
                    title = "Eraser size",
                    sizeDp = vm.eraserSizeDp,
                    range = MIN_ERASER_DP..MAX_ERASER_DP,
                    onChange = { vm.eraserSizeDp = it },
                    onChangeFinished = {},
                    preview = { EraserPreview(sizeDp = vm.eraserSizeDp) },
                )
            } else {
                SizeButton(
                    title = "Line thickness",
                    note = "Changes every line on this layer",
                    sizeDp = vm.lineSizeDp,
                    range = MIN_SIZE_DP..MAX_SIZE_DP,
                    onChange = vm::previewLineSize,
                    onChangeFinished = vm::commitLineSize,
                    preview = { BrushPreview(sizeDp = vm.lineSizeDp, color = vm.lineColor) },
                )
            }
            Separator()
            IconButton(onClick = vm::undo, enabled = vm.canUndo) {
                Icon(painterResource(R.drawable.ic_undo), contentDescription = "Undo")
            }
            IconButton(onClick = vm::redo, enabled = vm.canRedo) {
                Icon(painterResource(R.drawable.ic_redo), contentDescription = "Redo")
            }
            Separator()
            ZoomButton(
                percent = vm.zoomPercent,
                onShowWholeDrawing = onShowWholeDrawing,
                onZoomToActualSize = onZoomToActualSize,
            )
        }
    }
}

@Composable
private fun Separator() {
    Box(
        Modifier
            .padding(horizontal = 6.dp)
            .width(1.dp)
            .height(28.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

/**
 * The current layer's colour. Picking a colour recolours every line on the layer straight away.
 * (A different colour goes on a different layer: add the layer first, then pick its colour.)
 */
@Composable
private fun ColorButton(
    color: Int,
    recentColors: List<Int>,
    onPick: (Int) -> Unit,
    onCustomColor: (Int) -> Unit,
    note: String,
) {
    var open by remember { mutableStateOf(false) }
    var customOpen by remember { mutableStateOf(false) }
    val pick: (Int) -> Unit = {
        onPick(it)
        open = false
    }
    if (customOpen) {
        CustomColorDialog(
            initialColor = color,
            onDismiss = { customOpen = false },
            onPick = {
                onCustomColor(it)
                customOpen = false
            },
        )
    }
    Box {
        IconButton(onClick = { open = true }) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color(color))
                    .border(1.5.dp, Color(0x40000000), CircleShape)
                    .semantics { contentDescription = "Colour" },
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column {
                    Text("Colour", style = MaterialTheme.typography.titleSmall)
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Palette.colors.chunked(6).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { swatch ->
                            Swatch(color = swatch, selected = swatch == color) { pick(swatch) }
                        }
                    }
                }
                if (recentColors.isNotEmpty()) {
                    Text("Your colours", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        recentColors.forEach { swatch ->
                            Swatch(color = swatch, selected = swatch == color) { pick(swatch) }
                        }
                    }
                }
                TextButton(onClick = {
                    open = false
                    customOpen = true
                }) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("More colours…")
                }
            }
        }
    }
}

@Composable
private fun Swatch(color: Int, selected: Boolean, onClick: () -> Unit) {
    val ring = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    Box(
        modifier = Modifier
            .size(48.dp)
            .border(3.dp, ring, CircleShape)
            .padding(5.dp)
            .clip(CircleShape)
            .background(Color(color))
            .border(1.dp, Color(0x40000000), CircleShape)
            .clickable(onClick = onClick),
    )
}

@Composable
private fun ToolButton(selected: Boolean, icon: Int, description: String, onClick: () -> Unit) {
    FilledTonalIconToggleButton(checked = selected, onCheckedChange = { onClick() }) {
        Icon(painterResource(icon), contentDescription = description)
    }
}

/** Shows the current eraser mode in words; tap to switch. Only visible while the eraser is selected. */
@Composable
private fun EraseModeButton(mode: EraseMode, onPick: (EraseMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text(
                text = if (mode == EraseMode.RubOut) "Rub out ▾" else "Whole lines ▾",
                style = MaterialTheme.typography.labelLarge,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            EraseModeItem(
                title = "Rub out",
                explanation = "Erases only the parts you rub over",
                selected = mode == EraseMode.RubOut,
                onClick = {
                    onPick(EraseMode.RubOut)
                    open = false
                },
            )
            EraseModeItem(
                title = "Whole lines",
                explanation = "Erases any line you touch, all of it",
                selected = mode == EraseMode.WholeLines,
                onClick = {
                    onPick(EraseMode.WholeLines)
                    open = false
                },
            )
        }
    }
}

@Composable
private fun EraseModeItem(title: String, explanation: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    explanation,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        leadingIcon = {
            if (selected) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = "Selected")
            } else {
                Box(Modifier.size(24.dp))
            }
        },
        onClick = onClick,
    )
}

@Composable
private fun SizeButton(
    title: String,
    sizeDp: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onChangeFinished: () -> Unit,
    note: String? = null,
    preview: @Composable () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    // The toolbar dot grows with the size, scaled so the whole range fits the button.
    val fraction = (sizeDp - range.start) / (range.endInclusive - range.start)
    Box {
        IconButton(onClick = { open = true }) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .semantics { contentDescription = title },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size((4f + fraction * 22f).dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface),
                )
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(
                modifier = Modifier
                    .width(320.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text("$title: ${sizeDp.roundToInt()}", style = MaterialTheme.typography.titleSmall)
                if (note != null) {
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                preview()
                Slider(
                    value = sizeDp,
                    onValueChange = onChange,
                    onValueChangeFinished = onChangeFinished,
                    valueRange = range,
                )
            }
        }
    }
}

/** The eraser circle at its real on-screen size. */
@Composable
private fun EraserPreview(sizeDp: Float) {
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height((MAX_ERASER_DP + 16f).dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(sizeDp.dp)
                .border(1.5.dp, outline, CircleShape),
        )
    }
}

/** A sample squiggle drawn with the current brush, so you can see what you'll get. */
@Composable
private fun BrushPreview(sizeDp: Float, color: Int) {
    val lineColor = if (color == 0xFFFFFFFF.toInt()) Color(0xFFBDBDBD) else Color(color)
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(80.dp),
    ) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.08f, h * 0.6f)
            cubicTo(w * 0.3f, h * 0.05f, w * 0.45f, h * 0.95f, w * 0.65f, h * 0.45f)
            quadraticTo(w * 0.8f, h * 0.15f, w * 0.92f, h * 0.4f)
        }
        drawPath(path, lineColor, style = Stroke(width = sizeDp.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
private fun ZoomButton(percent: Int, onShowWholeDrawing: () -> Unit, onZoomToActualSize: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Text("$percent%", style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Show whole drawing") },
                onClick = {
                    onShowWholeDrawing()
                    open = false
                },
            )
            DropdownMenuItem(
                text = { Text("Zoom to 100%") },
                onClick = {
                    onZoomToActualSize()
                    open = false
                },
            )
        }
    }
}

private const val MIN_SIZE_DP = 1f
private const val MAX_SIZE_DP = 40f
private const val MIN_TEXT_DP = 8f
private const val MAX_TEXT_DP = 160f
private const val MIN_ERASER_DP = 8f
private const val MAX_ERASER_DP = 120f
