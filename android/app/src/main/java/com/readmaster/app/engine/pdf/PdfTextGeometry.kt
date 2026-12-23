package com.readmaster.app.engine.pdf

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM axis-aligned bounding box in PDF point coordinates.
 */
data class TextBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f

    fun contains(x: Float, y: Float, padX: Float = 0f, padY: Float = 0f): Boolean {
        return x >= left - padX && x <= right + padX &&
            y >= top - padY && y <= bottom + padY
    }

    /**
     * Squared Euclidean distance from (x, y) to the closest point on this box.
     * Vertical delta is slightly weighted so closely stacked lines never lose to horizontal neighbors.
     */
    fun weightedDistanceSquared(x: Float, y: Float): Float {
        val dx = when {
            x < left -> left - x
            x > right -> x - right
            else -> 0f
        }
        val dy = when {
            y < top -> top - y
            y > bottom -> y - bottom
            else -> 0f
        }
        return dx * dx + (dy * dy) * 1.44f
    }

    fun rawDistance(x: Float, y: Float): Float {
        val dx = when {
            x < left -> left - x
            x > right -> x - right
            else -> 0f
        }
        val dy = when {
            y < top -> top - y
            y > bottom -> y - bottom
            else -> 0f
        }
        return hypot(dx, dy)
    }
}

/**
 * Word extracted from a PDF page with visual line and reading-order indices.
 */
data class IndexedWord(
    val text: String,
    val box: TextBox,
    val pageIndex: Int,
    val lineIndex: Int,
    val indexInPage: Int
)

/**
 * Contiguous word range selection with merged per-line visual highlight boxes and handles.
 */
data class IndexedTextSelection(
    val pageIndex: Int,
    val startIndex: Int,
    val endIndex: Int,
    val words: List<IndexedWord>,
    val lineBoxes: List<TextBox>,
    val startAnchorBox: TextBox,
    val endAnchorBox: TextBox,
    val text: String
)

/**
 * Pure geometric and linguistic helper for exact word hit-testing, line selection,
 * and cross-line sentence boundary detection on OCR/PDF text layouts.
 */
object PdfTextGeometry {

    private val NON_TERMINAL_ABBREVIATIONS = setOf(
        "mr.", "mrs.", "ms.", "dr.", "prof.", "sr.", "jr.",
        "st.", "rev.", "gen.", "col.", "lt.", "capt.",
        "e.g.", "i.e.", "etc.", "vs.", "fig.", "no.", "nos.",
        "vol.", "pp.", "ch.", "sec.", "approx.", "inc.", "ltd.", "corp."
    )

    private val STANDALONE_ATTACH_PUNCT = setOf(".", ",", ";", ":", "?", "!", ")", "]", "}", "”", "’", "%")

    /**
     * Groups extracted line runs into clean visual lines and assigns monotonic reading-order indices.
     * Merges consecutive fragments sitting on the same horizontal row (e.g. inline code/bold pills).
     */
    fun buildIndexedWords(
        rawLines: List<List<Pair<String, TextBox>>>,
        pageIndex: Int
    ): List<IndexedWord> {
        if (rawLines.isEmpty()) return emptyList()

        // First flatten non-empty lines with line metrics
        data class RawLineRun(
            val words: List<Pair<String, TextBox>>,
            val avgCenterY: Float,
            val avgHeight: Float,
            val minLeft: Float,
            val maxRight: Float
        )

        val runs = rawLines.mapNotNull { line ->
            val clean = line.filter { it.first.isNotBlank() }
            if (clean.isEmpty()) {
                null
            } else {
                val sorted = clean.sortedBy { it.second.left }
                val avgY = sorted.map { it.second.centerY }.average().toFloat()
                val avgH = sorted.map { it.second.height }.average().toFloat().coerceAtLeast(4f)
                RawLineRun(
                    words = sorted,
                    avgCenterY = avgY,
                    avgHeight = avgH,
                    minLeft = sorted.minOf { it.second.left },
                    maxRight = sorted.maxOf { it.second.right }
                )
            }
        }

        if (runs.isEmpty()) return emptyList()

        // Group runs that visually share the same horizontal text row
        val visualRows = mutableListOf<MutableList<Pair<String, TextBox>>>()
        var currentRow = runs[0].words.toMutableList()
        var currentRowY = runs[0].avgCenterY
        var currentRowH = runs[0].avgHeight
        var currentRowRight = runs[0].maxRight

        for (i in 1 until runs.size) {
            val next = runs[i]
            val sameVerticalBand = abs(next.avgCenterY - currentRowY) <= min(currentRowH, next.avgHeight) * 0.55f
            val continuesRight = next.minLeft >= currentRowRight - 10f
            if (sameVerticalBand && continuesRight) {
                currentRow.addAll(next.words)
                currentRow.sortBy { it.second.left }
                currentRowRight = max(currentRowRight, next.maxRight)
            } else {
                visualRows.add(currentRow)
                currentRow = next.words.toMutableList()
                currentRowY = next.avgCenterY
                currentRowH = next.avgHeight
                currentRowRight = next.maxRight
            }
        }
        visualRows.add(currentRow)

        val result = ArrayList<IndexedWord>()
        var wordCounter = 0
        for ((lineIdx, rowWords) in visualRows.withIndex()) {
            for ((text, box) in rowWords) {
                result.add(
                    IndexedWord(
                        text = text,
                        box = box,
                        pageIndex = pageIndex,
                        lineIndex = lineIdx,
                        indexInPage = wordCounter++
                    )
                )
            }
        }
        return result
    }

