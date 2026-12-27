import {
  documentRepository,
  folderRepository,
  vocabRepository,
  annotationRepository,
} from '../storage';
import {
  DocumentRecord,
  FolderRecord,
  VocabEntryRecord,
  AnnotationRecord,
} from '../types';
import { isTauriRuntime, runDesktopGoogleOAuth } from './platform-bridge';

export const GOOGLE_WEB_CLIENT_ID =
  (typeof import.meta !== 'undefined' &&
    (import.meta as unknown as { env?: Record<string, string | undefined> }).env?.VITE_GOOGLE_WEB_CLIENT_ID) ||
  '505127151715-r381go9r38tffcvou96kfb33haqbvstr.apps.googleusercontent.com';

export const GOOGLE_DESKTOP_CLIENT_ID =
  (typeof import.meta !== 'undefined' &&
    (import.meta as unknown as { env?: Record<string, string | undefined> }).env?.VITE_GOOGLE_DESKTOP_CLIENT_ID) ||
  '505127151715-89ei28n68iv1i4prtlt7adafoemlr44c.apps.googleusercontent.com';

const MANIFEST_FILE_NAME = 'pageloft_manifest_v1.json';
const DRIVE_SCOPES =
  'openid https://www.googleapis.com/auth/drive.appdata https://www.googleapis.com/auth/userinfo.profile https://www.googleapis.com/auth/userinfo.email';
const STORAGE_AUTH_KEY = 'pageloft_google_account_v1';
const STORAGE_TOMBSTONES_KEY = 'pageloft_sync_tombstones_v1';
const TOMBSTONE_RETENTION_MS = 30 * 24 * 3600 * 1000;

export interface GoogleAccountProfile {
  email: string;
  name: string;
  picture?: string;
}

export interface SyncedFolder {
  id: string;
  name: string;
  iconKey: string;
  colorHex: string;
  parentFolderId?: string | null;
  createdAt: number;
  updatedAt: number;
}

export interface SyncedDocument {
  id: string;
  title: string;
  pageCount: number;
  lastPage: number;
  lastReadTime: number;
  fileSize: number;
  folderId?: string | null;
  contentHash: string;
  sourceFormat: string;
  updatedAt: number;
  inkUpdatedAt: number;
  pdfRemoteName: string;
  inkRemoteName: string;
}

export interface SyncedVocab {
  syncKey: string;
  word: string;
  phonetic: string;
  devanagariPhonetic: string;
  hindiMeaning: string;
  nepaliMeaning: string;
  englishDefinition: string;
  exampleSentence: string;
  contextSentence: string;
  documentTitle: string;
  pageNumber: number;
  createdAt: number;
  nextReviewDate: number;
  interval: number;
  repetition: number;
  easeFactor: number;
  updatedAt: number;
}

export interface SyncTombstone {
  key: string;
  deletedAt: number;
}

export interface SyncManifest {
  version: number;
  updatedAt: number;
  folders: SyncedFolder[];
  documents: SyncedDocument[];
  vocabulary: SyncedVocab[];
  deletedFolders: SyncTombstone[];
  deletedDocuments: SyncTombstone[];
  deletedVocab: SyncTombstone[];
}

export interface SyncSummary {
  uploadedDocs: number;
  downloadedDocs: number;
  syncedNotes: number;
  totalFolders: number;
  totalDocs: number;
  totalVocab: number;
  timestampMs: number;
}

export interface DriveFileMeta {
  id: string;
  name: string;
  size?: string;
  modifiedTime?: string;
}

interface TombstoneBuckets {
  deletedFolders: Record<string, number>;
  deletedDocuments: Record<string, number>;
  deletedVocab: Record<string, number>;
}

function readTombstones(): TombstoneBuckets {
  try {
    const raw = localStorage.getItem(STORAGE_TOMBSTONES_KEY);
    if (!raw) return { deletedFolders: {}, deletedDocuments: {}, deletedVocab: {} };
    const parsed = JSON.parse(raw);
    return {
      deletedFolders: parsed.deletedFolders || {},
      deletedDocuments: parsed.deletedDocuments || {},
      deletedVocab: parsed.deletedVocab || {},
    };
  } catch {
    return { deletedFolders: {}, deletedDocuments: {}, deletedVocab: {} };
  }
}

