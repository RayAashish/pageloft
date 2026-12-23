package com.readmaster.app.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DriveSyncEngineTest {

    @Test
    fun mergeManifests_combinesProgressAndRespectsTombstones() {
        val local = SyncManifest(
            version = 1,
            updatedAt = 200L,
            folders = listOf(
                SyncedFolder(id = "f1", name = "Java Updated", updatedAt = 300L)
            ),
            documents = listOf(
                SyncedDocument(
                    id = "doc1",
                    title = "Atomic Habits.pdf",
                    pageCount = 341,
                    lastPage = 187,
                    lastReadTime = 5000L,
                    updatedAt = 5000L,
                    inkUpdatedAt = 2000L
                ),
                SyncedDocument(
                    id = "doc_deleted",
                    title = "Old.pdf",
                    pageCount = 10,
                    lastPage = 2,
                    lastReadTime = 100L,
                    updatedAt = 100L
                )
            ),
            vocabulary = listOf(
                SyncedVocab(syncKey = "k1", word = "atomic", updatedAt = 100L)
            )
        )

        val remote = SyncManifest(
            version = 1,
            updatedAt = 250L,
            folders = listOf(
                SyncedFolder(id = "f1", name = "Java", updatedAt = 100L),
                SyncedFolder(id = "f2", name = "Spring Boot", updatedAt = 150L)
            ),
            documents = listOf(
                SyncedDocument(
                    id = "doc1",
                    title = "Atomic Habits.pdf",
                    pageCount = 341,
                    lastPage = 120,
                    lastReadTime = 3000L,
                    updatedAt = 3000L,
                    inkUpdatedAt = 6000L
                ),
                SyncedDocument(
                    id = "doc2",
                    title = "Thinking Fast and Slow.pdf",
                    pageCount = 468,
                    lastPage = 20,
                    lastReadTime = 4000L,
                    updatedAt = 4000L
                )
            ),
            vocabulary = listOf(
                SyncedVocab(syncKey = "k1", word = "atomic", interval = 4, updatedAt = 400L),
                SyncedVocab(syncKey = "k2", word = "cue", updatedAt = 200L)
            ),
            deletedDocuments = listOf(
                SyncTombstone(key = "doc_deleted", deletedAt = 1000L)
            )
        )

        val merged = DriveSyncEngine.mergeManifests(local, remote, nowMs = 7000L)

        // Folders: f1 uses newer local name, f2 preserved from remote
        assertEquals(2, merged.folders.size)
        assertEquals("Java Updated", merged.folders.first { it.id == "f1" }.name)

        // Documents: doc_deleted suppressed by tombstone; doc1 takes lastPage=187 (lastReadTime=5000) and inkUpdatedAt=6000; doc2 added
        assertEquals(2, merged.documents.size)
        assertFalse(merged.documents.any { it.id == "doc_deleted" })
        val d1 = merged.documents.first { it.id == "doc1" }
        assertEquals(187, d1.lastPage)
        assertEquals(6000L, d1.inkUpdatedAt)

        // Vocab: k1 updated to interval 4, k2 merged
        assertEquals(2, merged.vocabulary.size)
        assertEquals(4, merged.vocabulary.first { it.syncKey == "k1" }.interval)
    }
}