    /**
     * Pinpoint hit-testing at page-local (x, y) point coordinates.
     * Eliminates upward line bias by enforcing zero vertical padding on strict hits
     * and choosing the nearest bounding rectangle geometrically.
     */
    fun findWordAt(
        words: List<IndexedWord>,
        x: Float,
        y: Float,
        maxDistance: Float = 44f
    ): IndexedWord? {
        if (words.isEmpty()) return null

        // Pass 1: Strict vertical bounds (0f vertical padding) + 1.5pt horizontal thin-char cushion
        var bestDirect: IndexedWord? = null
        var bestDirectScore = Float.MAX_VALUE
        for (w in words) {
            val b = w.box
            if (b.contains(x, y, padX = 1.5f, padY = 0f)) {
                val dy = y - b.centerY
                val dx = when {
                    x < b.left -> b.left - x
                    x > b.right -> x - b.right
                    else -> abs(x - b.centerX) * 0.1f
                }
                val score = dy * dy * 4f + dx * dx
                if (score < bestDirectScore) {
                    bestDirectScore = score
                    bestDirect = w
                }
            }
        }
        if (bestDirect != null) return bestDirect

        // Pass 2: Same vertical band with tight 1.5pt cushion and horizontal margin (inter-word spaces)
        var bestBand: IndexedWord? = null
        var bestBandScore = Float.MAX_VALUE
        for (w in words) {
            val b = w.box
            if (b.contains(x, y, padX = 7.0f, padY = 1.5f)) {
                val score = b.weightedDistanceSquared(x, y) + abs(y - b.centerY) * 0.5f
                if (score < bestBandScore) {
                    bestBandScore = score
                    bestBand = w
                }
            }
        }
        if (bestBand != null) return bestBand

        // Pass 3: Closest word bounding box within maxDistance
        var closestWord: IndexedWord? = null
        var minScore = Float.MAX_VALUE
        for (w in words) {
            val b = w.box
            if (b.rawDistance(x, y) <= maxDistance) {
                val score = b.weightedDistanceSquared(x, y)
                if (score < minScore) {
                    minScore = score
                    closestWord = w
                }
            }
        }
        return closestWord
    }

    /**
     * Selects a single word by page word index.
     */
    fun selectWord(words: List<IndexedWord>, wordIndex: Int): IndexedTextSelection? {
        return selectRange(words, wordIndex, wordIndex)
    }

    /**
     * Selects an inclusive range of words from [startWordIndex] to [endWordIndex],
     * producing merged per-line selection rectangles and clean copyable text.
     */
    fun selectRange(
        words: List<IndexedWord>,
        startWordIndex: Int,
        endWordIndex: Int
    ): IndexedTextSelection? {
        if (words.isEmpty()) return null
        val lo = min(startWordIndex, endWordIndex).coerceIn(0, words.lastIndex)
        val hi = max(startWordIndex, endWordIndex).coerceIn(0, words.lastIndex)
        val slice = words.subList(lo, hi + 1)
        if (slice.isEmpty()) return null

        val mergedLines = mutableListOf<TextBox>()
        var currentLine = slice[0].lineIndex
        var l = slice[0].box.left
        var t = slice[0].box.top
        var r = slice[0].box.right
        var b = slice[0].box.bottom

        for (i in 1 until slice.size) {
            val w = slice[i]
            if (w.lineIndex == currentLine) {
                l = min(l, w.box.left)
                t = min(t, w.box.top)
                r = max(r, w.box.right)
                b = max(b, w.box.bottom)
            } else {
                mergedLines.add(TextBox(l - 1.5f, t - 1.5f, r + 1.5f, b + 1.5f))
                currentLine = w.lineIndex
                l = w.box.left
                t = w.box.top
                r = w.box.right
                b = w.box.bottom
            }
        }
        mergedLines.add(TextBox(l - 1.5f, t - 1.5f, r + 1.5f, b + 1.5f))

        return IndexedTextSelection(
            pageIndex = slice[0].pageIndex,
            startIndex = lo,
            endIndex = hi,
            words = slice,
            lineBoxes = mergedLines,
            startAnchorBox = slice.first().box,
            endAnchorBox = slice.last().box,
            text = formatSelectedWords(slice)
        )
    }

