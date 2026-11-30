package app.drawingapp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.Typeface
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.drawingapp.DrawingViewModel
import app.drawingapp.R
import app.drawingapp.canvas.TextFonts
import app.drawingapp.model.TextFont
import app.drawingapp.model.TextLayout
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import kotlin.math.roundToInt

/** The same font the canvas uses, for Compose text. */
fun fontFamily(font: TextFont, bold: Boolean = false): FontFamily = FontFamily(Typeface(TextFonts.typeface(font, bold)))

/**
 * The text being typed, shown right where it goes on the canvas, in its real font, size and
 * colour, so what you type looks just like the finished text. (The canvas leaves that piece of
 * text out meanwhile.) Must be placed in a full-screen Box.
 */
@Composable
fun TextEditorOverlay(vm: DrawingViewModel) {
    val editing = vm.textEditing ?: return
    val style = vm.editingStyle
    val vp = vm.viewport
    val metrics = TextLayout.measurer.metrics(style)
    val color = Color(vm.editingColor)
    val outline = MaterialTheme.colorScheme.primary
    val textStyle = with(LocalDensity.current) {
        ComposeTextStyle(
            color = color,
            fontFamily = fontFamily(style.font, style.bold),
            fontSize = (style.size * vp.scale).toSp(),
            lineHeight = (metrics.lineHeight * vp.scale).toSp(),
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.None),
            platformStyle = PlatformTextStyle(includeFontPadding = false),
        )
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var value by remember(editing) {
        mutableStateOf(TextFieldValue(editing.initialText, TextRange(editing.initialText.length)))
    }
    LaunchedEffect(editing) {
        focus.requestFocus()
        keyboard?.show()
    }

    BasicTextField(
        value = value,
        onValueChange = {
            value = it
            vm.editingText = it.text
        },
        textStyle = textStyle,
        cursorBrush = SolidColor(outline),
        modifier = Modifier
            .offset { IntOffset(vp.toScreenX(editing.x).roundToInt(), vp.toScreenY(editing.y).roundToInt()) }
            // Lines don't wrap on the canvas, so they don't wrap here either.
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            .widthIn(min = 4.dp)
            .focusRequester(focus)
            .semantics { contentDescription = "Text" }
            .drawBehind {
                // A dashed box around the text, a little outside it, so it's clear what's being typed.
                val pad = 6.dp.toPx()
                drawRoundRect(
                    color = outline,
                    topLeft = Offset(-pad, -pad),
                    size = Size(size.width + 2 * pad, size.height + 2 * pad),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(
                        width = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
                    ),
                )
            },
    )
}

/** Shown while typing text: what to do next. */
@Composable
fun TextEditBar(isNew: Boolean, onDelete: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 6.dp,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                Text(if (isNew) "Type your text" else "Edit your text", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Enter starts a new line. Tap elsewhere or Done to finish.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onDelete) { Text(if (isNew) "Cancel" else "Delete") }
            Button(onClick = onDone) { Text("Done") }
        }
    }
}

/** The current Text layer's font and boldness ("Aa" in that font). Changes all text on the layer. */
@Composable
fun FontButton(font: TextFont, bold: Boolean, note: String, onPickFont: (TextFont) -> Unit, onBold: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = "Font" }) {
            Text("Aa", fontFamily = fontFamily(font, bold), style = MaterialTheme.typography.titleLarge)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Font", style = MaterialTheme.typography.titleSmall)
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextFont.entries.forEach { f ->
                DropdownMenuItem(
                    text = { Text(f.label, fontFamily = fontFamily(f), style = MaterialTheme.typography.titleMedium) },
                    leadingIcon = {
                        if (f == font) {
                            Icon(painterResource(R.drawable.ic_check), contentDescription = "Selected")
                        } else {
                            Box(Modifier.size(24.dp))
                        }
                    },
                    onClick = { onPickFont(f) },
                )
            }
            Row(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Bold", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(24.dp))
                Switch(checked = bold, onCheckedChange = onBold)
            }
        }
    }
}

/** A sample of the text style, for the text size menu. */
@Composable
fun TextSizePreview(font: TextFont, bold: Boolean, sizeDp: Float, color: Int) {
    val shown = if (color == 0xFFFFFFFF.toInt()) Color(0xFFBDBDBD) else Color(color)
    Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
        Text(
            "Abc",
            color = shown,
            fontFamily = fontFamily(font, bold),
            fontSize = with(LocalDensity.current) { sizeDp.dp.toSp() },
            maxLines = 1,
        )
    }
}