function writeTombstones(buckets: TombstoneBuckets): void {
  try {
    localStorage.setItem(STORAGE_TOMBSTONES_KEY, JSON.stringify(buckets));
  } catch {
    // ignore storage errors
  }
}

export function recordSyncTombstone(
  bucket: 'deletedFolders' | 'deletedDocuments' | 'deletedVocab',
  key: string,
  atMs = Date.now()
): void {
  const b = readTombstones();
  b[bucket][key] = atMs;
  writeTombstones(b);
}

export function mergeTombstones(
  local: SyncTombstone[],
  remote: SyncTombstone[],
  nowMs = Date.now()
): Map<string, number> {
  const merged = new Map<string, number>();
  for (const t of [...local, ...remote]) {
    if (nowMs - t.deletedAt <= TOMBSTONE_RETENTION_MS) {
      merged.set(t.key, Math.max(merged.get(t.key) ?? 0, t.deletedAt));
    }
  }
  return merged;
}

/**
 * Deterministic LWW (last-write-wins) manifest merger matching Android DriveSyncEngine.
 */
export function mergeSyncManifests(
  local: SyncManifest,
  remote: SyncManifest,
  nowMs = Date.now()
): {
  merged: SyncManifest;
  deletedFolderIds: Map<string, number>;
  deletedDocumentIds: Map<string, number>;
  deletedVocabKeys: Map<string, number>;
} {
  const deletedFolderIds = mergeTombstones(local.deletedFolders, remote.deletedFolders, nowMs);
  const deletedDocumentIds = mergeTombstones(local.deletedDocuments, remote.deletedDocuments, nowMs);
  const deletedVocabKeys = mergeTombstones(local.deletedVocab, remote.deletedVocab, nowMs);

  const folderMap = new Map<string, SyncedFolder>();
  for (const f of [...remote.folders, ...local.folders]) {
    const delAt = deletedFolderIds.get(f.id) ?? 0;
    if (delAt >= f.updatedAt) continue;
    const prev = folderMap.get(f.id);
    if (!prev || f.updatedAt >= prev.updatedAt) {
      folderMap.set(f.id, f);
    }
  }

  const docMap = new Map<string, SyncedDocument>();
  for (const d of [...remote.documents, ...local.documents]) {
    const delAt = deletedDocumentIds.get(d.id) ?? 0;
    if (delAt >= d.updatedAt) continue;
    const prev = docMap.get(d.id);
    if (!prev) {
      docMap.set(d.id, d);
    } else {
      const winner = d.updatedAt >= prev.updatedAt ? d : prev;
      docMap.set(d.id, {
        ...winner,
        lastReadTime: Math.max(d.lastReadTime, prev.lastReadTime),
        inkUpdatedAt: Math.max(d.inkUpdatedAt, prev.inkUpdatedAt),
        pdfRemoteName: winner.pdfRemoteName || prev.pdfRemoteName || d.pdfRemoteName,
        inkRemoteName: winner.inkRemoteName || prev.inkRemoteName || d.inkRemoteName,
      });
    }
  }

  const vocabMap = new Map<string, SyncedVocab>();
  for (const v of [...remote.vocabulary, ...local.vocabulary]) {
    const key = v.syncKey.toLowerCase();
    const delAt = deletedVocabKeys.get(key) ?? 0;
    if (delAt >= v.updatedAt) continue;
    const prev = vocabMap.get(key);
    if (!prev || v.updatedAt >= prev.updatedAt) {
      vocabMap.set(key, v);
    }
  }

  return {
    merged: {
      version: 1,
      updatedAt: nowMs,
      folders: Array.from(folderMap.values()),
      documents: Array.from(docMap.values()),
      vocabulary: Array.from(vocabMap.values()),
      deletedFolders: Array.from(deletedFolderIds.entries()).map(([key, deletedAt]) => ({ key, deletedAt })),
      deletedDocuments: Array.from(deletedDocumentIds.entries()).map(([key, deletedAt]) => ({ key, deletedAt })),
      deletedVocab: Array.from(deletedVocabKeys.entries()).map(([key, deletedAt]) => ({ key, deletedAt })),
    },
    deletedFolderIds,
    deletedDocumentIds,
    deletedVocabKeys,
  };
}

