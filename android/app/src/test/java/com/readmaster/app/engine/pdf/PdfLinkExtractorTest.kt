package com.readmaster.app.engine.pdf

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfLinkExtractorTest {

    private fun buildTestPdfWithLinks(): ByteArray {
        val objects = listOf(
            // 1: Catalog with /Pages and /Names -> /Dests
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R /Names << /Dests << /Names [ (chapter_two) [ 5 0 R /Fit ] ] >> >> >>\nendobj",
            // 2: Pages root (3 pages, 612 x 792 MediaBox)
            "2 0 obj\n<< /Type /Pages /Kids [ 3 0 R 4 0 R 5 0 R ] /Count 3 /MediaBox [ 0 0 612 792 ] >>\nendobj",
            // 3: Page 0 (index 0) with 3 annotations: direct GoTo page 1, named GoTo page 2, and URI link
            "3 0 obj\n<< /Type /Page /Parent 2 0 R /Annots [ 6 0 R 7 0 R 8 0 R ] >>\nendobj",
            // 4: Page 1 (index 1)
            "4 0 obj\n<< /Type /Page /Parent 2 0 R >>\nendobj",
            // 5: Page 2 (index 2)
            "5 0 obj\n<< /Type /Page /Parent 2 0 R >>\nendobj",
            // 6: Direct /GoTo link at PDF rect [100 680 300 700] -> top-left box [100, 92, 300, 112]
            "6 0 obj\n<< /Type /Annot /Subtype /Link /Rect [ 100 680 300 700 ] /A << /S /GoTo /D [ 4 0 R /XYZ 0 792 0 ] >> >>\nendobj",
            // 7: Named destination /GoTo link -> resolves (chapter_two) to Page 2
            "7 0 obj\n<< /Type /Annot /Subtype /Link /Rect [ 100 640 320 660 ] /Dest (chapter_two) >>\nendobj",
            // 8: External URI link
            "8 0 obj\n<< /Type /Annot /Subtype /Link /Rect [ 100 500 260 520 ] /A << /S /URI /URI (https://pageloft.app/docs) >> >>\nendobj"
        )
        val raw = "%PDF-1.4\n" + objects.joinToString("\n") + "\n%%EOF"
        return raw.toByteArray(StandardCharsets.ISO_8859_1)
    }

    private fun buildObjStmPdf(): ByteArray {
        val inner9 = "<< /Type /Annot /Subtype /Link /Rect [ 72 700 220 720 ] /A << /S /GoTo /D [ 4 0 R /Fit ] >> >>"
        val header = "9 0 "
        val uncompressed = (header + inner9).toByteArray(StandardCharsets.ISO_8859_1)
        val deflater = Deflater()
        deflater.setInput(uncompressed)
        deflater.finish()
        val compOut = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            compOut.write(buf, 0, n)
        }
        deflater.end()
        val compBytes = compOut.toByteArray()

        val sb = ByteArrayOutputStream()
        fun writeAscii(s: String) = sb.write(s.toByteArray(StandardCharsets.ISO_8859_1))

        writeAscii("%PDF-1.5\n")
        writeAscii("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        writeAscii("2 0 obj\n<< /Type /Pages /Kids [ 3 0 R 4 0 R ] /Count 2 /MediaBox [ 0 0 612 792 ] >>\nendobj\n")
        writeAscii("3 0 obj\n<< /Type /Page /Parent 2 0 R /Annots [ 9 0 R ] >>\nendobj\n")
        writeAscii("4 0 obj\n<< /Type /Page /Parent 2 0 R >>\nendobj\n")
        writeAscii("10 0 obj\n<< /Type /ObjStm /N 1 /First ${header.length} /Length ${compBytes.size} /Filter /FlateDecode >>\nstream\n")
        sb.write(compBytes)
        writeAscii("\nendstream\nendobj\n%%EOF")
        return sb.toByteArray()
    }

    @Test
    fun parse_extractsDirectGoToNamedDestAndUriLinks() {
        val parsed = PdfLinkExtractor.parse(buildTestPdfWithLinks())
        assertNotNull(parsed)
        assertEquals(3, parsed!!.pageCount)

        val linksPage0 = parsed.getLinksForPage(0)
        assertEquals(3, linksPage0.size)

        // Direct internal link to page 1 (bottom-left y=[680..700] in 792h -> top-left y=[92..112])
        val directHit = PdfLinkExtractor.findLinkAt(linksPage0, 150f, 102f)
        assertNotNull(directHit)
        assertEquals(PdfLinkTarget.InternalPage(pageIndex = 1), directHit!!.target)
        assertEquals(92f, directHit.box.top, 0.01f)
        assertEquals(112f, directHit.box.bottom, 0.01f)

        // Named destination link to page 2 (bottom-left y=[640..660] -> top-left y=[132..152])
        val namedHit = PdfLinkExtractor.findLinkAt(linksPage0, 150f, 142f)
        assertNotNull(namedHit)
        assertEquals(PdfLinkTarget.InternalPage(pageIndex = 2), namedHit!!.target)

        // External URI link (bottom-left y=[500..520] -> top-left y=[272..292])
        val uriHit = PdfLinkExtractor.findLinkAt(linksPage0, 150f, 282f)
        assertNotNull(uriHit)
        assertEquals(PdfLinkTarget.ExternalUrl("https://pageloft.app/docs"), uriHit!!.target)

        // Non-link whitespace returns null
        assertNull(PdfLinkExtractor.findLinkAt(linksPage0, 50f, 50f))
    }

    @Test
    fun parse_unpacksFlateCompressedObjStmAnnotations() {
        val parsed = PdfLinkExtractor.parse(buildObjStmPdf())
        assertNotNull(parsed)
        val links = parsed!!.getLinksForPage(0)
        assertEquals(1, links.size)
        assertEquals(PdfLinkTarget.InternalPage(pageIndex = 1), links[0].target)
        assertTrue(links[0].box.contains(120f, 82f))
    }

    @Test
    fun transformPdfRectToPageBox_handlesCropBoxOriginAndRotation() {
        val boxRot90 = PdfLinkExtractor.transformPdfRectToPageBox(
            rx0 = 50f,
            ry0 = 100f,
            rx1 = 150f,
            ry1 = 200f,
            cropBox = floatArrayOf(10f, 20f, 610f, 820f),
            rotateDeg = 90
        )
        // u in [40..140], v in [80..180] -> rotated 90 CW: x=v=[80..180], y=u=[40..140]
        assertEquals(80f, boxRot90.left, 0.01f)
        assertEquals(180f, boxRot90.right, 0.01f)
        assertEquals(40f, boxRot90.top, 0.01f)
        assertEquals(140f, boxRot90.bottom, 0.01f)
    }
}
