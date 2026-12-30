package com.readmaster.app.data.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.ink.brush.Brush
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.storage.StrokeInputBatchSerialization
import androidx.ink.strokes.ImmutableStrokeInputBatch
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import com.readmaster.app.data.converter.DocumentConverterEngine
import com.readmaster.app.data.db.ReadMasterDatabase
import com.readmaster.app.data.model.DocumentEntity
import com.readmaster.app.data.model.FolderEntity
import com.readmaster.app.data.storage.StrokeStorage
import com.readmaster.app.engine.canvas.VectorStrokeRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
data class InkflowRemoteFolder(
    val folderId: String,
    val parentFolderId: String? = null,
    val name: String,
    val colorHex: String? = null,
    val isPinned: Boolean = false,
    val createdAt: Long = 0L,
    val modifiedAt: Long = 0L,
    val iconKey: String? = null
)

@Serializable
data class InkflowRemoteNotebook(
    val notebookId: String,
    val folderId: String? = null,
    val title: String,
    val pageCount: Int = 1,
    val isStarred: Boolean = false,
    val createdAt: Long = 0L,
    val modifiedAt: Long = 0L,
    val iconKey: String? = null,
    val lastPageIndex: Int = 0,
    val pageLayoutMode: String = "NOTEBOOK_A4"
)

@Serializable
data class InkflowRemotePage(
    val pageId: String,
    val notebookId: String,
    val pageIndex: Int,
    val title: String = "",
    val template: String = "GRID",
    val strokeCount: Int = 0,
    val createdAt: Long = 0L,
    val modifiedAt: Long = 0L,
    val isDeleted: Boolean = false
)

@Serializable
data class InkflowRemoteSnapshot(
    val version: Int = 1,
    val updatedAt: Long = 0L,
    val deviceId: String = "",
    val folders: List<InkflowRemoteFolder> = emptyList(),
    val notebooks: List<InkflowRemoteNotebook> = emptyList(),
    val pages: List<InkflowRemotePage> = emptyList()
)

@Serializable
data class InkflowDeltaEntry(
    val rev: Long,
    val obj_key: String,
    val op: String,
    val sha256: String? = null,
    val size_bytes: Long = 0L,
    val updated_at: Long = 0L
)

@Serializable
data class InkflowDeltaResponse(
    val currentRev: Long = 0L,
    val changes: List<InkflowDeltaEntry> = emptyList(),
    val hasMore: Boolean = false
)

@Serializable
data class InkflowLocalDocMeta(
    val notebookId: String,
    val orderedPageIds: List<String> = emptyList(),
    val pageHashes: List<String> = emptyList(),
    val renderVersion: Int = 1
)

@Serializable
data class InkflowSyncState(
    val currentRev: Long = 0L,
    val objHashes: Map<String, String> = emptyMap(),
    val lastSyncMs: Long = 0L
)

data class InkflowParsedImage(
    val id: String,
    val type: String,
    val assetRef: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val rotation: Float,
    val zIndex: Int
)

data class InkflowParsedTextBox(
    val text: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val fontSizeSp: Float,
    val isBold: Boolean,
    val textColorArgb: Int,
    val isFilled: Boolean,
    val fillColorArgb: Int
)

data class InkflowParsedPage(
    val version: Int,
    val pageId: String,
    val notebookId: String,
    val pageIndex: Int,
    val title: String,
    val templateOrdinal: Int,
    val strokes: List<Stroke>,
    val isNeonFlags: List<Boolean>,
    val images: List<InkflowParsedImage>,
    val textBoxes: List<InkflowParsedTextBox>
)

data class InkflowSyncResult(
    val totalNotebooks: Int = 0,
    val updatedNotebooks: Int = 0,
    val remappedDocs: Int = 0,
    val currentRev: Long = 0L
)

@Serializable
private data class WireCanvasImageJson(
    val id: String = "",
    val type: String = "image",
    val assetRef: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 400f,
    val height: Float = 300f,
    val rotation: Float = 0f,
    val zIndex: Int = 0
)

@Serializable
private data class WireCanvasTextBoxJson(
    val text: String = "",
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 280f,
    val height: Float = 90f,
    val fontSizeSp: Float = 18f,
    val isBold: Boolean = false,
    val textColorArgb: Int = -16777216,
    val isFilled: Boolean = false,
    val fillColorArgb: Int = 0
)

class InkflowUnauthorizedException(message: String) : Exception(message)

