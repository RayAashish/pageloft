package com.readmaster.app.engine.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextGeometryTest {

    private fun sampleDocumentWords(): List<IndexedWord> {
        // Line 0: y=[100..112]
        // Line 1: y=[116..128] (only 4pt gap below line 0 - old 12pt touchPadding overlapped here!)
        // Line 2: y=[132..144]
        val line0 = listOf(
            "Small" to TextBox(60f, 100f, 100f, 112f),
            "habits" to TextBox(105f, 100f, 150f, 112f),
            "compound" to TextBox(155f, 100f, 225f, 112f),
            "over" to TextBox(230f, 100f, 265f, 112f),
            "time." to TextBox(270f, 100f, 305f, 112f)
        )
        val line1 = listOf(
            "For" to TextBox(60f, 116f, 88f, 128f),
            "example," to TextBox(93f, 116f, 160f, 128f),
            "e.g." to TextBox(165f, 116f, 195f, 128f),
            "daily" to TextBox(200f, 116f, 238f, 128f),
            "reading" to TextBox(243f, 116f, 302f, 128f)
        )
        val line2 = listOf(
            "builds" to TextBox(60f, 132f, 105f, 144f),
            "deep" to TextBox(110f, 132f, 148f, 144f),
            "mastery" to TextBox(153f, 132f, 215f, 144f),
            "fast." to TextBox(220f, 132f, 255f, 144f)
        )
        // Line 3: Paragraph break (gap = 36pt below line 2)
        val line3 = listOf(
            "Another" to TextBox(60f, 180f, 120f, 192f),
            "paragraph" to TextBox(125f, 180f, 200f, 192f),
            "begins." to TextBox(205f, 180f, 260f, 192f)
        )

        return PdfTextGeometry.buildIndexedWords(listOf(line0, line1, line2, line3), pageIndex = 0)
    }

    @Test
    fun findWordAt_neverPicksLineAboveWhenTappingInsideLowerLine() {
        val words = sampleDocumentWords()

        // Tap at upper third of "daily" on line 1 (x=218, y=118) — previously within 12pt of line 0!
        val hit1 = PdfTextGeometry.findWordAt(words, 218f, 118f)
        assertNotNull(hit1)
        assertEquals("daily", hit1!!.text)
        assertEquals(1, hit1.lineIndex)

        // Tap inside short-ascender / center of "mastery" on line 2 (x=180, y=135)
        val hit2 = PdfTextGeometry.findWordAt(words, 180f, 135f)
        assertNotNull(hit2)
        assertEquals("mastery", hit2!!.text)
        assertEquals(2, hit2.lineIndex)

        // Tap inside upper edge of "example," on line 1 (x=120, y=116.5)
        val hit3 = PdfTextGeometry.findWordAt(words, 120f, 116.5f)
        assertNotNull(hit3)
        assertEquals("example,", hit3!!.text)
        assertEquals(1, hit3.lineIndex)
    }

    @Test
    fun findWordAt_returnsNullFarOutsideText() {
        val words = sampleDocumentWords()
        val hit = PdfTextGeometry.findWordAt(words, 500f, 500f, maxDistance = 40f)
        assertNull(hit)
    }

    @Test
    fun selectLine_picksFullVisualLineEvenWhenSplitAcrossRuns() {
        // Simulate inline code run splitting a visual line into two OCR line runs on same Y row
        val splitRunA = listOf(
            "Switching" to TextBox(60f, 200f, 130f, 212f),
            "from" to TextBox(135f, 200f, 170f, 212f)
        )
        val splitRunB = listOf(
            "Razorpay" to TextBox(176f, 201f, 240f, 212f),
            "fails." to TextBox(245f, 200f, 285f, 212f)
        )
        val nextLine = listOf(
            "Use" to TextBox(60f, 218f, 90f, 230f),
            "Stripe." to TextBox(95f, 218f, 145f, 230f)
        )
        val words = PdfTextGeometry.buildIndexedWords(listOf(splitRunA, splitRunB, nextLine), pageIndex = 0)
        val hit = PdfTextGeometry.findWordAt(words, 150f, 206f)!!
        val lineSel = PdfTextGeometry.selectLine(words, hit.indexInPage)

        assertNotNull(lineSel)
        assertEquals("Switching from Razorpay fails.", lineSel!!.text)
        assertEquals(1, lineSel.lineBoxes.size)
    }

    @Test
    fun selectSentence_handlesMultiLineAndIgnoresAbbreviations() {
        val words = sampleDocumentWords()
        // Tap "reading" (index 9) inside sentence: "For example, e.g. daily reading builds deep mastery fast."
        val readingWord = words.first { it.text == "reading" }
        val sentenceSel = PdfTextGeometry.selectSentence(words, readingWord.indexInPage)

        assertNotNull(sentenceSel)
        assertEquals("For example, e.g. daily reading builds deep mastery fast.", sentenceSel!!.text)
        // Spans lines 1 and 2 -> 2 merged line highlight boxes
        assertEquals(2, sentenceSel.lineBoxes.size)
    }

    @Test
    fun selectSentence_stopsAtParagraphGap() {
        val words = sampleDocumentWords()
        val anotherWord = words.first { it.text == "Another" }
        val sentenceSel = PdfTextGeometry.selectSentence(words, anotherWord.indexInPage)

        assertNotNull(sentenceSel)
        assertEquals("Another paragraph begins.", sentenceSel!!.text)
    }

    @Test
    fun endsSentence_respectsAbbreviationsAndListNumbers() {
        assertTrue(!PdfTextGeometry.endsSentence("e.g."))
        assertTrue(!PdfTextGeometry.endsSentence("i.e."))
        assertTrue(!PdfTextGeometry.endsSentence("Dr."))
        assertTrue(!PdfTextGeometry.endsSentence("1."))
        assertTrue(PdfTextGeometry.endsSentence("fast."))
        assertTrue(PdfTextGeometry.endsSentence("fast.\""))
        assertTrue(PdfTextGeometry.endsSentence("works?"))
        assertTrue(PdfTextGeometry.endsSentence("done!"))
    }
}