    /**
     * Selects the complete visual line containing [anchorWordIndex].
     */
    fun selectLine(words: List<IndexedWord>, anchorWordIndex: Int): IndexedTextSelection? {
        if (words.isEmpty() || anchorWordIndex !in words.indices) return null
        val targetLine = words[anchorWordIndex].lineIndex
        var lo = anchorWordIndex
        var hi = anchorWordIndex
        while (lo > 0 && words[lo - 1].lineIndex == targetLine) {
            lo--
        }
        while (hi < words.lastIndex && words[hi + 1].lineIndex == targetLine) {
            hi++
        }
        return selectRange(words, lo, hi)
    }

    /**
     * Selects the complete sentence containing [anchorWordIndex] across line breaks,
     * respecting abbreviations, decimals, list markers, and paragraph/heading breaks.
     */
    fun selectSentence(words: List<IndexedWord>, anchorWordIndex: Int): IndexedTextSelection? {
        if (words.isEmpty() || anchorWordIndex !in words.indices) return null

        val typicalHeight = words.map { it.box.height }.sorted().let {
            if (it.isEmpty()) 12f else it[it.size / 2].coerceAtLeast(8f)
        }

        var lo = anchorWordIndex
        while (lo > 0) {
            val prev = words[lo - 1]
            val curr = words[lo]
            if (isParagraphOrHeadingBoundary(prev, curr, typicalHeight)) break
            if (endsSentence(prev.text)) break
            lo--
        }

        var hi = anchorWordIndex
        while (hi < words.lastIndex) {
            val curr = words[hi]
            val next = words[hi + 1]
            if (endsSentence(curr.text) && !isListMarkerOnly(curr, lo, hi)) break
            if (isParagraphOrHeadingBoundary(curr, next, typicalHeight)) break
            hi++
        }

        return selectRange(words, lo, hi)
    }

    private fun isParagraphOrHeadingBoundary(
        prev: IndexedWord,
        next: IndexedWord,
        typicalHeight: Float
    ): Boolean {
        if (prev.lineIndex == next.lineIndex) return false
        val verticalGap = next.box.top - prev.box.bottom
        // Large gap between lines OR upward column jump
        if (verticalGap > max(18f, typicalHeight * 1.6f) || verticalGap < -typicalHeight * 1.5f) {
            return true
        }
        // Font size jump (heading <-> body)
        val h1 = prev.box.height.coerceAtLeast(4f)
        val h2 = next.box.height.coerceAtLeast(4f)
        if (abs(h1 - h2) > min(h1, h2) * 0.45f) {
            return true
        }
        return false
    }

    private fun isListMarkerOnly(word: IndexedWord, sentenceStartIndex: Int, currentIndex: Int): Boolean {
        if (currentIndex > sentenceStartIndex + 1) return false
        val trimmed = word.text.trim()
        return trimmed.matches(Regex("^(\\d+|[a-zA-Z])\\.$"))
    }

    internal fun endsSentence(rawToken: String): Boolean {
        val stripped = rawToken.trim().trimEnd('"', '\'', '”', '’', ')', ']', '}')
        if (stripped.isEmpty()) return false
        val lastChar = stripped.last()
        if (lastChar != '.' && lastChar != '!' && lastChar != '?') {
            return false
        }
        if (lastChar == '!' || lastChar == '?') {
            return true
        }

        // Token ends with '.'
        val lower = stripped.lowercase()
        if (lower in NON_TERMINAL_ABBREVIATIONS) return false
        // Ignore ellipses or list item numbering like "1."
        if (stripped.endsWith("..")) return false
        if (stripped.matches(Regex("^(\\d+(\\.\\d+)*)\\.$"))) return false
        // Single uppercase letter initials (excluding "I.")
        if (stripped.length == 2 && stripped[0].isUpperCase() && stripped[0] != 'I') return false
        // Multi-dot abbreviations like U.S. or e.g.
        if (Regex("^([a-zA-Z]\\.){2,}$").matches(stripped)) return false

        return true
    }

    /**
     * Formats selected words into clean copy-ready text.
     */
    fun formatSelectedWords(words: List<IndexedWord>): String {
        if (words.isEmpty()) return ""
        val sb = StringBuilder(words.size * 6)
        for (i in words.indices) {
            val token = words[i].text.trim()
            if (token.isEmpty()) continue
            if (sb.isNotEmpty()) {
                val isStandalonePunct = token in STANDALONE_ATTACH_PUNCT
                if (!isStandalonePunct) {
                    sb.append(' ')
                }
            }
            sb.append(token)
        }
        return sb.toString()
    }
}