/**
 * Strictly read-only Inkflow Cloudflare R2 bridge for PageLoft Android.
 * Synchronizes Inkflow notebooks into a dedicated "Inkflow" folder as native vector PDFs,
 * preserving PageLoft pen strokes & highlights across page additions/reordering without ever
 * mutating original Inkflow notes.
 */
object InkflowSyncEngine {

    const val WORKER_BASE_URL = "https://inkflow-sync.inkflow-sync-worker.workers.dev"
    const val INKFLOW_ROOT_FOLDER_ID = "folder_inkflow_root"

    private const val INKPAGE_MAGIC = 0x494E4B31
    private const val MAX_SUPPORTED_VERSION = 4
    private const val BRUSH_HIGHLIGHTER: Byte = 1
    private const val BRUSH_MARKER: Byte = 2
    private const val BRUSH_NEON_GLOW: Byte = 3
    private const val ENCODING_NATIVE_INK_PROTO: Byte = 0

    private const val A4_W = 2100f
    private const val A4_H = 2970f
    private const val PDF_W = 1050
    private const val PDF_H = 1485
    private const val CURRENT_RENDER_VERSION = 3

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun parseInkPageBytes(bytes: ByteArray, verifyChecksum: Boolean = true): InkflowParsedPage {
        require(bytes.size >= 8) { "Invalid .inkpage payload: too short (${bytes.size} bytes)" }
        val bb = ByteBuffer.wrap(bytes)
        val magic = bb.int
        require(magic == INKPAGE_MAGIC) { "Invalid .inkpage magic 0x${Integer.toHexString(magic)}" }
        val version = bb.int
        require(version in 1..MAX_SUPPORTED_VERSION) { "Unsupported .inkpage version $version" }

        val payloadBytes = if (version >= 3) {
            require(bytes.size >= 16) { "Missing CRC32 trailer in v$version .inkpage" }
            val contentLen = bytes.size - 8
            val expectedCrc = ByteBuffer.wrap(bytes, contentLen, 8).long
            val computedCrc = CRC32().apply { update(bytes, 0, contentLen) }.value
            if (verifyChecksum && expectedCrc != computedCrc) {
                throw IllegalStateException("Corrupted .inkpage CRC32 ($expectedCrc != $computedCrc)")
            }
            bytes.copyOfRange(0, contentLen)
        } else {
            bytes
        }

        val dataIn = DataInputStream(ByteArrayInputStream(payloadBytes))
        dataIn.readInt()
        dataIn.readInt()

        val pageId = dataIn.readUTF()
        val notebookId = dataIn.readUTF()
        val pageIndex = dataIn.readInt()
        val title = dataIn.readUTF()
        val templateOrdinal = dataIn.readInt()
        dataIn.readLong() // createdAt
        dataIn.readLong() // modifiedAt

        val strokeCount = dataIn.readInt()
        val strokes = ArrayList<Stroke>(strokeCount)
        val neonFlags = ArrayList<Boolean>(strokeCount)
        val seenIds = HashSet<String>()

        for (i in 0 until strokeCount) {
            val strokeId: String
            val brushFamily: BrushFamily
            val colorArgb: Int
            val size: Float
            val epsilon: Float
            var isNeon = false

            if (version >= 3) {
                strokeId = dataIn.readUTF()
                val familyId = dataIn.readByte()
                isNeon = (familyId == BRUSH_NEON_GLOW)
                brushFamily = when (familyId) {
                    BRUSH_HIGHLIGHTER -> StockBrushes.highlighter()
                    BRUSH_MARKER -> StockBrushes.marker()
                    else -> StockBrushes.pressurePen()
                }
                colorArgb = dataIn.readInt()
                size = dataIn.readFloat()
                epsilon = dataIn.readFloat()
            } else if (version == 2) {
                strokeId = "v2_$i"
                val familyId = dataIn.readByte()
                brushFamily = when (familyId) {
                    BRUSH_HIGHLIGHTER -> StockBrushes.highlighter()
                    BRUSH_MARKER -> StockBrushes.marker()
                    else -> StockBrushes.pressurePen()
                }
                colorArgb = dataIn.readInt()
                size = dataIn.readFloat()
                epsilon = dataIn.readFloat()
            } else {
                strokeId = "v1_$i"
                colorArgb = dataIn.readInt()
                size = dataIn.readFloat()
                epsilon = dataIn.readFloat()
                val alpha = (colorArgb ushr 24) and 0xFF
                brushFamily = if (alpha <= 0x80) StockBrushes.highlighter() else StockBrushes.pressurePen()
            }

            val encoding = dataIn.readByte()
            val len = dataIn.readInt()
            val strokePayload = ByteArray(len)
            dataIn.readFully(strokePayload)

            val resolvedId = strokeId.ifEmpty { "stroke_${i}_${colorArgb}_${len}" }
            if (!seenIds.add(resolvedId)) continue

            val inputs: ImmutableStrokeInputBatch = if (encoding == ENCODING_NATIVE_INK_PROTO) {
                runCatching {
                    StrokeInputBatchSerialization.decode(ByteArrayInputStream(strokePayload))
                }.getOrElse { MutableStrokeInputBatch().toImmutable() }
            } else {
                val rawIn = DataInputStream(ByteArrayInputStream(strokePayload))
                val ptCount = rawIn.readInt()
                val batch = MutableStrokeInputBatch()
                for (p in 0 until ptCount) {
                    val x = rawIn.readFloat()
                    val y = rawIn.readFloat()
                    val elapsed = rawIn.readLong()
                    val toolVal = rawIn.readInt()
                    val unitLen = rawIn.readFloat()
                    val pressure = rawIn.readFloat()
                    val tilt = rawIn.readFloat()
                    val orientation = rawIn.readFloat()
                    batch.add(
                        InputToolType.fromInt(toolVal),
                        x, y, elapsed, unitLen,
                        pressure.coerceIn(0.01f, 1.0f),
                        tilt.coerceIn(0f, 1.57f),
                        orientation
                    )
                }
                batch.toImmutable()
            }

            if (inputs.size > 0) {
                val adaptedColor = adaptNeutralInkForPdfPaper(
                    colorArgb = colorArgb,
                    isHighlighter = brushFamily == StockBrushes.highlighter(),
                    isNeon = isNeon
                )
                val brush = Brush.createWithColorIntArgb(
                    brushFamily,
                    adaptedColor,
                    size.coerceAtLeast(1f),
                    epsilon.coerceAtLeast(0.05f)
                )
                strokes.add(Stroke(brush, inputs))
                neonFlags.add(isNeon)
            }
        }

        val images = mutableListOf<InkflowParsedImage>()
        val textBoxes = mutableListOf<InkflowParsedTextBox>()
        if (version >= 4 && dataIn.available() > 0) {
            runCatching {
                val imgCount = dataIn.readInt()
                for (i in 0 until imgCount) {
                    val decoded = json.decodeFromString<WireCanvasImageJson>(dataIn.readUTF())
                    if (decoded.assetRef.isNotEmpty()) {
                        images.add(
                            InkflowParsedImage(
                                id = decoded.id.ifEmpty { "img_$i" },
                                type = decoded.type,
                                assetRef = decoded.assetRef,
                                x = decoded.x,
                                y = decoded.y,
                                width = decoded.width,
                                height = decoded.height,
                                rotation = decoded.rotation,
                                zIndex = decoded.zIndex
                            )
                        )
                    }
                }
                if (dataIn.available() > 0) {
                    val tbCount = dataIn.readInt()
                    for (i in 0 until tbCount) {
                        val decoded = json.decodeFromString<WireCanvasTextBoxJson>(dataIn.readUTF())
                        textBoxes.add(
                            InkflowParsedTextBox(
                                text = decoded.text,
                                x = decoded.x,
                                y = decoded.y,
                                width = decoded.width,
                                height = decoded.height,
                                fontSizeSp = decoded.fontSizeSp,
                                isBold = decoded.isBold,
                                textColorArgb = decoded.textColorArgb,
                                isFilled = decoded.isFilled,
                                fillColorArgb = decoded.fillColorArgb
                            )
                        )
                    }
                }
            }
        }

        return InkflowParsedPage(
            version = version,
            pageId = pageId,
            notebookId = notebookId,
            pageIndex = pageIndex,
            title = title,
            templateOrdinal = templateOrdinal,
            strokes = strokes,
            isNeonFlags = neonFlags,
            images = images,
            textBoxes = textBoxes
        )
    }

