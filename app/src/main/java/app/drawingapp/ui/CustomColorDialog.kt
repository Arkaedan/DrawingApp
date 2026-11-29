package app.drawingapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Make any colour with three simple sliders: which colour (hue), how strong it is
 * (saturation) and how bright it is. A big preview shows the result.
 */
@Composable
fun CustomColorDialog(initialColor: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val start = remember {
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(initialColor, it) }
        // Starting from black, white or grey, the colour slider would seem to do nothing,
        // so start from a bright blue instead.
        if (hsv[2] < 0.25f || hsv[1] < 0.1f) floatArrayOf(210f, 0.8f, 0.85f) else hsv
    }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var saturation by remember { mutableFloatStateOf(start[1]) }
    var brightness by remember { mutableFloatStateOf(start[2]) }

    fun hsv(h: Float = hue, s: Float = saturation, v: Float = brightness) =
        Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))

    val current = hsv()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Make a colour") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.width(420.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(
                        Modifier
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(current)
                            .border(1.dp, Color(0x40000000), CircleShape),
                    )
                    Text(
                        "Drag the sliders until the circle shows the colour you want.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                GradientSlider(
                    label = "Colour",
                    value = hue / 360f,
                    onChange = { hue = it * 360f },
                    colors = (0..6).map { hsv(h = it * 60f, s = 1f, v = 1f) },
                )
                GradientSlider(
                    label = "Strength",
                    value = saturation,
                    onChange = { saturation = it },
                    colors = listOf(hsv(s = 0f), hsv(s = 1f)),
                )
                GradientSlider(
                    label = "Brightness",
                    value = brightness,
                    onChange = { brightness = it },
                    colors = listOf(Color.Black, hsv(v = 1f)),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onPick(android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness))) }) {
                Text("Use this colour")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** A slider whose track shows the colours you'll get along it. */
@Composable
private fun GradientSlider(label: String, value: Float, onChange: (Float) -> Unit, colors: List<Color>) {
    Column {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .height(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.horizontalGradient(colors))
                    .border(1.dp, Color(0x30000000), RoundedCornerShape(8.dp)),
            )
            Slider(
                value = value,
                onValueChange = onChange,
                colors = SliderDefaults.colors(
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent,
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent,
                ),
            )
        }
    }
}
