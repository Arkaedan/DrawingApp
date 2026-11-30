# DrawingApp — Project Plan

A simple stylus drawing app for the Samsung Galaxy Tab S9 FE (SM-X510, Android 16, S Pen), with layers,
image tracing, SVG save and PNG export. Simple, intuitive UI comes before advanced features.

## Decisions so far

| Topic | Decision |
|---|---|
| Platform | Native Android app |
| Line width | Same width for the whole line (no pressure) — chosen size only |
| Brush size vs zoom | Brush size is fixed on the drawing (size at 100% zoom), so line thickness stays consistent however you zoom while working |
| Layer styles | Colour and thickness (or font, size, weight) belong to the layer. One colour per layer; a different colour goes on a new layer |
| Eraser | Two modes with a toggle: **rub out** (removes only what you touch) and **whole line** |
| Canvas | Infinite canvas, pan and zoom with fingers |
| Install during development | USB cable from this PC (`adb install`) |

## Technology

- **Kotlin** — Google's main language for Android.
- **Jetpack Compose** for the buttons, panels and menus — Google's current UI toolkit.
- **A custom drawing surface** (Android `Canvas`) for the drawing itself.
  - Pen input reads the S Pen's raw points, including the in-between points Android batches
    up, so lines stay smooth.
  - Later step: Android's low-latency drawing library (`androidx.graphics`) so the line
    keeps right up with the pen tip.
- **Stylus draws, fingers navigate**: only the S Pen draws. One finger pans, two fingers
  pinch to zoom. A resting palm does nothing.
- **SVG is the save format.** Each layer is an SVG group marked as a layer the way
  Inkscape does it, so files also open with their layers in Inkscape and look right in
  any browser. The app stores its exact pen points alongside, so reopening a file is lossless.
- **No special permissions needed.** Drawings live in the app's own storage. Export and
  import go through Android's standard "save to…" / "pick a file" screens and share sheet.
- Minimum Android version 10 (API 29); built against the SDK already installed (API 36).

## What the app will look like

- **Home screen:** a grid of your drawings with thumbnails, a big **+ New drawing** button.
  Tap one to open it. Long-press to rename, duplicate or delete.
- **Drawing screen:** the canvas fills the screen with one slim toolbar:
  - **Pen** · **Eraser** (tap again to switch rub-out / whole-line; the icon shows which)
  - **Colour** (a row of ~12 swatches + "more colours") · **Size** (slider with a live preview dot)
  - **Undo** · **Redo**
  - **Layers** (opens a side panel) · **Import image** · **Export** (SVG or PNG)
- **Layers panel:** list of layers with thumbnail, eye icon (show/hide), opacity slider,
  drag to reorder, tap to make active, + to add, swipe or menu to delete/rename.
- **Autosave:** no Save button to forget. Changes save automatically in the background.

## How it works inside (short version)

- A drawing = a list of **layers**. A layer has a kind (Lines, Text, Shapes, Picture) and a style,
  and holds **strokes**, **text**, **shapes** or one **image** (for tracing).
- A stroke = list of points, drawn with its layer's colour and width. It's drawn as a smoothed curve through the points.
- **Infinite canvas:** strokes live in "world" coordinates. Panning/zooming only changes the view.
- **Whole-line eraser:** any stroke the eraser touches is removed.
- **Rub-out eraser:** strokes are cut where the eraser passes, leaving the remaining pieces
  as separate strokes. Because lines have a uniform width, the cut pieces still look
  exactly like the original. The result stays clean vector SVG.
- **Undo/redo:** every action (draw, erase, layer change, import) is a reversible step.
- **Export:**
  - *SVG:* the page is cropped to the bounding box of what you drew, plus a small margin.
  - *PNG:* same crop, with a choice of 1×/2×/4× resolution and white or transparent background.
  - A tracing image layer can be included or left out of the export (left out by default).

## Build phases

Each phase ends with something you can try on the tablet.

