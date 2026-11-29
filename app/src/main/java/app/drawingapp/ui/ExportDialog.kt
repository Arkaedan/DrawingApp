package app.drawingapp.ui

import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import app.drawingapp.R
import app.drawingapp.export.ExportFormat
import app.drawingapp.export.ExportMath
import app.drawingapp.export.ExportOptions
import app.drawingapp.export.Exporter
import app.drawingapp.model.Drawing
import app.drawingapp.storage.SvgFormat
import kotlinx.coroutines.launch

/** The Export button, next to the Layers button. */
@Composable
fun ExportButton(onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick) {
        Icon(painterResource(R.drawable.ic_share), contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("Export")
    }
}

/**
 * Choose PNG or SVG (and size/background), then share it to another app or save it to the tablet.
 * Exports contain what you see: hidden layers are left out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportDialog(drawing: Drawing, drawingName: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var format by rememberSaveable { mutableStateOf(ExportFormat.Png) }
    var scale by rememberSaveable { mutableStateOf(2f) }
    var whiteBackground by rememberSaveable { mutableStateOf(true) }
    var includePictures by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val options = ExportOptions(format, scale, whiteBackground, includePictures)
    val hasVisiblePictures = drawing.layers.any { it.visible && it.isPicture }
    val isEmpty = drawing.contentBounds(includePictures = includePictures) == null
    val hasHiddenLayers = drawing.layers.any { !it.visible && (it.strokes.isNotEmpty() || it.isPicture) }
    val fileName = ExportMath.fileName(drawingName, format.extension)
    val pngSize = remember(drawing, scale, includePictures) {
        ExportMath.pngSize(SvgFormat.pageBounds(drawing, includeHidden = false, includePictures = includePictures), scale)
    }

    /** Builds the file, then does something with it; shows a message if anything goes wrong. */
    fun export(action: suspend (ByteArray) -> Unit) {
        scope.launch {
            busy = true
            try {
                action(Exporter.bytes(drawing, drawingName, options))
                onDismiss()
            } catch (e: Exception) {
                Log.e("ExportDialog", "Export failed", e)
                Toast.makeText(context, "Sorry, the export didn't work.", Toast.LENGTH_LONG).show()
            } finally {
                busy = false
            }
        }
    }

    // The system "save as" screen. One per file type, since the type is fixed when it's created.
    val onPicked: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) {
            export { bytes ->
                Exporter.writeTo(context, uri, bytes)
                Toast.makeText(context, "Saved \"$fileName\"", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.Png.mimeType), onPicked)
    val saveSvg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.Svg.mimeType), onPicked)

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Export \"$drawingName\"") },
        text = {
            if (isEmpty && !hasVisiblePictures) {
                Text("There's nothing to export yet. Draw something first!")
                return@AlertDialog
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.widthIn(min = 480.dp),
            ) {
                Label("Format")
                Choice(
                    options = listOf("Picture (PNG)" to ExportFormat.Png, "Vector (SVG)" to ExportFormat.Svg),
                    selected = format,
                    onSelect = { format = it },
                )
                Hint(
                    if (format == ExportFormat.Png) {
                        "A normal picture. Opens in any app."
                    } else {
                        "Stays sharp at any size, with your layers. For drawing apps like Inkscape."
                    },
                )

                if (format == ExportFormat.Png) {
                    Label("Size")
                    Choice(
                        options = listOf("Small (1×)" to 1f, "Medium (2×)" to 2f, "Large (4×)" to 4f),
                        selected = scale,
                        onSelect = { scale = it },
                    )
                    Hint(
                        ExportMath.describe(pngSize) +
                            if (pngSize.reduced) " (made smaller to fit; your drawing is very big)" else "",
                    )
                }

                Label("Background")
                Choice(
                    options = listOf("White" to true, "Transparent" to false),
                    selected = whiteBackground,
                    onSelect = { whiteBackground = it },
                )

                if (hasVisiblePictures) {
                    Label("Pictures")
                    Choice(
                        options = listOf("Leave out" to false, "Include" to true),
                        selected = includePictures,
                        onSelect = { includePictures = it },
                    )
                    Hint(
                        if (isEmpty) {
                            "Only a picture is on the canvas. Include it, or draw something first."
                        } else {
                            "Pictures you traced over are usually left out, so you get just your drawing."
                        },
                    )
                }

                if (hasHiddenLayers) Hint("Hidden layers are left out.")
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                TextButton(
                    enabled = !busy && !isEmpty,
                    onClick = { export { bytes -> Exporter.share(context, bytes, fileName, format) } },
                ) { Text("Share…") }
                Button(
                    enabled = !busy && !isEmpty,
                    onClick = { if (format == ExportFormat.Png) savePng.launch(fileName) else saveSvg.launch(fileName) },
                ) { Text("Save to tablet…") }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(options: List<Pair<String, T>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (label, value) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                label = { Text(label) },
            )
        }
    }
}
