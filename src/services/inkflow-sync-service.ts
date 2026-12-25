import {
  annotationRepository,
  db,
  documentRepository,
  folderRepository,
} from '../storage';
import {
  assembleInkflowNotebookPdf,
  buildSingleInkPagePdf,
  computeAnnotationPageRemap,
  InkflowPageMetadataHints,
  parseInkPage,
} from '../reader-core/inkflow/inkpage-parser';
import { calculateSha256 } from './library-service';
import { DocumentRecord, FolderRecord, InkflowPageMapping } from '../types';

export const INKFLOW_WORKER_URL =
  (typeof import.meta !== 'undefined' &&
    (import.meta as unknown as { env?: Record<string, string | undefined> }).env?.VITE_INKFLOW_WORKER_URL) ||
  'https://inkflow-sync.inkflow-sync-worker.workers.dev';

export const INKFLOW_ROOT_FOLDER_ID = 'folder_inkflow_root';

export interface InkflowSyncFolder {
  folderId: string;
  parentFolderId: string | null;
  name: string;
  colorHex: string | null;
  isPinned: boolean;
  createdAt: number;
  modifiedAt: number;
  iconKey: string | null;
}

export interface InkflowSyncNotebook {
  notebookId: string;
  folderId: string | null;
  title: string;
  pageCount: number;
  isStarred: boolean;
  createdAt: number;
  modifiedAt: number;
  iconKey: string | null;
  lastPageIndex: number;
  pageLayoutMode: string;
}

export interface InkflowSyncPage {
  pageId: string;
  notebookId: string;
  pageIndex: number;
  title: string;
  template: string;
  strokeCount: number;
  createdAt: number;
  modifiedAt: number;
  isProblemPage?: boolean;
  tags?: string;
  approachSummary?: string;
  isDeleted?: boolean;
}

export interface InkflowLibrarySnapshot {
  version: number;
  updatedAt: number;
  deviceId: string;
  folders: InkflowSyncFolder[];
  notebooks: InkflowSyncNotebook[];
  pages: InkflowSyncPage[];
}

export interface InkflowChangeEntry {
  rev: number;
  obj_key: string;
  op: string;
  sha256: string | null;
  size_bytes: number;
  updated_at: number;
}

export interface InkflowSyncSummary {
  totalNotebooks: number;
  updatedNotebooks: number;
  totalPagesRendered: number;
  remappedAnnotations: number;
  currentRev: number;
}

async function fetchChanges(
  token: string,
  sinceRev: number,
  objHashes: Record<string, string>
): Promise<{ currentRev: number; hasChanges: boolean; objHashes: Record<string, string> }> {
  let cursor = sinceRev;
  let latestRev = sinceRev;
  let hasChanges = false;
  let keepGoing = true;
  const nextHashes = { ...objHashes };

  while (keepGoing) {
    const res = await fetch(
      `${INKFLOW_WORKER_URL}/v1/changes?sinceRev=${encodeURIComponent(cursor)}&limit=250`,
      {
        method: 'GET',
        headers: { Authorization: `Bearer ${token}` },
      }
    );
    if (!res.ok) {
      const msg = await res.text().catch(() => res.statusText);
      throw new Error(`Inkflow sync auth/fetch failed (${res.status}): ${msg}`);
    }
    const page = (await res.json()) as {
      currentRev: number;
      changes: InkflowChangeEntry[];
      hasMore: boolean;
    };
    latestRev = Math.max(latestRev, page.currentRev || 0);
    for (const ch of page.changes || []) {
      hasChanges = true;
      cursor = Math.max(cursor, ch.rev);
      if (ch.op === 'delete') {
        delete nextHashes[ch.obj_key];
      } else if (ch.sha256) {
        nextHashes[ch.obj_key] = ch.sha256;
      }
    }
    keepGoing = Boolean(page.hasMore && page.changes?.length);
  }

  return { currentRev: latestRev, hasChanges, objHashes: nextHashes };
}

async function fetchObjectBytes(token: string, objKey: string): Promise<Uint8Array> {
  const encodedPath = objKey
    .split('/')
    .filter(Boolean)
    .map((s) => encodeURIComponent(s))
    .join('/');
  const res = await fetch(`${INKFLOW_WORKER_URL}/v1/objects/${encodedPath}`, {
    method: 'GET',
    headers: { Authorization: `Bearer ${token}` },
  });
  if (!res.ok) {
    throw new Error(`Failed fetching Inkflow object "${objKey}" (${res.status})`);
  }
  return new Uint8Array(await res.arrayBuffer());
}

