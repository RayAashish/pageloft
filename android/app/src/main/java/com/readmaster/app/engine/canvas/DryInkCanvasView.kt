package com.readmaster.app.engine.canvas

import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import com.readmaster.app.engine.eraser.EraserMode
import com.readmaster.app.engine.eraser.PrecisionEraser
import com.readmaster.app.engine.eraser.SpatialStrokeIndex
import com.readmaster.app.engine.lasso.LassoMode
import com.readmaster.app.engine.lasso.LassoTool
import com.readmaster.app.engine.pdf.PdfPageEngine
import com.readmaster.app.engine.pdf.TextSelectionSpan
import com.readmaster.app.ui.theme.AppThemeMode
import java.util.IdentityHashMap

data class EraseModification(
    val removedStrokes: List<Stroke> = emptyList(),
    val addedStrokes: List<Stroke> = emptyList(),
    val replacements: List<StrokeReplacement> = emptyList()
)

data class StrokeReplacement(
    val oldStroke: Stroke,
    val newStrokes: List<Stroke>
)

enum class ReadingMode {
    BOOK_FLIP,           // Classic single-page book reading with swipe / tap page turn
    CONTINUOUS_SCROLL    // Smooth vertical scroll through entire book
}

enum class CurlDirection {
    NONE,
    FORWARD,
    BACKWARD
}

class DryInkCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // Per-page isolated stroke storage: Key = PDF Page Index -> Strokes in page-local coordinates [0..pw, 0..ph]
    val pageStrokesMap = HashMap<Int, MutableList<Stroke>>()
    private val pageSpatialIndexMap = HashMap<Int, SpatialStrokeIndex>()

    // Compatibility getter: returns strokes of the active book page
    val strokes: List<Stroke>
        get() = getPageStrokes(currentPdfPageIndex)

    private val queryCandidates = ArrayList<Stroke>(32)
    private val vectorPenPaint = VectorStrokeRenderer.createPenPaint()
    private val vectorHighlighterPaint = VectorStrokeRenderer.createHighlighterPaint()
    private val vectorDotPaint = VectorStrokeRenderer.createDotPaint()
    private val vectorStrokePaths = IdentityHashMap<Stroke, Path>()
    private val vectorStrokeIsDot = IdentityHashMap<Stroke, Boolean>()
    private val vectorStrokeDotCenter = IdentityHashMap<Stroke, FloatArray>()
    private val scratchStrokeInput = StrokeInput()
    val transform = CanvasTransform()

    var readingMode: ReadingMode = ReadingMode.BOOK_FLIP
        set(value) {
            field = value
            invalidate()
        }

    val pageOffsetsY = mutableListOf<Float>()
    var totalDocumentHeight: Float = 0f
        private set

    var lassoTool: LassoTool? = null
    var pageEngine: PdfPageEngine? = null
        set(value) {
            field = value
            updatePageLayout()
        }

    var currentPdfPageIndex: Int = 0
        set(value) {
            field = value
            selectedTextSpan = null
            invalidate()
        }

    // Active word / line / sentence text selection span with merged per-line highlights & drag handles
    var selectedTextSpan: TextSelectionSpan? = null
        set(value) {
            field = value
            invalidate()
        }

    private val wordHighlightFillPaint = Paint().apply {
        color = Color.parseColor("#443B82F6") // Translucent crisp selection blue
        style = Paint.Style.FILL
    }
    private val wordHighlightStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2563EB")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val selectionHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2563EB")
        style = Paint.Style.FILL
    }
    private val selectionHandleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
    }

    private val curlFoldShadowPaint = Paint()
    private val curlEdgeShadowPaint = Paint()
    private val curlFlapShadowPaint = Paint()
    private val curlHighlightPaint = Paint()

    // Render directly into parent hardware DisplayList so zoomed vector ink & PDF bitmaps stay crystal sharp

    private val deskBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EBECEF") // Soft reading desk background
        style = Paint.Style.FILL
    }

    private val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val pageShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#25000000") // Realistic page shadow
        style = Paint.Style.FILL
    }

    // Dedicated Highlighter Layer Paint: Multiplies translucent ink with paper so printed text is NEVER occluded
    private val highlighterLayerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blendMode = BlendMode.MULTIPLY
        } else {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        }
    }
    private val highlighterBounds = RectF()

    // Realistic Page-Curl state & cached path buffers
    var curlDirection: CurlDirection = CurlDirection.NONE
    var curlProgress: Float = 0f
    var curlTouchY: Float = 0f

    private val flapBackPaperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FDFBF7") // Creamy warm back of page
        style = Paint.Style.FILL
    }

    var themeMode: AppThemeMode = AppThemeMode.LIGHT
        set(value) {
            if (field == value) return
            field = value
            pageEngine?.themeMode = value
            when (value) {
                AppThemeMode.LIGHT -> {
                    deskBackgroundPaint.color = Color.parseColor("#EBECEF")
                    paperPaint.color = Color.WHITE
                    flapBackPaperPaint.color = Color.parseColor("#FDFBF7")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        highlighterLayerPaint.blendMode = BlendMode.MULTIPLY
                    } else {
                        highlighterLayerPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                    }
                    highlighterLayerPaint.alpha = 255
                }
                AppThemeMode.DARK -> {
                    deskBackgroundPaint.color = Color.parseColor("#080C14")
                    paperPaint.color = Color.parseColor("#131722")
                    flapBackPaperPaint.color = Color.parseColor("#1E2638")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        highlighterLayerPaint.blendMode = BlendMode.SCREEN
                    } else {
                        highlighterLayerPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                    }
                    highlighterLayerPaint.alpha = 185
                }
                AppThemeMode.READING -> {
                    deskBackgroundPaint.color = Color.parseColor("#E3D7C1")
                    paperPaint.color = Color.parseColor("#FAF0DC")
                    flapBackPaperPaint.color = Color.parseColor("#F5E7CC")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        highlighterLayerPaint.blendMode = BlendMode.MULTIPLY
                    } else {
                        highlighterLayerPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                    }
                    highlighterLayerPaint.alpha = 255
                }
            }
            invalidate()
        }

    private fun resolveDisplayColor(stroke: Stroke): Int {
        return VectorStrokeRenderer.resolveThemeStrokeColor(
            colorArgb = stroke.brush.colorIntArgb,
            isDarkMode = themeMode == AppThemeMode.DARK
        )
    }

    private fun ensureVectorPath(stroke: Stroke): Path {
        vectorStrokePaths[stroke]?.let { return it }
        val path = Path()
        val dotCenter = FloatArray(2)
        val isDot = VectorStrokeRenderer.buildStrokePath(
            stroke = stroke,
            outPath = path,
            outDotCenter = dotCenter,
            scratchInput = scratchStrokeInput
        )
        vectorStrokePaths[stroke] = path
        vectorStrokeIsDot[stroke] = isDot
        if (isDot) {
            vectorStrokeDotCenter[stroke] = dotCenter
        }
        return path
    }

    private fun evictStrokeCache(stroke: Stroke) {
        vectorStrokePaths.remove(stroke)
        vectorStrokeIsDot.remove(stroke)
        vectorStrokeDotCenter.remove(stroke)
    }

    private fun clearAllStrokeCaches() {
        vectorStrokePaths.clear()
        vectorStrokeIsDot.clear()
        vectorStrokeDotCenter.clear()
    }

    private val curlFrontPath = Path()
    private val curlRevealedPath = Path()
    private val curlFlapPath = Path()
    private val curlShadowPath = Path()

    fun updatePageCurl(direction: CurlDirection, progress: Float, touchY: Float) {
        curlDirection = direction
        curlProgress = progress.coerceIn(0f, 1f)
        curlTouchY = touchY
        invalidate()
    }

    fun resetPageCurl() {
        curlDirection = CurlDirection.NONE
        curlProgress = 0f
        invalidate()
    }

    fun updatePageLayout() {
        pageOffsetsY.clear()
        val engine = pageEngine ?: return
        var currentY = 0f
        val gap = 36f
        for (i in 0 until engine.pageCount) {
            pageOffsetsY.add(currentY)
            val size = engine.getPageSize(i)
            val h = size?.second?.toFloat() ?: 792f
            currentY += h + gap
        }
        totalDocumentHeight = currentY
    }

    fun findCenterPageIndex(): Int {
        if (pageOffsetsY.isEmpty()) updatePageLayout()
        if (pageOffsetsY.isEmpty() || readingMode == ReadingMode.BOOK_FLIP) return currentPdfPageIndex
        val centerWorldY = (-transform.translationY + height / 2f) / transform.scale
        for (i in pageOffsetsY.indices.reversed()) {
            if (centerWorldY >= pageOffsetsY[i]) {
                return i
            }
        }
        return 0
    }

    fun findPageIndexAtWorldY(worldY: Float): Int {
        if (pageOffsetsY.isEmpty()) updatePageLayout()
        for (i in pageOffsetsY.indices.reversed()) {
            if (worldY >= pageOffsetsY[i]) {
                return i
            }
        }
        return 0
    }

    fun getPageTopOffset(pageIndex: Int): Float {
        if (pageOffsetsY.isEmpty()) updatePageLayout()
        return pageOffsetsY.getOrElse(pageIndex) { 0f }
    }

    fun isHighlighterStroke(stroke: Stroke): Boolean {
        return VectorStrokeRenderer.isHighlighterStroke(stroke)
    }

    fun getPageStrokes(pageIndex: Int): MutableList<Stroke> {
        return pageStrokesMap.getOrPut(pageIndex) { mutableListOf() }
    }

    fun getPageSpatialIndex(pageIndex: Int): SpatialStrokeIndex {
        return pageSpatialIndexMap.getOrPut(pageIndex) { SpatialStrokeIndex(cellSize = 256f) }
    }

    fun addPageStrokes(pageIndex: Int, newStrokes: List<Stroke>) {
        val pageStrokes = getPageStrokes(pageIndex)
        val spatialIndex = getPageSpatialIndex(pageIndex)
        pageStrokes.addAll(newStrokes)
        for (s in newStrokes) {
            spatialIndex.add(s)
            ensureVectorPath(s)
        }
        invalidate()
    }

    fun removePageStrokes(pageIndex: Int, strokesToRemove: List<Stroke>) {
        val pageStrokes = getPageStrokes(pageIndex)
        val spatialIndex = getPageSpatialIndex(pageIndex)
        for (s in strokesToRemove) {
            pageStrokes.remove(s)
            spatialIndex.remove(s)
            evictStrokeCache(s)
        }
        invalidate()
    }

    fun replacePageStrokes(pageIndex: Int, oldStrokes: List<Stroke>, newStrokes: List<Stroke>) {
        if (oldStrokes.isEmpty() && newStrokes.isEmpty()) return
        val pageStrokes = getPageStrokes(pageIndex)
        val spatialIndex = getPageSpatialIndex(pageIndex)
        for (old in oldStrokes) {
            pageStrokes.remove(old)
            spatialIndex.remove(old)
            evictStrokeCache(old)
        }
        for (newS in newStrokes) {
            pageStrokes.add(newS)
            spatialIndex.add(newS)
            ensureVectorPath(newS)
        }
        invalidate()
    }

    fun clearPageStrokes(pageIndex: Int) {
        pageStrokesMap[pageIndex]?.forEach { evictStrokeCache(it) }
        pageStrokesMap[pageIndex]?.clear()
        pageSpatialIndexMap[pageIndex]?.clear()
        invalidate()
    }

    fun clearAllStrokes() {
        pageStrokesMap.clear()
        pageSpatialIndexMap.clear()
        clearAllStrokeCaches()
        invalidate()
    }

    fun eraseStrokesWithDetails(
        pageIndex: Int,
        localX: Float,
        localY: Float,
        eraseRadius: Float,
        mode: EraserMode = EraserMode.PRECISION
    ): EraseModification {
        val pageStrokes = getPageStrokes(pageIndex)
        val spatialIndex = getPageSpatialIndex(pageIndex)

        spatialIndex.query(
            localX - eraseRadius,
            localY - eraseRadius,
            localX + eraseRadius,
            localY + eraseRadius,
            queryCandidates
        )
        if (queryCandidates.isEmpty()) {
            return EraseModification()
        }

        val removed = mutableListOf<Stroke>()
        val added = mutableListOf<Stroke>()
        val replacements = mutableListOf<StrokeReplacement>()

        for (i in 0 until queryCandidates.size) {
            val stroke = queryCandidates[i]
            if (mode == EraserMode.HIGHLIGHTER && !isHighlighterStroke(stroke)) {
                continue
            }

            if (mode == EraserMode.STROKE) {
                removed.add(stroke)
                pageStrokes.remove(stroke)
                spatialIndex.remove(stroke)
                evictStrokeCache(stroke)
                replacements.add(StrokeReplacement(stroke, emptyList()))
            } else {
                val cutResult = PrecisionEraser.cutStroke(stroke, localX, localY, eraseRadius)
                if (cutResult.wasCut) {
                    removed.add(stroke)
                    pageStrokes.remove(stroke)
                    spatialIndex.remove(stroke)
                    evictStrokeCache(stroke)

                    for (surviving in cutResult.survivingStrokes) {
                        added.add(surviving)
                        pageStrokes.add(surviving)
                        spatialIndex.add(surviving)
                        ensureVectorPath(surviving)
                    }
                    replacements.add(StrokeReplacement(stroke, cutResult.survivingStrokes))
                }
            }
        }

        if (removed.isNotEmpty() || added.isNotEmpty()) {
            invalidate()
        }
        return EraseModification(
            removedStrokes = removed,
            addedStrokes = added,
            replacements = replacements
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // Draw reading desk background
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), deskBackgroundPaint)

        canvas.save()
        canvas.concat(transform.worldToScreenMatrix)

        val engine = pageEngine
        if (engine != null && engine.pageCount > 0) {
            if (readingMode == ReadingMode.CONTINUOUS_SCROLL) {
                if (pageOffsetsY.isEmpty()) updatePageLayout()
                val visibleRect = RectF(0f, 0f, width.toFloat(), height.toFloat())
                transform.screenToWorld(visibleRect)

                val startPage = (findPageIndexAtWorldY(visibleRect.top) - 1).coerceAtLeast(0)
                val endPage = (findPageIndexAtWorldY(visibleRect.bottom) + 1).coerceAtMost(engine.pageCount - 1)

                for (i in startPage..endPage) {
                    val pageTop = pageOffsetsY.getOrElse(i) { 0f }
                    val pageSize = engine.getPageSize(i) ?: continue
                    val (pw, ph) = pageSize
                    val pwF = pw.toFloat()
                    val phF = ph.toFloat()
                    val pageBottom = pageTop + phF

                    // Only render pages currently intersecting the viewport
                    if (pageBottom >= visibleRect.top && pageTop <= visibleRect.bottom) {
                        canvas.save()
                        canvas.translate(0f, pageTop)

                        canvas.drawRoundRect(4f, 6f, pwF + 8f, phF + 10f, 6f, 6f, pageShadowPaint)
                        canvas.drawRect(0f, 0f, pwF, phF, paperPaint)

                        val pageTargetWidth = pwF * transform.scale
                        engine.drawPage(
                            canvas = canvas,
                            pageIndex = i,
                            screenScale = pageTargetWidth,
                            onPageLoaded = { postInvalidateOnAnimation() }
                        )

                        // Draw active text selection highlight (supports multi-line sentences in scroll mode)
                        drawTextSelectionHighlight(canvas, i)

                        // Draw dry vector strokes attached strictly to this page
                        drawPageStrokes(canvas, i)

                        canvas.restore()
                    }
                }
            } else {
                // BOOK_FLIP mode: Realistic Page Curl or Static Single Page
                val pageSize = engine.getPageSize(currentPdfPageIndex)
                val pwF = pageSize?.first?.toFloat() ?: 612f
                val phF = pageSize?.second?.toFloat() ?: 792f
                val pageTargetWidth = pwF * transform.scale

                if (curlDirection != CurlDirection.NONE && curlProgress > 0.001f) {
                    drawPageCurl(canvas, engine, pageTargetWidth)
                } else {
                    if (pageSize != null) {
                        // Realistic book page drop shadow
                        canvas.drawRoundRect(4f, 6f, pwF + 8f, phF + 10f, 6f, 6f, pageShadowPaint)
                        canvas.drawRect(0f, 0f, pwF, phF, paperPaint)

                        // Draw complete, crisp unified page bitmap without seams
                        engine.drawPage(
                            canvas = canvas,
                            pageIndex = currentPdfPageIndex,
                            screenScale = pageTargetWidth,
                            onPageLoaded = { postInvalidateOnAnimation() }
                        )

                        // Draw active text selection highlight + drag handles
                        drawTextSelectionHighlight(canvas, currentPdfPageIndex)

                        // Draw dry vector strokes attached strictly to this page
                        drawPageStrokes(canvas, currentPdfPageIndex)
                    }
                }
            }
        }

        // Draw lasso selection overlay if active (translated by activePageTop in scroll mode)
        val lasso = lassoTool
        if (lasso != null && lasso.mode != LassoMode.IDLE) {
            canvas.save()
            if (readingMode == ReadingMode.CONTINUOUS_SCROLL) {
                canvas.translate(0f, lasso.activePageTop)
            }
            lasso.draw(canvas)
            canvas.restore()
        }

        canvas.restore()
    }

    /**
     * Renders a photorealistic dynamic page-curl folding in real-time.
     * The fold crease tracks touch progress; the underside flap renders warm cream paper with crease
     * gradient shading and drop shadows onto the revealed next or previous page.
     */
    private fun drawPageCurl(canvas: Canvas, engine: PdfPageEngine, targetWidth: Float) {
        val pageSize = engine.getPageSize(currentPdfPageIndex) ?: return
        val pw = pageSize.first.toFloat()
        val ph = pageSize.second.toFloat()

        // Base book drop shadow behind the page stack
        canvas.drawRoundRect(4f, 6f, pw + 8f, ph + 10f, 6f, 6f, pageShadowPaint)

        if (curlDirection == CurlDirection.FORWARD) {
            val targetIndex = currentPdfPageIndex + 1
            val hasNext = targetIndex < engine.pageCount

            // 1. Draw underneath page (Page N+1) if available, or clean white paper
            canvas.save()
            canvas.drawRect(0f, 0f, pw, ph, paperPaint)
            if (hasNext) {
                engine.drawPage(canvas, targetIndex, targetWidth, allowZoomTiles = false) {}
                drawPageStrokes(canvas, targetIndex)
            }
            canvas.restore()

            // Fold crease geometry: moves from pw down to 0
            val X_F = pw * (1f - curlProgress)
            val X_E = 2f * X_F - pw

            // Subtle vertical angle based on finger Y relative to page center
            val touchNormY = if (ph > 0) (curlTouchY / ph).coerceIn(0.1f, 0.9f) else 0.5f
            val tiltOffset = (touchNormY - 0.5f) * (pw * 0.12f * (1f - curlProgress)).coerceIn(-pw * 0.15f, pw * 0.15f)
            val xfTop = (X_F + tiltOffset).coerceIn(0f, pw)
            val xfBottom = (X_F - tiltOffset).coerceIn(0f, pw)

            val xeTop = (2f * xfTop - pw)
            val xeBottom = (2f * xfBottom - pw)

            // 2. Draw front of current page (Page N) visible to left of fold
            curlFrontPath.reset()
            curlFrontPath.moveTo(0f, 0f)
            curlFrontPath.lineTo(xfTop, 0f)
            curlFrontPath.lineTo(xfBottom, ph)
            curlFrontPath.lineTo(0f, ph)
            curlFrontPath.close()

            canvas.save()
            canvas.clipPath(curlFrontPath)
            canvas.drawRect(0f, 0f, pw, ph, paperPaint)
            engine.drawPage(canvas, currentPdfPageIndex, targetWidth) {}
            drawTextSelectionHighlight(canvas, currentPdfPageIndex)
            drawPageStrokes(canvas, currentPdfPageIndex)
            canvas.restore()

            // 3. Drop shadow cast from fold crease onto revealed page (to right of fold)
            val shadowW = (pw * 0.08f).coerceIn(24f, 64f)
            curlShadowPath.reset()
            curlShadowPath.moveTo(xfTop, 0f)
            curlShadowPath.lineTo(xfTop + shadowW, 0f)
            curlShadowPath.lineTo(xfBottom + shadowW, ph)
            curlShadowPath.lineTo(xfBottom, ph)
            curlShadowPath.close()

            curlFoldShadowPaint.shader = LinearGradient(
                X_F, 0f, X_F + shadowW, 0f,
                Color.argb(90, 0, 0, 0),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.save()
            curlRevealedPath.reset()
            curlRevealedPath.moveTo(xfTop, 0f)
            curlRevealedPath.lineTo(pw, 0f)
            curlRevealedPath.lineTo(pw, ph)
            curlRevealedPath.lineTo(xfBottom, ph)
            curlRevealedPath.close()
            canvas.clipPath(curlRevealedPath)
            canvas.drawPath(curlShadowPath, curlFoldShadowPaint)
            canvas.restore()

            // 4. Draw curling flap (back of page N lifting up)
            if (X_F > X_E) {
                curlFlapPath.reset()
                curlFlapPath.moveTo(xfTop, 0f)
                curlFlapPath.lineTo(xeTop, 0f)
                curlFlapPath.lineTo(xeBottom, ph)
                curlFlapPath.lineTo(xfBottom, ph)
                curlFlapPath.close()

                // Drop shadow cast from flap edge onto front page
                val edgeShadowW = (pw * 0.06f).coerceIn(16f, 48f)
                curlShadowPath.reset()
                curlShadowPath.moveTo(xeTop - edgeShadowW, 0f)
                curlShadowPath.lineTo(xeTop, 0f)
                curlShadowPath.lineTo(xeBottom, ph)
                curlShadowPath.lineTo(xeBottom - edgeShadowW, ph)
                curlShadowPath.close()

                curlEdgeShadowPaint.shader = LinearGradient(
                    X_E, 0f, X_E - edgeShadowW, 0f,
                    Color.argb(80, 0, 0, 0),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.save()
                canvas.clipPath(curlFrontPath)
                canvas.drawPath(curlShadowPath, curlEdgeShadowPaint)
                canvas.restore()

                // Flap paper body
                canvas.save()
                canvas.clipRect(0f, 0f, pw, ph)
                canvas.clipPath(curlFlapPath)
                canvas.drawPath(curlFlapPath, flapBackPaperPaint)

                // Crease shadow on the flap
                val flapCurlShadowW = (pw * 0.14f).coerceIn(30f, 80f)
                curlFlapShadowPaint.shader = LinearGradient(
                    X_F, 0f, X_F - flapCurlShadowW, 0f,
                    intArrayOf(Color.argb(75, 0, 0, 0), Color.argb(20, 0, 0, 0), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(curlFlapPath, curlFlapShadowPaint)

                // Cylindrical highlight along bend
                curlHighlightPaint.shader = LinearGradient(
                    X_F - flapCurlShadowW * 0.25f, 0f, X_F - flapCurlShadowW * 0.65f, 0f,
                    intArrayOf(Color.TRANSPARENT, Color.argb(40, 255, 255, 255), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(curlFlapPath, curlHighlightPaint)
                canvas.restore()
            }
        } else if (curlDirection == CurlDirection.BACKWARD) {
            val targetIndex = currentPdfPageIndex - 1
            val hasPrev = targetIndex >= 0

            // 1. Draw Page N as underneath page
            canvas.save()
            canvas.drawRect(0f, 0f, pw, ph, paperPaint)
            engine.drawPage(canvas, currentPdfPageIndex, targetWidth) {}
            drawPageStrokes(canvas, currentPdfPageIndex)
            canvas.restore()

            if (hasPrev) {
                // Fold line moves from 0 to pw
                val X_F = pw * curlProgress
                val X_E = 2f * X_F

                val touchNormY = if (ph > 0) (curlTouchY / ph).coerceIn(0.1f, 0.9f) else 0.5f
                val tiltOffset = (touchNormY - 0.5f) * (pw * 0.12f * (1f - curlProgress)).coerceIn(-pw * 0.15f, pw * 0.15f)
                val xfTop = (X_F + tiltOffset).coerceIn(0f, pw)
                val xfBottom = (X_F - tiltOffset).coerceIn(0f, pw)

                val xeTop = 2f * xfTop
                val xeBottom = 2f * xfBottom

                // 2. Draw front of Page N-1 visible to left of fold
                curlFrontPath.reset()
                curlFrontPath.moveTo(0f, 0f)
                curlFrontPath.lineTo(xfTop, 0f)
                curlFrontPath.lineTo(xfBottom, ph)
                curlFrontPath.lineTo(0f, ph)
                curlFrontPath.close()

                canvas.save()
                canvas.clipPath(curlFrontPath)
                canvas.drawRect(0f, 0f, pw, ph, paperPaint)
                engine.drawPage(canvas, targetIndex, targetWidth, allowZoomTiles = false) {}
                drawPageStrokes(canvas, targetIndex)
                canvas.restore()

                // 3. Drop shadow cast from fold crease to left onto Page N-1
                val shadowW = (pw * 0.08f).coerceIn(24f, 64f)
                curlFoldShadowPaint.shader = LinearGradient(
                    X_F, 0f, X_F - shadowW, 0f,
                    Color.argb(90, 0, 0, 0),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
                canvas.save()
                canvas.clipPath(curlFrontPath)
                canvas.drawRect(0f, 0f, pw, ph, curlFoldShadowPaint)
                canvas.restore()

                // 4. Curling flap (back of page N-1) from X_F to X_E
                if (X_E > X_F) {
                    curlFlapPath.reset()
                    curlFlapPath.moveTo(xfTop, 0f)
                    curlFlapPath.lineTo(xeTop, 0f)
                    curlFlapPath.lineTo(xeBottom, ph)
                    curlFlapPath.lineTo(xfBottom, ph)
                    curlFlapPath.close()

                    // Drop shadow cast by flap edge to right onto Page N
                    val edgeShadowW = (pw * 0.06f).coerceIn(16f, 48f)
                    curlEdgeShadowPaint.shader = LinearGradient(
                        X_E, 0f, X_E + edgeShadowW, 0f,
                        Color.argb(80, 0, 0, 0),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                    canvas.save()
                    canvas.clipRect(0f, 0f, pw, ph)
                    canvas.drawRect(0f, 0f, pw, ph, curlEdgeShadowPaint)
                    canvas.restore()

                    // Flap paper body
                    canvas.save()
                    canvas.clipRect(0f, 0f, pw, ph)
                    canvas.clipPath(curlFlapPath)
                    canvas.drawPath(curlFlapPath, flapBackPaperPaint)

                    // Crease shadow on the flap
                    val flapCurlShadowW = (pw * 0.14f).coerceIn(30f, 80f)
                    curlFlapShadowPaint.shader = LinearGradient(
                        X_F, 0f, X_F + flapCurlShadowW, 0f,
                        intArrayOf(Color.argb(75, 0, 0, 0), Color.argb(20, 0, 0, 0), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.45f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawPath(curlFlapPath, curlFlapShadowPaint)

                    // Bend specular highlight
                    curlHighlightPaint.shader = LinearGradient(
                        X_F + flapCurlShadowW * 0.25f, 0f, X_F + flapCurlShadowW * 0.65f, 0f,
                        intArrayOf(Color.TRANSPARENT, Color.argb(40, 255, 255, 255), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawPath(curlFlapPath, curlHighlightPaint)
                    canvas.restore()
                }
            }
        }
    }

    private fun drawTextSelectionHighlight(canvas: Canvas, pageIndex: Int) {
        val span = selectedTextSpan ?: return
        if (span.pageIndex != pageIndex) return

        val strokeW = (1.5f / transform.scale).coerceIn(0.6f, 2.5f)
        wordHighlightStrokePaint.strokeWidth = strokeW

        for (r in span.lineRectsInPoints) {
            canvas.drawRoundRect(r, 3.5f, 3.5f, wordHighlightFillPaint)
            canvas.drawRoundRect(r, 3.5f, 3.5f, wordHighlightStrokePaint)
        }

        // Draw crisp start and end selection handles scaled inversely to keep uniform screen size
        val density = resources.displayMetrics.density
        val handleRadius = (6.0f * density / transform.scale).coerceIn(3f, 12f)
        val stemWidth = (1.8f * density / transform.scale).coerceIn(1f, 3.5f)
        selectionHandleFillPaint.strokeWidth = stemWidth
        selectionHandleBorderPaint.strokeWidth = (1.5f * density / transform.scale).coerceIn(0.8f, 3f)

        val s = span.startHandleRect
        val e = span.endHandleRect

        // Start handle (left edge)
        val startCy = s.bottom + handleRadius * 1.05f
        canvas.drawLine(s.left, s.top, s.left, startCy, selectionHandleFillPaint)
        canvas.drawCircle(s.left, startCy, handleRadius, selectionHandleFillPaint)
        canvas.drawCircle(s.left, startCy, handleRadius, selectionHandleBorderPaint)

        // End handle (right edge)
        val endCy = e.bottom + handleRadius * 1.05f
        canvas.drawLine(e.right, e.top, e.right, endCy, selectionHandleFillPaint)
        canvas.drawCircle(e.right, endCy, handleRadius, selectionHandleFillPaint)
        canvas.drawCircle(e.right, endCy, handleRadius, selectionHandleBorderPaint)
    }

    /**
     * Draws vector strokes belonging strictly to [pageIndex] in page-local coordinates.
     * Highlighters are drawn onto a bounded layer with BlendMode.MULTIPLY so printed black text stays 100% crisp & visible.
     */
    private fun drawPageStrokes(canvas: Canvas, pageIndex: Int) {
        val pageStrokes = pageStrokesMap[pageIndex] ?: return
        if (pageStrokes.isEmpty()) return

        // 1. Highlighters drawn with MULTIPLY (Light/Reading) or SCREEN (Dark) so printed PDF text stays crisp & legible
        var hasHighlighters = false
        highlighterBounds.setEmpty()
        for (i in 0 until pageStrokes.size) {
            val stroke = pageStrokes[i]
            if (isHighlighterStroke(stroke)) {
                hasHighlighters = true
                val pad = stroke.brush.size.coerceAtLeast(12f)
                val box = stroke.shape.computeBoundingBox()
                if (box != null) {
                    if (highlighterBounds.isEmpty) {
                        highlighterBounds.set(box.xMin - pad, box.yMin - pad, box.xMax + pad, box.yMax + pad)
                    } else {
                        highlighterBounds.union(box.xMin - pad, box.yMin - pad, box.xMax + pad, box.yMax + pad)
                    }
                }
            }
        }

        if (hasHighlighters) {
            val saveCount = if (!highlighterBounds.isEmpty) {
                canvas.saveLayer(highlighterBounds, highlighterLayerPaint)
            } else {
                canvas.saveLayer(null, highlighterLayerPaint)
            }
            for (i in 0 until pageStrokes.size) {
                val stroke = pageStrokes[i]
                if (isHighlighterStroke(stroke)) {
                    val path = ensureVectorPath(stroke)
                    VectorStrokeRenderer.drawCachedStroke(
                        canvas = canvas,
                        path = path,
                        isDot = vectorStrokeIsDot[stroke] == true,
                        dotCenter = vectorStrokeDotCenter[stroke],
                        colorArgb = stroke.brush.colorIntArgb,
                        strokeSize = stroke.brush.size,
                        isHighlighter = true,
                        penPaint = vectorPenPaint,
                        highlighterPaint = vectorHighlighterPaint,
                        dotPaint = vectorDotPaint
                    )
                }
            }
            canvas.restoreToCount(saveCount)
        }

        // 2. Opaque Pen / Marker strokes on top via pure Paint.Style.STROKE quadratic Bézier paths
        for (i in 0 until pageStrokes.size) {
            val stroke = pageStrokes[i]
            if (!isHighlighterStroke(stroke)) {
                val path = ensureVectorPath(stroke)
                VectorStrokeRenderer.drawCachedStroke(
                    canvas = canvas,
                    path = path,
                    isDot = vectorStrokeIsDot[stroke] == true,
                    dotCenter = vectorStrokeDotCenter[stroke],
                    colorArgb = resolveDisplayColor(stroke),
                    strokeSize = stroke.brush.size,
                    isHighlighter = false,
                    penPaint = vectorPenPaint,
                    highlighterPaint = vectorHighlighterPaint,
                    dotPaint = vectorDotPaint
                )
            }
        }
    }
}
