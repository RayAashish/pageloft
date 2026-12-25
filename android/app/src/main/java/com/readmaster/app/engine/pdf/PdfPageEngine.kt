package com.readmaster.app.engine.pdf

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import android.util.LruCache
import androidx.annotation.RequiresApi
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.readmaster.app.ui.theme.AppThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

data class PageWord(
    val text: String,
    val boundsInPoints: RectF,
    val pageIndex: Int = 0,
    val lineIndex: Int = 0,
    val indexInPage: Int = 0
)

data class TextSelectionSpan(
    val pageIndex: Int,
    val startIndex: Int,
    val endIndex: Int,
    val selectedText: String,
    val lineRectsInPoints: List<RectF>,
    val startHandleRect: RectF,
    val endHandleRect: RectF
)

class PdfPageEngine(
    maxMemoryBytes: Int = 256 * 1024 * 1024 // 256MB high-capacity page bitmap cache (prevents cache thrashing)
) {
    private val renderExecutor = Executors.newSingleThreadExecutor()
    private val renderDispatcher = renderExecutor.asCoroutineDispatcher()
    private val scope = CoroutineScope(renderDispatcher + SupervisorJob())

    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    var pageCount: Int = 0
        private set

    // Dimensions in PDF points (1/72 inch)
    private val pageDimensions = mutableListOf<Pair<Int, Int>>()

    // LRU Cache for complete rendered pages
    private val pageCache = object : LruCache<String, Bitmap>(maxMemoryBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.byteCount
        }
        // Native memory safely reclaimed by Android ART GC without premature recycle()
    }

    // High-DPI zoom tile cache (64MB) for razor-sharp 3x–10x zoomed reading on any page size
    private val zoomTileCache = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.byteCount
        }
    }
    private val inFlightZoomTiles = HashSet<String>()
    private val tmpClipRect = Rect()
    private val tmpTileDestRect = RectF()

    // Extracted indexed words per page for instant pinpoint lookup, line selection, and sentence translation
    private val pageIndexedWords = HashMap<Int, List<IndexedWord>>()
    private val inFlightOcr = HashSet<Int>()
    private val textRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    // Extracted clickable PDF links per page (native API 35+ & pure-Kotlin /Annots fallback)
    private val nativePageLinks = HashMap<Int, List<IndexedPdfLink>>()
    @Volatile
    private var parsedLinksFallback: PdfLinkExtractor.ParsedPdfLinks? = null

    private val inFlightRequests = HashSet<String>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fallbackPaperPaint = Paint().apply { color = Color.WHITE }

    var themeMode: AppThemeMode = AppThemeMode.LIGHT
        set(value) {
            if (field == value) return
            field = value
            paint.colorFilter = when (value) {
                AppThemeMode.LIGHT -> null
                AppThemeMode.DARK -> ColorMatrixColorFilter(
                    ColorMatrix(
                        floatArrayOf(
                            -0.81f, 0f, 0f, 0f, 226f,
                            0f, -0.82f, 0f, 0f, 232f,
                            0f, 0f, -0.81f, 0f, 240f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
                AppThemeMode.READING -> ColorMatrixColorFilter(
                    ColorMatrix(
                        floatArrayOf(
                            1.0f, 0f, 0f, 0f, 0f,
                            0f, 0.94f, 0f, 0f, -2f,
                            0f, 0f, 0.80f, 0f, 4f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
            }
            fallbackPaperPaint.color = when (value) {
                AppThemeMode.LIGHT -> Color.WHITE
                AppThemeMode.DARK -> Color.parseColor("#131722")
                AppThemeMode.READING -> Color.parseColor("#FAF0DC")
            }
        }

    fun openPdf(file: File) {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        openPdf(descriptor)
        loadPdfLinks { file.inputStream() }
    }

    fun loadPdfLinks(streamProvider: () -> InputStream?) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                streamProvider()?.use { input ->
                    val maxBytes = 64 * 1024 * 1024 // Guard against oversized 500MB scanned PDFs
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16384)
                    var total = 0
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) return@launch
                        out.write(buf, 0, read)
                    }
                    parsedLinksFallback = PdfLinkExtractor.parse(out.toByteArray())
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun openPdf(descriptor: ParcelFileDescriptor) {
        close()
        pfd = descriptor
        val pdfRenderer = PdfRenderer(descriptor)
        renderer = pdfRenderer
        pageCount = pdfRenderer.pageCount
        pageDimensions.clear()
        for (i in 0 until pageCount) {
            val page = pdfRenderer.openPage(i)
            pageDimensions.add(Pair(page.width, page.height))
            page.close()
        }
    }

    fun getPageSize(pageIndex: Int): Pair<Int, Int>? {
        if (pageIndex in 0 until pageDimensions.size) {
            return pageDimensions[pageIndex]
        }
        return null
    }

    companion object {
        private const val MAX_WHOLE_PAGE_PIXELS = 15_000_000L
        private const val MAX_BITMAP_DIM = 4096
        private const val ZOOM_TILE_PIXELS = 512

        /**
         * Computes the optimal whole-page render scale from target screen width and PDF page geometry.
         * Scales dynamically across phone and 14.6" tablet widths without low-DPI 2.6f hard caps,
         * while guarding whole-page allocations inside safe OOM pixel bounds.
         */
        fun computeOptimalWholeScale(
            targetWidth: Float,
            pageW: Int,
            pageH: Int = (pageW * 1.414f).toInt()
        ): Float {
            if (pageW <= 0 || pageH <= 0) return 2.5f
            val desired = (targetWidth / pageW.toFloat()).coerceAtLeast(2.0f)
            val quantized = ceil(desired * 2f) / 2f // 2.0, 2.5, 3.0, 3.5, 4.0, 4.5, 5.0
            val areaMaxScale = sqrt(
                MAX_WHOLE_PAGE_PIXELS.toFloat() / max(1, pageW * pageH).toFloat()
            )
            val dimMaxScale = MAX_BITMAP_DIM.toFloat() / max(1, max(pageW, pageH)).toFloat()
            val safeMax = minOf(5.0f, areaMaxScale, dimMaxScale).coerceAtLeast(1.8f)
            return quantized.coerceIn(1.8f, safeMax)
        }

        /**
         * Computes the exact quantized tile scale when zoomed past [wholeScale].
         */
        fun computeZoomTileScale(
            targetWidth: Float,
            pageW: Int,
            wholeScale: Float
        ): Float? {
            if (pageW <= 0 || targetWidth <= 0f) return null
            val desired = (targetWidth / pageW.toFloat()).coerceIn(1.0f, 10.0f)
            if (desired <= wholeScale * 1.15f) return null
            val quantized = ceil(desired).coerceIn(wholeScale, 10.0f)
            return quantized
        }
    }

    fun getOptimalScale(
        targetWidth: Float,
        pageW: Int,
        pageH: Int = (pageW * 1.414f).toInt()
    ): Float = computeOptimalWholeScale(targetWidth, pageW, pageH)

    /**
     * Draws the complete page bitmap smoothly centered in world coordinates, plus
     * exact screen-DPI zoomed tiles when zoomed past whole-page safe bitmap dimensions.
     * Guaranteed NO seams, NO flicker, and razor-sharp rendering up to 10x zoom.
     */
    fun drawPage(
        canvas: Canvas,
        pageIndex: Int,
        screenScale: Float,
        allowZoomTiles: Boolean = true,
        onPageLoaded: () -> Unit
    ) {
        if (pageIndex !in 0 until pageCount || renderer == null) return
        val (pageW, pageH) = pageDimensions[pageIndex]
        if (pageW <= 0 || pageH <= 0) return

        val renderScale = getOptimalScale(screenScale, pageW, pageH)
        val cacheKey = "${pageIndex}_${(renderScale * 10).toInt()}"
        val cached = pageCache.get(cacheKey)

        val destRect = RectF(0f, 0f, pageW.toFloat(), pageH.toFloat())

        if (cached != null && !cached.isRecycled) {
            canvas.drawBitmap(cached, null, destRect, paint)
        } else {
            // Check if any existing rendered scale for this page is in cache: draw immediately to prevent flicker!
            var fallbackBmp: Bitmap? = null
            val prefix = "${pageIndex}_"
            for (s in listOf(30, 25, 35, 20, 40, 26, 22, 18, 45, 50)) {
                val fb = pageCache.get("$prefix$s")
                if (fb != null && !fb.isRecycled) {
                    fallbackBmp = fb
                    break
                }
            }
            if (fallbackBmp == null) {
                for ((k, bmp) in pageCache.snapshot()) {
                    if (k.startsWith(prefix) && !bmp.isRecycled) {
                        fallbackBmp = bmp
                        break
                    }
                }
            }

            if (fallbackBmp != null) {
                // Instantly draw existing resolution page - NEVER flicker or show blank white!
                canvas.drawBitmap(fallbackBmp, null, destRect, paint)
            } else {
                canvas.drawRect(destRect, fallbackPaperPaint)
            }
            requestPageRender(pageIndex, renderScale, onPageLoaded)
        }

        // Overlay razor-sharp viewport-cropped PDF tiles when user zooms past whole-page max resolution
        if (allowZoomTiles) {
            val tileScale = computeZoomTileScale(screenScale, pageW, renderScale)
            if (tileScale != null && canvas.getClipBounds(tmpClipRect)) {
                drawZoomedTiles(canvas, pageIndex, pageW, pageH, tileScale, tmpClipRect, onPageLoaded)
            }
        }

        // Trigger background pre-fetching for adjacent pages (book reading speed)
        prefetchAdjacentPages(pageIndex, screenScale)
    }

    private fun drawZoomedTiles(
        canvas: Canvas,
        pageIndex: Int,
        pageW: Int,
        pageH: Int,
        tileScale: Float,
        visBounds: Rect,
        onTileLoaded: () -> Unit
    ) {
        val leftPt = visBounds.left.coerceIn(0, pageW)
        val topPt = visBounds.top.coerceIn(0, pageH)
        val rightPt = visBounds.right.coerceIn(0, pageW)
        val bottomPt = visBounds.bottom.coerceIn(0, pageH)
        if (rightPt <= leftPt || bottomPt <= topPt) return

        val tileWorldSize = ZOOM_TILE_PIXELS.toFloat() / tileScale
        if (tileWorldSize <= 0f) return

        val maxCol = ceil(pageW / tileWorldSize).toInt().coerceAtLeast(1) - 1
        val maxRow = ceil(pageH / tileWorldSize).toInt().coerceAtLeast(1) - 1
        val startCol = floor(leftPt / tileWorldSize).toInt().coerceIn(0, maxCol)
        val endCol = floor(rightPt / tileWorldSize).toInt().coerceIn(startCol, maxCol)
        val startRow = floor(topPt / tileWorldSize).toInt().coerceIn(0, maxRow)
        val endRow = floor(bottomPt / tileWorldSize).toInt().coerceIn(startRow, maxRow)

        val tileCount = (endCol - startCol + 1) * (endRow - startRow + 1)
        if (tileCount > 28) return

        val scaleTag = (tileScale * 10).toInt()
        for (row in startRow..endRow) {
            val tileTop = row * tileWorldSize
            val tileBottom = minOf(pageH.toFloat(), (row + 1) * tileWorldSize)
            if (tileBottom <= tileTop) continue
            for (col in startCol..endCol) {
                val tileLeft = col * tileWorldSize
                val tileRight = minOf(pageW.toFloat(), (col + 1) * tileWorldSize)
                if (tileRight <= tileLeft) continue

                val key = "${pageIndex}_${scaleTag}_${col}_${row}"
                val cachedTile = zoomTileCache.get(key)
                if (cachedTile != null && !cachedTile.isRecycled) {
                    tmpTileDestRect.set(tileLeft, tileTop, tileRight, tileBottom)
                    canvas.drawBitmap(cachedTile, null, tmpTileDestRect, paint)
                } else {
                    requestZoomTileRender(
                        key = key,
                        pageIndex = pageIndex,
                        tileScale = tileScale,
                        tileLeft = tileLeft,
                        tileTop = tileTop,
                        tileWidthWorld = tileRight - tileLeft,
                        tileHeightWorld = tileBottom - tileTop,
                        onTileLoaded = onTileLoaded
                    )
                }
            }
        }
    }

    private fun requestZoomTileRender(
        key: String,
        pageIndex: Int,
        tileScale: Float,
        tileLeft: Float,
        tileTop: Float,
        tileWidthWorld: Float,
        tileHeightWorld: Float,
        onTileLoaded: () -> Unit
    ) {
        synchronized(inFlightZoomTiles) {
            if (inFlightZoomTiles.contains(key)) return
            inFlightZoomTiles.add(key)
        }
        scope.launch {
            val tileBmp = renderZoomTileSync(
                pageIndex = pageIndex,
                tileScale = tileScale,
                tileLeft = tileLeft,
                tileTop = tileTop,
                tileWidthWorld = tileWidthWorld,
                tileHeightWorld = tileHeightWorld
            )
            if (tileBmp != null) {
                zoomTileCache.put(key, tileBmp)
                synchronized(inFlightZoomTiles) {
                    inFlightZoomTiles.remove(key)
                }
                withContext(Dispatchers.Main) {
                    onTileLoaded()
                }
            } else {
                synchronized(inFlightZoomTiles) {
                    inFlightZoomTiles.remove(key)
                }
            }
        }
    }

    private fun renderZoomTileSync(
        pageIndex: Int,
        tileScale: Float,
        tileLeft: Float,
        tileTop: Float,
        tileWidthWorld: Float,
        tileHeightWorld: Float
    ): Bitmap? {
        val pdfRenderer = renderer ?: return null
        if (pageIndex !in 0 until pageCount) return null
        return try {
            val pixW = (tileWidthWorld * tileScale).toInt().coerceIn(1, ZOOM_TILE_PIXELS + 16)
            val pixH = (tileHeightWorld * tileScale).toInt().coerceIn(1, ZOOM_TILE_PIXELS + 16)
            val bitmap = Bitmap.createBitmap(pixW, pixH, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)

            synchronized(pdfRenderer) {
                val page = pdfRenderer.openPage(pageIndex)
                val matrix = Matrix().apply {
                    postScale(tileScale, tileScale)
                    postTranslate(-tileLeft * tileScale, -tileTop * tileScale)
                }
                page.render(
                    bitmap,
                    null,
                    matrix,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                )
                page.close()
            }
            bitmap
        } catch (_: Throwable) {
            null
        }
    }

    fun prefetchPage(pageIndex: Int, screenScale: Float, onLoaded: (() -> Unit)? = null) {
        if (pageIndex !in 0 until pageCount) return
        val (pageW, pageH) = pageDimensions.getOrNull(pageIndex) ?: return
        val renderScale = getOptimalScale(screenScale, pageW, pageH)
        val key = "${pageIndex}_${(renderScale * 10).toInt()}"
        if (pageCache.get(key) == null) {
            requestPageRender(pageIndex, renderScale) {
                onLoaded?.invoke()
            }
        }
    }

    fun getPageBitmap(pageIndex: Int, screenScale: Float): Bitmap? {
        if (pageIndex !in 0 until pageCount) return null
        val (pageW, pageH) = pageDimensions.getOrNull(pageIndex) ?: return null
        val renderScale = getOptimalScale(screenScale, pageW, pageH)
        val key = "${pageIndex}_${(renderScale * 10).toInt()}"
        val bmp = pageCache.get(key)
        if (bmp != null && !bmp.isRecycled) return bmp
        return null
    }

    private fun prefetchAdjacentPages(currentPage: Int, screenScale: Float) {
        if (currentPage + 1 < pageCount) {
            val (nextW, nextH) = pageDimensions[currentPage + 1]
            val nextScale = getOptimalScale(screenScale, nextW, nextH)
            val nextKey = "${currentPage + 1}_${(nextScale * 10).toInt()}"
            if (pageCache.get(nextKey) == null) {
                requestPageRender(currentPage + 1, nextScale) {}
            }
        }
        if (currentPage - 1 >= 0) {
            val (prevW, prevH) = pageDimensions[currentPage - 1]
            val prevScale = getOptimalScale(screenScale, prevW, prevH)
            val prevKey = "${currentPage - 1}_${(prevScale * 10).toInt()}"
            if (pageCache.get(prevKey) == null) {
                requestPageRender(currentPage - 1, prevScale) {}
            }
        }
    }

    private fun requestPageRender(
        pageIndex: Int,
        renderScale: Float,
        onPageLoaded: () -> Unit
    ) {
        val key = "${pageIndex}_${(renderScale * 10).toInt()}"
        synchronized(inFlightRequests) {
            if (inFlightRequests.contains(key)) return
            inFlightRequests.add(key)
        }

        scope.launch {
            val bitmap = renderPageSync(pageIndex, renderScale)
            if (bitmap != null) {
                pageCache.put(key, bitmap)
                synchronized(inFlightRequests) {
                    inFlightRequests.remove(key)
                }

                // Notify UI immediately on Main thread so the page renders without delay
                withContext(Dispatchers.Main) {
                    onPageLoaded()
                }

                // Run OCR on background thread pool so render thread stays 100% available
                CoroutineScope(Dispatchers.Default).launch {
                    triggerPageOcr(pageIndex, bitmap)
                }
            } else {
                synchronized(inFlightRequests) {
                    inFlightRequests.remove(key)
                }
            }
        }
    }

    private fun renderPageSync(pageIndex: Int, renderScale: Float): Bitmap? {
        val pdfRenderer = renderer ?: return null
        if (pageIndex !in 0 until pageCount) return null
        val (pageW, pageH) = pageDimensions[pageIndex]

        return try {
            val pixelW = (pageW * renderScale).toInt().coerceAtLeast(1)
            val pixelH = (pageH * renderScale).toInt().coerceAtLeast(1)

            val bitmap = Bitmap.createBitmap(pixelW, pixelH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)

            // Strictly synchronized single-thread rendering
            synchronized(pdfRenderer) {
                val page = pdfRenderer.openPage(pageIndex)
                val matrix = Matrix().apply {
                    postScale(renderScale, renderScale)
                }
                page.render(
                    bitmap,
                    null,
                    matrix,
                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                )
                extractNativePageLinksIfSupported(page, pageIndex)
                page.close()
            }
            bitmap
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun triggerPageOcr(pageIndex: Int, bitmap: Bitmap) {
        synchronized(inFlightOcr) {
            if (inFlightOcr.contains(pageIndex) || pageIndexedWords.containsKey(pageIndex)) return
            inFlightOcr.add(pageIndex)
        }

        val (pageW, pageH) = pageDimensions[pageIndex]
        val scaleX = pageW.toFloat() / bitmap.width.toFloat()
        val scaleY = pageH.toFloat() / bitmap.height.toFloat()

        try {
            val inputImage = InputImage.fromBitmap(bitmap, 0)
            textRecognizer.process(inputImage)
                .addOnSuccessListener { visionText ->
                    val rawLines = mutableListOf<List<Pair<String, TextBox>>>()
                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            val lineWords = mutableListOf<Pair<String, TextBox>>()
                            for (element in line.elements) {
                                val box = element.boundingBox ?: continue
                                val textBox = TextBox(
                                    left = box.left * scaleX,
                                    top = box.top * scaleY,
                                    right = box.right * scaleX,
                                    bottom = box.bottom * scaleY
                                )
                                lineWords.add(element.text to textBox)
                            }
                            if (lineWords.isNotEmpty()) {
                                rawLines.add(lineWords)
                            }
                        }
                    }
                    val indexed = PdfTextGeometry.buildIndexedWords(rawLines, pageIndex)
                    synchronized(pageIndexedWords) {
                        pageIndexedWords[pageIndex] = indexed
                    }
                }
                .addOnCompleteListener {
                    synchronized(inFlightOcr) {
                        inFlightOcr.remove(pageIndex)
                    }
                }
        } catch (_: Exception) {
            synchronized(inFlightOcr) {
                inFlightOcr.remove(pageIndex)
            }
        }
    }

    private fun IndexedWord.toPageWord(): PageWord = PageWord(
        text = text,
        boundsInPoints = RectF(box.left, box.top, box.right, box.bottom),
        pageIndex = pageIndex,
        lineIndex = lineIndex,
        indexInPage = indexInPage
    )

    private fun IndexedTextSelection.toSpan(): TextSelectionSpan = TextSelectionSpan(
        pageIndex = pageIndex,
        startIndex = startIndex,
        endIndex = endIndex,
        selectedText = text,
        lineRectsInPoints = lineBoxes.map { RectF(it.left, it.top, it.right, it.bottom) },
        startHandleRect = RectF(startAnchorBox.left, startAnchorBox.top, startAnchorBox.right, startAnchorBox.bottom),
        endHandleRect = RectF(endAnchorBox.left, endAnchorBox.top, endAnchorBox.right, endAnchorBox.bottom)
    )

    /**
     * Pinpoint hit-tests words at page-local (x, y) point coordinates without upward line bias.
     */
    fun findWordAt(localX: Float, localY: Float, pageIndex: Int, maxDistance: Float = 44f): PageWord? {
        val words = synchronized(pageIndexedWords) { pageIndexedWords[pageIndex] } ?: return null
        return PdfTextGeometry.findWordAt(words, localX, localY, maxDistance)?.toPageWord()
    }

    fun selectWord(pageIndex: Int, wordIndex: Int): TextSelectionSpan? {
        val words = synchronized(pageIndexedWords) { pageIndexedWords[pageIndex] } ?: return null
        return PdfTextGeometry.selectWord(words, wordIndex)?.toSpan()
    }

    fun selectRange(pageIndex: Int, startWordIndex: Int, endWordIndex: Int): TextSelectionSpan? {
        val words = synchronized(pageIndexedWords) { pageIndexedWords[pageIndex] } ?: return null
        return PdfTextGeometry.selectRange(words, startWordIndex, endWordIndex)?.toSpan()
    }

    fun selectLine(pageIndex: Int, anchorWordIndex: Int): TextSelectionSpan? {
        val words = synchronized(pageIndexedWords) { pageIndexedWords[pageIndex] } ?: return null
        return PdfTextGeometry.selectLine(words, anchorWordIndex)?.toSpan()
    }

    fun selectSentence(pageIndex: Int, anchorWordIndex: Int): TextSelectionSpan? {
        val words = synchronized(pageIndexedWords) { pageIndexedWords[pageIndex] } ?: return null
        return PdfTextGeometry.selectSentence(words, anchorWordIndex)?.toSpan()
    }

    private fun supportsNativePdfLinks(): Boolean {
        return Build.VERSION.SDK_INT >= 35 ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13)
    }

    private fun extractNativePageLinksIfSupported(page: PdfRenderer.Page, pageIndex: Int) {
        if (!supportsNativePdfLinks()) return
        val alreadyLoaded = synchronized(nativePageLinks) { nativePageLinks.containsKey(pageIndex) }
        if (alreadyLoaded) return
        try {
            val extracted = Api35PdfLinksHelper.readLinks(page, pageIndex)
            synchronized(nativePageLinks) {
                nativePageLinks[pageIndex] = extracted
            }
        } catch (_: Throwable) {
        }
    }

    fun getLinksForPage(pageIndex: Int): List<IndexedPdfLink> {
        val native = synchronized(nativePageLinks) { nativePageLinks[pageIndex] }
        if (!native.isNullOrEmpty()) return native
        return parsedLinksFallback?.getLinksForPage(pageIndex).orEmpty()
    }

    fun findLinkAt(localX: Float, localY: Float, pageIndex: Int): IndexedPdfLink? {
        val links = getLinksForPage(pageIndex)
        return PdfLinkExtractor.findLinkAt(links, localX, localY, touchPadding = 4.5f)
    }

    fun close() {
        try {
            renderer?.close()
        } catch (_: Exception) {}
        try {
            pfd?.close()
        } catch (_: Exception) {}
        renderer = null
        pfd = null
        parsedLinksFallback = null
        pageCache.evictAll()
        zoomTileCache.evictAll()
        synchronized(pageIndexedWords) {
            pageIndexedWords.clear()
        }
        synchronized(nativePageLinks) {
            nativePageLinks.clear()
        }
        synchronized(inFlightRequests) {
            inFlightRequests.clear()
        }
        synchronized(inFlightZoomTiles) {
            inFlightZoomTiles.clear()
        }
        synchronized(inFlightOcr) {
            inFlightOcr.clear()
        }
    }
}

private object Api35PdfLinksHelper {
    @SuppressLint("NewApi")
    fun readLinks(page: PdfRenderer.Page, pageIndex: Int): List<IndexedPdfLink> {
        val result = ArrayList<IndexedPdfLink>()
        for (gotoLink in page.gotoLinks) {
            val dest = gotoLink.destination
            val target = PdfLinkTarget.InternalPage(
                pageIndex = dest.pageNumber,
                destX = dest.xCoordinate,
                destY = dest.yCoordinate
            )
            for (r in gotoLink.bounds) {
                result.add(
                    IndexedPdfLink(
                        pageIndex = pageIndex,
                        box = TextBox(r.left, r.top, r.right, r.bottom),
                        target = target
                    )
                )
            }
        }
        for (uriLink in page.linkContents) {
            val uriStr = uriLink.uri?.toString().orEmpty()
            if (uriStr.isBlank()) continue
            val target = PdfLinkTarget.ExternalUrl(uriStr)
            for (r in uriLink.bounds) {
                result.add(
                    IndexedPdfLink(
                        pageIndex = pageIndex,
                        box = TextBox(r.left, r.top, r.right, r.bottom),
                        target = target
                    )
                )
            }
        }
        return result
    }
}