async function loadImageElements(
  token: string,
  notebookId: string,
  assetRefs: string[],
  loaded: Map<string, HTMLImageElement>
): Promise<void> {
  const unique = Array.from(new Set(assetRefs.filter((r) => !loaded.has(r))));
  if (unique.length === 0 || typeof Image === 'undefined') return;

  await Promise.all(
    unique.map(async (assetRef) => {
      try {
        const bytes = await fetchObjectBytes(token, `assets/${notebookId}/${assetRef}`);
        const copy = new Uint8Array(bytes.byteLength);
        copy.set(bytes);
        const blob = new Blob([copy.buffer]);
        const url = URL.createObjectURL(blob);
        try {
          const img = await new Promise<HTMLImageElement>((resolve, reject) => {
            const el = new Image();
            el.onload = () => resolve(el);
            el.onerror = reject;
            el.src = url;
          });
          loaded.set(assetRef, img);
        } finally {
          URL.revokeObjectURL(url);
        }
      } catch {
        // Non-fatal: continue rendering page cleanly if an image asset is missing
      }
    })
  );
}

/**
 * Ensures the dedicated `Inkflow` Study Folder and matching Inkflow subfolders exist inside PageLoft.
 */
export async function ensureInkflowFolderTree(
  inkflowFolders: InkflowSyncFolder[]
): Promise<Map<string, string>> {
  const existingFolders = await folderRepository.listFolders(true);
  const existingById = new Map(existingFolders.map((f) => [f.id, f]));

  const root = existingById.get(INKFLOW_ROOT_FOLDER_ID);
  if (!root || root.deletedAt) {
    await folderRepository.saveFolder({
      id: INKFLOW_ROOT_FOLDER_ID,
      name: 'Inkflow',
      iconKey: 'book',
      colorHex: '#2563EB',
      parentFolderId: null,
      deletedAt: null,
    });
  }

  const mappedFolderIds = new Map<string, string>();
  for (const inf of inkflowFolders) {
    const pageLoftFolderId = `folder_inkflow_${inf.folderId}`;
    mappedFolderIds.set(inf.folderId, pageLoftFolderId);

    const parentId = inf.parentFolderId
      ? `folder_inkflow_${inf.parentFolderId}`
      : INKFLOW_ROOT_FOLDER_ID;

    const existing = existingById.get(pageLoftFolderId);
    const localUpdated = existing ? new Date(existing.updatedAt).getTime() : 0;
    if (!existing || existing.deletedAt || inf.modifiedAt > localUpdated) {
      const rec: FolderRecord = {
        id: pageLoftFolderId,
        name: inf.name,
        iconKey: inf.iconKey || 'folder',
        colorHex: inf.colorHex || '#2563EB',
        parentFolderId: parentId,
        createdAt: new Date(inf.createdAt || Date.now()).toISOString(),
        updatedAt: new Date(inf.modifiedAt || Date.now()).toISOString(),
        deletedAt: null,
      };
      await folderRepository.saveFolder(rec);
    }
  }

  return mappedFolderIds;
}

/**
 * Remaps PageLoft annotation page numbers when Inkflow pages are inserted, removed, or reordered,
 * so PageLoft highlights and stylus notes remain anchored cleanly to the exact original Inkflow page
 * without touching upstream Inkflow notes.
 */
export async function remapDocAnnotationsForInkflow(
  docId: string,
  oldOrderedPageIds: string[],
  newOrderedPageIds: string[]
): Promise<number> {
  if (oldOrderedPageIds.length === 0) return 0;
  const pageMap = computeAnnotationPageRemap(oldOrderedPageIds, newOrderedPageIds);
  const existingAnnotations = await annotationRepository.listAnnotations(docId);
  let movedCount = 0;

  for (const ann of existingAnnotations) {
    if (ann.anchor?.type !== 'pdf') continue;
    const mappedPage = pageMap.get(ann.anchor.page);
    if (mappedPage !== undefined && mappedPage !== ann.anchor.page) {
      await annotationRepository.updateAnnotation(ann.id, {
        anchor: {
          ...ann.anchor,
          page: mappedPage,
        },
      });
      movedCount++;
    }
  }

  return movedCount;
}

/**
 * Strictly read-only bridge pulling Inkflow notebooks into PageLoft's `Inkflow` folder as PDFs.
 * Never executes PUT or DELETE against Inkflow's Cloudflare R2 store.
 */
