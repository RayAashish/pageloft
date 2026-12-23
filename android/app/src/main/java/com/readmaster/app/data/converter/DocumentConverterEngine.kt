package com.readmaster.app.data.converter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Xml
import com.readmaster.app.data.model.DocumentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

enum class DocBlockType {
    TITLE,
    HEADING_1,
    HEADING_2,
    HEADING_3,
    PARAGRAPH,
    BULLET,
    QUOTE,
    CODE,
    DIVIDER
}

data class DocBlock(
    val type: DocBlockType,
    val text: String
)

data class ImportedDocumentResult(
    val title: String,
    val pdfFile: File,
    val pageCount: Int,
    val fileSize: Long,
    val contentHash: String,
    val sourceFormat: String
)

class DrmProtectedBookException(message: String) : Exception(message)

/**
 * Universal File-to-PDF Conversion Engine.
 * Normalizes PDFs, Markdown, Word (.docx/.doc/.rtf), Apple Books / EPUB (.epub/.ibooks),
 * HTML, source/text files, and images into app-cached multi-page PDFs inside `filesDir/pdfs/`
 * so the existing PDF curl, AndroidX Ink, OCR lookup, and link engines work uniformly across formats.
 */
object DocumentConverterEngine {

    private const val PAGE_WIDTH_PT = 595   // A4 width at 72 DPI
    private const val PAGE_HEIGHT_PT = 842  // A4 height at 72 DPI
    private const val MARGIN_X = 48f
    private const val MARGIN_TOP = 50f
    private const val MARGIN_BOTTOM = 48f

    fun getPdfsDirectory(context: Context): File {
        return File(context.filesDir, "pdfs").apply { if (!exists()) mkdirs() }
    }

    fun getLocalPdfFile(context: Context, docId: String): File {
        val safe = docId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(getPdfsDirectory(context), "${safe}.pdf")
    }

    /**
     * Ensures pre-v4 documents (which stored raw `content://` SAF URIs) are cached locally inside
     * `filesDir/pdfs/` so they can open reliably and sync cleanly across devices.
     */
    suspend fun ensureLocalPdfCached(context: Context, doc: DocumentEntity): File? = withContext(Dispatchers.IO) {
        val target = getLocalPdfFile(context, doc.id)
        if (target.exists() && target.length() > 0L) return@withContext target

        val uriStr = doc.uriString
        if (!uriStr.startsWith("content://")) {
            val file = File(uriStr)
            if (file.exists() && file.length() > 0L) {
                file.copyTo(target, overwrite = true)
                return@withContext target
            }
            return@withContext null
        }

        return@withContext try {
            val uri = Uri.parse(uriStr)
            context.contentResolver.openInputStream(uri)?.use { input ->
                val temp = File(target.parentFile, "${target.name}.tmp")
                FileOutputStream(temp).use { out -> input.copyTo(out) }
                if (temp.length() > 0L) {
                    if (target.exists()) target.delete()
                    temp.renameTo(target)
                    target
                } else {
                    temp.delete()
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun importUriAsPdf(
        context: Context,
        uri: Uri,
        docId: String,
        onStatus: (String) -> Unit = {}
    ): ImportedDocumentResult = withContext(Dispatchers.IO) {
        var displayName = "Document"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIdx != -1) {
                displayName = cursor.getString(nameIdx) ?: "Document"
            }
        }
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)
            .ifBlank { extensionFromMime(mime) }

        val destPdf = getLocalPdfFile(context, docId)
        val baseTitle = displayName.substringBeforeLast('.').ifBlank { displayName }

        val sourceFormat = when (ext) {
            "pdf" -> "PDF"
            "md", "markdown", "mdx" -> "MD"
            "docx" -> "DOCX"
            "doc" -> "DOC"
            "rtf" -> "RTF"
            "ibooks" -> "APPLE_BOOK"
            "epub" -> "EPUB"
            "fb2" -> "FB2"
            "html", "htm", "xhtml" -> "HTML"
            "png", "jpg", "jpeg", "webp", "bmp" -> "IMAGE"
            else -> ext.uppercase(Locale.US).ifBlank { "TXT" }
        }

        if (ext == "pdf" || mime == "application/pdf") {
            onStatus("Importing PDF...")
            context.contentResolver.openInputStream(uri)?.use { input ->
                val temp = File(destPdf.parentFile, "${destPdf.name}.tmp")
                FileOutputStream(temp).use { out -> input.copyTo(out) }
                if (destPdf.exists()) destPdf.delete()
                temp.renameTo(destPdf)
            } ?: error("Unable to open PDF stream")
        } else if (ext in setOf("png", "jpg", "jpeg", "webp", "bmp") || mime.startsWith("image/")) {
            onStatus("Converting image to PDF...")
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readBytes()
                renderImageBytesToPdf(bytes, destPdf)
            } ?: error("Unable to open image stream")
        } else {
            onStatus("Converting $sourceFormat to PDF...")
            val blocks: List<DocBlock> = when (ext) {
                "md", "markdown", "mdx" -> {
                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Unable to read Markdown file")
                    parseMarkdownToBlocks(raw, title = baseTitle)
                }
                "docx" -> {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        parseDocxStreamToBlocks(input, title = baseTitle)
                    } ?: error("Unable to read DOCX file")
                }
                "epub", "ibooks" -> {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        parseEpubStreamToBlocks(input, fallbackTitle = baseTitle)
                    } ?: error("Unable to read Apple Book / EPUB file")
                }
                "fb2" -> {
                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Unable to read FB2 book")
                    parseHtmlToBlocks(raw, title = baseTitle)
                }
                "doc" -> {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Unable to read DOC file")
                    parseLegacyDocBytesToBlocks(bytes, title = baseTitle)
                }
                "rtf" -> {
                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Unable to read RTF file")
                    parsePlainTextToBlocks(stripRtfToText(raw), title = baseTitle, monospace = false)
                }
                "html", "htm", "xhtml" -> {
                    val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("Unable to read HTML file")
                    parseHtmlToBlocks(raw, title = baseTitle)
                }
                else -> {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Unable to read file")
                    if (isLikelyPdfBytes(bytes)) {
                        destPdf.writeBytes(bytes)
                        emptyList()
                    } else if (isLikelyTextBytes(bytes)) {
                        val text = bytes.toString(StandardCharsets.UTF_8)
                        val isCode = ext in setOf("kt", "java", "py", "js", "ts", "json", "xml", "yaml", "yml", "csv", "tsv", "log", "c", "cpp", "rs", "go", "sh")
                        parsePlainTextToBlocks(text, title = baseTitle, monospace = isCode)
                    } else {
                        throw IllegalArgumentException("Unsupported binary format .$ext. Convert to PDF, DOCX, Markdown, EPUB/Apple Books, RTF, HTML, TXT, or Image.")
                    }
                }
            }

