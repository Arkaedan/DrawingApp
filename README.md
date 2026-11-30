# DrawingApp

A simple drawing app for Android tablets with a stylus (built and tested on a
Samsung Galaxy Tab S9 FE with the S Pen). Draw on an endless canvas, use layers,
trace over pictures, and save your work as SVG or PNG.

## Using the app

**My drawings (home screen)**
- Tap **New drawing** to start. Drawings save automatically, so there's no Save button.
- Tap a drawing to open it. Use the **⋮** button (or a long press) to rename, duplicate or delete.

**Drawing**
- The **S Pen draws**. **Fingers move the canvas**: drag with one finger, pinch with two to zoom.
  A resting palm is ignored while the pen is near the screen.
- Toolbar, left to right:
  - **←** back to My drawings
  - **Pen**, **Eraser**, **Text** (T) and **Fill** (paint bucket). With the eraser selected, tap
    **Rub out ▾** to switch between rubbing out just what you touch and removing whole lines.
    The eraser removes a whole piece of text, or a whole fill, if it touches it.
  - Picking a tool also moves to the nearest layer of its kind (drawing, text or fill layer),
    and choosing a layer in **Layers** picks the matching tool.
  - **Colour**: the current layer's colour. Every line on a layer has the same colour, so
    picking one recolours the whole layer straight away. For a different colour, add a new
    layer in **Layers** first, then pick its colour. 12 colours, plus **More colours…** to make
    your own (it's remembered under "Your colours").
  - **Size**: the current layer's line thickness (changes every line on it), or the eraser
    size, with a preview.
  - **Undo** / **Redo**.
  - **Zoom %**: tap for "Show whole drawing" or "Zoom to 100%".
  - With **Text** selected: **Aa** picks the font (plain, serif, handwriting, monospace) and
    bold, and the size button sets the text size. Like colour, these change all the text on
    the current text layer.
- Hold the **S Pen side button** while drawing to erase.

**Text**: choose the T tool and tap with the pen where you want text, then type (Enter starts a
new line). Tap elsewhere or **Done** to finish. Tap text with the T tool to change the words;
drag it with the pen to move it. Text goes on a text layer; if you're on a drawing layer, a new
text layer is made for you (and drawing with the pen on a text layer makes a new drawing
layer).
- Line thickness is fixed on the drawing, so lines stay the same thickness however far you zoom.

**Fill**: choose the paint bucket and tap inside an area your lines close in. Lines on every
visible drawing layer count as edges, and small gaps in them are closed for you. The colour goes
on a fill layer, made for you under your current drawing layer if needed, so it sits neatly
beneath the lines. The area has to fit on screen: if it runs off the edge (or out through a big
gap), nothing is filled and a message says why. Each fill layer has one colour; for another
colour, add another fill layer.

**Layers** (top right): add (a drawing, text or fill layer), hide (eye), fade (opacity),
rename, move up/down and delete layers.
The button shows which layer you're drawing on; the dot next to each layer is its colour.
Drawings made before layer styles, where one layer mixed colours or thicknesses, are split into
one layer per style when opened (e.g. "Layer 2" and "Layer 2 (2)").

**SVG files from other apps**: on the home screen, **Open SVG file** makes a new drawing from
an SVG (from Inkscape, an icon set, etc.). Inside a drawing, **Add → SVG drawing…** adds one as
new layers above the current one, sized to fit the screen. Outlines become drawing layers,
filled areas fill layers and text text layers, one layer per colour/style, so you can recolour
and edit them like anything you drew. Inkscape layers keep their names. A message lists anything
simplified (gradients become one colour, dashed lines become solid) or left out (pictures,
clipping and effects, arrowheads).

**Add → Picture to trace over…** (top right): pick a photo to trace over. It goes on its own layer at the
bottom, faded to 50%. Drag it into place, pinch to resize, then tap **Done**. Use
"Move or resize picture" in its layer menu to adjust it later. A picture can't be erased or
changed by accident: drawing while a picture layer is chosen puts your line on a new layer just
above it.

**Export** (top right): choose **Picture (PNG)** or **Vector (SVG)**, size and background, then
**Share…** to another app or **Save to tablet…**. Exports contain what you see: hidden layers
and tracing pictures are left out (pictures can be included if you want).

## Files

Drawings are stored as standard SVG files with Inkscape-style layers, so an exported SVG opens
with its layers in Inkscape and displays correctly in any web browser.

## Building and installing (Windows)

Needs the Android SDK and a Java 17 or 21 JDK (Eclipse Temurin). With the tablet connected by
USB and USB debugging allowed:

```powershell
.\scripts\run-on-tablet.ps1
```

This builds the app, installs it and opens it on the tablet. Unit tests:

```powershell
.\gradlew.bat testDebugUnitTest
```

## How the code is organised

| Folder (`app/src/main/java/app/drawingapp/`) | What's in it |
|---|---|
| `model/` | The drawing itself: lines, layers, pictures, eraser, undo history (plain Kotlin, unit-tested) |
| `canvas/` | The drawing surface: pen and finger input, rendering, zoom/pan, motion prediction, caching for big drawings |
| `storage/` | SVG reading/writing and the saved-drawings folder |
| `export/` | PNG/SVG export and sharing |
| `ui/` | Screens and dialogs (Jetpack Compose) |

See [PLAN.md](PLAN.md) for the original plan and the decisions made along the way.
