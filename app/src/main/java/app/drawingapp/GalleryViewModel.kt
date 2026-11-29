package app.drawingapp

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.drawingapp.storage.DrawingEntry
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