export async function syncInkflowToPageLoft(
  accessToken: string,
  options?: {
    onStatus?: (msg: string) => void;
    activeDocumentId?: string | null;
    onActiveDocumentUpdated?: (docId: string) => void;
  }
): Promise<InkflowSyncSummary> {
  const onStatus = options?.onStatus ?? (() => {});
  const stateRec = await db.inkflowState.get('inkflow_sync_state');
  const sinceRev = stateRec?.currentRev ?? 0;

  onStatus('Checking Inkflow Cloud for updated notebooks...');
  const delta = await fetchChanges(accessToken, sinceRev, stateRec?.objHashes ?? {});

  let snapshotBytes: Uint8Array;
  try {
    snapshotBytes = await fetchObjectBytes(tokenOrFail(accessToken), 'meta/library.json');
  } catch (err: unknown) {
    // If no library exists yet in Inkflow for this Google account, return graceful empty summary
    if (err instanceof Error && err.message.includes('(404)')) {
      return {
        totalNotebooks: 0,
        updatedNotebooks: 0,
        totalPagesRendered: 0,
        remappedAnnotations: 0,
        currentRev: delta.currentRev,
      };
    }
    throw err;
  }

  const snapshot = JSON.parse(new TextDecoder().decode(snapshotBytes)) as InkflowLibrarySnapshot;
  const folderMap = await ensureInkflowFolderTree(snapshot.folders || []);

  const pagesByNotebook = new Map<string, InkflowSyncPage[]>();
  for (const p of snapshot.pages || []) {
    if (p.isDeleted) continue;
    const arr = pagesByNotebook.get(p.notebookId) ?? [];
    arr.push(p);
    pagesByNotebook.set(p.notebookId, arr);
  }

  let updatedNotebooks = 0;
  let totalPagesRendered = 0;
  let remappedAnnotations = 0;

  for (const nb of snapshot.notebooks || []) {
    const nbPages = (pagesByNotebook.get(nb.notebookId) ?? []).sort(
      (a, b) => a.pageIndex - b.pageIndex
    );
    if (nbPages.length === 0) continue;

    const docId = `inkflow_${nb.notebookId}`;
    const targetFolderId = nb.folderId
      ? folderMap.get(nb.folderId) ?? INKFLOW_ROOT_FOLDER_ID
      : INKFLOW_ROOT_FOLDER_ID;

    const existingDoc = await documentRepository.getDocument(docId);
    const existingBlob = existingDoc ? await documentRepository.getDocumentBlob(docId) : undefined;
    const existingMetaPages = existingDoc?.metadata?.inkflow?.pages ?? [];

    const newPageMappings: InkflowPageMapping[] = nbPages.map((p) => ({
      pageId: p.pageId,
      sha256: delta.objHashes[`pages/${nb.notebookId}/${p.pageId}.inkpage`] || `mtime_${p.modifiedAt}`,
      title: p.title,
      modifiedAt: p.modifiedAt,
    }));

    const isIdentical =
      Boolean(existingDoc) &&
      existingBlob?.data instanceof ArrayBuffer &&
      existingBlob.data.byteLength > 0 &&
      existingMetaPages.length === newPageMappings.length &&
      newPageMappings.every(
        (m, idx) =>
          existingMetaPages[idx]?.pageId === m.pageId && existingMetaPages[idx]?.sha256 === m.sha256
      );

    if (isIdentical && existingDoc) {
      if (existingDoc.folderId !== targetFolderId || existingDoc.title !== nb.title) {
        await db.documents.update(docId, {
          folderId: targetFolderId,
          title: nb.title,
          fileName: `${nb.title}.pdf`,
        });
      }
      continue;
    }

    onStatus(`Syncing Inkflow notebook "${nb.title}" (${nbPages.length} pages)...`);
    const singlePagePdfs: Uint8Array[] = [];
    const loadedAssets = new Map<string, HTMLImageElement>();

    for (let idx = 0; idx < nbPages.length; idx++) {
      const p = nbPages[idx];
      const pageHash = newPageMappings[idx].sha256;
      const cacheKey = `${p.pageId}:${pageHash}`;

      const cachedPage = await db.inkflowPageCache.get(cacheKey);
      if (cachedPage && cachedPage.pdfBytes?.byteLength > 0) {
        singlePagePdfs.push(new Uint8Array(cachedPage.pdfBytes));
        continue;
      }

      const rawPageBytes = await fetchObjectBytes(
        accessToken,
        `pages/${nb.notebookId}/${p.pageId}.inkpage`
      );
      const parsedPage = await parseInkPage(rawPageBytes, { verifyChecksum: false });

      if (parsedPage.images.length > 0) {
        await loadImageElements(
          accessToken,
          nb.notebookId,
          parsedPage.images.map((i) => i.assetRef),
          loadedAssets
        );
      }

      const hints: InkflowPageMetadataHints = {
        pageTitle: p.title || nb.title,
        pageNumberText: `${idx + 1} / ${nbPages.length}`,
        notebookLayoutMode: nb.pageLayoutMode,
        isProblemPage: p.isProblemPage,
        tags: p.tags,
        approachSummary: p.approachSummary,
      };

      const singlePdf = await buildSingleInkPagePdf(parsedPage, hints, loadedAssets);
      totalPagesRendered++;

      const exactCopy = new ArrayBuffer(singlePdf.byteLength);
      new Uint8Array(exactCopy).set(singlePdf);
      await db.inkflowPageCache.put({
        key: cacheKey,
        pageId: p.pageId,
        sha256: pageHash,
        pdfBytes: exactCopy,
        updatedAt: new Date().toISOString(),
      });

      singlePagePdfs.push(singlePdf);
    }

    const combinedPdf = await assembleInkflowNotebookPdf(singlePagePdfs);
    const exactPdfBuf = new ArrayBuffer(combinedPdf.byteLength);
    new Uint8Array(exactPdfBuf).set(combinedPdf);
    const pdfHash = await calculateSha256(combinedPdf);

    // Remap any existing PageLoft highlights/ink if Inkflow added/reordered pages
    const oldPageIds = existingMetaPages.map((m) => m.pageId);
    const newPageIds = newPageMappings.map((m) => m.pageId);
    if (oldPageIds.length > 0) {
      remappedAnnotations += await remapDocAnnotationsForInkflow(docId, oldPageIds, newPageIds);
    }

    // Preserve reader's lastPosition mapped across page shifts cleanly
    let nextPosition = existingDoc?.lastPosition;
    if (nextPosition?.type === 'pdf' && oldPageIds.length > 0) {
      const remap = computeAnnotationPageRemap(oldPageIds, newPageIds);
      const moved = remap.get(nextPosition.page);
      nextPosition = {
        ...nextPosition,
        page: Math.max(1, Math.min(nbPages.length, moved ?? nextPosition.page)),
      };
    }

    const docRecord: DocumentRecord = {
      id: docId,
      type: 'pdf',
      source: 'inkflow',
      hash: pdfHash,
      title: nb.title,
      fileName: `${nb.title}.pdf`,
      fileSize: exactPdfBuf.byteLength,
      mimeType: 'application/pdf',
      folderId: targetFolderId,
      lastReadTime: existingDoc?.lastReadTime ?? Math.max(nb.modifiedAt, Date.now()),
      lastPosition: nextPosition,
      metadata: {
        ...(existingDoc?.metadata || {}),
        fileSize: exactPdfBuf.byteLength,
        totalPages: nbPages.length,
        sourceFormat: 'INKFLOW',
        inkflow: {
          notebookId: nb.notebookId,
          inkflowFolderId: nb.folderId,
          modifiedAt: nb.modifiedAt,
          pages: newPageMappings,
        },
      },
      createdAt: existingDoc?.createdAt || new Date(nb.createdAt || Date.now()).toISOString(),
      updatedAt: new Date().toISOString(),
      deletedAt: null,
    };

    await documentRepository.saveDocument(docRecord, exactPdfBuf);
    updatedNotebooks++;

    if (options?.activeDocumentId === docId) {
      options.onActiveDocumentUpdated?.(docId);
    }
  }

  await db.inkflowState.put({
    id: 'inkflow_sync_state',
    currentRev: delta.currentRev,
    objHashes: delta.objHashes,
    lastSyncedAtMs: Date.now(),
    updatedAt: new Date().toISOString(),
  });

  return {
    totalNotebooks: (snapshot.notebooks || []).length,
    updatedNotebooks,
    totalPagesRendered,
    remappedAnnotations,
    currentRev: delta.currentRev,
  };
}

