package com.readmaster.app.engine.pdf

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Inflater
import kotlin.math.max
import kotlin.math.min

sealed class PdfLinkTarget {
    data class InternalPage(
        val pageIndex: Int,
        val destX: Float? = null,
        val destY: Float? = null
    ) : PdfLinkTarget()

    data class ExternalUrl(val uri: String) : PdfLinkTarget()
}

data class IndexedPdfLink(
    val pageIndex: Int,
    val box: TextBox,
    val target: PdfLinkTarget
)

/**
 * Pure-Kotlin PDF link annotation parser supporting classic xref tables, incremental updates,
 * FlateDecode compressed Object Streams (/ObjStm), page tree box/rotation inheritance,
 * /GoTo page destinations, named /Dests & /Names->/Dests trees, and /URI web links.
 * Provides consistent link resolution across all Android versions (API 33+).
 */
object PdfLinkExtractor {

    sealed class PdfVal {
        data object Null : PdfVal()
        data class Bool(val v: Boolean) : PdfVal()
        data class Num(val v: Double) : PdfVal()
        data class Name(val v: String) : PdfVal()
        data class Str(val v: String) : PdfVal()
        data class Arr(val items: List<PdfVal>) : PdfVal()
        data class Dict(val map: Map<String, PdfVal>) : PdfVal() {
            operator fun get(key: String): PdfVal? = map[key]
            fun containsKey(key: String): Boolean = map.containsKey(key)
        }
        data class Ref(val objNum: Int, val gen: Int) : PdfVal()
    }

    data class PageGeometry(
        val objNum: Int,
        val pageIndex: Int,
        val cropBox: FloatArray,
        val rotate: Int
    )

    class ParsedPdfLinks(
        private val doc: PdfObjectStore,
        val pageCount: Int,
        private val pageGeometries: List<PageGeometry>,
        private val pageObjToIndex: Map<Int, Int>,
        private val namedDests: Map<String, PdfVal>
    ) {
        private val pageLinksCache = HashMap<Int, List<IndexedPdfLink>>()

        fun getLinksForPage(pageIndex: Int): List<IndexedPdfLink> {
            synchronized(pageLinksCache) {
                pageLinksCache[pageIndex]?.let { return it }
            }
            val geom = pageGeometries.getOrNull(pageIndex) ?: return emptyList()
            val pageDict = doc.getDict(geom.objNum) ?: return emptyList()
            val annotsVal = doc.resolve(pageDict["Annots"]) as? PdfVal.Arr ?: run {
                synchronized(pageLinksCache) { pageLinksCache[pageIndex] = emptyList() }
                return emptyList()
            }

            val links = mutableListOf<IndexedPdfLink>()
            for (item in annotsVal.items) {
                val annot = doc.resolve(item) as? PdfVal.Dict ?: continue
                val subtype = (doc.resolve(annot["Subtype"]) as? PdfVal.Name)?.v
                if (subtype != null && subtype != "Link") continue
                if (subtype == null && !annot.containsKey("A") && !annot.containsKey("Dest")) continue

                val rectArr = doc.resolve(annot["Rect"]) as? PdfVal.Arr ?: continue
                if (rectArr.items.size < 4) continue
                val rx0 = (doc.resolve(rectArr.items[0]) as? PdfVal.Num)?.v?.toFloat() ?: continue
                val ry0 = (doc.resolve(rectArr.items[1]) as? PdfVal.Num)?.v?.toFloat() ?: continue
                val rx1 = (doc.resolve(rectArr.items[2]) as? PdfVal.Num)?.v?.toFloat() ?: continue
                val ry1 = (doc.resolve(rectArr.items[3]) as? PdfVal.Num)?.v?.toFloat() ?: continue

                val target = resolveAnnotationTarget(annot) ?: continue
                val box = transformPdfRectToPageBox(rx0, ry0, rx1, ry1, geom.cropBox, geom.rotate)
                if (box.width > 0.5f && box.height > 0.5f) {
                    links.add(IndexedPdfLink(pageIndex = pageIndex, box = box, target = target))
                }
            }

            synchronized(pageLinksCache) {
                pageLinksCache[pageIndex] = links
            }
            return links
        }

        private fun resolveAnnotationTarget(annot: PdfVal.Dict): PdfLinkTarget? {
            // 1. Direct /Dest entry on Link annotation
            val directDest = annot["Dest"]
            if (directDest != null) {
                return resolveDestination(directDest)
            }

            // 2. Action dictionary /A
            val action = doc.resolve(annot["A"]) as? PdfVal.Dict ?: return null
            val actionType = (doc.resolve(action["S"]) as? PdfVal.Name)?.v ?: return null
            return when (actionType) {
                "GoTo" -> {
                    val dest = action["D"] ?: return null
                    resolveDestination(dest)
                }
                "URI" -> {
                    val uri = (doc.resolve(action["URI"]) as? PdfVal.Str)?.v?.trim()
                    if (!uri.isNullOrBlank()) PdfLinkTarget.ExternalUrl(uri) else null
                }
                else -> null
            }
        }

        private fun resolveDestination(destVal: PdfVal, depth: Int = 0): PdfLinkTarget.InternalPage? {
            if (depth > 4) return null
            return when (val resolved = doc.resolve(destVal)) {
                is PdfVal.Arr -> resolveDestArray(resolved)
                is PdfVal.Dict -> resolved["D"]?.let { resolveDestination(it, depth + 1) }
                is PdfVal.Str -> namedDests[resolved.v]?.let { resolveDestination(it, depth + 1) }
                is PdfVal.Name -> namedDests[resolved.v]?.let { resolveDestination(it, depth + 1) }
                else -> null
            }
        }

        private fun resolveDestArray(arr: PdfVal.Arr): PdfLinkTarget.InternalPage? {
            if (arr.items.isEmpty()) return null
            val first = arr.items[0]
            val pageIdx = when (first) {
                is PdfVal.Ref -> pageObjToIndex[first.objNum]
                is PdfVal.Num -> first.v.toInt().takeIf { it in 0 until pageCount }
                else -> null
            } ?: return null
            return PdfLinkTarget.InternalPage(pageIndex = pageIdx)
        }
    }

