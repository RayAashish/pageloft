package com.readmaster.app.data.storage

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import com.readmaster.app.data.converter.DocumentConverterEngine
import com.readmaster.app.data.model.DocumentEntity
import com.readmaster.app.engine.canvas.VectorStrokeRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

enum class PdfExportScope {
    CURRENT_PAGE,
    ANNOTATED_PAGES_ONLY,
    FULL_DOCUMENT
}

data class ExportedPdfResult(
    val internalFile: File,
    val shareUri: Uri,
    val downloadedDisplayUri: Uri?,
    val exportedPageCount: Int,
    val fileName: String
)

/**
 * Exports PageLoft documents with user handwriting and MULTIPLY highlights baked directly onto the PDF pages,
 * supporting both Download to Device (`Downloads/PageLoft/`) and Android Share Sheet (`FileProvider`).
 */
object PdfExportEngine {

    private fun getExportsDir(context: Context): File {
        return File(context.filesDir, "exports").apply { if (!exists()) mkdirs() }
    }

    private fun isHighlighter(stroke: Stroke): Boolean {
        return VectorStrokeRenderer.isHighlighterStroke(stroke)
    }

    suspend fun exportAnnotatedPdf(
        context: Context,
        document: DocumentEntity,
        scope: PdfExportScope,
        currentPageIndex: Int,
        saveToDownloads: Boolean,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): ExportedPdfResult = withContext(Dispatchers.IO) {
        val sourcePdf = DocumentConverterEngine.ensureLocalPdfCached(context, document)
            ?: error("PDF source file is not available locally. Download the document first.")

        val strokesByPage = StrokeStorage.loadStrokesSync(context, document.id)

        val rawBase = document.title.substringBeforeLast('.').ifBlank { "PageLoft_Notes" }
        val safeBase = rawBase.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(64)
        val scopeSuffix = when (scope) {
            PdfExportScope.CURRENT_PAGE -> "_p${currentPageIndex + 1}_notes"
            PdfExportScope.ANNOTATED_PAGES_ONLY -> "_annotated_pages"
            PdfExportScope.FULL_DOCUMENT -> "_annotated"
        }
        val fileName = "${safeBase}${scopeSuffix}.pdf"
        val outFile = File(getExportsDir(context), fileName)

        val highlighterLayerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                blendMode = BlendMode.MULTIPLY
            } else {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
            }
        }
        val penPaint = VectorStrokeRenderer.createPenPaint()
        val highlighterPaint = VectorStrokeRenderer.createHighlighterPaint()
        val dotPaint = VectorStrokeRenderer.createDotPaint()
        val scratchPath = Path()
        val scratchDotCenter = FloatArray(2)
        val scratchInput = StrokeInput()
        val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        var exportedCount = 0

        ParcelFileDescriptor.open(sourcePdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            val renderer = PdfRenderer(pfd)
            val totalDocPages = renderer.pageCount.coerceAtLeast(1)
            val targetIndices: List<Int> = when (scope) {
                PdfExportScope.CURRENT_PAGE -> listOf(currentPageIndex.coerceIn(0, totalDocPages - 1))
                PdfExportScope.ANNOTATED_PAGES_ONLY -> {
                    val annotated = strokesByPage.filter { it.value.isNotEmpty() }.keys
                        .filter { it in 0 until totalDocPages }
                        .sorted()
                    annotated.ifEmpty { listOf(currentPageIndex.coerceIn(0, totalDocPages - 1)) }
                }
                PdfExportScope.FULL_DOCUMENT -> (0 until totalDocPages).toList()
            }

            val outputPdf = PdfDocument()
            try {
                targetIndices.forEachIndexed { idx, pageIndex ->
                    onProgress(idx + 1, targetIndices.size)
                    val page = renderer.openPage(pageIndex)
                    val pageW = page.width.coerceAtLeast(100)
                    val pageH = page.height.coerceAtLeast(100)

                    val maxDim = maxOf(pageW, pageH).toFloat()
                    val renderScale = (1680f / maxDim).coerceIn(1.25f, 2.2f)
                    val bmpW = (pageW * renderScale).toInt().coerceAtLeast(1)
                    val bmpH = (pageH * renderScale).toInt().coerceAtLeast(1)

                    val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    page.close()

                    val outPageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                    val outPage = outputPdf.startPage(outPageInfo)
                    val canvas: Canvas = outPage.canvas
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(bitmap, null, RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()), bmpPaint)
                    bitmap.recycle()

                    val pageStrokes = strokesByPage[pageIndex].orEmpty()
                    if (pageStrokes.isNotEmpty()) {
                        val hasHighlights = pageStrokes.any { isHighlighter(it) }
                        if (hasHighlights) {
                            val saveCount = canvas.saveLayer(0f, 0f, pageW.toFloat(), pageH.toFloat(), highlighterLayerPaint)
                            pageStrokes.forEach { stroke ->
                                if (isHighlighter(stroke)) {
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
                                        scratchInput = scratchInput
                                    )
                                }
                            }
                            canvas.restoreToCount(saveCount)
                        }
                        pageStrokes.forEach { stroke ->
                            if (!isHighlighter(stroke)) {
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
                                    scratchInput = scratchInput
                                )
                            }
                        }
                    }

                    outputPdf.finishPage(outPage)
                    exportedCount++
                }

                val temp = File(outFile.parentFile, "${outFile.name}.tmp")
                FileOutputStream(temp).use { out -> outputPdf.writeTo(out) }
                if (outFile.exists()) outFile.delete()
                temp.renameTo(outFile)
            } finally {
                outputPdf.close()
                renderer.close()
            }
        }

        val shareUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            outFile
        )

        val downloadUri = if (saveToDownloads) {
            savePdfToSystemDownloads(context, outFile, fileName)
        } else {
            null
        }

        ExportedPdfResult(
            internalFile = outFile,
            shareUri = shareUri,
            downloadedDisplayUri = downloadUri,
            exportedPageCount = exportedCount,
            fileName = fileName
        )
    }

    private fun savePdfToSystemDownloads(context: Context, sourceFile: File, displayName: String): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PageLoft")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
            val complete = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, complete, null, null)
            return uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }
}
