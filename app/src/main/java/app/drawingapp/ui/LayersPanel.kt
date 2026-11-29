package app.drawingapp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.drawingapp.DrawingViewModel
import app.drawingapp.R
import app.drawingapp.canvas.StrokeRenderer
import app.drawingapp.model.Bounds
import app.drawingapp.model.Layer
import kotlin.math.min
import kotlin.math.roundToInt

/** The button that opens the layers panel. Shows which layer you're drawing on. */
@Composable
fun LayersButton(activeLayerName: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick) {
        Icon(painterResource(R.drawable.ic_layers), contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(
            text = activeLayerName,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 180.dp),
        )
    }
}

@Composable
fun LayersPanel(vm: DrawingViewModel, modifier: Modifier = Modifier) {
    val drawing = vm.drawing
    // All thumbnails use the same framing, so they line up with each other.
    val thumbnailBounds = drawing.contentBounds(includeHidden = true)
    var renaming by remember { mutableStateOf<Layer?>(null) }

    Surface(
        modifier = modifier
            .width(360.dp)
            .heightIn(max = 640.dp),
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 8.dp,
        tonalElevation = 2.dp,
    ) {
        Column {
            Row(
                modifier = Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Layers", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = vm::addLayer) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Add layer")
                }
                IconButton(onClick = { vm.layersPanelOpen = false }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Close layers")
                }
            }
            HorizontalDivider()
            // Top of the list = top of the stack, like a pile of paper.
            LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                items(drawing.layers.asReversed(), key = { it.id }) { layer ->
                    val index = drawing.layers.indexOf(layer)
                    LayerRow(
                        layer = layer,
                        active = layer.id == drawing.activeLayerId,
                        thumbnailBounds = thumbnailBounds,
                        canMoveUp = index < drawing.layers.lastIndex,
                        canMoveDown = index > 0,
                        canDelete = drawing.layers.size > 1,
                        onSelect = { vm.selectLayer(layer.id) },
                        onToggleVisible = { vm.toggleLayerVisible(layer.id) },
                        onOpacityChange = { vm.previewLayerOpacity(layer.id, it) },
                        onOpacityDone = vm::commitLayerOpacity,
                        onRename = { renaming = layer },
                        onMoveUp = { vm.moveLayerUp(layer.id) },
                        onMoveDown = { vm.moveLayerDown(layer.id) },
                        onDelete = { vm.deleteLayer(layer.id) },
                    )
                }
            }
        }
    }

    renaming?.let { layer ->
        RenameDialog(
            initialName = layer.name,
            onDismiss = { renaming = null },
            onRename = {
                vm.renameLayer(layer.id, it)
                renaming = null
            },
        )
    }
}

@Composable
private fun LayerRow(
    layer: Layer,
    active: Boolean,
    thumbnailBounds: Bounds?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canDelete: Boolean,
    onSelect: () -> Unit,
    onToggleVisible: () -> Unit,
    onOpacityChange: (Float) -> Unit,
    onOpacityDone: () -> Unit,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    val background = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LayerThumbnail(
                layer = layer,
                bounds = thumbnailBounds,
                modifier = Modifier
                    .size(width = 72.dp, height = 54.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = layer.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val status = when {
                    !layer.visible -> "Hidden"
                    active -> "Drawing on this layer"
                    else -> null
                }
                if (status != null) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onToggleVisible) {
                Icon(
                    painterResource(if (layer.visible) R.drawable.ic_visibility else R.drawable.ic_visibility_off),
                    contentDescription = if (layer.visible) "Hide layer" else "Show layer",
                )
            }
            LayerMenu(
                canMoveUp = canMoveUp,
                canMoveDown = canMoveDown,
                canDelete = canDelete,
                onRename = onRename,
                onMoveUp = onMoveUp,
                onMoveDown = onMoveDown,
                onDelete = onDelete,
            )
        }
        if (active) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Text("Opacity", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = layer.opacity,
                    onValueChange = onOpacityChange,
                    onValueChangeFinished = onOpacityDone,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${(layer.opacity * 100).roundToInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.width(40.dp),
                )
            }
        }
    }
}

@Composable
private fun LayerMenu(
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canDelete: Boolean,
    onRename: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "Layer options")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Rename…") }, onClick = { open = false; onRename() })
            DropdownMenuItem(text = { Text("Move up") }, enabled = canMoveUp, onClick = { open = false; onMoveUp() })
            DropdownMenuItem(text = { Text("Move down") }, enabled = canMoveDown, onClick = { open = false; onMoveDown() })
            DropdownMenuItem(
                text = { Text(if (canDelete) "Delete layer" else "Delete layer (can't delete the only layer)") },
                enabled = canDelete,
                onClick = { open = false; onDelete() },
            )
        }
    }
}

/** A small preview of one layer's strokes on white. */
@Composable
private fun LayerThumbnail(layer: Layer, bounds: Bounds?, modifier: Modifier = Modifier) {
    Canvas(modifier.background(Color.White)) {
        if (bounds == null || layer.strokes.isEmpty()) return@Canvas
        val scale = min(size.width / bounds.width.coerceAtLeast(1f), size.height / bounds.height.coerceAtLeast(1f)) * 0.9f
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            native.save()
            native.translate(size.width / 2f, size.height / 2f)
            native.scale(scale, scale)
            native.translate(-bounds.centerX, -bounds.centerY)
            // Keep lines at least ~1 pixel wide so they don't vanish at thumbnail size.
            StrokeRenderer.drawStrokes(native, layer.strokes, minWidth = 1.2f / scale)
            native.restore()
        }
    }
}

@Composable
private fun RenameDialog(initialName: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    // Start with the old name selected and the keyboard open, so you can just type the new name.
    var name by remember { mutableStateOf(TextFieldValue(initialName, TextRange(0, initialName.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename layer") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (name.text.isNotBlank()) onRename(name.text) }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { onRename(name.text) }, enabled = name.text.isNotBlank()) { Text("Rename") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
