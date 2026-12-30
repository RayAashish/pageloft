package com.readmaster.app.engine.canvas

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput

/**
 * Shared, future-proof Skia vector stroke renderer using pure [Paint.Style.STROKE]
 * quadratic-midpoint Bézier [Path]s (Cap.ROUND / Join.ROUND for pen & marker,
 * Cap.BUTT / Join.ROUND for highlighter, and [Canvas.drawCircle] for single-point taps).
 *
 * Replaces `androidx.ink.rendering.android.canvas.CanvasStrokeRenderer`'s filled triangle-mesh
 * renderer (`Paint.Style.FILL`), which suffers winding/tessellation corruption across tight
 * curves and loops on Android 17 HWUI/Skia. Because `Paint.Style.STROKE` never tessellates
 * filled loop meshes, these artifacts are mathematically impossible across Android 8–17+.
 */
object VectorStrokeRenderer {

    private const val DARK_ADAPTED_PEN_RGB = 0x00E2E8F0
    private const val DEFAULT_HIGHLIGHTER_ALPHA = 0x55
    private const val MAX_HIGHLIGHTER_ALPHA = 0x66

    fun createPenPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
    }

    fun createHighlighterPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
        isDither = true
    }

    fun createDotPaint(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        isDither = true
    }

    fun isHighlighterStroke(stroke: Stroke): Boolean {
        if (stroke.brush.family == StockBrushes.highlighter()) return true
        val familyId = stroke.brush.family.clientBrushFamilyId
        if (familyId.contains("highlighter", ignoreCase = true)) return true
        val alpha = (stroke.brush.colorIntArgb ushr 24) and 0xFF
        return alpha <= 0x99
    }

    /**
     * Pure integer color resolver for Dark Mode contrast adaptation.
     * Avoids allocating JNI `Stroke` copies or calling `Color.parseColor` inside draw loops.
     */
    fun resolveThemeStrokeColor(colorArgb: Int, isDarkMode: Boolean): Int {
        if (!isDarkMode) return colorArgb
        val a = (colorArgb ushr 24) and 0xFF
        val r = (colorArgb ushr 16) and 0xFF
        val g = (colorArgb ushr 8) and 0xFF
        val b = colorArgb and 0xFF
        val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
        return if (lum < 0.24f) (a shl 24) or DARK_ADAPTED_PEN_RGB else colorArgb
    }

    fun computeQuadraticMidpoint(x0: Float, y0: Float, x1: Float, y1: Float): Pair<Float, Float> {
        return ((x0 + x1) * 0.5f) to ((y0 + y1) * 0.5f)
    }

    /**
     * Populates [outPath] with a smooth quadratic-midpoint Bézier curve from [stroke.inputs].
     * Returns true if the stroke is a single-point tap/dot (coordinates stored in [outDotCenter]),
     * false otherwise.
     */
    fun buildStrokePath(
        stroke: Stroke,
        outPath: Path,
        outDotCenter: FloatArray? = null,
        scratchInput: StrokeInput = StrokeInput()
    ): Boolean {
        outPath.rewind()
        val inputs = stroke.inputs
        val count = inputs.size
        if (count == 0) return false

        inputs.populate(0, scratchInput)
        val firstX = scratchInput.x
        val firstY = scratchInput.y
        if (count == 1) {
            if (outDotCenter != null && outDotCenter.size >= 2) {
                outDotCenter[0] = firstX
                outDotCenter[1] = firstY
            }
            return true
        }

        outPath.moveTo(firstX, firstY)
        var prevX = firstX
        var prevY = firstY
        for (i in 1 until count) {
            inputs.populate(i, scratchInput)
            val curX = scratchInput.x
            val curY = scratchInput.y
            val midX = (prevX + curX) * 0.5f
            val midY = (prevY + curY) * 0.5f
            outPath.quadTo(prevX, prevY, midX, midY)
            prevX = curX
            prevY = curY
        }
        outPath.lineTo(prevX, prevY)
        return false
    }

    /**
     * Draws a cached path (or single-point dot) using pre-allocated Paint instances.
     */
    fun drawCachedStroke(
        canvas: Canvas,
        path: Path,
        isDot: Boolean,
        dotCenter: FloatArray?,
        colorArgb: Int,
        strokeSize: Float,
        isHighlighter: Boolean,
        penPaint: Paint,
        highlighterPaint: Paint,
        dotPaint: Paint,
        minWidth: Float = 1.0f
    ) {
        val widthPx = strokeSize.coerceAtLeast(minWidth)
        if (isDot) {
            if (dotCenter == null || dotCenter.size < 2) return
            dotPaint.color = if (isHighlighter) {
                val alpha = (colorArgb ushr 24) and 0xFF
                val safeAlpha = if (alpha in 1..MAX_HIGHLIGHTER_ALPHA) alpha else DEFAULT_HIGHLIGHTER_ALPHA
                (colorArgb and 0x00FFFFFF) or (safeAlpha shl 24)
            } else {
                colorArgb
            }
            canvas.drawCircle(dotCenter[0], dotCenter[1], widthPx * 0.5f, dotPaint)
            return
        }

        if (isHighlighter) {
            val alpha = (colorArgb ushr 24) and 0xFF
            val safeAlpha = if (alpha in 1..MAX_HIGHLIGHTER_ALPHA) alpha else DEFAULT_HIGHLIGHTER_ALPHA
            highlighterPaint.color = (colorArgb and 0x00FFFFFF) or (safeAlpha shl 24)
            highlighterPaint.strokeWidth = widthPx
            canvas.drawPath(path, highlighterPaint)
        } else {
            penPaint.color = colorArgb
            penPaint.strokeWidth = widthPx
            canvas.drawPath(path, penPaint)
        }
    }

    /**
     * Draws an uncached stroke (for PDF export & InkFlow sync rendering) reusing scratch buffers
     * and optionally transforming points and stroke width with [transformMatrix] / [widthScale].
     */
    fun drawStrokeUncached(
        canvas: Canvas,
        stroke: Stroke,
        colorArgb: Int,
        isHighlighter: Boolean,
        penPaint: Paint,
        highlighterPaint: Paint,
        dotPaint: Paint,
        scratchPath: Path,
        scratchDotCenter: FloatArray,
        scratchInput: StrokeInput,
        minWidth: Float = 1.0f,
        transformMatrix: Matrix? = null,
        widthScale: Float = 1.0f
    ) {
        if (stroke.inputs.size == 0) return
        val isDot = buildStrokePath(stroke, scratchPath, scratchDotCenter, scratchInput)
        if (transformMatrix != null) {
            if (isDot) {
                transformMatrix.mapPoints(scratchDotCenter)
            } else {
                scratchPath.transform(transformMatrix)
            }
        }
        val scaledSize = stroke.brush.size.coerceAtLeast(minWidth) * widthScale
        drawCachedStroke(
            canvas = canvas,
            path = scratchPath,
            isDot = isDot,
            dotCenter = scratchDotCenter,
            colorArgb = colorArgb,
            strokeSize = scaledSize,
            isHighlighter = isHighlighter,
            penPaint = penPaint,
            highlighterPaint = highlighterPaint,
            dotPaint = dotPaint,
            minWidth = minWidth * widthScale
        )
    }

    /**
     * Renders a luminous multi-pass neon glow stroke using pure [Paint.Style.STROKE] paths
     * (never filled triangle meshes).
     */
    fun drawNeonStrokeUncached(
        canvas: Canvas,
        stroke: Stroke,
        colorArgb: Int,
        neonPaint: Paint,
        dotPaint: Paint,
        scratchPath: Path,
        scratchDotCenter: FloatArray,
        scratchInput: StrokeInput,
        transformMatrix: Matrix? = null,
        widthScale: Float = 1.0f
    ) {
        if (stroke.inputs.size == 0) return
        val isDot = buildStrokePath(stroke, scratchPath, scratchDotCenter, scratchInput)
        if (transformMatrix != null) {
            if (isDot) {
                transformMatrix.mapPoints(scratchDotCenter)
            } else {
                scratchPath.transform(transformMatrix)
            }
        }
        val baseRgb = colorArgb and 0x00FFFFFF
        val baseWidth = stroke.brush.size.coerceAtLeast(3.0f) * widthScale
        val r = (colorArgb ushr 16) and 0xFF
        val g = (colorArgb ushr 8) and 0xFF
        val b = colorArgb and 0xFF
        val coreR = (255 * 0.45f + r * 0.55f).toInt().coerceIn(0, 255)
        val coreG = (255 * 0.45f + g * 0.55f).toInt().coerceIn(0, 255)
        val coreB = (255 * 0.45f + b * 0.55f).toInt().coerceIn(0, 255)
        val coreColor = (0xF8 shl 24) or (coreR shl 16) or (coreG shl 8) or coreB

        if (isDot) {
            dotPaint.color = baseRgb or (0x4C shl 24)
            canvas.drawCircle(scratchDotCenter[0], scratchDotCenter[1], baseWidth * 1.3f, dotPaint)
            dotPaint.color = baseRgb or (0xA5 shl 24)
            canvas.drawCircle(scratchDotCenter[0], scratchDotCenter[1], baseWidth * 0.8f, dotPaint)
            dotPaint.color = coreColor
            canvas.drawCircle(scratchDotCenter[0], scratchDotCenter[1], baseWidth * 0.35f, dotPaint)
            return
        }

        neonPaint.color = baseRgb or (0x4C shl 24)
        neonPaint.strokeWidth = baseWidth * 2.6f
        canvas.drawPath(scratchPath, neonPaint)

        neonPaint.color = baseRgb or (0xA5 shl 24)
        neonPaint.strokeWidth = baseWidth * 1.5f
        canvas.drawPath(scratchPath, neonPaint)

        neonPaint.color = baseRgb or (0xF5 shl 24)
        neonPaint.strokeWidth = baseWidth * 1.0f
        canvas.drawPath(scratchPath, neonPaint)

        neonPaint.color = coreColor
        neonPaint.strokeWidth = (baseWidth * 0.45f).coerceAtLeast(0.8f)
        canvas.drawPath(scratchPath, neonPaint)
    }

    /**
     * Suppresses unused-color edge cases safely when reading ink colors in pure Kotlin tests.
     */
    @Suppress("unused")
    fun opaqueColor(rgb: Int): Int = (0xFF shl 24) or (rgb and 0x00FFFFFF)

    /**
     * Helper to test alpha extraction consistently with Android [Color.alpha].
     */
    @Suppress("unused")
    fun alphaOf(colorArgb: Int): Int = Color.alpha(colorArgb)
}
