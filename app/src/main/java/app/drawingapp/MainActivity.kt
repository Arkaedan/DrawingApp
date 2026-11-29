package app.drawingapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * Phase 0 "hello world": confirms the app installs and runs, and that the
 * S Pen is reported as a stylus (that's what lets fingers pan instead of draw later).
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    HelloScreen()
                }
            }
        }
    }
}

@Composable
private fun HelloScreen() {
    val lastInput = remember { mutableStateOf("Touch the box below with the S Pen, then with a finger.") }
    val dots = remember { mutableStateListOf<Pair<Offset, Boolean>>() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("DrawingApp is installed and running!", style = MaterialTheme.typography.headlineMedium)
        Text(lastInput.value, style = MaterialTheme.typography.titleMedium)

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color.White)
                .border(2.dp, Color.LightGray)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            for (change in event.changes) {
                                if (!change.pressed) continue
                                val isPen = change.type == PointerType.Stylus
                                lastInput.value = when (change.type) {
                                    PointerType.Stylus -> "S Pen detected ✓  (blue dots)"
                                    PointerType.Eraser -> "Pen eraser end detected ✓"
                                    PointerType.Touch -> "Finger detected (orange dots)"
                                    PointerType.Mouse -> "Mouse detected"
                                    else -> "Unknown input"
                                }
                                dots.add(change.position to isPen)
                                if (dots.size > 2000) dots.removeAt(0)
                                change.consume()
                            }
                        }
                    }
                },
        ) {
            for ((pos, isPen) in dots) {
                drawCircle(
                    color = if (isPen) Color(0xFF1E66F5) else Color(0xFFFE640B),
                    radius = if (isPen) 3.dp.toPx() else 8.dp.toPx(),
                    center = pos,
                )
            }
        }
    }
}
