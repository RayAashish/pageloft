package com.readmaster.app

import com.readmaster.app.data.storage.StrokeStorage
import com.readmaster.app.data.sync.InkflowLocalDocMeta
import com.readmaster.app.data.sync.InkflowSyncEngine
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32

class InkflowSyncEngineTest {

    private fun buildMinimalInkPageV4(): ByteArray {
        val rawOut = ByteArrayOutputStream()
        val dataOut = DataOutputStream(rawOut)
        dataOut.writeInt(0x494E4B31) // "INK1"
        dataOut.writeInt(4) // v4
        dataOut.writeUTF("pg-root-1")
        dataOut.writeUTF("nb-dsa-1")
        dataOut.writeInt(0)
        dataOut.writeUTF("Segment Tree Notes")
        dataOut.writeInt(2) // GRID
        dataOut.writeLong(1700000000000L)
        dataOut.writeLong(1700000005000L)

        // 0 strokes in unit test to avoid native JNI dependency in pure JVM
        dataOut.writeInt(0)
        // 1 image metadata + 1 text box metadata
        dataOut.writeInt(1)
        dataOut.writeUTF("""{"id":"img-1","type":"image","assetRef":"diagram.webp","x":40,"y":120,"width":320,"height":180}""")
        dataOut.writeInt(1)
        dataOut.writeUTF("""{"text":"Query O(log N)","x":80,"y":360,"width":300,"height":90,"fontSizeSp":18,"isBold":true}""")
        dataOut.flush()

        val content = rawOut.toByteArray()
        val crc = CRC32().apply { update(content) }.value
        val combined = ByteArray(content.size + 8)
        System.arraycopy(content, 0, combined, 0, content.size)
        ByteBuffer.wrap(combined, content.size, 8).putLong(crc)
        return combined
    }

    @Test
    fun parseInkPageBytes_decodesV4MetadataAndValidatesCrc32() {
        val raw = buildMinimalInkPageV4()
        val parsed = InkflowSyncEngine.parseInkPageBytes(raw, verifyChecksum = true)
        assertEquals("pg-root-1", parsed.pageId)
        assertEquals("nb-dsa-1", parsed.notebookId)
        assertEquals("Segment Tree Notes", parsed.title)
        assertEquals(2, parsed.templateOrdinal)
        assertEquals(1, parsed.images.size)
        assertEquals("diagram.webp", parsed.images.first().assetRef)
        assertEquals(1, parsed.textBoxes.size)
        assertEquals("Query O(log N)", parsed.textBoxes.first().text)
    }

    @Test
    fun computePageRemap_preservesPageIndexesWhenContinuationInsertedInMiddle() {
        val oldIds = listOf("p-1", "p-2", "p-3")
        val newIds = listOf("p-1", "p-new-mid", "p-2", "p-3")
        val remap = InkflowSyncEngine.computePageRemap(oldIds, newIds)

        assertEquals(0, remap[0]) // p-1 stays 0
        assertEquals(2, remap[1]) // p-2 shifted 1 -> 2
        assertEquals(3, remap[2]) // p-3 shifted 2 -> 3
    }

    @Test
    fun strokeStorage_remapPageMap_shiftsAnnotationsCleanlyAcrossPageInsertions() {
        val existing = mapOf(
            0 to listOf("hl-page-a"),
            1 to listOf("hl-page-b-1", "ink-page-b-2")
        )
        val remapped = StrokeStorage.remapPageMap(
            existing = existing,
            oldPageIds = listOf("pg-a", "pg-b"),
            newPageIds = listOf("pg-a", "pg-inserted", "pg-b")
        )

        assertEquals(listOf("hl-page-a"), remapped[0])
        assertTrue(!remapped.containsKey(1))
        assertEquals(listOf("hl-page-b-1", "ink-page-b-2"), remapped[2])
    }

    @Test
    fun inkflowLocalDocMeta_defaultsLegacyCacheVersionToOneSoV2RebuildsCrispPdf() {
        val legacyJson = """{"notebookId":"nb-1","orderedPageIds":["p-1"],"pageHashes":["abc"]}"""
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString<InkflowLocalDocMeta>(legacyJson)
        assertEquals(1, decoded.renderVersion)
    }
}
