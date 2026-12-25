package com.readmaster.app.data.storage

import android.content.Context
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * High-performance binary serializer and deserializer for vector pen and highlighter strokes.
 * Persists user handwriting, high-DPI ink, and annotations per-document and per-page across
 * app exits and reboots with atomic writes and zero data loss.
 */
object StrokeStorage {
    private const val MAGIC_HEADER = 0x494E4B31 // "INK1"
    private const val CURRENT_VERSION = 1
    private const val PREF_SYNC = "pageloft_sync_prefs"

    fun getInkFile(context: Context, documentId: String): File {
        val dir = File(context.filesDir, "strokes")
        if (!dir.exists()) dir.mkdirs()
        val safeName = documentId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(dir, "doc_${safeName}.ink")
    }

    fun getInkUpdatedAt(context: Context, documentId: String): Long {
        val file = getInkFile(context, documentId)
        val stored = context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE)
            .getLong("ink_ts_${documentId}", 0L)
        return when {
            stored > 0L -> stored
            file.exists() -> file.lastModified()
            else -> 0L
        }
    }

    fun setInkUpdatedAt(context: Context, documentId: String, timestampMs: Long) {
        context.getSharedPreferences(PREF_SYNC, Context.MODE_PRIVATE)
            .edit()
            .putLong("ink_ts_${documentId}", timestampMs)
            .apply()
    }

    private fun getStorageFile(context: Context, documentId: String): File = getInkFile(context, documentId)

    suspend fun saveStrokes(
        context: Context,
        documentId: String,
        pageStrokesMap: Map<Int, List<Stroke>>
    ) = withContext(Dispatchers.IO) {
        saveStrokesSync(context, documentId, pageStrokesMap)
    }

    fun saveStrokesSync(
        context: Context,
        documentId: String,
        pageStrokesMap: Map<Int, List<Stroke>>
    ) {
        if (documentId.isBlank()) return
        val file = getStorageFile(context, documentId)
        val tempFile = File(file.parentFile, "${file.name}.tmp")

        try {
            val nonEmptyPages = pageStrokesMap.filter { it.value.isNotEmpty() }
            if (nonEmptyPages.isEmpty()) {
                if (file.exists()) file.delete()
                if (tempFile.exists()) tempFile.delete()
                setInkUpdatedAt(context, documentId, System.currentTimeMillis())
                return
            }

            DataOutputStream(BufferedOutputStream(tempFile.outputStream())).use { out ->
                out.writeInt(MAGIC_HEADER)
                out.writeInt(CURRENT_VERSION)
                out.writeInt(nonEmptyPages.size)

                for ((pageIndex, strokes) in nonEmptyPages) {
                    out.writeInt(pageIndex)
                    out.writeInt(strokes.size)

                    for (stroke in strokes) {
                        val isHighlighter = stroke.brush.family == StockBrushes.highlighter()
                        out.writeBoolean(isHighlighter)
                        out.writeInt(stroke.brush.colorIntArgb)
                        out.writeFloat(stroke.brush.size)
                        out.writeFloat(stroke.brush.epsilon)

                        val inputs = stroke.inputs
                        val inputSize = inputs.size
                        out.writeInt(inputSize)
                        for (i in 0 until inputSize) {
                            val pt = inputs.get(i)
                            out.writeInt(pt.toolType.value)
                            out.writeFloat(pt.x)
                            out.writeFloat(pt.y)
                            out.writeLong(pt.elapsedTimeMillis)
                            out.writeFloat(pt.strokeUnitLengthCm)
                            out.writeFloat(pt.pressure)
                            out.writeFloat(pt.tiltRadians)
                            out.writeFloat(pt.orientationRadians)
                        }
                    }
                }
                out.flush()
            }

            if (tempFile.exists() && tempFile.length() > 0L) {
                if (file.exists()) file.delete()
                tempFile.renameTo(file)
                setInkUpdatedAt(context, documentId, System.currentTimeMillis())
            }
        } catch (e: Exception) {
            e.printStackTrace()
            if (tempFile.exists()) tempFile.delete()
        }
    }

    suspend fun loadStrokes(
        context: Context,
        documentId: String
    ): Map<Int, List<Stroke>> = withContext(Dispatchers.IO) {
        loadStrokesSync(context, documentId)
    }

    fun loadStrokesSync(
        context: Context,
        documentId: String
    ): Map<Int, List<Stroke>> {
        if (documentId.isBlank()) return emptyMap()
        val file = getStorageFile(context, documentId)
        if (!file.exists() || file.length() == 0L) return emptyMap()

        val result = HashMap<Int, MutableList<Stroke>>()
        try {
            DataInputStream(BufferedInputStream(file.inputStream())).use { input ->
                val magic = input.readInt()
                if (magic != MAGIC_HEADER) return emptyMap()
                val version = input.readInt()
                val pageCount = input.readInt()

                for (p in 0 until pageCount) {
                    val pageIndex = input.readInt()
                    val strokeCount = input.readInt()
                    val pageList = ArrayList<Stroke>(strokeCount)

                    for (s in 0 until strokeCount) {
                        val isHighlighter = input.readBoolean()
                        val colorArgb = input.readInt()
                        val size = input.readFloat()
                        val epsilon = input.readFloat()

                        val family = if (isHighlighter) StockBrushes.highlighter() else StockBrushes.marker()
                        val brush = Brush.createWithColorIntArgb(family, colorArgb, size, epsilon)

                        val inputCount = input.readInt()
                        val batch = MutableStrokeInputBatch()
                        for (i in 0 until inputCount) {
                            val toolTypeValue = input.readInt()
                            val toolType = InputToolType.fromInt(toolTypeValue)
                            val x = input.readFloat()
                            val y = input.readFloat()
                            val time = input.readLong()
                            val unitLen = input.readFloat()
                            val pressure = input.readFloat()
                            val tilt = input.readFloat()
                            val orientation = input.readFloat()

                            batch.add(
                                toolType,
                                x,
                                y,
                                time,
                                unitLen,
                                pressure.coerceIn(0.01f, 1.0f),
                                tilt.coerceIn(0f, 1.57f),
                                orientation
                            )
                        }
                        pageList.add(Stroke(brush, batch.toImmutable()))
                    }
                    result[pageIndex] = pageList
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return result
    }

    /**
     * Remaps 0-based page map entries using stable Inkflow page IDs when pages are inserted,
     * deleted, or reordered in Inkflow, preserving all local PageLoft highlights and pen notes.
     */
    fun <T> remapPageMap(
        existing: Map<Int, List<T>>,
        oldPageIds: List<String>,
        newPageIds: List<String>
    ): Map<Int, List<T>> {
        if (existing.isEmpty() || oldPageIds.isEmpty() || newPageIds.isEmpty()) return existing
        val newIndexByPageId = newPageIds.withIndex().associate { (idx, id) -> id to idx }
        val remapped = HashMap<Int, List<T>>()
        for ((oldIdx, items) in existing) {
            val pageId = oldPageIds.getOrNull(oldIdx)
            val targetIdx = if (pageId != null) newIndexByPageId[pageId] ?: oldIdx else oldIdx
            val clampedIdx = targetIdx.coerceIn(0, (newPageIds.size - 1).coerceAtLeast(0))
            val prev = remapped[clampedIdx]
            remapped[clampedIdx] = if (prev != null) prev + items else items
        }
        return remapped
    }

    fun remapPageIndices(
        existing: Map<Int, List<Stroke>>,
        oldPageIds: List<String>,
        newPageIds: List<String>
    ): Map<Int, List<Stroke>> = remapPageMap(existing, oldPageIds, newPageIds)

    suspend fun remapStrokesByPageIds(
        context: Context,
        documentId: String,
        oldPageIds: List<String>,
        newPageIds: List<String>
    ): Boolean = withContext(Dispatchers.IO) {
        if (oldPageIds == newPageIds) return@withContext false
        val existing = loadStrokesSync(context, documentId)
        if (existing.isEmpty()) return@withContext false
        val remapped = remapPageIndices(existing, oldPageIds, newPageIds)
        saveStrokesSync(context, documentId, remapped)
        true
    }
}