            if (blocks.isNotEmpty() || !destPdf.exists() || destPdf.length() == 0L) {
                renderBlocksToPdf(blocks.ifEmpty { listOf(DocBlock(DocBlockType.PARAGRAPH, "(Empty document)")) }, destPdf)
            }
        }

        val pageCount = countPdfPages(destPdf)
        val size = destPdf.length()
        val hash = computeSha256(destPdf)
        val finalTitle = if (ext == "pdf") displayName else "${baseTitle}.pdf"

        ImportedDocumentResult(
            title = finalTitle,
            pdfFile = destPdf,
            pageCount = pageCount,
            fileSize = size,
            contentHash = hash,
            sourceFormat = sourceFormat
        )
    }

    fun countPdfPages(pdfFile: File): Int {
        if (!pdfFile.exists() || pdfFile.length() == 0L) return 1
        return ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            val renderer = PdfRenderer(pfd)
            val count = renderer.pageCount.coerceAtLeast(1)
            renderer.close()
            count
        }
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16384)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun extensionFromMime(mime: String): String = when {
        mime.contains("pdf") -> "pdf"
        mime.contains("markdown") -> "md"
        mime.contains("wordprocessingml") -> "docx"
        mime.contains("msword") -> "doc"
        mime.contains("rtf") -> "rtf"
        mime.contains("epub") -> "epub"
        mime.contains("html") -> "html"
        mime.startsWith("image/") -> mime.substringAfter("image/").substringBefore('+')
        mime.startsWith("text/") -> "txt"
        else -> ""
    }

    private fun isLikelyPdfBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 5 &&
            bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
    }

    private fun isLikelyTextBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        val sampleLen = bytes.size.coerceAtMost(4096)
        var weirdControlCount = 0
        for (i in 0 until sampleLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0 || (b < 0x09) || (b in 0x0E..0x1F && b != 0x1B)) {
                weirdControlCount++
            }
        }
        return weirdControlCount.toFloat() / sampleLen < 0.03f
    }

    internal fun parseMarkdownToBlocks(markdown: String, title: String? = null): List<DocBlock> {
        val out = mutableListOf<DocBlock>()
        if (!title.isNullOrBlank()) {
            out.add(DocBlock(DocBlockType.TITLE, title))
        }
        val lines = markdown.replace("\r\n", "\n").split('\n')
        var inCode = false
        val codeBuf = StringBuilder()
        val paraBuf = StringBuilder()

        fun flushPara() {
            val text = cleanInlineMarkdown(paraBuf.toString().trim())
            if (text.isNotBlank()) {
                out.add(DocBlock(DocBlockType.PARAGRAPH, text))
            }
            paraBuf.clear()
        }

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                flushPara()
                if (inCode) {
                    val codeText = codeBuf.toString().trimEnd()
                    if (codeText.isNotEmpty()) out.add(DocBlock(DocBlockType.CODE, codeText))
                    codeBuf.clear()
                    inCode = false
                } else {
                    inCode = true
                }
                continue
            }
            if (inCode) {
                codeBuf.appendLine(rawLine)
                continue
            }
            if (trimmed.isEmpty()) {
                flushPara()
                continue
            }
            when {
                trimmed.matches(Regex("^(-{3,}|\\*{3,}|_{3,})$")) -> {
                    flushPara()
                    out.add(DocBlock(DocBlockType.DIVIDER, ""))
                }
                trimmed.startsWith("# ") -> {
                    flushPara()
                    out.add(DocBlock(DocBlockType.HEADING_1, cleanInlineMarkdown(trimmed.removePrefix("# ").trim())))
                }
                trimmed.startsWith("## ") -> {
                    flushPara()
                    out.add(DocBlock(DocBlockType.HEADING_2, cleanInlineMarkdown(trimmed.removePrefix("## ").trim())))
                }
                trimmed.startsWith("### ") || trimmed.startsWith("#### ") || trimmed.startsWith("##### ") || trimmed.startsWith("###### ") -> {
                    flushPara()
                    val headingText = trimmed.replaceFirst(Regex("^#{3,6}\\s+"), "").trim()
                    out.add(DocBlock(DocBlockType.HEADING_3, cleanInlineMarkdown(headingText)))
                }
                trimmed.startsWith(">") -> {
                    flushPara()
                    val quoteText = trimmed.removePrefix(">").trim()
                    if (quoteText.isNotBlank()) {
                        out.add(DocBlock(DocBlockType.QUOTE, cleanInlineMarkdown(quoteText)))
                    }
                }
                trimmed.matches(Regex("^[-*+]\\s+.*")) -> {
                    flushPara()
                    val item = trimmed.replaceFirst(Regex("^[-*+]\\s+"), "")
                    out.add(DocBlock(DocBlockType.BULLET, "• " + cleanInlineMarkdown(item)))
                }
                trimmed.matches(Regex("^\\d+[.)]\\s+.*")) -> {
                    flushPara()
                    out.add(DocBlock(DocBlockType.BULLET, cleanInlineMarkdown(trimmed)))
                }
                trimmed.startsWith("|") && trimmed.endsWith("|") -> {
                    flushPara()
                    if (!trimmed.replace(Regex("[|\\-:\\s]"), "").isEmpty()) {
                        val cells = trimmed.trim('|').split('|').joinToString("  |  ") { cleanInlineMarkdown(it.trim()) }
                        out.add(DocBlock(DocBlockType.CODE, cells))
                    }
                }
                else -> {
                    if (paraBuf.isNotEmpty()) paraBuf.append(' ')
                    paraBuf.append(trimmed)
                }
            }
        }
        if (inCode && codeBuf.isNotEmpty()) {
            out.add(DocBlock(DocBlockType.CODE, codeBuf.toString().trimEnd()))
        }
        flushPara()
        return out
    }

    private fun cleanInlineMarkdown(text: String): String {
        return text
            .replace(Regex("!\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            .replace(Regex("__([^_]+)__"), "$1")
            .replace(Regex("\\*([^*]+)\\*"), "$1")
            .replace(Regex("_([^_]+)_"), "$1")
            .replace(Regex("~~([^~]+)~~"), "$1")
    }

    internal fun parsePlainTextToBlocks(text: String, title: String? = null, monospace: Boolean = false): List<DocBlock> {
        val out = mutableListOf<DocBlock>()
        if (!title.isNullOrBlank()) {
            out.add(DocBlock(DocBlockType.TITLE, title))
        }
        val normalized = text.replace("\r\n", "\n")
        if (monospace) {
            // Chunk long code files cleanly into multi-line CODE blocks for smooth pagination
            val lines = normalized.split('\n')
            var idx = 0
            while (idx < lines.size) {
                val end = (idx + 24).coerceAtMost(lines.size)
                out.add(DocBlock(DocBlockType.CODE, lines.subList(idx, end).joinToString("\n")))
                idx = end
            }
            return out
        }

        val paragraphs = normalized.split(Regex("\n\\s*\n"))
        for (p in paragraphs) {
            val clean = p.trim()
            if (clean.isNotBlank()) {
                out.add(DocBlock(DocBlockType.PARAGRAPH, clean))
            }
        }
        return out
    }

    internal fun stripRtfToText(rtf: String): String {
        val sb = StringBuilder()
        var i = 0
        val n = rtf.length
        var skipGroupDepth = -1
        var depth = 0
        while (i < n) {
            val ch = rtf[i]
            when (ch) {
                '{' -> {
                    depth++
                    val lookahead = rtf.substring(i + 1, (i + 24).coerceAtMost(n))
                    if (skipGroupDepth == -1 && (
                            lookahead.startsWith("\\fonttbl") ||
                            lookahead.startsWith("\\colortbl") ||
                            lookahead.startsWith("\\stylesheet") ||
                            lookahead.startsWith("\\info") ||
                            lookahead.startsWith("\\pict") ||
                            lookahead.startsWith("\\*\\")
                        )
                    ) {
                        skipGroupDepth = depth
                    }
                    i++
                }
                '}' -> {
                    if (depth == skipGroupDepth) skipGroupDepth = -1
                    depth--
                    i++
                }
                '\\' -> {
                    i++
                    if (i >= n) break
                    val next = rtf[i]
                    if (next == '\'' && i + 2 < n) {
                        if (skipGroupDepth == -1) {
                            val hex = rtf.substring(i + 1, i + 3)
                            val code = hex.toIntOrNull(16)
                            if (code != null) sb.append(code.toChar())
                        }
                        i += 3
                    } else if (next == '\\' || next == '{' || next == '}') {
                        if (skipGroupDepth == -1) sb.append(next)
                        i++
                    } else if (next == '~') {
                        if (skipGroupDepth == -1) sb.append(' ')
                        i++
                    } else {
                        val wordStart = i
                        while (i < n && rtf[i].isLetter()) i++
                        val word = rtf.substring(wordStart, i)
                        val paramStart = i
                        if (i < n && rtf[i] == '-') i++
                        while (i < n && rtf[i].isDigit()) i++
                        val param = rtf.substring(paramStart, i).toIntOrNull()
                        if (i < n && rtf[i] == ' ') i++
                        if (skipGroupDepth == -1) {
                            when (word) {
                                "par", "line" -> sb.append("\n\n")
                                "tab" -> sb.append("    ")
                                "emdash" -> sb.append("—")
                                "endash" -> sb.append("–")
                                "u" -> if (param != null) sb.append(param.toChar())
                            }
                        }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (skipGroupDepth == -1) sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString()
    }

    internal fun parseDocxStreamToBlocks(input: InputStream, title: String? = null): List<DocBlock> {
        var docXmlBytes: ByteArray? = null
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name.equals("word/document.xml", ignoreCase = true)) {
                    docXmlBytes = zip.readBytes()
                    zip.closeEntry()
                    break
                }
                zip.closeEntry()
            }
        }
        val bytes = docXmlBytes ?: error("DOCX file does not contain word/document.xml")
        return parseDocxXmlToBlocks(ByteArrayInputStream(bytes), title)
    }

    internal fun parseDocxXmlToBlocks(xmlStream: InputStream, title: String? = null): List<DocBlock> {
        val out = mutableListOf<DocBlock>()
        if (!title.isNullOrBlank()) out.add(DocBlock(DocBlockType.TITLE, title))

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(xmlStream, "UTF-8")

        var inParagraph = false
        var pStyle = ""
        var isBullet = false
        val paraText = StringBuilder()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            val tag = parser.name?.substringAfter(':') ?: ""
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (tag) {
                        "p" -> {
                            inParagraph = true
                            pStyle = ""
                            isBullet = false
                            paraText.clear()
                        }
                        "pStyle" -> if (inParagraph) {
                            pStyle = parser.getAttributeValue(null, "w:val")
                                ?: parser.getAttributeValue(null, "val")
                                ?: ""
                        }
                        "numPr" -> if (inParagraph) {
                            isBullet = true
                        }
                        "tab" -> if (inParagraph) paraText.append("    ")
                        "br" -> if (inParagraph) paraText.append('\n')
                        "t" -> if (inParagraph) {
                            paraText.append(parser.nextText())
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (tag == "p" && inParagraph) {
                        val content = paraText.toString().trim()
                        if (content.isNotEmpty()) {
                            val lower = pStyle.lowercase(Locale.US)
                            val blockType = when {
                                lower.contains("title") -> DocBlockType.TITLE
                                lower.contains("heading1") || lower == "1" -> DocBlockType.HEADING_1
                                lower.contains("heading2") || lower == "2" -> DocBlockType.HEADING_2
                                lower.contains("heading") -> DocBlockType.HEADING_3
                                isBullet -> DocBlockType.BULLET
                                else -> DocBlockType.PARAGRAPH
                            }
                            val finalText = if (isBullet) "• $content" else content
                            out.add(DocBlock(blockType, finalText))
                        }
                        inParagraph = false
                    }
                }
            }
            event = parser.next()
        }
        return out
    }

    internal fun parseEpubStreamToBlocks(input: InputStream, fallbackTitle: String? = null): List<DocBlock> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && entry.size < 32 * 1024 * 1024) {
                    entries[entry.name] = zip.readBytes()
                }
                zip.closeEntry()
            }
        }

        // Check Apple FairPlay / Adobe DRM indicators cleanly without bypassing any DRM
        val encXml = entries["META-INF/encryption.xml"]?.toString(StandardCharsets.UTF_8).orEmpty()
        if (entries.containsKey("iTunesMetadata.plist") && entries.keys.any { it.endsWith(".sinf", ignoreCase = true) } ||
            encXml.contains("http://www.w3.org/2001/04/xmlenc#", ignoreCase = true) &&
            !encXml.contains("FontMangling", ignoreCase = true) &&
            entries.containsKey("META-INF/rights.xml")
        ) {
            throw DrmProtectedBookException("This Apple Books / EPUB file uses FairPlay or ADEPT DRM encryption. Only DRM-free EPUB / iBooks files can be converted to PDF.")
        }

        val containerXml = entries["META-INF/container.xml"]?.toString(StandardCharsets.UTF_8)
        val opfPath = containerXml?.let {
            Regex("full-path\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)
        } ?: entries.keys.firstOrNull { it.endsWith(".opf", ignoreCase = true) }

        val chapterPaths = mutableListOf<String>()
        var bookTitle = fallbackTitle.orEmpty()

        if (opfPath != null && entries.containsKey(opfPath)) {
            val opfDir = opfPath.substringBeforeLast('/', "")
            val opfXml = entries[opfPath]!!.toString(StandardCharsets.UTF_8)
            Regex("<dc:title[^>]*>([^<]+)</dc:title>", RegexOption.IGNORE_CASE)
                .find(opfXml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.let {
                    bookTitle = decodeHtmlEntities(it)
                }

            val manifest = HashMap<String, String>()
            Regex("<item\\b([^>]+)/?>", RegexOption.IGNORE_CASE).findAll(opfXml).forEach { m ->
                val attrs = m.groupValues[1]
                val id = Regex("\\bid\\s*=\\s*[\"']([^\"']+)[\"']").find(attrs)?.groupValues?.get(1)
                val href = Regex("\\bhref\\s*=\\s*[\"']([^\"']+)[\"']").find(attrs)?.groupValues?.get(1)
                val mediaType = Regex("\\bmedia-type\\s*=\\s*[\"']([^\"']+)[\"']").find(attrs)?.groupValues?.get(1).orEmpty()
                if (id != null && href != null && (mediaType.contains("html", true) || href.endsWith("html", true) || href.endsWith("htm", true))) {
                    val resolved = if (opfDir.isBlank()) href else "$opfDir/$href"
                    manifest[id] = resolved
                }
            }

            Regex("<itemref\\b([^>]+)/?>", RegexOption.IGNORE_CASE).findAll(opfXml).forEach { m ->
                val idref = Regex("\\bidref\\s*=\\s*[\"']([^\"']+)[\"']").find(m.groupValues[1])?.groupValues?.get(1)
                val path = idref?.let { manifest[it] }
                if (path != null && entries.containsKey(path)) {
                    chapterPaths.add(path)
                }
            }
        }

        if (chapterPaths.isEmpty()) {
            entries.keys.filter {
                it.endsWith(".xhtml", true) || it.endsWith(".html", true) || it.endsWith(".htm", true)
            }.sorted().forEach { chapterPaths.add(it) }
        }

        val blocks = mutableListOf<DocBlock>()
        if (bookTitle.isNotBlank()) {
            blocks.add(DocBlock(DocBlockType.TITLE, bookTitle))
        }

        for (chapPath in chapterPaths) {
            val html = entries[chapPath]?.toString(StandardCharsets.UTF_8) ?: continue
            blocks.addAll(parseHtmlToBlocks(html, title = null))
            blocks.add(DocBlock(DocBlockType.DIVIDER, ""))
        }

        if (blocks.size <= 1) {
            throw DrmProtectedBookException("No readable chapters found in this EPUB / Apple Books archive (it may be DRM-protected or image-only).")
        }
        return blocks
    }

    internal fun parseHtmlToBlocks(html: String, title: String? = null): List<DocBlock> {
        val out = mutableListOf<DocBlock>()
        if (!title.isNullOrBlank()) out.add(DocBlock(DocBlockType.TITLE, title))

        var cleaned = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?is)<head[^>]*>.*?</head>"), " ")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")

        // Tag semantic blocks using markers before stripping tags
        cleaned = cleaned
            .replace(Regex("(?is)<h1[^>]*>(.*?)</h1>")) { "\n@@H1@@" + stripTags(it.groupValues[1]) + "\n" }
            .replace(Regex("(?is)<h2[^>]*>(.*?)</h2>")) { "\n@@H2@@" + stripTags(it.groupValues[1]) + "\n" }
            .replace(Regex("(?is)<h[3-6][^>]*>(.*?)</h[3-6]>")) { "\n@@H3@@" + stripTags(it.groupValues[1]) + "\n" }
            .replace(Regex("(?is)<title[^>]*>(.*?)</title>")) { "\n@@H1@@" + stripTags(it.groupValues[1]) + "\n" }
            .replace(Regex("(?is)<blockquote[^>]*>(.*?)</blockquote>")) { "\n@@QUOTE@@" + stripTags(it.groupValues[1]) + "\n" }
            .replace(Regex("(?is)<pre[^>]*>(.*?)</pre>")) { "\n@@CODE@@" + stripTags(it.groupValues[1]).replace('\n', '⏎') + "\n" }
            .replace(Regex("(?is)<li[^>]*>(.*?)</li>")) { "\n@@LI@@" + stripTags(it.groupValues[1]) + "\n" }
            .replace(Regex("(?is)</?(p|div|section|article|tr|section-title|subtitle)[^>]*>"), "\n")

        val stripped = stripTags(cleaned)
        stripped.split('\n').forEach { rawLine ->
            val line = decodeHtmlEntities(rawLine).trim()
            if (line.isBlank()) return@forEach
            when {
                line.startsWith("@@H1@@") -> {
                    val t = line.removePrefix("@@H1@@").trim()
                    if (t.isNotBlank()) out.add(DocBlock(DocBlockType.HEADING_1, t))
                }
                line.startsWith("@@H2@@") -> {
                    val t = line.removePrefix("@@H2@@").trim()
                    if (t.isNotBlank()) out.add(DocBlock(DocBlockType.HEADING_2, t))
                }
                line.startsWith("@@H3@@") -> {
                    val t = line.removePrefix("@@H3@@").trim()
                    if (t.isNotBlank()) out.add(DocBlock(DocBlockType.HEADING_3, t))
                }
                line.startsWith("@@QUOTE@@") -> {
                    val t = line.removePrefix("@@QUOTE@@").trim()
                    if (t.isNotBlank()) out.add(DocBlock(DocBlockType.QUOTE, t))
                }
                line.startsWith("@@CODE@@") -> {
                    val t = line.removePrefix("@@CODE@@").replace('⏎', '\n').trim()
                    if (t.isNotBlank()) out.add(DocBlock(DocBlockType.CODE, t))
                }
                line.startsWith("@@LI@@") -> {
                    val t = line.removePrefix("@@LI@@").trim()
                    if (t.isNotBlank()) out.add(DocBlock(DocBlockType.BULLET, "• $t"))
                }
                else -> out.add(DocBlock(DocBlockType.PARAGRAPH, line))
            }
        }
        return out
    }

    private fun stripTags(input: String): String {
        return input.replace(Regex("<[^>]+>"), " ").replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
    }

    internal fun decodeHtmlEntities(input: String): String {
        return input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&rsquo;", "’")
            .replace("&lsquo;", "‘")
            .replace("&rdquo;", "”")
            .replace("&ldquo;", "“")
            .replace("&hellip;", "…")
            .replace(Regex("&#(\\d+);")) { m ->
                val cp = m.groupValues[1].toIntOrNull()
                if (cp != null && cp > 0) String(Character.toChars(cp)) else m.value
            }
            .replace(Regex("&#x([0-9a-fA-F]+);")) { m ->
                val cp = m.groupValues[1].toIntOrNull(16)
                if (cp != null && cp > 0) String(Character.toChars(cp)) else m.value
            }
    }

    private fun parseLegacyDocBytesToBlocks(bytes: ByteArray, title: String?): List<DocBlock> {
        // Legacy Word .doc stores ASCII/UTF-16LE runs inside binary streams
        val utf16 = bytes.toString(StandardCharsets.UTF_16LE)
        val unicodeChunks = Regex("[\\p{L}\\p{N}\\p{Punct}\\s]{12,}").findAll(utf16)
            .map { it.value.trim() }
            .filter { ch -> ch.count { it.isLetterOrDigit() } > ch.length / 3 }
            .toList()

        val extracted = if (unicodeChunks.sumOf { it.length } > 80) {
            unicodeChunks.joinToString("\n\n")
        } else {
            val ascii = bytes.toString(StandardCharsets.ISO_8859_1)
            Regex("[\\x20-\\x7E\\r\\n\\t]{16,}").findAll(ascii)
                .map { it.value.trim() }
                .filter { ch -> !ch.contains("Microsoft Word") && ch.count { it.isLetter() } > ch.length / 3 }
                .joinToString("\n\n")
        }
        return parsePlainTextToBlocks(
            extracted.ifBlank { "Unable to extract clean text from legacy binary .doc file. Please re-save as .docx or .pdf for full formatting." },
            title = title
        )
    }

    private fun renderImageBytesToPdf(bytes: ByteArray, destPdf: File) {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        var sample = 1
        while (opts.outWidth / sample > 2400 || opts.outHeight / sample > 3200) {
            sample *= 2
        }
        val bmpOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bmpOpts)
            ?: error("Unable to decode image")

        val pdf = PdfDocument()
        try {
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH_PT, PAGE_HEIGHT_PT, 1).create()
            val page = pdf.startPage(pageInfo)
            val canvas = page.canvas
            canvas.drawColor(Color.WHITE)

            val maxW = PAGE_WIDTH_PT - 32f
            val maxH = PAGE_HEIGHT_PT - 32f
            val scale = minOf(maxW / bmp.width.toFloat(), maxH / bmp.height.toFloat())
            val drawW = bmp.width * scale
            val drawH = bmp.height * scale
            val left = (PAGE_WIDTH_PT - drawW) / 2f
            val top = (PAGE_HEIGHT_PT - drawH) / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), paint)
            pdf.finishPage(page)

            val temp = File(destPdf.parentFile, "${destPdf.name}.tmp")
            FileOutputStream(temp).use { out -> pdf.writeTo(out) }
            if (destPdf.exists()) destPdf.delete()
            temp.renameTo(destPdf)
        } finally {
            bmp.recycle()
            pdf.close()
        }
    }

    private fun renderBlocksToPdf(blocks: List<DocBlock>, destPdf: File) {
        val contentWidth = (PAGE_WIDTH_PT - MARGIN_X * 2f).toInt()
        val maxY = PAGE_HEIGHT_PT - MARGIN_BOTTOM

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val h1Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E1B4B")
            textSize = 15.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val h2Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#312E81")
            textSize = 13.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val h3Paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 11f
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        }
        val quotePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            textSize = 10.5f
            typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        }
        val codePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
        }
        val codeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            style = Paint.Style.FILL
        }
        val quoteBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6366F1")
            strokeWidth = 3f
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            strokeWidth = 1f
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 8.5f
            textAlign = Paint.Align.CENTER
        }

        val pdf = PdfDocument()
        try {
            var pageNumber = 1
            var currentPage = pdf.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH_PT, PAGE_HEIGHT_PT, pageNumber).create())
            var canvas: Canvas = currentPage.canvas
            canvas.drawColor(Color.WHITE)
            var cursorY = MARGIN_TOP

            fun finishAndStartNewPage() {
                canvas.drawText("Page $pageNumber", PAGE_WIDTH_PT / 2f, PAGE_HEIGHT_PT - 20f, footerPaint)
                pdf.finishPage(currentPage)
                pageNumber++
                currentPage = pdf.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH_PT, PAGE_HEIGHT_PT, pageNumber).create())
                canvas = currentPage.canvas
                canvas.drawColor(Color.WHITE)
                cursorY = MARGIN_TOP
            }

            for (block in blocks) {
                if (block.type == DocBlockType.DIVIDER) {
                    if (cursorY + 18f > maxY) finishAndStartNewPage()
                    canvas.drawLine(MARGIN_X, cursorY + 8f, PAGE_WIDTH_PT - MARGIN_X, cursorY + 8f, dividerPaint)
                    cursorY += 18f
                    continue
                }

                val paint = when (block.type) {
                    DocBlockType.TITLE -> titlePaint
                    DocBlockType.HEADING_1 -> h1Paint
                    DocBlockType.HEADING_2 -> h2Paint
                    DocBlockType.HEADING_3 -> h3Paint
                    DocBlockType.PARAGRAPH, DocBlockType.BULLET -> bodyPaint
                    DocBlockType.QUOTE -> quotePaint
                    DocBlockType.CODE -> codePaint
                    DocBlockType.DIVIDER -> bodyPaint
                }

                val indentLeft = when (block.type) {
                    DocBlockType.BULLET -> 12f
                    DocBlockType.QUOTE -> 16f
                    DocBlockType.CODE -> 10f
                    else -> 0f
                }
                val layoutWidth = (contentWidth - indentLeft.toInt() - (if (block.type == DocBlockType.CODE) 10 else 0)).coerceAtLeast(120)
                val lineMult = if (block.type == DocBlockType.CODE) 1.25f else 1.38f

                val displayText = block.text.replace("\t", "    ")
                val staticLayout = StaticLayout.Builder
                    .obtain(displayText, 0, displayText.length, paint, layoutWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(0f, lineMult)
                    .setIncludePad(false)
                    .build()

                val topSpacing = when (block.type) {
                    DocBlockType.TITLE -> 4f
                    DocBlockType.HEADING_1 -> 12f
                    DocBlockType.HEADING_2 -> 10f
                    DocBlockType.HEADING_3 -> 8f
                    else -> 4f
                }
                val bottomSpacing = when (block.type) {
                    DocBlockType.TITLE -> 14f
                    DocBlockType.HEADING_1 -> 6f
                    DocBlockType.HEADING_2 -> 5f
                    DocBlockType.CODE -> 10f
                    else -> 8f
                }

                cursorY += topSpacing
                if (cursorY + 24f > maxY) {
                    finishAndStartNewPage()
                }

                // Draw per-line across page boundaries cleanly so tall blocks never clip!
                var startLine = 0
                while (startLine < staticLayout.lineCount) {
                    var endLine = startLine
                    while (endLine < staticLayout.lineCount) {
                        val lineBottom = staticLayout.getLineBottom(endLine) - staticLayout.getLineTop(startLine)
                        if (cursorY + lineBottom > maxY) break
                        endLine++
                    }
                    if (endLine == startLine) {
                        finishAndStartNewPage()
                        continue
                    }

                    val sliceTop = staticLayout.getLineTop(startLine).toFloat()
                    val sliceBottom = staticLayout.getLineBottom(endLine - 1).toFloat()
                    val sliceHeight = sliceBottom - sliceTop

                    if (block.type == DocBlockType.CODE) {
                        canvas.drawRoundRect(
                            MARGIN_X,
                            cursorY - 4f,
                            PAGE_WIDTH_PT - MARGIN_X,
                            cursorY + sliceHeight + 4f,
                            6f,
                            6f,
                            codeBgPaint
                        )
                    } else if (block.type == DocBlockType.QUOTE) {
                        canvas.drawLine(
                            MARGIN_X + 6f,
                            cursorY,
                            MARGIN_X + 6f,
                            cursorY + sliceHeight,
                            quoteBarPaint
                        )
                    }

                    for (lineIdx in startLine until endLine) {
                        val lineStr = displayText.substring(staticLayout.getLineStart(lineIdx), staticLayout.getLineEnd(lineIdx)).trimEnd('\n')
                        val baselineY = cursorY + (staticLayout.getLineBaseline(lineIdx) - sliceTop)
                        canvas.drawText(lineStr, MARGIN_X + indentLeft, baselineY, paint)
                    }

                    cursorY += sliceHeight
                    startLine = endLine
                    if (startLine < staticLayout.lineCount) {
                        finishAndStartNewPage()
                    }
                }
                cursorY += bottomSpacing
            }

            canvas.drawText("Page $pageNumber", PAGE_WIDTH_PT / 2f, PAGE_HEIGHT_PT - 20f, footerPaint)
            pdf.finishPage(currentPage)

            val temp = File(destPdf.parentFile, "${destPdf.name}.tmp")
            FileOutputStream(temp).use { out -> pdf.writeTo(out) }
            if (destPdf.exists()) destPdf.delete()
            temp.renameTo(destPdf)
        } finally {
            pdf.close()
        }
    }
}
