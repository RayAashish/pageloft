package com.readmaster.app.data.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentConverterTest {

    @Test
    fun parseMarkdownToBlocks_parsesHeadingsCodeQuotesListsAndInlineMarkup() {
        val md = """
            # Chapter One
            
            This has **bold** text and a [reference](https://example.com).
            
            > Stay focused and read daily.
            
            - First bullet
            - Second bullet
            
            ```kotlin
            val x = 42
            ```
            
            ---
        """.trimIndent()

        val blocks = DocumentConverterEngine.parseMarkdownToBlocks(md, title = "Study Guide")
        assertEquals(DocBlockType.TITLE, blocks[0].type)
        assertEquals("Study Guide", blocks[0].text)
        assertTrue(blocks.any { it.type == DocBlockType.HEADING_1 && it.text == "Chapter One" })
        assertTrue(blocks.any { it.type == DocBlockType.PARAGRAPH && it.text == "This has bold text and a reference." })
        assertTrue(blocks.any { it.type == DocBlockType.QUOTE && it.text == "Stay focused and read daily." })
        assertTrue(blocks.any { it.type == DocBlockType.BULLET && it.text == "• First bullet" })
        assertTrue(blocks.any { it.type == DocBlockType.CODE && it.text == "val x = 42" })
        assertTrue(blocks.any { it.type == DocBlockType.DIVIDER })
    }

    @Test
    fun stripRtfToText_stripsControlGroupsAndPreservesParagraphs() {
        val rtf = """{\rtf1\ansi{\fonttbl\f0 Arial;}{\colortbl;\red0\green0\blue0;}Hello \b World\b0\par Second line\tab tabbed \u8212 ?}"""
        val plain = DocumentConverterEngine.stripRtfToText(rtf)
        assertTrue(plain.contains("Hello World"))
        assertTrue(plain.contains("Second line    tabbed"))
    }

    @Test
    fun parseHtmlToBlocks_extractsStructureAndDecodesEntities() {
        val html = """
            <html>
              <head><style>body{color:black}</style></head>
              <body>
                <h1>Intro &amp; Setup</h1>
                <p>It&#8217;s a great day &mdash; read on.</p>
                <blockquote>Consistency compounds.</blockquote>
                <ul><li>Step 1</li></ul>
              </body>
            </html>
        """.trimIndent()
        val blocks = DocumentConverterEngine.parseHtmlToBlocks(html)
        assertEquals(DocBlockType.HEADING_1, blocks[0].type)
        assertEquals("Intro & Setup", blocks[0].text)
        assertEquals(DocBlockType.PARAGRAPH, blocks[1].type)
        assertEquals("It’s a great day — read on.", blocks[1].text)
        assertEquals(DocBlockType.QUOTE, blocks[2].type)
        assertEquals(DocBlockType.BULLET, blocks[3].type)
    }

    @Test
    fun parseEpubStreamToBlocks_followsOpfSpineOrder() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            fun addEntry(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(StandardCharsets.UTF_8))
                zip.closeEntry()
            }
            addEntry(
                "META-INF/container.xml",
                """<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>"""
            )
            addEntry(
                "OEBPS/content.opf",
                """
                <package>
                  <metadata><dc:title>My Book</dc:title></metadata>
                  <manifest>
                    <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="c2"/>
                    <itemref idref="c1"/>
                  </spine>
                </package>
                """.trimIndent()
            )
            addEntry("OEBPS/ch1.xhtml", "<html><body><h1>Second In Spine</h1></body></html>")
            addEntry("OEBPS/ch2.xhtml", "<html><body><h1>First In Spine</h1></body></html>")
        }

        val blocks = DocumentConverterEngine.parseEpubStreamToBlocks(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(DocBlockType.TITLE, blocks[0].type)
        assertEquals("My Book", blocks[0].text)
        val headings = blocks.filter { it.type == DocBlockType.HEADING_1 }.map { it.text }
        assertEquals(listOf("First In Spine", "Second In Spine"), headings)
    }

    @Test(expected = DrmProtectedBookException::class)
    fun parseEpubStreamToBlocks_rejectsAppleFairPlayDrmCleanly() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("iTunesMetadata.plist"))
            zip.write("<plist/>".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("SC_Info/book.sinf"))
            zip.write("encrypted".toByteArray())
            zip.closeEntry()
        }
        DocumentConverterEngine.parseEpubStreamToBlocks(ByteArrayInputStream(baos.toByteArray()))
    }
}