    private fun adaptNeutralInkForPdfPaper(
        colorArgb: Int,
        isHighlighter: Boolean,
        isNeon: Boolean
    ): Int {
        if (isHighlighter || isNeon) return colorArgb
        val r = Color.red(colorArgb)
        val g = Color.green(colorArgb)
        val b = Color.blue(colorArgb)
        val a = Color.alpha(colorArgb)
        val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        val isNeutral = (max(r, max(g, b)) - min(r, min(g, b))) < 26
        return if (isNeutral && lum > 0.88f) Color.argb(a, 35, 26, 19) else colorArgb
    }

    fun computePageRemap(oldPageIds: List<String>, newPageIds: List<String>): Map<Int, Int> {
        val newIndexById = newPageIds.withIndex().associate { (i, id) -> id to i }
        val remap = HashMap<Int, Int>()
        oldPageIds.forEachIndexed { oldIdx, id ->
            val newIdx = newIndexById[id]
            if (newIdx != null) remap[oldIdx] = newIdx
        }
        return remap
    }

    private fun httpGetBytes(idToken: String, path: String): ByteArray {
        val req = Request.Builder()
            .url("$WORKER_BASE_URL$path")
            .header("Authorization", "Bearer $idToken")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) {
                val msg = resp.body?.string().orEmpty()
                throw InkflowUnauthorizedException("Inkflow auth rejected (${resp.code}): $msg")
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("Inkflow GET $path failed (${resp.code})")
            }
            return resp.body?.bytes() ?: ByteArray(0)
        }
    }

    private fun encodeObjectKeyPath(objKey: String): String {
        return objKey.split("/").filter { it.isNotBlank() }
            .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
    }

    private fun getCacheDir(context: Context): File {
        val dir = File(context.filesDir, "inkflow_cache")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun drawTemplate(canvas: Canvas, templateOrdinal: Int, width: Float, height: Float) {
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 74, 52, 32)
            strokeWidth = 1.8f
        }
        val marginPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(85, 181, 74, 20)
            strokeWidth = 2.6f
        }
        when (templateOrdinal) {
            0 -> Unit // BLANK
            1 -> { // RULED
                var y = 192f
                while (y < height - 80f) {
                    canvas.drawLine(0f, y, width, y, gridPaint)
                    y += 64f
                }
                canvas.drawLine(180f, 0f, 180f, height, marginPaint)
            }
            2 -> { // GRID
                var x = 0f
                while (x <= width) {
                    canvas.drawLine(x, 0f, x, height, gridPaint)
                    x += 36f
                }
                var y = 144f
                while (y < height - 80f) {
                    canvas.drawLine(0f, y, width, y, gridPaint)
                    y += 36f
                }
            }
            3 -> { // DOT
                val dotPaint = Paint().apply {
                    color = Color.argb(64, 74, 52, 32)
                    style = Paint.Style.FILL
                }
                var y = 192f
                while (y < height - 80f) {
                    var x = 64f
                    while (x < width - 32f) {
                        canvas.drawCircle(x, y, 2.6f, dotPaint)
                        x += 64f
                    }
                    y += 64f
                }
            }
            4 -> { // CORNELL
                val cueX = 400f
                val summaryY = max(600f, height - 800f)
                canvas.drawLine(cueX, 140f, cueX, summaryY, marginPaint)
                canvas.drawLine(0f, 140f, width, 140f, marginPaint)
                canvas.drawLine(0f, summaryY, width, summaryY, marginPaint)
                var y = 204f
                while (y < summaryY) {
                    canvas.drawLine(cueX, y, width, y, gridPaint)
                    y += 64f
                }
            }
            else -> { // HEX fallback ruled
                val h = (42f * sqrt(3f)) / 2f
                var y = h
                while (y < height) {
                    canvas.drawLine(0f, y, width, y, gridPaint)
                    y += h
                }
            }
        }
    }

    private fun renderNotebookPdf(
        notebook: InkflowRemoteNotebook,
        parsedPages: List<Pair<InkflowRemotePage, InkflowParsedPage>>,
        assetsDir: File,
        destPdf: File
    ) {
        val tempFile = File(destPdf.parentFile, "${destPdf.name}.tmp")
        val pdfDocument = PdfDocument()
        // Pure Paint.Style.STROKE quadratic-midpoint Bézier renderer — immune to filled-mesh
        // winding corruption across Android 17+ HWUI/Skia and crisp at every PDF zoom level.
        val penPaint = VectorStrokeRenderer.createPenPaint()
        val highlighterPaint = VectorStrokeRenderer.createHighlighterPaint()
        val neonPaint = VectorStrokeRenderer.createPenPaint()
        val dotPaint = VectorStrokeRenderer.createDotPaint()
        val highlighterLayerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                blendMode = BlendMode.MULTIPLY
            } else {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
            }
        }
        val scratchPath = Path()
        val scratchDotCenter = FloatArray(2)
        val scratchInput = StrokeInput()
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        try {
            parsedPages.forEachIndexed { idx, (meta, parsed) ->
                var minX = 0f
                var minY = 0f
                var maxX = A4_W
                var maxY = A4_H

                if (notebook.pageLayoutMode == "INFINITE" || notebook.pageLayoutMode == "BOOK_INFINITE") {
                    for (stroke in parsed.strokes) {
                        val b = stroke.shape.computeBoundingBox() ?: continue
                        minX = min(minX, b.xMin - 160f)
                        minY = min(minY, b.yMin - 160f)
                        maxX = max(maxX, b.xMax + 160f)
                        maxY = max(maxY, b.yMax + 160f)
                    }
                    for (img in parsed.images) {
                        minX = min(minX, img.x - 160f)
                        minY = min(minY, img.y - 160f)
                        maxX = max(maxX, img.x + img.width + 160f)
                        maxY = max(maxY, img.y + img.height + 160f)
                    }
                    for (tb in parsed.textBoxes) {
                        minX = min(minX, tb.x - 160f)
                        minY = min(minY, tb.y - 160f)
                        maxX = max(maxX, tb.x + tb.width + 160f)
                        maxY = max(maxY, tb.y + tb.height + 160f)
                    }
                }

                val contentW = (maxX - minX).coerceIn(A4_W, 5200f)
                val contentH = (maxY - minY).coerceIn(A4_H, 8000f)
                val pdfScale = PDF_W.toFloat() / contentW
                val pageH = (contentH * pdfScale).toInt().coerceIn(PDF_H, 3200)
                val pdfStrokeMatrix = Matrix().apply {
                    setScale(pdfScale, pdfScale)
                    preTranslate(-minX, -minY)
                }

                val pageInfo = PdfDocument.PageInfo.Builder(PDF_W, pageH, idx + 1).create()
                val pdfPage = pdfDocument.startPage(pageInfo)
                val canvas = pdfPage.canvas

                canvas.save()
                canvas.scale(pdfScale, pdfScale)
                canvas.translate(-minX, -minY)

                canvas.drawColor(Color.WHITE)

                val bgImages = parsed.images.filter { it.type == "page_bg" }.sortedBy { it.zIndex }
                val fgImages = parsed.images.filter { it.type != "page_bg" }.sortedBy { it.zIndex }

                if (bgImages.isEmpty()) {
                    drawTemplate(canvas, parsed.templateOrdinal, contentW, contentH)
                    val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(68, 181, 74, 20)
                        strokeWidth = 2.4f
                    }
                    canvas.drawLine(88f, 108f, contentW - 88f, 108f, dividerPaint)
                    val titleStr = meta.title.ifBlank { parsed.title.ifBlank { notebook.title } }
                    if (titleStr.isNotBlank()) {
                        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.argb(215, 68, 49, 34)
                            textSize = 28f
                            isFakeBoldText = true
                        }
                        canvas.drawText(titleStr.take(58), 92f, 84f, titlePaint)
                    }
                    val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(180, 92, 70, 52)
                        textSize = 24f
                        textAlign = Paint.Align.RIGHT
                    }
                    canvas.drawText("${idx + 1} / ${parsedPages.size}", contentW - 92f, contentH - 34f, numPaint)
                }

                for (img in bgImages + fgImages) {
                    val file = File(assetsDir, img.assetRef)
                    if (file.exists()) {
                        BitmapFactory.decodeFile(file.absolutePath)?.let { bmp ->
                            canvas.save()
                            if (img.rotation != 0f) {
                                canvas.rotate(img.rotation, img.x + img.width * 0.5f, img.y + img.height * 0.5f)
                            }
                            val dst = android.graphics.RectF(img.x, img.y, img.x + img.width, img.y + img.height)
                            canvas.drawBitmap(bmp, null, dst, bitmapPaint)
                            canvas.restore()
                            bmp.recycle()
                        }
                    }
                }

                // Render InkFlow strokes in PDF point coordinates via pdfStrokeMatrix so stroke widths
                // scale cleanly and Paint.Style.STROKE paths avoid any Skia PDF mesh artifacts.
                canvas.restore()

                val hasHighlighters = parsed.strokes.indices.any { sIdx ->
                    val isNeon = parsed.isNeonFlags.getOrElse(sIdx) { false }
                    !isNeon && VectorStrokeRenderer.isHighlighterStroke(parsed.strokes[sIdx])
                }
                if (hasHighlighters) {
                    val saveCount = canvas.saveLayer(0f, 0f, PDF_W.toFloat(), pageH.toFloat(), highlighterLayerPaint)
                    parsed.strokes.forEachIndexed { sIdx, stroke ->
                        val isNeon = parsed.isNeonFlags.getOrElse(sIdx) { false }
                        if (!isNeon && VectorStrokeRenderer.isHighlighterStroke(stroke)) {
                            VectorStrokeRenderer.drawStrokeUncached(
                                canvas = canvas,
                                stroke = stroke,
                                colorArgb = stroke.brush.colorIntArgb,
                                isHighlighter = true,
                                penPaint = penPaint,
                                highlighterPaint = highlighterPaint,
                                dotPaint = dotPaint,
                                scratchPath = scratchPath,
                                scratchDotCenter = scratchDotCenter,
                                scratchInput = scratchInput,
                                minWidth = 1.0f,
                                transformMatrix = pdfStrokeMatrix,
                                widthScale = pdfScale
                            )
                        }
                    }
                    canvas.restoreToCount(saveCount)
                }
                parsed.strokes.forEachIndexed { sIdx, stroke ->
                    val isNeon = parsed.isNeonFlags.getOrElse(sIdx) { false }
                    if (!isNeon && !VectorStrokeRenderer.isHighlighterStroke(stroke)) {
                        VectorStrokeRenderer.drawStrokeUncached(
                            canvas = canvas,
                            stroke = stroke,
                            colorArgb = stroke.brush.colorIntArgb,
                            isHighlighter = false,
                            penPaint = penPaint,
                            highlighterPaint = highlighterPaint,
                            dotPaint = dotPaint,
                            scratchPath = scratchPath,
                            scratchDotCenter = scratchDotCenter,
                            scratchInput = scratchInput,
                            minWidth = 2.2f,
                            transformMatrix = pdfStrokeMatrix,
                            widthScale = pdfScale
                        )
                    }
                }
                parsed.strokes.forEachIndexed { sIdx, stroke ->
                    val isNeon = parsed.isNeonFlags.getOrElse(sIdx) { false }
                    if (isNeon) {
                        VectorStrokeRenderer.drawNeonStrokeUncached(
                            canvas = canvas,
                            stroke = stroke,
                            colorArgb = stroke.brush.colorIntArgb,
                            neonPaint = neonPaint,
                            dotPaint = dotPaint,
                            scratchPath = scratchPath,
                            scratchDotCenter = scratchDotCenter,
                            scratchInput = scratchInput,
                            transformMatrix = pdfStrokeMatrix,
                            widthScale = pdfScale
                        )
                    }
                }

                canvas.save()
                canvas.scale(pdfScale, pdfScale)
                canvas.translate(-minX, -minY)

                for (tb in parsed.textBoxes) {
                    if (tb.isFilled) {
                        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = tb.fillColorArgb
                            style = Paint.Style.FILL
                        }
                        canvas.drawRoundRect(tb.x, tb.y, tb.x + tb.width, tb.y + tb.height, 10f, 10f, fillPaint)
                    }
                    val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = adaptNeutralInkForPdfPaper(tb.textColorArgb, isHighlighter = false, isNeon = false)
                        textSize = max(24f, tb.fontSizeSp * 2.15f)
                        isFakeBoldText = tb.isBold
                    }
                    canvas.save()
                    canvas.translate(tb.x + 14f, tb.y + 14f)
                    val layout = StaticLayout.Builder.obtain(
                        tb.text, 0, tb.text.length, textPaint, tb.width.toInt().coerceAtLeast(80)
                    ).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
                    layout.draw(canvas)
                    canvas.restore()
                }

                canvas.restore()
                pdfDocument.finishPage(pdfPage)
            }

            FileOutputStream(tempFile).use { out ->
                pdfDocument.writeTo(out)
            }
            if (tempFile.exists() && tempFile.length() > 0L) {
                if (destPdf.exists()) destPdf.delete()
                tempFile.renameTo(destPdf)
            }
        } finally {
            pdfDocument.close()
            if (tempFile.exists()) tempFile.delete()
        }
    }

    /**
     * Pulls all notebooks from Inkflow's Cloudflare R2 store into PageLoft's `Inkflow` folder.
     */
    suspend fun syncInkflowToPageLoft(
        context: Context,
        database: ReadMasterDatabase,
        idToken: String,
        onStatus: (String) -> Unit = {}
    ): InkflowSyncResult = withContext(Dispatchers.IO) {
        val cacheDir = getCacheDir(context)
        val stateFile = File(cacheDir, "inkflow_state.json")
        val prevState = runCatching {
            if (stateFile.exists()) json.decodeFromString<InkflowSyncState>(stateFile.readText())
            else InkflowSyncState()
        }.getOrDefault(InkflowSyncState())

        onStatus("Checking Inkflow Cloud for updated notebooks...")
        var cursor = prevState.currentRev
        var latestRev = prevState.currentRev
        val objHashes = prevState.objHashes.toMutableMap()
        var keepPaging = true

        while (keepPaging) {
            val raw = httpGetBytes(idToken, "/v1/changes?sinceRev=$cursor&limit=250")
            val delta = json.decodeFromString<InkflowDeltaResponse>(String(raw, Charsets.UTF_8))
            latestRev = maxOf(latestRev, delta.currentRev)
            for (ch in delta.changes) {
                cursor = maxOf(cursor, ch.rev)
                if (ch.op == "delete") {
                    objHashes.remove(ch.obj_key)
                } else if (!ch.sha256.isNullOrBlank()) {
                    objHashes[ch.obj_key] = ch.sha256
                }
            }
            keepPaging = delta.hasMore && delta.changes.isNotEmpty()
        }

        val snapBytes = try {
            httpGetBytes(idToken, "/v1/objects/${encodeObjectKeyPath("meta/library.json")}")
        } catch (e: IllegalStateException) {
            if (e.message?.contains("(404)") == true) {
                return@withContext InkflowSyncResult(0, 0, 0, latestRev)
            }
            throw e
        }

        val snapshot = json.decodeFromString<InkflowRemoteSnapshot>(String(snapBytes, Charsets.UTF_8))
        val folderDao = database.folderDao()
        val docDao = database.documentDao()

        // Ensure `Inkflow` root folder + mirrored subfolders
        val existingFolders = folderDao.getAllFoldersOnce().associateBy { it.id }
        if (!existingFolders.containsKey(INKFLOW_ROOT_FOLDER_ID)) {
            folderDao.insert(
                FolderEntity(
                    id = INKFLOW_ROOT_FOLDER_ID,
                    name = "Inkflow",
                    iconKey = "book",
                    colorHex = "#2563EB",
                    parentFolderId = null,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

        val mappedFolders = HashMap<String, String>()
        for (inf in snapshot.folders) {
            val plFolderId = "folder_inkflow_${inf.folderId}"
            mappedFolders[inf.folderId] = plFolderId
            val parentId = inf.parentFolderId?.let { "folder_inkflow_$it" } ?: INKFLOW_ROOT_FOLDER_ID
            val existing = existingFolders[plFolderId]
            if (existing == null || inf.modifiedAt > existing.updatedAt) {
                folderDao.insert(
                    FolderEntity(
                        id = plFolderId,
                        name = inf.name,
                        iconKey = inf.iconKey ?: "folder",
                        colorHex = inf.colorHex ?: "#2563EB",
                        parentFolderId = parentId,
                        createdAt = inf.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        updatedAt = inf.modifiedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
                    )
                )
            }
        }

        val pagesByNotebook = snapshot.pages.filter { !it.isDeleted }.groupBy { it.notebookId }
        var updatedNotebooks = 0
        var remappedDocs = 0

        for (nb in snapshot.notebooks) {
            val nbPages = pagesByNotebook[nb.notebookId]?.sortedBy { it.pageIndex }.orEmpty()
            if (nbPages.isEmpty()) continue

            val docId = "inkflow_${nb.notebookId}"
            val targetFolderId = nb.folderId?.let { mappedFolders[it] } ?: INKFLOW_ROOT_FOLDER_ID
            val destPdf = DocumentConverterEngine.getLocalPdfFile(context, docId)
            val metaFile = File(cacheDir, "${docId}_meta.json")
            val oldMeta = runCatching {
                if (metaFile.exists()) json.decodeFromString<InkflowLocalDocMeta>(metaFile.readText())
                else null
            }.getOrNull()

            val newPageIds = nbPages.map { it.pageId }
            val newHashes = nbPages.map { p ->
                objHashes["pages/${nb.notebookId}/${p.pageId}.inkpage"] ?: "mtime_${p.modifiedAt}"
            }

            val upToDate = destPdf.exists() && destPdf.length() > 0L &&
                oldMeta != null &&
                oldMeta.renderVersion == CURRENT_RENDER_VERSION &&
                oldMeta.orderedPageIds == newPageIds &&
                oldMeta.pageHashes == newHashes

            val existingDoc = docDao.getDocumentById(docId)
            if (upToDate && existingDoc != null) {
                if (existingDoc.folderId != targetFolderId || existingDoc.title != nb.title) {
                    docDao.insert(existingDoc.copy(folderId = targetFolderId, title = nb.title, updatedAt = System.currentTimeMillis()))
                }
                continue
            }

            onStatus("Converting Inkflow notebook \"${nb.title}\" (${nbPages.size} pages)...")
            val nbPagesCacheDir = File(cacheDir, "pages/${nb.notebookId}").apply { mkdirs() }
            val nbAssetsDir = File(cacheDir, "assets/${nb.notebookId}").apply { mkdirs() }

            val parsedList = ArrayList<Pair<InkflowRemotePage, InkflowParsedPage>>(nbPages.size)
            nbPages.forEachIndexed { idx, p ->
                val pageFile = File(nbPagesCacheDir, "${p.pageId}_${newHashes[idx].replace(Regex("[^a-zA-Z0-9_-]"), "_")}.inkpage")
                val rawPageBytes = if (pageFile.exists() && pageFile.length() > 0L) {
                    pageFile.readBytes()
                } else {
                    val downloaded = httpGetBytes(idToken, "/v1/objects/${encodeObjectKeyPath("pages/${nb.notebookId}/${p.pageId}.inkpage")}")
                    pageFile.writeBytes(downloaded)
                    downloaded
                }
                val parsed = parseInkPageBytes(rawPageBytes, verifyChecksum = false)

                for (img in parsed.images) {
                    val assetFile = File(nbAssetsDir, img.assetRef)
                    if (!assetFile.exists() || assetFile.length() == 0L) {
                        runCatching {
                            val assetBytes = httpGetBytes(idToken, "/v1/objects/${encodeObjectKeyPath("assets/${nb.notebookId}/${img.assetRef}")}")
                            assetFile.parentFile?.mkdirs()
                            assetFile.writeBytes(assetBytes)
                        }
                    }
                }
                parsedList.add(p to parsed)
            }

            renderNotebookPdf(nb, parsedList, nbAssetsDir, destPdf)

            var nextLastPage = existingDoc?.lastPage ?: 0
            if (oldMeta != null && oldMeta.orderedPageIds.isNotEmpty()) {
                val remapped = StrokeStorage.remapStrokesByPageIds(
                    context = context,
                    documentId = docId,
                    oldPageIds = oldMeta.orderedPageIds,
                    newPageIds = newPageIds
                )
                if (remapped) remappedDocs++
                val pageMap = computePageRemap(oldMeta.orderedPageIds, newPageIds)
                nextLastPage = (pageMap[nextLastPage] ?: nextLastPage).coerceIn(0, (nbPages.size - 1).coerceAtLeast(0))
            }

            metaFile.writeText(
                json.encodeToString(
                    InkflowLocalDocMeta(
                        notebookId = nb.notebookId,
                        orderedPageIds = newPageIds,
                        pageHashes = newHashes,
                        renderVersion = CURRENT_RENDER_VERSION
                    )
                )
            )

            val hash = DocumentConverterEngine.computeSha256(destPdf)
            val now = System.currentTimeMillis()
            val docEntity = DocumentEntity(
                id = docId,
                title = nb.title,
                uriString = destPdf.absolutePath,
                pageCount = nbPages.size,
                lastPage = nextLastPage,
                lastReadTime = existingDoc?.lastReadTime ?: nb.modifiedAt.takeIf { it > 0L } ?: now,
                fileSize = destPdf.length(),
                folderId = targetFolderId,
                contentHash = hash,
                sourceFormat = "INKFLOW",
                updatedAt = now,
                localCached = true
            )
            docDao.insert(docEntity)
            updatedNotebooks++
        }

        stateFile.writeText(json.encodeToString(InkflowSyncState(latestRev, objHashes, System.currentTimeMillis())))

        InkflowSyncResult(
            totalNotebooks = snapshot.notebooks.size,
            updatedNotebooks = updatedNotebooks,
            remappedDocs = remappedDocs,
            currentRev = latestRev
        )
    }
}