    /**
     * Parses link structure from raw PDF bytes. Safe for corrupted/encrypted PDFs (returns null cleanly).
     */
    fun parse(pdfBytes: ByteArray): ParsedPdfLinks? {
        return try {
            val store = PdfObjectStore.index(pdfBytes)
            val rootRef = store.findCatalogObjNum() ?: return null
            val catalog = store.getDict(rootRef) ?: return null
            val pagesRef = (catalog["Pages"] as? PdfVal.Ref)?.objNum ?: return null

            val geometries = mutableListOf<PageGeometry>()
            val pageObjToIndex = HashMap<Int, Int>()
            collectPagesRecursive(
                store = store,
                nodeObjNum = pagesRef,
                inheritedMediaBox = floatArrayOf(0f, 0f, 612f, 792f),
                inheritedCropBox = null,
                inheritedRotate = 0,
                outPages = geometries,
                outMap = pageObjToIndex,
                visited = HashSet()
            )
            if (geometries.isEmpty()) return null

            val namedDests = HashMap<String, PdfVal>()
            // 1. Classic PDF 1.1 /Dests dictionary on Catalog
            (store.resolve(catalog["Dests"]) as? PdfVal.Dict)?.let { destDict ->
                for ((k, v) in destDict.map) {
                    namedDests[k] = v
                }
            }
            // 2. Modern PDF 1.2+ /Names -> /Dests name tree
            (store.resolve(catalog["Names"]) as? PdfVal.Dict)?.let { namesDict ->
                val destsRoot = store.resolve(namesDict["Dests"]) as? PdfVal.Dict
                if (destsRoot != null) {
                    collectNameTree(store, destsRoot, namedDests, HashSet())
                }
            }

            ParsedPdfLinks(
                doc = store,
                pageCount = geometries.size,
                pageGeometries = geometries,
                pageObjToIndex = pageObjToIndex,
                namedDests = namedDests
            )
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Hit-tests [links] at page-local point coordinates (x, y).
     */
    fun findLinkAt(
        links: List<IndexedPdfLink>,
        x: Float,
        y: Float,
        touchPadding: Float = 4f
    ): IndexedPdfLink? {
        if (links.isEmpty()) return null
        var best: IndexedPdfLink? = null
        var bestArea = Float.MAX_VALUE
        for (link in links) {
            if (link.box.contains(x, y, padX = touchPadding, padY = touchPadding)) {
                val area = link.box.width * link.box.height
                if (area < bestArea) {
                    bestArea = area
                    best = link
                }
            }
        }
        return best
    }

    /**
     * Transforms a PDF bottom-left user-space /Rect [rx0, ry0, rx1, ry1] into Android PdfRenderer
     * top-left point coordinates, factoring CropBox origin and /Rotate (0, 90, 180, 270).
     */
    fun transformPdfRectToPageBox(
        rx0: Float,
        ry0: Float,
        rx1: Float,
        ry1: Float,
        cropBox: FloatArray,
        rotateDeg: Int
    ): TextBox {
        val bx0 = cropBox[0]
        val by0 = cropBox[1]
        val bw = (cropBox[2] - cropBox[0]).coerceAtLeast(1f)
        val bh = (cropBox[3] - cropBox[1]).coerceAtLeast(1f)

        val rot = ((rotateDeg % 360) + 360) % 360

        fun mapPoint(px: Float, py: Float): Pair<Float, Float> {
            val u = px - bx0
            val v = py - by0
            return when (rot) {
                90 -> v to u
                180 -> (bw - u) to v
                270 -> (bh - v) to (bw - u)
                else -> u to (bh - v)
            }
        }

        val (ax0, ay0) = mapPoint(rx0, ry0)
        val (ax1, ay1) = mapPoint(rx1, ry1)
        return TextBox(
            left = min(ax0, ax1),
            top = min(ay0, ay1),
            right = max(ax0, ax1),
            bottom = max(ay0, ay1)
        )
    }

    private fun collectPagesRecursive(
        store: PdfObjectStore,
        nodeObjNum: Int,
        inheritedMediaBox: FloatArray,
        inheritedCropBox: FloatArray?,
        inheritedRotate: Int,
        outPages: MutableList<PageGeometry>,
        outMap: MutableMap<Int, Int>,
        visited: MutableSet<Int>
    ) {
        if (!visited.add(nodeObjNum)) return
        val dict = store.getDict(nodeObjNum) ?: return
        val mediaBox = extractBox4(store, dict["MediaBox"]) ?: inheritedMediaBox
        val cropBox = extractBox4(store, dict["CropBox"]) ?: inheritedCropBox
        val rotate = (store.resolve(dict["Rotate"]) as? PdfVal.Num)?.v?.toInt() ?: inheritedRotate

        val kidsVal = store.resolve(dict["Kids"]) as? PdfVal.Arr
        if (kidsVal != null && kidsVal.items.isNotEmpty()) {
            for (kid in kidsVal.items) {
                val ref = kid as? PdfVal.Ref ?: continue
                collectPagesRecursive(store, ref.objNum, mediaBox, cropBox, rotate, outPages, outMap, visited)
            }
        } else {
            val typeName = (store.resolve(dict["Type"]) as? PdfVal.Name)?.v
            if (typeName == "Page" || typeName == null) {
                val idx = outPages.size
                val effectiveBox = cropBox ?: mediaBox
                outMap[nodeObjNum] = idx
                outPages.add(PageGeometry(nodeObjNum, idx, effectiveBox, rotate))
            }
        }
    }

    private fun collectNameTree(
        store: PdfObjectStore,
        nodeDict: PdfVal.Dict,
        outMap: MutableMap<String, PdfVal>,
        visitedIds: MutableSet<Int>
    ) {
        if (visitedIds.size > 4096) return
        val namesArr = store.resolve(nodeDict["Names"]) as? PdfVal.Arr
        if (namesArr != null) {
            var i = 0
            while (i + 1 < namesArr.items.size) {
                val key = (store.resolve(namesArr.items[i]) as? PdfVal.Str)?.v
                    ?: (store.resolve(namesArr.items[i]) as? PdfVal.Name)?.v
                val value = namesArr.items[i + 1]
                if (key != null) {
                    outMap[key] = value
                }
                i += 2
            }
        }
        val kidsArr = store.resolve(nodeDict["Kids"]) as? PdfVal.Arr
        if (kidsArr != null) {
            for (kid in kidsArr.items) {
                val ref = kid as? PdfVal.Ref ?: continue
                if (visitedIds.add(ref.objNum)) {
                    val childDict = store.getDict(ref.objNum) ?: continue
                    collectNameTree(store, childDict, outMap, visitedIds)
                }
            }
        }
    }

    private fun extractBox4(store: PdfObjectStore, value: PdfVal?): FloatArray? {
        val arr = store.resolve(value) as? PdfVal.Arr ?: return null
        if (arr.items.size < 4) return null
        val x0 = (store.resolve(arr.items[0]) as? PdfVal.Num)?.v?.toFloat() ?: return null
        val y0 = (store.resolve(arr.items[1]) as? PdfVal.Num)?.v?.toFloat() ?: return null
        val x1 = (store.resolve(arr.items[2]) as? PdfVal.Num)?.v?.toFloat() ?: return null
        val y1 = (store.resolve(arr.items[3]) as? PdfVal.Num)?.v?.toFloat() ?: return null
        return floatArrayOf(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1))
    }

    class PdfObjectStore private constructor(
        private val data: ByteArray,
        private val objOffsets: Map<Int, Int>,
        private val compressedEntries: MutableMap<Int, ByteArray>
    ) {
        private val parsedCache = HashMap<Int, PdfVal>()

        fun getDict(objNum: Int): PdfVal.Dict? = getObject(objNum) as? PdfVal.Dict

        fun resolve(v: PdfVal?): PdfVal? {
            var current = v
            var hops = 0
            while (current is PdfVal.Ref && hops < 12) {
                current = getObject(current.objNum)
                hops++
            }
            return current
        }

        fun findCatalogObjNum(): Int? {
            // Check trailer /Root near the tail of file first (fastest & authoritative for incremental saves)
            val tailStart = max(0, data.size - 8192)
            val tailStr = String(data, tailStart, data.size - tailStart, StandardCharsets.ISO_8859_1)
            val rootMatch = Regex("/Root\\s+(\\d+)\\s+\\d+\\s+R").findAll(tailStr).lastOrNull()
            if (rootMatch != null) {
                val id = rootMatch.groupValues[1].toIntOrNull()
                if (id != null && getDict(id) != null) return id
            }
            // Fallback: check /Type /Catalog in indexed objects (highest objNum wins if multiple revisions)
            for (objNum in objOffsets.keys.sortedDescending()) {
                val d = getDict(objNum) ?: continue
                if ((d["Type"] as? PdfVal.Name)?.v == "Catalog") {
                    return objNum
                }
            }
            // Also check compressed entries if catalog somehow resides inside ObjStm
            for (objNum in compressedEntries.keys.sortedDescending()) {
                val d = getDict(objNum) ?: continue
                if ((d["Type"] as? PdfVal.Name)?.v == "Catalog") {
                    return objNum
                }
            }
            return null
        }

        fun getObject(objNum: Int): PdfVal? {
            synchronized(parsedCache) {
                parsedCache[objNum]?.let { return it }
            }

            val value: PdfVal? = compressedEntries[objNum]?.let { raw ->
                PdfLexer(raw, 0, raw.size).parseValue(0)
            } ?: objOffsets[objNum]?.let { offset ->
                parseIndirectBody(data, offset)
            }

            if (value != null) {
                synchronized(parsedCache) {
                    parsedCache[objNum] = value
                }
            }
            return value
        }

        companion object {
            private val OBJ_PATTERN = Regex("""(?:^|[\r\n])\s*(\d+)\s+\d+\s+obj\b""")

            fun index(bytes: ByteArray): PdfObjectStore {
                val offsets = HashMap<Int, Int>()
                val objStmIds = mutableListOf<Int>()

                // Scan for indirect objects linearly while skipping binary streams cleanly
                var pos = 0
                val n = bytes.size
                while (pos < n) {
                    // Find next " obj"
                    val objIdx = findIndirectObjHeader(bytes, pos) ?: break
                    val (objNum, bodyStart, endPos) = objIdx
                    offsets[objNum] = bodyStart
                    pos = endPos
                }

                val compressed = HashMap<Int, ByteArray>()
                val store = PdfObjectStore(bytes, offsets, compressed)

                // Find and unpack any /Type /ObjStm streams so compressed annotations/pages/dests are accessible
                for ((objNum, bodyStart) in offsets) {
                    if (looksLikeObjStm(bytes, bodyStart)) {
                        unpackObjStm(bytes, bodyStart, compressed)
                    }
                }
                return store
            }

            private data class FoundObj(val objNum: Int, val bodyStart: Int, val nextScanPos: Int)

            private fun findIndirectObjHeader(bytes: ByteArray, start: Int): FoundObj? {
                val n = bytes.size
                var i = start
                while (i + 5 < n) {
                    // Quick check for digit at start of line/token
                    if (i == 0 || bytes[i - 1] == '\n'.code.toByte() || bytes[i - 1] == '\r'.code.toByte() || bytes[i - 1] == ' '.code.toByte()) {
                        val b = bytes[i].toInt()
                        if (b in '0'.code..'9'.code) {
                            val header = tryParseObjHeaderAt(bytes, i)
                            if (header != null) {
                                val nextPos = skipObjectBodyFast(bytes, header.second)
                                return FoundObj(header.first, header.second, nextPos)
                            }
                        }
                    }
                    i++
                }
                return null
            }

            private fun tryParseObjHeaderAt(bytes: ByteArray, pos: Int): Pair<Int, Int>? {
                val n = bytes.size
                var p = pos
                var objNum = 0L
                var digits = 0
                while (p < n && bytes[p] in '0'.code.toByte()..'9'.code.toByte()) {
                    objNum = objNum * 10 + (bytes[p] - '0'.code.toByte())
                    digits++
                    p++
                    if (digits > 9) return null
                }
                if (digits == 0 || p >= n || !isPdfWhitespace(bytes[p])) return null
                while (p < n && isPdfWhitespace(bytes[p])) p++
                // gen number
                var genDigits = 0
                while (p < n && bytes[p] in '0'.code.toByte()..'9'.code.toByte()) {
                    genDigits++
                    p++
                    if (genDigits > 5) return null
                }
                if (genDigits == 0 || p + 3 >= n || !isPdfWhitespace(bytes[p])) return null
                while (p < n && isPdfWhitespace(bytes[p])) p++
                if (p + 3 <= n &&
                    bytes[p] == 'o'.code.toByte() &&
                    bytes[p + 1] == 'b'.code.toByte() &&
                    bytes[p + 2] == 'j'.code.toByte() &&
                    (p + 3 == n || isPdfDelimiterOrWs(bytes[p + 3]))
                ) {
                    return objNum.toInt() to (p + 3)
                }
                return null
            }

            private fun skipObjectBodyFast(bytes: ByteArray, bodyStart: Int): Int {
                val n = bytes.size
                var p = bodyStart
                while (p + 6 <= n) {
                    if (bytes[p] == 's'.code.toByte() && matchAscii(bytes, p, "stream") &&
                        isPrecededByDictEnd(bytes, p) &&
                        (p + 6 < n && (bytes[p + 6] == '\n'.code.toByte() || bytes[p + 6] == '\r'.code.toByte()))
                    ) {
                        p += 6
                        val endStream = findAscii(bytes, p, "endstream")
                        p = if (endStream >= 0) endStream + 9 else p
                        continue
                    }
                    if (bytes[p] == 'e'.code.toByte() && matchAscii(bytes, p, "endobj") &&
                        (p == 0 || isPdfDelimiterOrWs(bytes[p - 1]))
                    ) {
                        return p + 6
                    }
                    p++
                }
                return n
            }

            private fun isPrecededByDictEnd(bytes: ByteArray, streamPos: Int): Boolean {
                var back = streamPos - 1
                var scanned = 0
                while (back >= 1 && scanned < 8) {
                    val b = bytes[back]
                    if (b == '>'.code.toByte() && bytes[back - 1] == '>'.code.toByte()) {
                        return true
                    }
                    if (!isPdfWhitespace(b)) return false
                    back--
                    scanned++
                }
                return false
            }

            private fun looksLikeObjStm(bytes: ByteArray, bodyStart: Int): Boolean {
                val limit = min(bytes.size, bodyStart + 512)
                val header = String(bytes, bodyStart, limit - bodyStart, StandardCharsets.ISO_8859_1)
                return header.contains("/ObjStm") && header.contains("stream")
            }

            private fun unpackObjStm(bytes: ByteArray, bodyStart: Int, out: MutableMap<Int, ByteArray>) {
                try {
                    val lexer = PdfLexer(bytes, bodyStart, min(bytes.size, bodyStart + 2048))
                    val dict = lexer.parseValue(0) as? PdfVal.Dict ?: return
                    if ((dict["Type"] as? PdfVal.Name)?.v != "ObjStm") return
                    val firstOffset = (dict["First"] as? PdfVal.Num)?.v?.toInt() ?: return
                    val count = (dict["N"] as? PdfVal.Num)?.v?.toInt() ?: return
                    if (count <= 0 || count > 20000) return

                    var p = bodyStart + lexer.cursor
                    while (p < bytes.size && isPdfWhitespace(bytes[p])) p++
                    if (!matchAscii(bytes, p, "stream")) return
                    p += 6
                    if (p < bytes.size && bytes[p] == '\r'.code.toByte()) p++
                    if (p < bytes.size && bytes[p] == '\n'.code.toByte()) p++

                    val lengthVal = (dict["Length"] as? PdfVal.Num)?.v?.toInt()
                    val endStream = if (lengthVal != null && lengthVal > 0 && p + lengthVal <= bytes.size) {
                        p + lengthVal
                    } else {
                        findAscii(bytes, p, "endstream").takeIf { it >= p } ?: return
                    }

                    val filterName = when (val f = dict["Filter"]) {
                        is PdfVal.Name -> f.v
                        is PdfVal.Arr -> (f.items.firstOrNull() as? PdfVal.Name)?.v
                        else -> null
                    }
                    val streamBytes = if (filterName == "FlateDecode") {
                        inflateFlate(bytes, p, endStream - p) ?: return
                    } else if (filterName == null) {
                        bytes.copyOfRange(p, endStream)
                    } else {
                        return
                    }

                    if (firstOffset > streamBytes.size) return
                    val headerText = String(streamBytes, 0, firstOffset, StandardCharsets.ISO_8859_1).trim()
                    val nums = headerText.split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
                    val pairs = min(count, nums.size / 2)
                    for (idx in 0 until pairs) {
                        val objNum = nums[idx * 2]
                        val relStart = firstOffset + nums[idx * 2 + 1]
                        val relEnd = if (idx + 1 < pairs) {
                            firstOffset + nums[(idx + 1) * 2 + 1]
                        } else {
                            streamBytes.size
                        }
                        if (relStart in 0..relEnd && relEnd <= streamBytes.size) {
                            out[objNum] = streamBytes.copyOfRange(relStart, relEnd)
                        }
                    }
                } catch (_: Throwable) {
                }
            }

            private fun inflateFlate(bytes: ByteArray, offset: Int, length: Int): ByteArray? {
                val inflater = Inflater()
                return try {
                    inflater.setInput(bytes, offset, length)
                    val out = ByteArrayOutputStream(length * 2)
                    val buf = ByteArray(8192)
                    while (!inflater.finished()) {
                        val read = inflater.inflate(buf)
                        if (read == 0) {
                            if (inflater.needsInput() || inflater.needsDictionary()) break
                        } else {
                            out.write(buf, 0, read)
                        }
                    }
                    out.toByteArray()
                } catch (_: Throwable) {
                    null
                } finally {
                    inflater.end()
                }
            }

            private fun parseIndirectBody(bytes: ByteArray, bodyStart: Int): PdfVal? {
                return try {
                    val limit = min(bytes.size, bodyStart + 131072)
                    PdfLexer(bytes, bodyStart, limit).parseValue(0)
                } catch (_: Throwable) {
                    null
                }
            }

            private fun matchAscii(bytes: ByteArray, pos: Int, target: String): Boolean {
                if (pos + target.length > bytes.size) return false
                for (i in target.indices) {
                    if (bytes[pos + i] != target[i].code.toByte()) return false
                }
                return true
            }

            private fun findAscii(bytes: ByteArray, start: Int, target: String): Int {
                val limit = bytes.size - target.length
                val first = target[0].code.toByte()
                var p = start
                while (p <= limit) {
                    if (bytes[p] == first && matchAscii(bytes, p, target)) {
                        return p
                    }
                    p++
                }
                return -1
            }

            private fun isPdfWhitespace(b: Byte): Boolean =
                b == ' '.code.toByte() || b == '\n'.code.toByte() || b == '\r'.code.toByte() ||
                    b == '\t'.code.toByte() || b == 0.toByte() || b == 12.toByte()

            private fun isPdfDelimiterOrWs(b: Byte): Boolean =
                isPdfWhitespace(b) || b == '<'.code.toByte() || b == '>'.code.toByte() ||
                    b == '['.code.toByte() || b == ']'.code.toByte() || b == '/'.code.toByte() ||
                    b == '('.code.toByte() || b == ')'.code.toByte()
        }
    }

    private class PdfLexer(
        private val bytes: ByteArray,
        private val startOffset: Int,
        private val endOffset: Int
    ) {
        var cursor: Int = 0
            private set

        private fun pos(): Int = startOffset + cursor
        private fun remaining(): Int = endOffset - pos()
        private fun peek(): Int = if (pos() < endOffset) bytes[pos()].toInt() and 0xFF else -1
        private fun peekAt(delta: Int): Int {
            val idx = pos() + delta
            return if (idx in startOffset until endOffset) bytes[idx].toInt() and 0xFF else -1
        }

        private fun advance() {
            if (pos() < endOffset) cursor++
        }

        private fun skipWsAndComments() {
            while (pos() < endOffset) {
                val c = peek()
                when {
                    c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32 -> advance()
                    c == '%'.code -> {
                        while (pos() < endOffset && peek() != 10 && peek() != 13) advance()
                    }
                    else -> return
                }
            }
        }

        fun parseValue(depth: Int): PdfVal? {
            if (depth > 32) return null
            skipWsAndComments()
            val c = peek()
            if (c < 0) return null

            return when {
                c == '<'.code && peekAt(1) == '<'.code -> parseDict(depth)
                c == '<'.code -> parseHexString()
                c == '('.code -> parseLiteralString()
                c == '['.code -> parseArray(depth)
                c == '/'.code -> parseName()
                else -> parseKeywordNumberOrRef(depth)
            }
        }

        private fun parseDict(depth: Int): PdfVal.Dict {
            advance() // <
            advance() // <
            val map = LinkedHashMap<String, PdfVal>()
            while (pos() < endOffset) {
                skipWsAndComments()
                if (peek() == '>'.code && peekAt(1) == '>'.code) {
                    advance()
                    advance()
                    break
                }
                if (peek() != '/'.code) {
                    // Recover gracefully
                    advance()
                    continue
                }
                val key = parseName().v
                val valObj = parseValue(depth + 1) ?: PdfVal.Null
                map[key] = valObj
            }
            return PdfVal.Dict(map)
        }

        private fun parseArray(depth: Int): PdfVal.Arr {
            advance() // [
            val list = ArrayList<PdfVal>()
            while (pos() < endOffset) {
                skipWsAndComments()
                if (peek() == ']'.code) {
                    advance()
                    break
                }
                val v = parseValue(depth + 1) ?: break
                list.add(v)
            }
            return PdfVal.Arr(list)
        }

        private fun parseName(): PdfVal.Name {
            advance() // /
            val sb = StringBuilder()
            while (pos() < endOffset) {
                val c = peek()
                if (isDelimiterOrWs(c)) break
                advance()
                if (c == '#'.code && remaining() >= 2) {
                    val h1 = Character.digit(peek(), 16)
                    val h2 = Character.digit(peekAt(1), 16)
                    if (h1 >= 0 && h2 >= 0) {
                        advance()
                        advance()
                        sb.append(((h1 shl 4) or h2).toChar())
                        continue
                    }
                }
                sb.append(c.toChar())
            }
            return PdfVal.Name(sb.toString())
        }

        private fun parseLiteralString(): PdfVal.Str {
            advance() // (
            val out = ByteArrayOutputStream()
            var parenDepth = 1
            while (pos() < endOffset && parenDepth > 0) {
                val c = peek()
                advance()
                when (c) {
                    '('.code -> {
                        parenDepth++
                        out.write('('.code)
                    }
                    ')'.code -> {
                        parenDepth--
                        if (parenDepth > 0) out.write(')'.code)
                    }
                    '\\'.code -> {
                        if (pos() >= endOffset) break
                        val esc = peek()
                        advance()
                        when (esc) {
                            'n'.code -> out.write('\n'.code)
                            'r'.code -> out.write('\r'.code)
                            't'.code -> out.write('\t'.code)
                            'b'.code -> out.write('\b'.code)
                            'f'.code -> out.write(12)
                            '('.code -> out.write('('.code)
                            ')'.code -> out.write(')'.code)
                            '\\'.code -> out.write('\\'.code)
                            10, 13 -> if (esc == 13 && peek() == 10) advance()
                            in '0'.code..'7'.code -> {
                                var oct = esc - '0'.code
                                var d = 1
                                while (d < 3 && pos() < endOffset && peek() in '0'.code..'7'.code) {
                                    oct = (oct shl 3) or (peek() - '0'.code)
                                    advance()
                                    d++
                                }
                                out.write(oct)
                            }
                            else -> out.write(esc)
                        }
                    }
                    else -> out.write(c)
                }
            }
            return PdfVal.Str(decodePdfBytes(out.toByteArray()))
        }

        private fun parseHexString(): PdfVal.Str {
            advance() // <
            val out = ByteArrayOutputStream()
            var high = -1
            while (pos() < endOffset) {
                val c = peek()
                advance()
                if (c == '>'.code) break
                val d = Character.digit(c, 16)
                if (d >= 0) {
                    if (high < 0) {
                        high = d
                    } else {
                        out.write((high shl 4) or d)
                        high = -1
                    }
                }
            }
            if (high >= 0) {
                out.write(high shl 4)
            }
            return PdfVal.Str(decodePdfBytes(out.toByteArray()))
        }

        private fun decodePdfBytes(raw: ByteArray): String {
            if (raw.size >= 2 && raw[0] == 0xFE.toByte() && raw[1] == 0xFF.toByte()) {
                return String(raw, 2, raw.size - 2, StandardCharsets.UTF_16BE)
            }
            return String(raw, StandardCharsets.ISO_8859_1)
        }

        private fun parseKeywordNumberOrRef(depth: Int): PdfVal? {
            val tok1 = readToken() ?: return null
            if (tok1 == "true") return PdfVal.Bool(true)
            if (tok1 == "false") return PdfVal.Bool(false)
            if (tok1 == "null") return PdfVal.Null

            val num1 = tok1.toDoubleOrNull() ?: return null
            val int1 = tok1.toIntOrNull()
            if (int1 != null && int1 >= 0 && depth < 32) {
                val savedCursor = cursor
                skipWsAndComments()
                val tok2 = readToken()
                val int2 = tok2?.toIntOrNull()
                if (int2 != null && int2 >= 0) {
                    skipWsAndComments()
                    val tok3 = readToken()
                    if (tok3 == "R") {
                        return PdfVal.Ref(int1, int2)
                    }
                }
                cursor = savedCursor
            }
            return PdfVal.Num(num1)
        }

        private fun readToken(): String? {
            skipWsAndComments()
            val sb = StringBuilder()
            while (pos() < endOffset) {
                val c = peek()
                if (isDelimiterOrWs(c)) break
                sb.append(c.toChar())
                advance()
            }
            return if (sb.isEmpty()) null else sb.toString()
        }

        private fun isDelimiterOrWs(c: Int): Boolean {
            return c == -1 || c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32 ||
                c == '<'.code || c == '>'.code || c == '['.code || c == ']'.code ||
                c == '/'.code || c == '('.code || c == ')'.code || c == '%'.code
        }
    }
}
