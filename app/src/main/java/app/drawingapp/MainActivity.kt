package app.drawingapp

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.drawingapp.canvas.TextFonts
import app.drawingapp.model.TextLayout
import app.drawingapp.ui.DrawingScreen
import app.drawingapp.ui.GalleryScreen

class MainActivity : ComponentActivity() {
    private val drawingViewModel: DrawingViewModel by viewModels()
    private val galleryViewModel: GalleryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Text is measured with the real fonts (before anything opens a drawing).
        TextLayout.measurer = TextFonts.Measurer
        super.onCreate(savedInstanceState)
        // The app's backgrounds are light, so always use dark status/navigation bar icons,
        // even when the tablet is in dark mode.
        val lightBars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = lightBars, navigationBarStyle = lightBars)
        setContent {
            MaterialTheme {
                // Which drawing is open (null = the gallery). Survives rotation and the app
                // being closed in the background.
                var openId by rememberSaveable { mutableStateOf<String?>(null) }
                val id = openId
                if (id == null) {
                    GalleryScreen(
                        vm = galleryViewModel,
                        onOpen = { openId = it },
                        onNew = { drawingViewModel.createNew { newId -> openId = newId } },
                        onImported = { newId, note ->
                            drawingViewModel.noticeOnOpen = note
                            openId = newId
                        },
                    )
                } else {
                    DrawingScreen(
                        vm = drawingViewModel,
                        drawingId = id,
                        onClose = { drawingViewModel.close { openId = null } },
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Switching apps or turning the screen off: save right away rather than waiting.
        drawingViewModel.saveNow()
    }
}
