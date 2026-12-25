import Dexie, { type Table } from 'dexie';
import {
  FolderRecord,
  DocumentRecord,
  DocumentBlobRecord,
  AnnotationRecord,
  VocabEntryRecord,
  LookupCacheRecord,
  ReaderSettingsRecord,
} from '../types';

export interface InkflowPageCacheRecord {
  key: string; // `${pageId}:${sha256}`
  pageId: string;
  sha256: string;
  pdfBytes: ArrayBuffer;
  updatedAt: string;
}

export interface InkflowSyncStateRecord {
  id: string; // 'inkflow_sync_state'
  currentRev: number;
  objHashes: Record<string, string>;
  lastSyncedAtMs: number;
  updatedAt: string;
}

export class ReadMasterDB extends Dexie {
  folders!: Table<FolderRecord, string>;
  documents!: Table<DocumentRecord, string>;
  documentBlobs!: Table<DocumentBlobRecord, string>;
  annotations!: Table<AnnotationRecord, string>;
  vocab!: Table<VocabEntryRecord, string>;
  lookupCache!: Table<LookupCacheRecord, string>;
  settings!: Table<ReaderSettingsRecord, string>;
  stats!: Table<any, string>;
  inkflowPageCache!: Table<InkflowPageCacheRecord, string>;
  inkflowState!: Table<InkflowSyncStateRecord, string>;

  constructor() {
    super('ReadMasterDB');

    // Schema version 1
    this.version(1).stores({
      documents: 'id, type, source, hash, title, createdAt, updatedAt, deletedAt',
      documentBlobs: 'id, updatedAt',
      annotations: 'id, docId, kind, createdAt, updatedAt, deletedAt',
      vocab: 'id, word, docId, createdAt, updatedAt, deletedAt',
      lookupCache: 'id, key, provider, cachedAt',
      settings: 'id, updatedAt',
      stats: 'id, updatedAt',
    });

    // Schema version 2: PageLoft Folders, Recent Read Timestamps & Cross-Device Sync
    this.version(2).stores({
      folders: 'id, parentFolderId, name, createdAt, updatedAt, deletedAt',
      documents: 'id, type, source, hash, title, folderId, lastReadTime, createdAt, updatedAt, deletedAt',
      documentBlobs: 'id, updatedAt',
      annotations: 'id, docId, kind, createdAt, updatedAt, deletedAt',
      vocab: 'id, word, docId, createdAt, updatedAt, deletedAt',
      lookupCache: 'id, key, provider, cachedAt',
      settings: 'id, updatedAt',
      stats: 'id, updatedAt',
    });

    // Schema version 3: Incremental Inkflow .inkpage PDF cache & revision cursor
    this.version(3).stores({
      folders: 'id, parentFolderId, name, createdAt, updatedAt, deletedAt',
      documents: 'id, type, source, hash, title, folderId, lastReadTime, createdAt, updatedAt, deletedAt',
      documentBlobs: 'id, updatedAt',
      annotations: 'id, docId, kind, createdAt, updatedAt, deletedAt',
      vocab: 'id, word, docId, createdAt, updatedAt, deletedAt',
      lookupCache: 'id, key, provider, cachedAt',
      settings: 'id, updatedAt',
      stats: 'id, updatedAt',
      inkflowPageCache: 'key, pageId, sha256, updatedAt',
      inkflowState: 'id, updatedAt',
    });
  }
}

export const db = new ReadMasterDB();
