package com.readmaster.app.engine.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPageEngineScaleTest {

    @Test
    fun computeOptimalWholeScale_scalesBeyondOldCapOnTabletWithoutOom() {
        // Standard 612x792 PDF on a 2560px tablet screen should scale dynamically up to ~4.5x
        val scale = PdfPageEngine.computeOptimalWholeScale(targetWidth = 2500f, pageW = 612, pageH = 792)
        assertTrue("Expected dynamic high-DPI scale > 2.6f, got $scale", scale >= 4.0f)
        assertTrue(scale <= 5.0f)
    }

    @Test
    fun computeOptimalWholeScale_handlesWideInkflowPagesSafelyInsidePixelBudget() {
        // 1050x1485 Inkflow PDF page at 2800px Fit-Width must render crisp high-DPI bitmap without OOM
        val scale = PdfPageEngine.computeOptimalWholeScale(targetWidth = 2800f, pageW = 1050, pageH = 1485)
        assertTrue("Expected scale >= 2.5f for 1050pt Inkflow page, got $scale", scale >= 2.5f)
        val totalPixels = (1050 * scale) * (1485 * scale)
        assertTrue("Total bitmap pixels must stay under 16MP OOM bound, was $totalPixels", totalPixels <= 16_000_000f)
    }

    @Test
    fun computeZoomTileScale_activatesSharpViewportTilesOnlyWhenZoomedPastWholePageScale() {
        val wholeScale = PdfPageEngine.computeOptimalWholeScale(targetWidth = 2800f, pageW = 1050, pageH = 1485)

        // At normal Fit-Width, whole-page bitmap covers full screen -> no redundant tile pass needed
        val unzoomed = PdfPageEngine.computeZoomTileScale(targetWidth = 2800f, pageW = 1050, wholeScale = wholeScale)
        assertNull(unzoomed)

        // When user pinch-zooms 5x–6x into Inkflow handwritten notes -> high-DPI zoom tiles engage up to 10x
        val zoomed = PdfPageEngine.computeZoomTileScale(targetWidth = 6500f, pageW = 1050, wholeScale = wholeScale)
        assertNotNull(zoomed)
        assertTrue("Expected crisp zoomed tile scale >= 6.0f, got $zoomed", zoomed!! >= 6.0f)
        assertEquals(10.0f, PdfPageEngine.computeZoomTileScale(targetWidth = 14000f, pageW = 1050, wholeScale = wholeScale)!!, 0.01f)
    }
}