let inMemoryAccessToken: string | null = null;
let tokenExpiresAtMs = 0;
let gsiScriptPromise: Promise<void> | null = null;

function loadGoogleIdentityScript(): Promise<void> {
  if (typeof window === 'undefined') {
    return Promise.reject(new Error('Google Sign-In requires a browser or desktop WebView.'));
  }
  const win = window as unknown as { google?: { accounts?: { oauth2?: unknown } } };
  if (win.google?.accounts?.oauth2) {
    return Promise.resolve();
  }
  if (!gsiScriptPromise) {
    gsiScriptPromise = new Promise((resolve, reject) => {
      const script = document.createElement('script');
      script.src = 'https://accounts.google.com/gsi/client';
      script.async = true;
      script.defer = true;
      script.onload = () => resolve();
      script.onerror = () => {
        gsiScriptPromise = null;
        reject(new Error('Unable to load Google Sign-In SDK. Check internet connection or content blockers.'));
      };
      document.head.appendChild(script);
    });
  }
  return gsiScriptPromise;
}

export function getSavedGoogleAccount(): GoogleAccountProfile | null {
  try {
    const raw = localStorage.getItem(STORAGE_AUTH_KEY);
    return raw ? (JSON.parse(raw) as GoogleAccountProfile) : null;
  } catch {
    return null;
  }
}

export function hasActiveDriveToken(): boolean {
  return Boolean(inMemoryAccessToken && Date.now() < tokenExpiresAtMs - 30_000);
}

export function getInMemoryDriveAccessToken(): string | null {
  return hasActiveDriveToken() ? inMemoryAccessToken : null;
}

export function signOutGoogleDrive(): void {
  inMemoryAccessToken = null;
  tokenExpiresAtMs = 0;
  try {
    localStorage.removeItem(STORAGE_AUTH_KEY);
  } catch {
    // ignore
  }
}

export async function authorizeGoogleDrive(prompt: 'consent' | '' = 'consent'): Promise<{
  account: GoogleAccountProfile;
  accessToken: string;
}> {
  let accessToken: string;

  if (isTauriRuntime()) {
    const desktopResult = await runDesktopGoogleOAuth({
      clientId: GOOGLE_DESKTOP_CLIENT_ID,
      scopes: DRIVE_SCOPES,
      prompt: prompt || 'select_account',
    });
    if (!desktopResult) {
      throw new Error('Desktop OAuth host adapter is not initialized.');
    }
    tokenExpiresAtMs = Date.now() + desktopResult.expiresIn * 1000;
    inMemoryAccessToken = desktopResult.accessToken;
    accessToken = desktopResult.accessToken;
  } else {
    await loadGoogleIdentityScript();
    const win = window as unknown as {
      google: {
        accounts: {
          oauth2: {
            initTokenClient: (config: {
              client_id: string;
              scope: string;
              prompt?: string;
              callback: (res: { access_token?: string; expires_in?: number; error?: string; error_description?: string }) => void;
              error_callback?: (err: { type?: string; message?: string }) => void;
            }) => { requestAccessToken: (override?: { prompt?: string }) => void };
          };
        };
      };
    };

    accessToken = await new Promise<string>((resolve, reject) => {
      const client = win.google.accounts.oauth2.initTokenClient({
        client_id: GOOGLE_WEB_CLIENT_ID,
        scope: DRIVE_SCOPES,
        prompt,
        callback: (resp) => {
          if (resp.error) {
            reject(new Error(resp.error_description || `Google OAuth error: ${resp.error}`));
            return;
          }
          if (!resp.access_token) {
            reject(new Error('Google Sign-In did not return an access token.'));
            return;
          }
          tokenExpiresAtMs = Date.now() + (resp.expires_in || 3600) * 1000;
          inMemoryAccessToken = resp.access_token;
          resolve(resp.access_token);
        },
        error_callback: (err) => {
          reject(new Error(err.message || `Google Sign-In window closed (${err.type || 'cancelled'}).`));
        },
      });
      client.requestAccessToken({ prompt });
    });
  }

  const userRes = await fetch('https://www.googleapis.com/oauth2/v3/userinfo', {
    headers: { Authorization: `Bearer ${accessToken}` },
  });
  let account: GoogleAccountProfile = { email: 'google-user', name: 'Google User' };
  if (userRes.ok) {
    const u = await userRes.json();
    account = {
      email: u.email || 'google-user',
      name: u.name || u.email || 'Google User',
      picture: u.picture,
    };
  }
  try {
    localStorage.setItem(STORAGE_AUTH_KEY, JSON.stringify(account));
  } catch {
    // ignore
  }
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new Event('pageloft-auth-changed'));
  }
  return { account, accessToken };
}

