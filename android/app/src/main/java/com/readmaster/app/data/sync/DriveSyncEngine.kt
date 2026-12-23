package com.readmaster.app.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.readmaster.app.data.converter.DocumentConverterEngine
import com.readmaster.app.data.db.ReadMasterDatabase
import com.readmaster.app.data.model.DocumentEntity
import com.readmaster.app.data.model.FolderEntity
import com.readmaster.app.data.model.VocabularyEntity
import com.readmaster.app.data.storage.StrokeStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class SyncedFolder(
    val id: String,
    val name: String,
    val iconKey: String = "folder",
    val colorHex: String = "#4F46E5",
    val parentFolderId: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

@Serializable
data class SyncedDocument(
    val id: String,
    val title: String,
    val pageCount: Int,
    val lastPage: Int = 0,
    val lastReadTime: Long = 0L,
    val fileSize: Long = 0L,
    val folderId: String? = null,
    val contentHash: String = "",
    val sourceFormat: String = "PDF",
    val updatedAt: Long = 0L,
    val inkUpdatedAt: Long = 0L,
    val pdfRemoteName: String = "",
    val inkRemoteName: String = ""
)

@Serializable
data class SyncedVocab(
    val syncKey: String,
    val word: String,
    val phonetic: String = "",
    val devanagariPhonetic: String = "",
    val hindiMeaning: String = "",
    val nepaliMeaning: String = "",
    val englishDefinition: String = "",
    val exampleSentence: String = "",
    val contextSentence: String = "",
    val documentTitle: String = "",
    val pageNumber: Int = 1,
    val createdAt: Long = 0L,
    val nextReviewDate: Long = 0L,
    val interval: Int = 1,
    val repetition: Int = 0,
    val easeFactor: Float = 2.5f,
    val updatedAt: Long = 0L
)

@Serializable
data class SyncTombstone(
    val key: String,
    val deletedAt: Long
)

@Serializable
data class SyncManifest(
    val version: Int = 1,
    val updatedAt: Long = 0L,
    val folders: List<SyncedFolder> = emptyList(),
    val documents: List<SyncedDocument> = emptyList(),
    val vocabulary: List<SyncedVocab> = emptyList(),
    val deletedFolders: List<SyncTombstone> = emptyList(),
    val deletedDocuments: List<SyncTombstone> = emptyList(),
    val deletedVocab: List<SyncTombstone> = emptyList()
)

data class SyncSummary(
    val uploadedDocs: Int = 0,
    val downloadedDocs: Int = 0,
    val syncedNotes: Int = 0,
    val totalFolders: Int = 0,
    val totalDocs: Int = 0,
    val totalVocab: Int = 0,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Bidirectional Cloud Sync Engine using Google Drive (`spaces=appDataFolder`).
 * Syncs folders, reading progress (`lastPage` + `lastReadTime`), vocabulary flashcards,
 * binary `.ink` strokes, deletion tombstones, and PDF binaries across all signed-in devices.
 */
object DriveSyncEngine {

    private const val MANIFEST_FILE_NAME = "pageloft_manifest_v1.json"
    private const val PREF_TOMBSTONES = "pageloft_sync_tombstones"
    private const val TOMBSTONE_RETENTION_MS = 30L * 24L * 3600L * 1000L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun recordDeletedFolder(context: Context, folderId: String) {
        addTombstone(context, "deleted_folders", folderId)
    }

    fun recordDeletedDocument(context: Context, docId: String) {
        addTombstone(context, "deleted_documents", docId)
    }

    fun recordDeletedVocab(context: Context, vocab: VocabularyEntity) {
        val key = deriveVocabSyncKey(vocab)
        addTombstone(context, "deleted_vocab", key)
    }

    fun deriveVocabSyncKey(vocab: VocabularyEntity): String {
        if (vocab.syncKey.isNotBlank()) return vocab.syncKey
        val seed = "${vocab.word.trim().lowercase()}|${vocab.documentTitle.trim()}|${vocab.pageNumber}|${vocab.createdAt}"
        val bytes = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
        return bytes.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun addTombstone(context: Context, prefKey: String, id: String) {
        val prefs = context.getSharedPreferences(PREF_TOMBSTONES, Context.MODE_PRIVATE)
        val existingRaw = prefs.getString(prefKey, "[]") ?: "[]"
        val current = runCatching { json.decodeFromString<List<SyncTombstone>>(existingRaw) }
            .getOrDefault(emptyList())
            .filter { it.key != id }
        val updated = current + SyncTombstone(id, System.currentTimeMillis())
        prefs.edit().putString(prefKey, json.encodeToString(updated)).apply()
    }

    private fun loadTombstones(context: Context, prefKey: String): List<SyncTombstone> {
        val prefs = context.getSharedPreferences(PREF_TOMBSTONES, Context.MODE_PRIVATE)
        val raw = prefs.getString(prefKey, "[]") ?: "[]"
        val cutoff = System.currentTimeMillis() - TOMBSTONE_RETENTION_MS
        return runCatching { json.decodeFromString<List<SyncTombstone>>(raw) }
            .getOrDefault(emptyList())
            .filter { it.deletedAt >= cutoff }
    }

    private fun saveTombstones(context: Context, prefKey: String, tombstones: List<SyncTombstone>) {
        val cutoff = System.currentTimeMillis() - TOMBSTONE_RETENTION_MS
        val filtered = tombstones.filter { it.deletedAt >= cutoff }
        context.getSharedPreferences(PREF_TOMBSTONES, Context.MODE_PRIVATE)
            .edit()
            .putString(prefKey, json.encodeToString(filtered))
            .apply()
    }

    fun isOnUnmeteredWifi(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    internal fun mergeManifests(local: SyncManifest, remote: SyncManifest, nowMs: Long = System.currentTimeMillis()): SyncManifest {
        val mergedDeletedFolders = mergeTombstones(local.deletedFolders, remote.deletedFolders, nowMs)
        val mergedDeletedDocs = mergeTombstones(local.deletedDocuments, remote.deletedDocuments, nowMs)
        val mergedDeletedVocab = mergeTombstones(local.deletedVocab, remote.deletedVocab, nowMs)

        val folderDeadMap = mergedDeletedFolders.associateBy { it.key }
        val docDeadMap = mergedDeletedDocs.associateBy { it.key }
        val vocabDeadMap = mergedDeletedVocab.associateBy { it.key }

        val folderMap = LinkedHashMap<String, SyncedFolder>()
        (local.folders + remote.folders).forEach { f ->
            val prev = folderMap[f.id]
            val best = if (prev == null || f.updatedAt > prev.updatedAt) f else prev
            val dead = folderDeadMap[best.id]
            if (dead == null || best.updatedAt > dead.deletedAt) {
                folderMap[best.id] = best
            }
        }

        val docMap = LinkedHashMap<String, SyncedDocument>()
        (local.documents + remote.documents).forEach { d ->
            val prev = docMap[d.id]
            val best = if (prev == null) {
                d
            } else {
                // Keep latest metadata, highest lastReadTime for reading progress, and newest ink timestamp
                val newestMeta = if (d.updatedAt >= prev.updatedAt) d else prev
                val latestRead = if (d.lastReadTime >= prev.lastReadTime) d else prev
                val newestInk = if (d.inkUpdatedAt >= prev.inkUpdatedAt) d else prev
                newestMeta.copy(
                    lastPage = latestRead.lastPage,
                    lastReadTime = latestRead.lastReadTime,
                    contentHash = newestMeta.contentHash.ifBlank { prev.contentHash.ifBlank { d.contentHash } },
                    inkUpdatedAt = newestInk.inkUpdatedAt,
                    pdfRemoteName = newestMeta.pdfRemoteName.ifBlank { prev.pdfRemoteName.ifBlank { d.pdfRemoteName } },
                    inkRemoteName = newestInk.inkRemoteName.ifBlank { prev.inkRemoteName.ifBlank { d.inkRemoteName } }
                )
            }
            val dead = docDeadMap[best.id]
            if (dead == null || best.updatedAt > dead.deletedAt) {
                docMap[best.id] = best
            }
        }

        val vocabMap = LinkedHashMap<String, SyncedVocab>()
        (local.vocabulary + remote.vocabulary).forEach { v ->
            val prev = vocabMap[v.syncKey]
            val best = if (prev == null || v.updatedAt >= prev.updatedAt) v else prev
            val dead = vocabDeadMap[best.syncKey]
            if (dead == null || best.updatedAt > dead.deletedAt) {
                vocabMap[best.syncKey] = best
            }
        }

        return SyncManifest(
            version = 1,
            updatedAt = nowMs,
            folders = folderMap.values.toList(),
            documents = docMap.values.toList(),
            vocabulary = vocabMap.values.toList(),
            deletedFolders = mergedDeletedFolders,
            deletedDocuments = mergedDeletedDocs,
            deletedVocab = mergedDeletedVocab
        )
    }

    private fun mergeTombstones(a: List<SyncTombstone>, b: List<SyncTombstone>, nowMs: Long): List<SyncTombstone> {
        val cutoff = nowMs - TOMBSTONE_RETENTION_MS
        val map = LinkedHashMap<String, SyncTombstone>()
        (a + b).forEach { t ->
            if (t.deletedAt >= cutoff) {
                val prev = map[t.key]
                if (prev == null || t.deletedAt > prev.deletedAt) {
                    map[t.key] = t
                }
            }
        }
        return map.values.toList()
    }

    suspend fun downloadSingleDocumentPdf(
        context: Context,
        database: ReadMasterDatabase,
        accessToken: String,
        doc: DocumentEntity
    ): File? = withContext(Dispatchers.IO) {
        val existing = DocumentConverterEngine.ensureLocalPdfCached(context, doc)
        if (existing != null && existing.exists() && existing.length() > 0L) {
            if (!doc.localCached || doc.uriString != existing.absolutePath) {
                database.documentDao().update(doc.copy(uriString = existing.absolutePath, localCached = true))
            }
            return@withContext existing
        }

        val remoteFiles = GoogleDriveRestClient.listAppDataFiles(accessToken)
        val remoteName = "pdf_${doc.id}.pdf"
        val match = remoteFiles.firstOrNull { it.name == remoteName } ?: return@withContext null
        val target = DocumentConverterEngine.getLocalPdfFile(context, doc.id)
        val ok = GoogleDriveRestClient.downloadToFile(accessToken, match.id, target)
        if (ok && target.exists()) {
            val hash = DocumentConverterEngine.computeSha256(target)
            database.documentDao().update(
                doc.copy(
                    uriString = target.absolutePath,
                    contentHash = hash,
                    fileSize = target.length(),
                    localCached = true
                )
            )
            target
        } else {
            null
        }
    }

    suspend fun performFullSync(
        context: Context,
        database: ReadMasterDatabase,
        accessToken: String,
        onStatus: (String) -> Unit = {}
    ): SyncSummary = withContext(Dispatchers.IO) {
        val docDao = database.documentDao()
        val folderDao = database.folderDao()
        val vocabDao = database.vocabularyDao()
        val prefs = context.getSharedPreferences("lipi_reading_prefs", Context.MODE_PRIVATE)

        onStatus("Scanning local library & Drive index...")
        val remoteFiles = GoogleDriveRestClient.listAppDataFiles(accessToken)
        val remoteByName = remoteFiles.associateBy { it.name }

        val manifestRemoteFile = remoteByName[MANIFEST_FILE_NAME]
        val remoteManifest = if (manifestRemoteFile != null) {
            runCatching {
                val bytes = GoogleDriveRestClient.downloadBytes(accessToken, manifestRemoteFile.id)
                json.decodeFromString<SyncManifest>(bytes.toString(Charsets.UTF_8))
            }.getOrDefault(SyncManifest())
        } else {
            SyncManifest()
        }

        // Ensure all existing local documents have local PDF copies & hashes before building local manifest
        val localDocsRaw = docDao.getAllDocumentsOnce()
        val localDocsPrepared = localDocsRaw.map { doc ->
            var updated = doc
            if (doc.localCached) {
                val cachedFile = DocumentConverterEngine.ensureLocalPdfCached(context, doc)
                if (cachedFile != null && cachedFile.exists() && cachedFile.length() > 0L) {
                    val hash = doc.contentHash.ifBlank { DocumentConverterEngine.computeSha256(cachedFile) }
                    if (doc.uriString != cachedFile.absolutePath || doc.contentHash != hash || doc.fileSize != cachedFile.length()) {
                        updated = doc.copy(
                            uriString = cachedFile.absolutePath,
                            contentHash = hash,
                            fileSize = cachedFile.length(),
                            localCached = true
                        )
                        docDao.update(updated)
                    }
                }
            }
            updated
        }

        val localFolders = folderDao.getAllFoldersOnce()
        val localVocab = vocabDao.getAllVocabularyOnce().map { v ->
            val key = deriveVocabSyncKey(v)
            if (v.syncKey != key) {
                val patched = v.copy(syncKey = key)
                vocabDao.update(patched)
                patched
            } else v
        }

        val localManifest = SyncManifest(
            version = 1,
            updatedAt = System.currentTimeMillis(),
            folders = localFolders.map {
                SyncedFolder(
                    id = it.id,
                    name = it.name,
                    iconKey = it.iconKey,
                    colorHex = it.colorHex,
                    parentFolderId = it.parentFolderId,
                    createdAt = it.createdAt,
                    updatedAt = if (it.updatedAt > 0L) it.updatedAt else it.createdAt
                )
            },
            documents = localDocsPrepared.map { d ->
                val inkTs = StrokeStorage.getInkUpdatedAt(context, d.id)
                val effectiveLastPage = prefs.getInt("last_page_${d.id}", d.lastPage).coerceAtLeast(0)
                SyncedDocument(
                    id = d.id,
                    title = d.title,
                    pageCount = d.pageCount,
                    lastPage = effectiveLastPage,
                    lastReadTime = d.lastReadTime,
                    fileSize = d.fileSize,
                    folderId = d.folderId,
                    contentHash = d.contentHash,
                    sourceFormat = d.sourceFormat,
                    updatedAt = if (d.updatedAt > 0L) d.updatedAt else d.lastReadTime,
                    inkUpdatedAt = inkTs,
                    pdfRemoteName = "pdf_${d.id}.pdf",
                    inkRemoteName = "ink_${d.id}.ink"
                )
            },
            vocabulary = localVocab.map { v ->
                SyncedVocab(
                    syncKey = deriveVocabSyncKey(v),
                    word = v.word,
                    phonetic = v.phonetic,
                    devanagariPhonetic = v.devanagariPhonetic,
                    hindiMeaning = v.hindiMeaning,
                    nepaliMeaning = v.nepaliMeaning,
                    englishDefinition = v.englishDefinition,
                    exampleSentence = v.exampleSentence,
                    contextSentence = v.contextSentence,
                    documentTitle = v.documentTitle,
                    pageNumber = v.pageNumber,
                    createdAt = v.createdAt,
                    nextReviewDate = v.nextReviewDate,
                    interval = v.interval,
                    repetition = v.repetition,
                    easeFactor = v.easeFactor,
                    updatedAt = if (v.updatedAt > 0L) v.updatedAt else v.createdAt
                )
            },
            deletedFolders = loadTombstones(context, "deleted_folders"),
            deletedDocuments = loadTombstones(context, "deleted_documents"),
            deletedVocab = loadTombstones(context, "deleted_vocab")
        )

        val merged = mergeManifests(localManifest, remoteManifest)

        // Persist tombstones cleanly
        saveTombstones(context, "deleted_folders", merged.deletedFolders)
        saveTombstones(context, "deleted_documents", merged.deletedDocuments)
        saveTombstones(context, "deleted_vocab", merged.deletedVocab)

        // Apply deletes locally for tombstoned records
        val activeFolderIds = merged.folders.map { it.id }.toSet()
        localFolders.filter { it.id !in activeFolderIds }.forEach { folderDao.deleteById(it.id) }

        val activeDocIds = merged.documents.map { it.id }.toSet()
        localDocsPrepared.filter { it.id !in activeDocIds }.forEach { docDao.deleteById(it.id) }

        val activeVocabKeys = merged.vocabulary.map { it.syncKey }.toSet()
        localVocab.filter { it.syncKey !in activeVocabKeys }.forEach { vocabDao.deleteBySyncKey(it.syncKey) }

        // Upsert merged folders
        merged.folders.forEach { sf ->
            folderDao.insert(
                FolderEntity(
                    id = sf.id,
                    name = sf.name,
                    iconKey = sf.iconKey,
                    colorHex = sf.colorHex,
                    parentFolderId = sf.parentFolderId,
                    createdAt = sf.createdAt,
                    updatedAt = sf.updatedAt
                )
            )
        }

        // Upsert merged vocabulary flashcards cleanly without duplicating primary IDs
        val existingVocabByKey = vocabDao.getAllVocabularyOnce().associateBy { deriveVocabSyncKey(it) }
        merged.vocabulary.forEach { sv ->
            val current = existingVocabByKey[sv.syncKey]
            vocabDao.insert(
                VocabularyEntity(
                    id = current?.id ?: 0L,
                    word = sv.word,
                    phonetic = sv.phonetic,
                    devanagariPhonetic = sv.devanagariPhonetic,
                    hindiMeaning = sv.hindiMeaning,
                    nepaliMeaning = sv.nepaliMeaning,
                    englishDefinition = sv.englishDefinition,
                    exampleSentence = sv.exampleSentence,
                    contextSentence = sv.contextSentence,
                    documentTitle = sv.documentTitle,
                    pageNumber = sv.pageNumber,
                    createdAt = sv.createdAt,
                    nextReviewDate = sv.nextReviewDate,
                    interval = sv.interval,
                    repetition = sv.repetition,
                    easeFactor = sv.easeFactor,
                    syncKey = sv.syncKey,
                    updatedAt = sv.updatedAt
                )
            )
        }

        val allowPdfDownload = GoogleAuthManager.isAutoDownloadPdfsEnabled(context) &&
            (!GoogleAuthManager.isWifiOnlyPdfs(context) || isOnUnmeteredWifi(context))

        var uploadedDocs = 0
        var downloadedDocs = 0
        var syncedNotes = 0
        val finalDocsForManifest = mutableListOf<SyncedDocument>()

        // Sync PDFs and .ink annotations per document
        merged.documents.forEachIndexed { idx, sd ->
            val pdfRemoteName = sd.pdfRemoteName.ifBlank { "pdf_${sd.id}.pdf" }
            val inkRemoteName = sd.inkRemoteName.ifBlank { "ink_${sd.id}.ink" }
            val localPdf = DocumentConverterEngine.getLocalPdfFile(context, sd.id)
            val remotePdf = remoteByName[pdfRemoteName]

            if (localPdf.exists() && localPdf.length() > 0L) {
                val needUploadPdf = remotePdf == null || remotePdf.size != localPdf.length()
                if (needUploadPdf) {
                    onStatus("Uploading book ${idx + 1}/${merged.documents.size}: ${sd.title}")
                    GoogleDriveRestClient.uploadFile(
                        accessToken = accessToken,
                        existingFileId = remotePdf?.id,
                        remoteName = pdfRemoteName,
                        mimeType = "application/pdf",
                        localFile = localPdf
                    )
                    uploadedDocs++
                }
            } else if (remotePdf != null && allowPdfDownload) {
                onStatus("Downloading book ${idx + 1}/${merged.documents.size}: ${sd.title}")
                if (GoogleDriveRestClient.downloadToFile(accessToken, remotePdf.id, localPdf)) {
                    downloadedDocs++
                }
            }

            // Sync .ink vector strokes
            val localInkFile = StrokeStorage.getInkFile(context, sd.id)
            val localInkTs = StrokeStorage.getInkUpdatedAt(context, sd.id)
            val remoteInk = remoteByName[inkRemoteName]
            var finalInkTs = sd.inkUpdatedAt

            if (localInkFile.exists() && localInkFile.length() > 0L && (remoteInk == null || localInkTs >= sd.inkUpdatedAt)) {
                if (remoteInk == null || remoteInk.size != localInkFile.length() || localInkTs > sd.inkUpdatedAt) {
                    onStatus("Uploading notes for ${sd.title}...")
                    GoogleDriveRestClient.uploadFile(
                        accessToken = accessToken,
                        existingFileId = remoteInk?.id,
                        remoteName = inkRemoteName,
                        mimeType = "application/octet-stream",
                        localFile = localInkFile
                    )
                    syncedNotes++
                    finalInkTs = maxOf(localInkTs, sd.inkUpdatedAt)
                }
            } else if (remoteInk != null && (sd.inkUpdatedAt > localInkTs || (localInkTs == 0L && !localInkFile.exists()))) {
                onStatus("Downloading notes for ${sd.title}...")
                if (GoogleDriveRestClient.downloadToFile(accessToken, remoteInk.id, localInkFile)) {
                    StrokeStorage.setInkUpdatedAt(context, sd.id, sd.inkUpdatedAt.coerceAtLeast(System.currentTimeMillis()))
                    syncedNotes++
                    finalInkTs = sd.inkUpdatedAt
                }
            }

            val isCachedNow = localPdf.exists() && localPdf.length() > 0L
            val localHash = if (isCachedNow && sd.contentHash.isBlank()) DocumentConverterEngine.computeSha256(localPdf) else sd.contentHash

            docDao.insert(
                DocumentEntity(
                    id = sd.id,
                    title = sd.title,
                    uriString = if (isCachedNow) localPdf.absolutePath else "",
                    pageCount = sd.pageCount,
                    lastPage = sd.lastPage,
                    lastReadTime = sd.lastReadTime,
                    fileSize = if (isCachedNow) localPdf.length() else sd.fileSize,
                    folderId = sd.folderId,
                    contentHash = localHash,
                    sourceFormat = sd.sourceFormat,
                    updatedAt = sd.updatedAt,
                    localCached = isCachedNow
                )
            )
            prefs.edit().putInt("last_page_${sd.id}", sd.lastPage).apply()

            finalDocsForManifest.add(
                sd.copy(
                    contentHash = localHash,
                    inkUpdatedAt = finalInkTs,
                    pdfRemoteName = pdfRemoteName,
                    inkRemoteName = inkRemoteName
                )
            )
        }

        // Upload final updated manifest
        onStatus("Updating Drive sync index...")
        val finalManifest = merged.copy(documents = finalDocsForManifest, updatedAt = System.currentTimeMillis())
        val manifestBytes = json.encodeToString(finalManifest).toByteArray(Charsets.UTF_8)
        GoogleDriveRestClient.uploadBytes(
            accessToken = accessToken,
            existingFileId = manifestRemoteFile?.id,
            fileName = MANIFEST_FILE_NAME,
            mimeType = "application/json",
            data = manifestBytes
        )

        val finishedAt = System.currentTimeMillis()
        GoogleAuthManager.setLastSyncTimeMs(context, finishedAt)

        SyncSummary(
            uploadedDocs = uploadedDocs,
            downloadedDocs = downloadedDocs,
            syncedNotes = syncedNotes,
            totalFolders = finalManifest.folders.size,
            totalDocs = finalManifest.documents.size,
            totalVocab = finalManifest.vocabulary.size,
            timestampMs = finishedAt
        )
    }
}
