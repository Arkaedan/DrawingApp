# DrawingApp — Project Plan

A simple stylus drawing app for the Samsung Galaxy Tab S9 FE (SM-X510, Android 16, S Pen), with layers,
image tracing, SVG save and PNG export. Simple, intuitive UI comes before advanced features.

## Decisions so far

| Topic | Decision |
|---|---|
| Platform | Native Android app |
| Line width | Same width for the whole line (no pressure) — chosen size only |
| Brush size vs zoom | Brush size is fixed on the drawing (size at 100% zoom), so line thickness stays consistent however you zoom while working |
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

- A drawing = a list of **layers**. A layer holds **strokes** (or one **image**, for tracing).
- A stroke = list of points + colour + width. It's drawn as a smoothed curve through the points.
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

Pressure-sensitive lines, shapes/straight-line tool, fill bucket, selection/move tool,
opening arbitrary SVGs from other apps.