async function listDriveAppDataFiles(accessToken: string): Promise<DriveFileMeta[]> {
  const url =
    'https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&fields=files(id,name,size,modifiedTime)&pageSize=1000';
  const res = await fetch(url, {
    headers: { Authorization: `Bearer ${accessToken}` },
  });
  if (!res.ok) {
    throw new Error(`Google Drive list failed (${res.status}).`);
  }
  const json = await res.json();
  return (json.files || []) as DriveFileMeta[];
}

export async function downloadDriveFileBytes(accessToken: string, fileId: string): Promise<Uint8Array> {
  const res = await fetch(`https://www.googleapis.com/drive/v3/files/${fileId}?alt=media`, {
    headers: { Authorization: `Bearer ${accessToken}` },
  });
  if (!res.ok) {
    throw new Error(`Google Drive download failed (${res.status}).`);
  }
  return new Uint8Array(await res.arrayBuffer());
}

async function uploadDriveAppDataFile(
  accessToken: string,
  name: string,
  mimeType: string,
  bytes: Uint8Array,
  existingFileId?: string
): Promise<DriveFileMeta> {
  const boundary = `pageloft_${crypto.randomUUID().replace(/-/g, '')}`;
  const metadata = existingFileId
    ? JSON.stringify({ name })
    : JSON.stringify({ name, parents: ['appDataFolder'] });

  const enc = new TextEncoder();
  const preamble = enc.encode(
    `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${metadata}\r\n--${boundary}\r\nContent-Type: ${mimeType}\r\n\r\n`
  );
  const epilogue = enc.encode(`\r\n--${boundary}--`);

  const body = new Uint8Array(preamble.length + bytes.length + epilogue.length);
  body.set(preamble, 0);
  body.set(bytes, preamble.length);
  body.set(epilogue, preamble.length + bytes.length);

  const method = existingFileId ? 'PATCH' : 'POST';
  const endpoint = existingFileId
    ? `https://www.googleapis.com/upload/drive/v3/files/${existingFileId}?uploadType=multipart&fields=id,name,modifiedTime`
    : 'https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,modifiedTime';

  const res = await fetch(endpoint, {
    method,
    headers: {
      Authorization: `Bearer ${accessToken}`,
      'Content-Type': `multipart/related; boundary=${boundary}`,
    },
    body,
  });

  if (!res.ok) {
    throw new Error(`Google Drive upload failed (${res.status}).`);
  }
  return (await res.json()) as DriveFileMeta;
}

export async function downloadRemoteDocumentOnDemand(
  docId: string,
  pdfRemoteName: string
): Promise<ArrayBuffer> {
  let token = inMemoryAccessToken;
  if (!hasActiveDriveToken() || !token) {
    const auth = await authorizeGoogleDrive('');
    token = auth.accessToken;
  }
  const files = await listDriveAppDataFiles(token);
  const remote = files.find((f) => f.name === pdfRemoteName || f.name === `pdf_${docId}.pdf`);
  if (!remote) {
    throw new Error('Remote PDF binary was not found in Google Drive appDataFolder.');
  }
  const bytes = await downloadDriveFileBytes(token, remote.id);
  const doc = await documentRepository.getDocument(docId);
  const buf = new Uint8Array(bytes.byteLength);
  buf.set(bytes);
  if (doc) {
    await documentRepository.saveDocument(
      {
        ...doc,
        metadata: {
          ...(doc.metadata || {}),
          driveDownloaded: true,
        },
      },
      buf.buffer
    );
  }
  return buf.buffer;
}

/**
 * Bidirectional Google Drive appDataFolder synchronization for PageLoft Web & Tauri Desktop.
 */
