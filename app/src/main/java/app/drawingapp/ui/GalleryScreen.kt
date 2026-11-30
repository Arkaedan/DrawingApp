package app.drawingapp.ui

import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.drawingapp.GalleryViewModel
import app.drawingapp.R
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.platform.LocalContext
import app.drawingapp.storage.Documents
import app.drawingapp.storage.DrawingEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The home screen: all your drawings, newest first, plus a big "New drawing" card. */
@Composable
fun GalleryScreen(
    vm: GalleryViewModel,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onImported: (id: String, note: String?) -> Unit,
) {
    LaunchedEffect(Unit) { vm.refresh() }
    val context = LocalContext.current
    val svgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.importSvg(uri, onOpened = onImported, onError = {
                Toast.makeText(context, "Sorry, that file couldn't be read as an SVG drawing.", Toast.LENGTH_LONG).show()
            })
        }
    }
    var renaming by remember { mutableStateOf<DrawingEntry?>(null) }
    var deleting by remember { mutableStateOf<DrawingEntry?>(null) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 32.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 24.dp, bottom = 20.dp),
            ) {
                Text(
                    "My drawings",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f),
                )
                // Opens an SVG drawing made in another app (Inkscape, an icon set...) as a new drawing.
                FilledTonalButton(enabled = !vm.importing, onClick = { svgPicker.launch(Documents.SVG_TYPES) }) {
                    if (vm.importing) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("Open SVG file")
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 240.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                item { NewDrawingCard(onClick = onNew) }
                items(vm.entries.orEmpty(), key = { it.id }) { entry ->
                    DrawingCard(
                        entry = entry,
                        onOpen = { onOpen(entry.id) },
                        onRename = { renaming = entry },
                        onDuplicate = { vm.duplicate(entry.id) },
                        onDelete = { deleting = entry },
                    )
                }
                if (vm.entries?.isEmpty() == true) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "Your drawings will appear here. Tap \"New drawing\" to start.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    renaming?.let { entry ->
        NameDialog(
            title = "Rename drawing",
            initialName = entry.name,
            onDismiss = { renaming = null },
            onConfirm = {
                vm.rename(entry.id, it)
                renaming = null
            },
        )
    }
    deleting?.let { entry ->
        ConfirmDialog(
            title = "Delete \"${entry.name}\"?",
            message = "The drawing will be deleted permanently. This can't be undone.",
            confirmLabel = "Delete",
            onDismiss = { deleting = null },
            onConfirm = {
                vm.delete(entry.id)
                deleting = null
            },
        )
    }
}

@Composable
private fun NewDrawingCard(onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, shape = RoundedCornerShape(16.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.5f),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_add),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp),
            )
        }
        CardFooter {
            Text("New drawing", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawingCard(
    entry: DrawingEntry,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val thumbnail by produceState<ImageBitmap?>(null, entry.thumbnail.path, entry.modified) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(entry.thumbnail.path)?.asImageBitmap()
        }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true }),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.5f)
                .background(Color.White),
        ) {
            thumbnail?.let {
                Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
        CardFooter {
            Column(Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    editedLabel(entry.modified),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(painterResource(R.drawable.ic_more_vert), contentDescription = "Options for ${entry.name}")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Open") }, onClick = { menuOpen = false; onOpen() })
                    DropdownMenuItem(text = { Text("Rename…") }, onClick = { menuOpen = false; onRename() })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menuOpen = false; onDuplicate() })
                    DropdownMenuItem(
                        text = { Text("Delete…", color = MaterialTheme.colorScheme.error) },
                        onClick = { menuOpen = false; onDelete() },
                    )
                }
            }
        }
    }
}

/** "Edited just now", "Edited 5 minutes ago", "Edited yesterday", … */
private fun editedLabel(modified: Long): String {
    val now = System.currentTimeMillis()
    if (now - modified < DateUtils.MINUTE_IN_MILLIS) return "Edited just now"
    val relative = DateUtils.getRelativeTimeSpanString(modified, now, DateUtils.MINUTE_IN_MILLIS)
    return "Edited " + relative.toString().replaceFirstChar { it.lowercase() }
}

@Composable
private fun CardFooter(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
