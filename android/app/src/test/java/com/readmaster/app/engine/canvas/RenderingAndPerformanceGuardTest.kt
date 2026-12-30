package com.readmaster.app.engine.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression & performance guardrails ensuring Android 17+ HWUI/Skia filled-mesh
 * stroke corruption can never be re-introduced and dry-ink rendering stays allocation-free.
 */
class RenderingAndPerformanceGuardTest {

    private fun resolveMainFile(relativePath: String): File {
        val candidates = listOf(
            File("src/main/java/$relativePath"),
            File("app/src/main/java/$relativePath"),
            File("android/app/src/main/java/$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from user.dir=${System.getProperty("user.dir")}")
    }

    @Test
    fun noStrokeRenderingCallSiteUsesCanvasStrokeRenderer() {
        val guardedFiles = listOf(
            "com/readmaster/app/engine/canvas/DryInkCanvasView.kt",
            "com/readmaster/app/data/sync/InkflowSyncEngine.kt",
            "com/readmaster/app/data/storage/PdfExportEngine.kt",
            "com/readmaster/app/ui/dialogs/ExportPdfDialog.kt"
        )
        for (path in guardedFiles) {
            val content = resolveMainFile(path).readText()
            assertFalse(
                "$path must not reference CanvasStrokeRenderer (Android 17 filled-mesh corruption)",
                content.contains("CanvasStrokeRenderer")
            )
        }
    }

    @Test
    fun vectorStrokeRenderer_usesPureStrokeQuadraticBezierAndCircleDots() {
        val content = resolveMainFile("com/readmaster/app/engine/canvas/VectorStrokeRenderer.kt").readText()
        assertTrue(content.contains("Paint.Style.STROKE"))
        assertTrue(content.contains("Paint.Cap.ROUND"))
        assertTrue(content.contains("Paint.Cap.BUTT"))
        assertTrue(content.contains("Paint.Join.ROUND"))
        assertTrue(content.contains("quadTo("))
        assertTrue(content.contains("drawCircle("))
    }

    @Test
    fun dryInkCanvasView_hasNoRedundantHardwareLayerNoJniStrokeCopyAndZeroDrawLoopPaintAllocs() {
        val content = resolveMainFile("com/readmaster/app/engine/canvas/DryInkCanvasView.kt").readText()
        assertFalse(
            "DryInkCanvasView must not stack redundant LAYER_TYPE_HARDWARE on hardware display lists",
            content.contains("LAYER_TYPE_HARDWARE")
        )
        assertFalse(
            "DryInkCanvasView must not allocate JNI Stroke copies in darkStrokeRemapCache",
            content.contains("darkStrokeRemapCache") || content.contains("Stroke(lightBrush")
        )
        assertTrue(content.contains("IdentityHashMap<Stroke, Path>"))
        assertTrue(content.contains("BlendMode.MULTIPLY"))
        assertTrue(content.contains("BlendMode.SCREEN"))
        assertTrue(content.contains("highlighterLayerPaint.alpha = 255"))
        assertTrue(content.contains("highlighterLayerPaint.alpha = 185"))
        assertTrue(content.contains("VectorStrokeRenderer.drawCachedStroke"))
        assertTrue(content.contains("resolveDisplayColor"))
        assertTrue(content.contains("evictStrokeCache("))
        assertTrue(content.contains("clearAllStrokeCaches()"))

        val drawPageStrokesBody = content.substringAfter("private fun drawPageStrokes(")
        assertFalse(
            "drawPageStrokes must not allocate Paint() objects per frame",
            drawPageStrokesBody.contains("Paint(")
        )
        val drawPageCurlBody = content.substringAfter("private fun drawPageCurl(")
            .substringBefore("private fun drawTextSelectionHighlight(")
        assertFalse(
            "drawPageCurl must reuse pre-allocated Paint instances without per-frame Paint() allocations",
            drawPageCurlBody.contains("Paint(")
        )
    }

    @Test
    fun inkCanvasView_keepsLowLatencyGuardrailsAndBoundedHandoffDebounce() {
        val content = resolveMainFile("com/readmaster/app/engine/canvas/InkCanvasView.kt").readText()
        assertTrue(
            "inProgressStrokesView.maskPath must remain null for low-latency front buffering",
            content.contains("inProgressStrokesView.maskPath = null")
        )
        assertTrue(
            "inProgressStrokesView.eagerInit() must remain enabled",
            content.contains("inProgressStrokesView.eagerInit()")
        )
        val debounceMatch = Regex("""inProgressStrokesView\.handoffDebounceTimeMs\s*=\s*(\d+)L?""")
            .find(content)
        assertNotNull("Expected explicit handoffDebounceTimeMs assignment in InkCanvasView.kt", debounceMatch)
        val debounceMs = debounceMatch!!.groupValues[1].toLong()
        assertTrue(
            "handoffDebounceTimeMs must be in 1..350ms, found ${debounceMs}ms",
            debounceMs in 1L..350L
        )
    }

    @Test
    fun inkflowSyncEngineAndPdfExportEngine_preserveVectorPipelineAndMultiplyHighlightBlend() {
        val syncContent = resolveMainFile("com/readmaster/app/data/sync/InkflowSyncEngine.kt").readText()
        assertTrue(syncContent.contains("CURRENT_RENDER_VERSION = 3"))
        assertTrue(syncContent.contains("VectorStrokeRenderer.drawStrokeUncached"))
        assertTrue(syncContent.contains("VectorStrokeRenderer.drawNeonStrokeUncached"))
        assertTrue(syncContent.contains("BlendMode.MULTIPLY"))

        val exportContent = resolveMainFile("com/readmaster/app/data/storage/PdfExportEngine.kt").readText()
        assertTrue(exportContent.contains("VectorStrokeRenderer.drawStrokeUncached"))
        assertTrue(exportContent.contains("BlendMode.MULTIPLY"))
        assertTrue(exportContent.contains("canvas.saveLayer("))
    }

    @Test
    fun vectorStrokeRenderer_pureMathAndDarkModeColorAdaptationWorkWithoutJniCopy() {
        val (mx, my) = VectorStrokeRenderer.computeQuadraticMidpoint(10f, 20f, 30f, 50f)
        assertEquals(20f, mx, 0.001f)
        assertEquals(35f, my, 0.001f)

        val darkInk = 0xFF111318.toInt()
        val brightRed = 0xFFEF4444.toInt()
        val translucentDark = 0x80111318.toInt()

        assertEquals(darkInk, VectorStrokeRenderer.resolveThemeStrokeColor(darkInk, isDarkMode = false))
        assertEquals(0xFFE2E8F0.toInt(), VectorStrokeRenderer.resolveThemeStrokeColor(darkInk, isDarkMode = true))
        assertEquals(0x80E2E8F0.toInt(), VectorStrokeRenderer.resolveThemeStrokeColor(translucentDark, isDarkMode = true))
        assertEquals(brightRed, VectorStrokeRenderer.resolveThemeStrokeColor(brightRed, isDarkMode = true))
    }
}