export async function performDriveFullSync(options?: {
  autoDownloadPdfs?: boolean;
  onStatus?: (msg: string) => void;
}): Promise<SyncSummary> {
  const onStatus = options?.onStatus ?? (() => {});
  let token = inMemoryAccessToken;
  if (!hasActiveDriveToken() || !token) {
    onStatus('Authorizing Google Drive...');
    const auth = await authorizeGoogleDrive('consent');
    token = auth.accessToken;
  }

  onStatus('Reading Drive appDataFolder index...');
  const remoteFiles = await listDriveAppDataFiles(token);
  const remoteByName = new Map(remoteFiles.map((f) => [f.name, f]));

  const manifestFile = remoteByName.get(MANIFEST_FILE_NAME);
  let remoteManifest: SyncManifest = {
    version: 1,
    updatedAt: 0,
    folders: [],
    documents: [],
    vocabulary: [],
    deletedFolders: [],
    deletedDocuments: [],
    deletedVocab: [],
  };

  if (manifestFile) {
    try {
      const bytes = await downloadDriveFileBytes(token, manifestFile.id);
      const parsed = JSON.parse(new TextDecoder().decode(bytes)) as Partial<SyncManifest>;
      remoteManifest = {
        version: parsed.version ?? 1,
        updatedAt: parsed.updatedAt ?? 0,
        folders: parsed.folders ?? [],
        documents: parsed.documents ?? [],
        vocabulary: parsed.vocabulary ?? [],
        deletedFolders: parsed.deletedFolders ?? [],
        deletedDocuments: parsed.deletedDocuments ?? [],
        deletedVocab: parsed.deletedVocab ?? [],
      };
    } catch {
      // ignore corrupted remote manifest
    }
  }

  const tombstones = readTombstones();
  const localFolders = await folderRepository.listFolders(false);
  const localDocs = await documentRepository.listDocuments(false);
  const localVocab = await vocabRepository.listVocab();

  const localManifest: SyncManifest = {
    version: 1,
    updatedAt: Date.now(),
    folders: localFolders.map((f) => ({
      id: f.id,
      name: f.name,
      iconKey: f.iconKey,
      colorHex: f.colorHex,
      parentFolderId: f.parentFolderId ?? null,
      createdAt: new Date(f.createdAt).getTime() || Date.now(),
      updatedAt: new Date(f.updatedAt).getTime() || Date.now(),
    })),
    documents: localDocs.map((d) => ({
      id: d.id,
      title: d.title,
      pageCount: Number(d.metadata?.totalPages || 1),
      lastPage: d.lastPosition?.type === 'pdf' ? Math.max(0, d.lastPosition.page - 1) : 0,
      lastReadTime: d.lastReadTime ?? (new Date(d.updatedAt).getTime() || Date.now()),
      fileSize: d.fileSize,
      folderId: d.folderId ?? null,
      contentHash: d.hash,
      sourceFormat: String(d.metadata?.sourceFormat || d.type.toUpperCase()),
      updatedAt: new Date(d.updatedAt).getTime() || Date.now(),
      inkUpdatedAt: new Date(d.updatedAt).getTime() || Date.now(),
      pdfRemoteName: `pdf_${d.id}.pdf`,
      inkRemoteName: `ink_${d.id}.ink`,
    })),
    vocabulary: localVocab.map((v) => ({
      syncKey: v.word.toLowerCase().trim(),
      word: v.word,
      phonetic: v.meanings.phonetic || '',
      devanagariPhonetic: v.meanings.devanagariPhonetic || '',
      hindiMeaning: v.meanings.senses[0]?.hindi.join('; ') || '',
      nepaliMeaning: v.meanings.senses[0]?.nepali.join('; ') || '',
      englishDefinition: v.meanings.senses[0]?.englishDefinition || '',
      exampleSentence: v.meanings.senses[0]?.exampleSentence || '',
      contextSentence: v.sourceSentence || '',
      documentTitle: v.docId || '',
      pageNumber: v.anchor?.type === 'pdf' ? v.anchor.page : 1,
      createdAt: new Date(v.createdAt).getTime() || Date.now(),
      nextReviewDate: v.srsState ? new Date(v.srsState.nextReviewDate).getTime() : Date.now(),
      interval: v.srsState?.interval ?? 1,
      repetition: v.srsState?.repetition ?? 0,
      easeFactor: v.srsState?.easeFactor ?? 2.5,
      updatedAt: new Date(v.updatedAt).getTime() || Date.now(),
    })),
    deletedFolders: Object.entries(tombstones.deletedFolders).map(([key, deletedAt]) => ({ key, deletedAt })),
    deletedDocuments: Object.entries(tombstones.deletedDocuments).map(([key, deletedAt]) => ({ key, deletedAt })),
    deletedVocab: Object.entries(tombstones.deletedVocab).map(([key, deletedAt]) => ({ key, deletedAt })),
  };

  onStatus('Merging folders, library progress & vocabulary...');
  const { merged, deletedFolderIds, deletedDocumentIds, deletedVocabKeys } = mergeSyncManifests(
    localManifest,
    remoteManifest
  );

  // Persist pruned tombstones locally
  writeTombstones({
    deletedFolders: Object.fromEntries(deletedFolderIds),
    deletedDocuments: Object.fromEntries(deletedDocumentIds),
    deletedVocab: Object.fromEntries(deletedVocabKeys),
  });

  // Apply deletions & merged folders
  const localFolderMap = new Map(localFolders.map((f) => [f.id, f]));
  for (const lf of localFolders) {
    const delAt = deletedFolderIds.get(lf.id) ?? 0;
    if (delAt >= new Date(lf.updatedAt).getTime()) {
      await folderRepository.deleteFolder(lf.id);
    }
  }
  for (const mf of merged.folders) {
    const existing = localFolderMap.get(mf.id);
    const localUpdated = existing ? new Date(existing.updatedAt).getTime() : 0;
    if (!existing || mf.updatedAt > localUpdated) {
      const folderRec: FolderRecord = {
        id: mf.id,
        name: mf.name,
        iconKey: mf.iconKey,
        colorHex: mf.colorHex,
        parentFolderId: mf.parentFolderId ?? null,
        createdAt: new Date(mf.createdAt || Date.now()).toISOString(),
        updatedAt: new Date(mf.updatedAt || Date.now()).toISOString(),
        deletedAt: null,
      };
      await folderRepository.saveFolder(folderRec);
    }
  }

  let uploadedDocs = 0;
  let downloadedDocs = 0;
  let syncedNotes = 0;

  // Apply document deletions, upload local PDFs, and import remote PDFs
  const localDocMap = new Map(localDocs.map((d) => [d.id, d]));
  for (const ld of localDocs) {
    const delAt = deletedDocumentIds.get(ld.id) ?? 0;
    if (delAt >= new Date(ld.updatedAt).getTime()) {
      await documentRepository.deleteDocument(ld.id, true);
    } else if (ld.type === 'pdf') {
      const remoteName = `pdf_${ld.id}.pdf`;
      if (!remoteByName.has(remoteName)) {
        const blob = await documentRepository.getDocumentBlob(ld.id);
        if (blob && blob.data instanceof ArrayBuffer) {
          onStatus(`Uploading "${ld.title}" to Google Drive...`);
          await uploadDriveAppDataFile(token, remoteName, 'application/pdf', new Uint8Array(blob.data));
          uploadedDocs++;
        }
      }
      // Sync web annotations JSON for this doc
      const localAnns = await annotationRepository.listAnnotations(ld.id);
      const webAnnName = `web_ann_${ld.id}.json`;
      const remoteAnnMeta = remoteByName.get(webAnnName);
      if (localAnns.length > 0 && !remoteAnnMeta) {
        await uploadDriveAppDataFile(
          token,
          webAnnName,
          'application/json',
          new TextEncoder().encode(JSON.stringify(localAnns))
        );
        syncedNotes++;
      } else if (remoteAnnMeta) {
        const annBytes = await downloadDriveFileBytes(token, remoteAnnMeta.id);
        try {
          const remoteAnns = JSON.parse(new TextDecoder().decode(annBytes)) as AnnotationRecord[];
          const localIds = new Set(localAnns.map((a) => a.id));
          for (const ra of remoteAnns) {
            if (!localIds.has(ra.id)) {
              await annotationRepository.saveAnnotation(ra);
              syncedNotes++;
            }
          }
        } catch {
          // ignore malformed remote annotation cache
        }
      }
    }
  }

  for (const md of merged.documents) {
    const existing = localDocMap.get(md.id);
    if (!existing) {
      const remotePdf = remoteByName.get(md.pdfRemoteName || `pdf_${md.id}.pdf`);
      if (remotePdf) {
        let blobData: ArrayBuffer = new ArrayBuffer(0);
        let downloaded = false;
        if (options?.autoDownloadPdfs) {
          onStatus(`Downloading "${md.title}" from Google Drive...`);
          const bytes = await downloadDriveFileBytes(token, remotePdf.id);
          const copy = new Uint8Array(bytes.byteLength);
          copy.set(bytes);
          blobData = copy.buffer;
          downloaded = true;
          downloadedDocs++;
        }
        const docRec: DocumentRecord = {
          id: md.id,
          type: 'pdf',
          source: 'drive',
          hash: md.contentHash || md.id,
          title: md.title,
          fileName: `${md.title}.pdf`,
          fileSize: md.fileSize,
          mimeType: 'application/pdf',
          folderId: md.folderId ?? null,
          lastReadTime: md.lastReadTime,
          lastPosition: { type: 'pdf', page: Math.max(1, md.lastPage + 1) },
          metadata: {
            totalPages: md.pageCount,
            sourceFormat: md.sourceFormat || 'PDF',
            drivePdfRemoteName: md.pdfRemoteName || `pdf_${md.id}.pdf`,
            driveDownloaded: downloaded,
          },
          createdAt: new Date(md.updatedAt || Date.now()).toISOString(),
          updatedAt: new Date(md.updatedAt || Date.now()).toISOString(),
          deletedAt: null,
        };
        await documentRepository.saveDocument(docRec, blobData);
      }
    } else if (md.updatedAt > new Date(existing.updatedAt).getTime()) {
      await documentRepository.assignFolder(existing.id, md.folderId ?? null);
      if (existing.type === 'pdf') {
        await documentRepository.updatePosition(existing.id, {
          type: 'pdf',
          page: Math.max(1, md.lastPage + 1),
        });
      }
    }
  }

  // Merge vocabulary entries
  const localVocabByWord = new Map(localVocab.map((v) => [v.word.toLowerCase().trim(), v]));
  for (const lv of localVocab) {
    const delAt = deletedVocabKeys.get(lv.word.toLowerCase().trim()) ?? 0;
    if (delAt >= new Date(lv.updatedAt).getTime()) {
      await vocabRepository.deleteVocab(lv.id, true);
    }
  }
  for (const mv of merged.vocabulary) {
    const key = mv.syncKey.toLowerCase().trim();
    const existing = localVocabByWord.get(key);
    const localUpdated = existing ? new Date(existing.updatedAt).getTime() : 0;
    if (!existing || mv.updatedAt > localUpdated) {
      const vocabRec: Omit<VocabEntryRecord, 'createdAt' | 'updatedAt'> = {
        id: existing?.id || crypto.randomUUID(),
        word: mv.word,
        meanings: {
          word: mv.word,
          phonetic: mv.phonetic || undefined,
          devanagariPhonetic: mv.devanagariPhonetic || undefined,
          senses: [
            {
              partOfSpeech: 'term',
              hindi: mv.hindiMeaning ? mv.hindiMeaning.split(';').map((s) => s.trim()).filter(Boolean) : [],
              nepali: mv.nepaliMeaning ? mv.nepaliMeaning.split(';').map((s) => s.trim()).filter(Boolean) : [],
              englishDefinition: mv.englishDefinition || undefined,
              exampleSentence: mv.exampleSentence || undefined,
            },
          ],
        },
        sourceSentence: mv.contextSentence || undefined,
        srsState: {
          interval: mv.interval,
          repetition: mv.repetition,
          easeFactor: mv.easeFactor,
          nextReviewDate: new Date(mv.nextReviewDate || Date.now()).toISOString(),
        },
      };
      await vocabRepository.saveVocab(vocabRec);
    }
  }

  // Upload merged manifest back to Drive
  onStatus('Saving cloud manifest...');
  const manifestBytes = new TextEncoder().encode(JSON.stringify(merged));
  await uploadDriveAppDataFile(
    token,
    MANIFEST_FILE_NAME,
    'application/json',
    manifestBytes,
    manifestFile?.id
  );

  return {
    uploadedDocs,
    downloadedDocs,
    syncedNotes,
    totalFolders: merged.folders.length,
    totalDocs: merged.documents.length,
    totalVocab: merged.vocabulary.length,
    timestampMs: Date.now(),
  };
}
