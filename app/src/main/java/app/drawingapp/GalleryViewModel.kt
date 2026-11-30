package app.drawingapp

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import android.util.Log
import app.drawingapp.storage.Documents
import app.drawingapp.storage.DrawingEntry
import app.drawingapp.storage.SvgImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.drawingapp.storage.DrawingRepository
import kotlinx.coroutines.launch

/** The list of saved drawings shown on the home screen. */
class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = DrawingRepository.forApp(app)

    /** Null while the list is first loading. */
    var entries by mutableStateOf<List<DrawingEntry>?>(null)
        private set

    fun refresh() {
        viewModelScope.launch { entries = repo.list() }
    }

    /** True while an SVG file is being opened. */
    var importing by mutableStateOf(false)
        private set

    /**
     * Opens an SVG file as a new drawing and saves it, then calls [onOpened] with its id and a
     * note about anything that couldn't be brought across. [onError] if it can't be read.
     */
    fun importSvg(uri: Uri, onOpened: (id: String, note: String?) -> Unit, onError: () -> Unit) {
        val context = getApplication<Application>()
        viewModelScope.launch {
            importing = true
            try {
                val name = Documents.displayName(context, uri)
                val bytes = Documents.readBytes(context, uri)
                val opened = withContext(Dispatchers.Default) { SvgImporter.open(bytes, name) }
                val id = repo.newId()
                repo.save(id, opened.title, opened.drawing)
                entries = repo.list()
                onOpened(id, opened.note)
            } catch (e: Exception) {
                Log.e("Gallery", "Couldn't open SVG", e)
                onError()
            } finally {
                importing = false
            }
        }
    }

    fun rename(id: String, name: String) = updateThen { repo.rename(id, name) }
    fun duplicate(id: String) = updateThen { repo.duplicate(id) }
    fun delete(id: String) = updateThen { repo.delete(id) }

    private fun updateThen(action: suspend () -> Unit) {
        viewModelScope.launch {
            action()
            entries = repo.list()
        }
    }
}