function tokenOrFail(token: string): string {
  if (!token) throw new Error('Google sign-in required for Inkflow sync.');
  return token;
}

/**
 * Opens a lightweight read-only WebSocket listener to Inkflow's Durable Object hub.
 * Whenever Inkflow pushes new notes on another device, triggers `onDelta` cleanly.
 */
export function connectInkflowLiveSocket(
  accessToken: string,
  onDelta: () => void
): () => void {
  let ws: WebSocket | null = null;
  let closed = false;
  let debounceTimer: ReturnType<typeof setTimeout> | null = null;

  (async () => {
    try {
      const res = await fetch(`${INKFLOW_WORKER_URL}/v1/ws-ticket`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${accessToken}` },
      });
      if (!res.ok || closed) return;
      const { ticket } = (await res.json()) as { ticket?: string };
      if (!ticket || closed) return;

      const wsBase = INKFLOW_WORKER_URL.replace(/^http/, 'ws');
      ws = new WebSocket(`${wsBase}/v1/ws?ticket=${encodeURIComponent(ticket)}`);
      ws.onmessage = (evt) => {
        try {
          const msg = JSON.parse(String(evt.data || '{}')) as { type?: string };
          if (msg.type === 'delta') {
            if (debounceTimer) clearTimeout(debounceTimer);
            debounceTimer = setTimeout(onDelta, 2200);
          }
        } catch {
          // ignore ping/non-JSON
        }
      };
    } catch {
      // Silent: manual & periodic sync still works cleanly
    }
  })();

  return () => {
    closed = true;
    if (debounceTimer) clearTimeout(debounceTimer);
    try {
      ws?.close();
    } catch {
      // ignore
    }
  };
}