0. ✅ **Setup.** Project created (AGP 9.4.1, Gradle 9.8.0, Kotlin 2.4.20, compileSdk 37).
   Build and install with `.\scripts\run-on-tablet.ps1`.
1. ✅ **Draw.** S Pen drawing with smooth lines, colour and size pickers, finger pan/zoom on the
   infinite canvas, undo/redo.
2. ✅ **Erase.** Both eraser modes and the toggle.
3. ✅ **Layers.** Add, delete, rename, reorder, hide/show, opacity, choose the active layer.
4. ✅ **Save & open.** SVG file format, autosave, home-screen gallery with thumbnails.
5. ✅ **Export.** SVG and PNG export through the system save screen / share sheet.
6. ✅ **Trace.** Import a photo or image onto its own layer, then move, scale and fade it.
   Lock it so you can't draw on or move it by accident.
7. ✅ **Polish (first pass).**
   - Motion prediction: the live line is drawn slightly ahead of the pen tip.
   - S Pen side button held = temporary eraser (done in phase 2).
   - Big drawings (over 20,000 pen points) are drawn from cached pictures; adding/erasing only
     redraws the area that changed. On a 2,000-line test: drawing and panning went from
     ~125 ms to ~8 ms per frame; erasing from ~125 ms to ~42 ms.
   - "More colours…" colour maker; your colours and tool settings are remembered.
   - Still to do from your own testing: anything that feels awkward with the real pen.

8. ✅ **Layer types & layer styles.** Style belongs to the layer, not to each line.
   *Done for Lines and Picture layers; Text layers came in phase 9, Shapes come with phase 10.*
   - Four kinds of layer: **Lines**, **Text**, **Shapes** (fills) and **Picture** (as now).
   - Each layer has **one colour**. Lines layers also have one line thickness; Text layers one
     font, size and weight (regular/bold).
   - Tapping a colour swatch, or making one in "More colours…", **recolours the current layer
     straight away**. Moving the size slider re-thickens every line on it. This is how you
     change the colour or thickness of lines you've already drawn.
   - For a different colour, add a new layer first (Layers → Add layer), then pick its colour.
     (A "New layer in this colour" option in the colour menu was tried and dropped as unneeded.)
   - Layers panel: + asks which kind (Lines / Text / Shapes); each row shows a kind icon and a
     colour dot.
   - Each tool works on its own kind of layer. Using a tool on the wrong kind makes the right
     kind for you, with a short message ("Made Text layer 1"):
     Pen → new Lines layer just above · Text → new Text layer just above ·
     Fill → new Shapes layer just *below* the current Lines layer, so colour sits under lines.
     New layers start with the last style used for that kind.
   - Erasers work on the current layer, as now (Lines and Shapes layers).
   - **Splitting:** opening a drawing where one layer has several colours or thicknesses (older
     drawings, and later SVGs from other apps) splits it into one layer per style, keeping the
     original name with a number added. Where lines of different colours cross, which one is on
     top can change.
   - Saved in the SVG with the style on the layer group, so it's tidy in Inkscape too.
   - Changing a layer's style is one undo step (a slider drag counts as one).
