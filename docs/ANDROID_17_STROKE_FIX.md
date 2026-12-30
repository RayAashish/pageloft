# Android 17+ Handwritten Stroke Rendering Fix (`v4.3.0`)

## Symptom
After updating tablets to **Android 17**, handwritten ink strokes (both newly written and previously saved) rendered with jagged, filled wedge artifacts across tight curves and loops (`a`, `d`, `e`, `o`, `p`, `0`, `2`, `6`, rounded boxes, and cursive loops).

## Root Cause
Saved stroke data in `StrokeStorage` was completely intact. The corruption occurred strictly at draw time inside `androidx.ink:ink-rendering`'s `CanvasStrokeRenderer`, which renders strokes as filled triangle meshes (`Paint.Style.FILL`). On Android 17's HWUI/Skia pipeline, floating-point precision, tessellation, and winding inversions across tight curves corrupt those filled triangles. Even `forcePathRendering = true` depends on `androidx.ink`'s outline tessellation.

## Permanent Fix (`VectorStrokeRenderer.kt`)
All 4 Android `CanvasStrokeRenderer` call sites were replaced with a shared pure `Paint.Style.STROKE` quadratic-midpoint Bézier `android.graphics.Path` renderer:
* **Pen / Marker:** `Paint.Style.STROKE`, `Paint.Cap.ROUND`, `Paint.Join.ROUND`
* **Highlighter:** `Paint.Style.STROKE`, `Paint.Cap.BUTT`, `Paint.Join.ROUND` inside `saveLayer(..., highlighterLayerPaint)` preserving `BlendMode.MULTIPLY` (`alpha = 255`) in Light & Reading (Sepia) themes and `BlendMode.SCREEN` (`alpha = 185`) in Dark theme
* **Single-Point Taps / Dots:** `canvas.drawCircle(x, y, widthPx * 0.5f, dotPaint)`
* **Zero Migration Required:** Existing saved `.ink` / stroke inputs render cleanly as-is across Android 8 through Android 17+.

### Updated Call Sites
1. `android/app/src/main/java/com/readmaster/app/engine/canvas/DryInkCanvasView.kt` — `IdentityHashMap<Stroke, Path>` caching with eviction on erase/replace/clear, pure integer `resolveDisplayColor` (replacing `darkStrokeRemapCache` JNI `Stroke` copies), pre-allocated `Paint` objects across both `drawPageStrokes` and `drawPageCurl`, and no redundant `LAYER_TYPE_HARDWARE`.
2. `android/app/src/main/java/com/readmaster/app/data/sync/InkflowSyncEngine.kt` — transforms stroke paths cleanly with `pdfStrokeMatrix` + `pdfScale`, renders highlighters with `BlendMode.MULTIPLY`, neon glow via multi-pass `Paint.Style.STROKE`, and bumps `CURRENT_RENDER_VERSION = 3` so cached InkFlow PDFs rebuild automatically.
3. `android/app/src/main/java/com/readmaster/app/data/storage/PdfExportEngine.kt` — uses `VectorStrokeRenderer.drawStrokeUncached` while preserving the `BlendMode.MULTIPLY` highlighter layer.
4. `android/app/src/main/java/com/readmaster/app/ui/dialogs/ExportPdfDialog.kt` — removed `CanvasStrokeRenderer` creation and parameter.

### Latency & Regression Guardrails
* `InkCanvasView.kt`: Keeps `inProgressStrokesView.maskPath = null`, `eagerInit()`, and `handoffDebounceTimeMs = 280L` (≤ `350L`).
* `RenderingAndPerformanceGuardTest.kt`: Automatically fails if `CanvasStrokeRenderer`, redundant `LAYER_TYPE_HARDWARE`, `darkStrokeRemapCache` / JNI `Stroke` copies, per-frame `Paint()` allocations in draw loops, or `handoffDebounceTimeMs > 350L` are ever re-introduced.