9. ✅ **Text.** A new **Text** tool, working on Text layers.
   *Done. Layers → Add layer now asks "Drawing layer" or "Text layer". Choosing a text layer
   switches to the Text tool, choosing a drawing layer switches back to the pen. Fonts are the
   ones built into Android: Roboto, Noto Serif, Coming Soon (handwriting), Droid Sans Mono.*
   - Tap where you want it, type with the on-screen keyboard (Enter for a new line), tap Done.
     The text is typed right on the canvas in its real font and size; the view scrolls so the
     keyboard doesn't cover it.
   - Layer style: four fonts — plain (sans-serif), serif, handwriting-style and monospace —
     plus size, regular/bold and colour. Every piece of text on the layer uses it.
   - Tap existing text with the Text tool to edit the words; drag it with the pen to move it.
   - Erasers remove a whole piece of text if they touch it (letters can't be cut in half).
   - Saved in the SVG as real `<text>`, so it stays editable. PNG export looks exactly like the
     app. Other programs opening the SVG may show a similar-looking font if they don't have the
     same one (handwriting style varies most).
10. ✅ **Fill.** A new **Fill** tool (paint bucket), working on Shapes layers (called "Fill" layers
    in the app).
    *Done. Gaps up to about 10 dp on screen are closed (zoom out to close bigger ones). A fill
    takes about 0.2 s on the tablet. Fill outlines are straight-sided at about 1 pixel's
    accuracy at the zoom you filled at; the edges sit under the lines, so they look clean.
    Picking a tool now also moves to the nearest layer of its kind (pen → drawing layer,
    T → text layer, Fill → fill layer), and choosing a layer picks the matching tool.*
    - Tap inside a closed-in area with the pen and it fills with the Shapes layer's colour.
    - Lines on **all visible Lines layers** count as edges. So line art stays on its layer and
      colour goes on Shapes layers underneath. Text and traced pictures are ignored.
    - Small gaps in your lines are closed automatically so the colour doesn't leak out.
    - If the area isn't closed in within what's on screen, nothing happens and a short message
      explains (zoom out or close the gap).
    - The result is saved as a smooth vector shape, so it stays crisp when zoomed and in SVG.
      Shapes slightly overlap the middle of the edge lines, so there's no white halo.
    - Erasers on a Shapes layer remove whole shapes they touch.
11. ✅ **Open SVGs from other apps.** Import an SVG file as a new drawing (from the home screen) or
    into the current one.
    *Done. Home screen: **Open SVG file**. In a drawing: **Add → SVG drawing…** (the old "Add
    picture" button is now **Add**, with "Picture to trace over…" too). Our own SVG files open
    exactly. Icon-sized files (under 200 units) are enlarged to 1000 units so pen sizes feel
    normal; files added to a drawing are scaled to fill most of the screen. A little better than
    planned: gradients come in as their average colour and dashed lines as solid lines (both
    mentioned in the note), simple `<style>` sheets and `<use>` work, and text keeps its font
    style, size and position. Fills use the even-odd rule, so the rare file that relies on
    "nonzero" overlaps may show a hole where it shouldn't.*
    - Supports the common parts of SVG: paths, lines, polylines, polygons, rectangles, circles
      and ellipses with solid colours, plus groups, transforms and Inkscape layers. Curves are
      turned into closely spaced points. Outlines become Lines layers, filled areas Shapes
      layers, text Text layers — split into one layer per style (the phase 8 splitting).
    - Not supported (left out, with a note saying how many items were skipped): patterns,
      masks/clipping, filters, embedded pictures, arrowheads, varied line ends.
      Shapes with both a fill and an outline become one of each.
    - Tested (unit tests) with an Inkscape-style layered file, a Material-style icon, and a file
      with a stylesheet, gradient, dashes, picture and rotated text.

Inside the app, phase 8 changes a layer from "a list of lines" to "a kind, a style and a list of
things" (lines, text or shapes), so everything — undo, erasing, saving, export, thumbnails,
the fast drawing cache — handles all of them.

### Ideas for later

- Front-buffered rendering (Android's lowest-latency drawing mode) if the pen still lags.
- Redraw big drawings in the background after panning (there's a ~0.2 s pause on huge ones).
- Faster erasing on very dense drawings.

## Testing

- Automated tests for the tricky logic: eraser cutting, hit-testing, SVG save → open round-trip,
  export bounding boxes.
- Hands-on testing on your Tab S9 at the end of every phase, since how it *feels* with the
  pen is what matters most.

## Known risks

- **Pen lag:** a normal Android canvas can trail the pen tip slightly. Phase 7's low-latency
  rendering addresses this. If it's bad earlier, we move that work forward.
- **Very large drawings** on an infinite canvas can slow down. Handled with on-screen-only
  drawing and caching in phase 7.
- **Big imported photos** use a lot of memory. They'll be scaled down sensibly on import.

## Possible later additions (not planned now)

Pressure-sensitive lines, shapes/straight-line tool, a Select tool (move lines between layers).
