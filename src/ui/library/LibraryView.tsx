import React, { useEffect, useState } from 'react';
import {
  Github,
  Search,
  BookOpen,
  Sparkles,
  Filter,
  FolderPlus,
  ChevronRight,
  SlidersHorizontal,
  Pencil,
  Trash2,
  Home,
  RefreshCw,
} from 'lucide-react';
import { useLibraryStore } from '../../stores/library-store';
import { useReaderStore } from '../../stores/reader-store';
import { useSettingsStore } from '../../stores/settings-store';
import { FileDropzone } from './FileDropzone';
import { DocumentCard } from './DocumentCard';
import { GitHubImportModal } from './GitHubImportModal';
import { FolderModal, getFolderEmoji } from './FolderModal';
import { RecentLimitModal } from './RecentLimitModal';
import { authorizeGoogleDrive, getInMemoryDriveAccessToken } from '../../services/google-drive-sync';
import {
  INKFLOW_ROOT_FOLDER_ID,
  syncInkflowToPageLoft,
} from '../../services/inkflow-sync-service';
import { FolderRecord } from '../../types';

export const LibraryView: React.FC = () => {
  const {
    documents,
    folders,
    currentFolderId,
    setCurrentFolderId,
    loadDocuments,
    isLoading,
    importSample,
    createFolder,
    updateFolder,
    deleteFolder,
  } = useLibraryStore();
  const { openDocument, activeDocument } = useReaderStore();
  const { settings, setRecentBooksLimit } = useSettingsStore();

  const [isGitHubModalOpen, setIsGitHubModalOpen] = useState(false);
  const [showFolderModal, setShowFolderModal] = useState(false);
  const [editingFolder, setEditingFolder] = useState<FolderRecord | null>(null);
  const [showRecentLimitModal, setShowRecentLimitModal] = useState(false);
  const [showAllDocuments, setShowAllDocuments] = useState(false);
  const [filterQuery, setFilterQuery] = useState('');
  const [typeFilter, setTypeFilter] = useState<'all' | 'pdf' | 'converted' | 'md' | 'github'>('all');
  const [isSyncingInkflow, setIsSyncingInkflow] = useState(false);
  const [inkflowStatusMsg, setInkflowStatusMsg] = useState<string | null>(null);

  useEffect(() => {
    loadDocuments();
  }, [loadDocuments]);

  const handleSyncInkflowFolder = async () => {
    setIsSyncingInkflow(true);
    setInkflowStatusMsg('Connecting to Inkflow...');
    try {
      let token = getInMemoryDriveAccessToken();
      if (!token) {
        const auth = await authorizeGoogleDrive('consent');
        token = auth.accessToken;
      }
      const res = await syncInkflowToPageLoft(token, {
        onStatus: setInkflowStatusMsg,
        activeDocumentId: activeDocument?.id,
        onActiveDocumentUpdated: (id) => void openDocument(id),
      });
      await loadDocuments();
      setInkflowStatusMsg(
        `Synced ${res.totalNotebooks} Inkflow notebook(s) (${res.updatedNotebooks} updated).`
      );
    } catch (err: unknown) {
      setInkflowStatusMsg(err instanceof Error ? err.message : 'Inkflow sync failed.');
    } finally {
      setIsSyncingInkflow(false);
    }
  };

  const handleOpenSample = async () => {
    try {
      const doc = await importSample();
      await openDocument(doc.id);
    } catch (err) {
      console.error('Failed to load sample doc:', err);
    }
  };

  // Breadcrumb path for current folder
  const buildBreadcrumb = (): FolderRecord[] => {
    const chain: FolderRecord[] = [];
    const byId = new Map(folders.map((f) => [f.id, f]));
    let curId = currentFolderId;
    let guard = 0;
    while (curId && guard < 10) {
      const f = byId.get(curId);
      if (!f) break;
      chain.unshift(f);
      curId = f.parentFolderId ?? null;
      guard++;
    }
    return chain;
  };
  const breadcrumbs = buildBreadcrumb();
  const currentFolder = currentFolderId ? folders.find((f) => f.id === currentFolderId) || null : null;

  const childFolders = folders.filter((f) => (f.parentFolderId ?? null) === currentFolderId);

  const countDocsInFolder = (folderId: string): number =>
    documents.filter((d) => d.folderId === folderId).length;

  const countSubfolders = (folderId: string): number =>
    folders.filter((f) => f.parentFolderId === folderId).length;

  const filteredDocuments = documents.filter((doc) => {
    if (currentFolderId) {
      if (doc.folderId !== currentFolderId) return false;
    }

    const matchesQuery =
      !filterQuery.trim() ||
      doc.title.toLowerCase().includes(filterQuery.toLowerCase()) ||
      doc.fileName.toLowerCase().includes(filterQuery.toLowerCase());

    if (!matchesQuery) return false;
    if (typeFilter === 'all') return true;
    if (typeFilter === 'pdf') return doc.type === 'pdf';
    if (typeFilter === 'converted') {
      const fmt = String(doc.metadata?.sourceFormat || '').toUpperCase();
      return Boolean(fmt && fmt !== 'PDF' && doc.type === 'pdf');
    }
    if (typeFilter === 'md') return doc.type === 'md';
    if (typeFilter === 'github') return doc.source === 'github';
    return true;
  });

  const recentLimit = Math.min(50, Math.max(1, settings.recentBooksLimit || 7));
  const isAtRootUnfiltered = !currentFolderId && !filterQuery.trim() && typeFilter === 'all';
  const displayedDocuments =
    isAtRootUnfiltered && !showAllDocuments
      ? filteredDocuments.slice(0, recentLimit)
      : filteredDocuments;

  return (
    <div className="max-w-7xl mx-auto px-3 sm:px-6 py-5 sm:py-8 animate-in fade-in duration-200 space-y-6">
      {/* Top Hero */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div>
          <h1 className="text-xl sm:text-2xl font-bold tracking-tight text-gray-900 dark:text-zinc-100 flex flex-wrap items-center gap-2">
            <span>PageLoft Library</span>
            <span className="text-[11px] px-2 py-0.5 rounded-full bg-amber-100 dark:bg-amber-950/60 text-amber-800 dark:text-amber-300 font-semibold border border-amber-200 dark:border-amber-900/60">
              All Devices • Tauri-Ready
            </span>
          </h1>
          <p className="text-xs sm:text-sm text-gray-500 dark:text-zinc-400 mt-1">
            Read PDFs, DOCX, Markdown & DRM-free Apple Books with stylus ink, themes, and Drive sync.
          </p>
        </div>

        <div className="flex items-center gap-2 self-start sm:self-auto">
          <button
            onClick={() => {
              setEditingFolder(null);
              setShowFolderModal(true);
            }}
            className="flex items-center gap-1.5 px-3 py-2 bg-amber-500 hover:bg-amber-600 text-white rounded-xl text-xs font-semibold shadow-xs transition-colors"
          >
            <FolderPlus className="w-4 h-4" />
            <span>New Folder</span>
          </button>

          <button
            onClick={() => setIsGitHubModalOpen(true)}
            className="flex items-center gap-1.5 px-3 py-2 bg-gray-900 hover:bg-gray-800 dark:bg-zinc-800 dark:hover:bg-zinc-700 text-white rounded-xl text-xs font-semibold shadow-xs transition-colors"
          >
            <Github className="w-4 h-4" />
            <span>GitHub Doc</span>
          </button>
        </div>
      </div>

      {/* File Dropzone */}
      <FileDropzone />

      {/* Study Folders & Breadcrumbs */}
      <section className="space-y-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-1.5 text-sm font-bold text-gray-900 dark:text-zinc-100">
            <button
              onClick={() => setCurrentFolderId(null)}
              className={`inline-flex items-center gap-1 px-2 py-1 rounded-lg transition-colors ${
                !currentFolderId
                  ? 'text-amber-600 dark:text-amber-400 bg-amber-50 dark:bg-amber-950/40'
                  : 'text-gray-600 dark:text-zinc-300 hover:bg-gray-100 dark:hover:bg-zinc-800'
              }`}
            >
              <Home className="w-3.5 h-3.5" />
              <span>Study Folders</span>
            </button>

            {breadcrumbs.map((crumb) => (
              <React.Fragment key={crumb.id}>
                <ChevronRight className="w-4 h-4 text-gray-400" />
                <button
                  onClick={() => setCurrentFolderId(crumb.id)}
                  className={`inline-flex items-center gap-1 px-2 py-1 rounded-lg text-xs sm:text-sm transition-colors ${
                    currentFolderId === crumb.id
                      ? 'bg-amber-100 dark:bg-amber-950/50 text-amber-800 dark:text-amber-300'
                      : 'text-gray-600 dark:text-zinc-300 hover:bg-gray-100 dark:hover:bg-zinc-800'
                  }`}
                >
                  <span>{getFolderEmoji(crumb.iconKey)}</span>
                  <span>{crumb.name}</span>
                </button>
              </React.Fragment>
            ))}
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {(currentFolderId === INKFLOW_ROOT_FOLDER_ID ||
              breadcrumbs.some((b) => b.id === INKFLOW_ROOT_FOLDER_ID)) && (
              <button
                onClick={() => void handleSyncInkflowFolder()}
                disabled={isSyncingInkflow}
                className="inline-flex items-center gap-1.5 px-3 py-1 rounded-xl bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold shadow-xs transition-colors disabled:opacity-50"
              >
                <RefreshCw className={`w-3.5 h-3.5 ${isSyncingInkflow ? 'animate-spin' : ''}`} />
                <span>{isSyncingInkflow ? 'Syncing Inkflow...' : 'Pull Latest Inkflow PDFs'}</span>
              </button>
            )}
            <span className="text-[11px] text-gray-500 dark:text-zinc-400">
              Click a folder for topics, subfolders & notes
            </span>
          </div>
        </div>

        {inkflowStatusMsg && (
          <div className="p-2.5 rounded-xl bg-blue-50 dark:bg-blue-950/30 border border-blue-200 dark:border-blue-900/50 text-xs text-blue-800 dark:text-blue-200">
            {inkflowStatusMsg}
          </div>
        )}

        <div className="grid grid-cols-2 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6 gap-3">
          {/* + New Folder Card */}
          <button
            onClick={() => {
              setEditingFolder(null);
              setShowFolderModal(true);
            }}
            className="min-h-[110px] rounded-2xl border-2 border-dashed border-gray-200 dark:border-zinc-800 hover:border-indigo-400 dark:hover:border-indigo-500 bg-white/70 dark:bg-zinc-900/40 p-3 flex flex-col items-center justify-center gap-1.5 transition-all group"
          >
            <div className="w-9 h-9 rounded-full bg-indigo-600 text-white flex items-center justify-center shadow-xs group-hover:scale-105 transition-transform">
              <FolderPlus className="w-4 h-4" />
            </div>
            <span className="text-xs font-semibold text-indigo-600 dark:text-indigo-400">
              {currentFolder ? '+ Subfolder' : '+ New Folder'}
            </span>
            <span className="text-[10px] text-gray-400">Icons & Colors</span>
          </button>

          {childFolders.map((folder) => {
            const bookCount = countDocsInFolder(folder.id);
            const subCount = countSubfolders(folder.id);
            return (
              <div
                key={folder.id}
                onClick={() => setCurrentFolderId(folder.id)}
                style={{ borderColor: `${folder.colorHex}45` }}
                className="group relative min-h-[110px] rounded-2xl border bg-white dark:bg-zinc-900 p-3 flex flex-col items-center justify-between text-center cursor-pointer hover:shadow-md transition-all"
              >
                <div className="absolute top-2 right-2 flex items-center gap-1 opacity-100 sm:opacity-0 sm:group-hover:opacity-100 transition-opacity">
                  <button
                    type="button"
                    onClick={(e) => {
                      e.stopPropagation();
                      setEditingFolder(folder);
                      setShowFolderModal(true);
                    }}
                    title="Edit Folder"
                    className="p-1 rounded-lg bg-gray-100 dark:bg-zinc-800 text-gray-500 hover:text-gray-900 dark:hover:text-zinc-100"
                  >
                    <Pencil className="w-3 h-3" />
                  </button>
                  <button
                    type="button"
                    onClick={(e) => {
                      e.stopPropagation();
                      void deleteFolder(folder.id);
                    }}
                    title="Delete Folder"
                    className="p-1 rounded-lg bg-gray-100 dark:bg-zinc-800 text-gray-500 hover:text-red-500"
                  >
                    <Trash2 className="w-3 h-3" />
                  </button>
                </div>

                <div
                  style={{ backgroundColor: `${folder.colorHex}18` }}
                  className="w-10 h-10 rounded-xl flex items-center justify-center text-xl mt-1"
                >
                  {getFolderEmoji(folder.iconKey)}
                </div>

                <div className="font-semibold text-xs text-gray-900 dark:text-zinc-100 line-clamp-1 mt-1.5">
                  {folder.name}
                </div>

                <div className="flex flex-wrap items-center justify-center gap-1 mt-1">
                  <span
                    style={{
                      backgroundColor: `${folder.colorHex}18`,
                      color: folder.colorHex,
                    }}
                    className="text-[10px] font-semibold px-1.5 py-0.5 rounded-md"
                  >
                    {bookCount} {bookCount === 1 ? 'Book' : 'Books'}
                  </span>
                  {subCount > 0 && (
                    <span className="text-[10px] font-semibold px-1.5 py-0.5 rounded-md bg-gray-100 dark:bg-zinc-800 text-gray-500 dark:text-zinc-400">
                      {subCount} sub
                    </span>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      </section>

      {/* Recent Section Header & Controls */}
      <section className="space-y-4">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div>
            <h2 className="text-base sm:text-lg font-bold text-gray-900 dark:text-zinc-100">
              {currentFolder
                ? `${currentFolder.name} (${filteredDocuments.length})`
                : isAtRootUnfiltered
                ? `Recent (${displayedDocuments.length} of ${documents.length})`
                : `Filtered Results (${filteredDocuments.length})`}
            </h2>
            <p className="text-[11px] text-gray-500 dark:text-zinc-400">
              {currentFolder
                ? 'Documents organized inside this folder'
                : `Last ${recentLimit} recently read • Tap Limit to adjust (1–50)`}
            </p>
          </div>

          {!currentFolder && (
            <div className="flex items-center gap-2">
              <button
                onClick={() => setShowRecentLimitModal(true)}
                className="flex items-center gap-1.5 px-2.5 py-1.5 rounded-xl bg-white dark:bg-zinc-900 border border-gray-200 dark:border-zinc-800 hover:border-amber-400 text-xs font-semibold text-gray-700 dark:text-zinc-200 shadow-xs transition-colors"
              >
                <SlidersHorizontal className="w-3.5 h-3.5 text-amber-500" />
                <span>Limit: {recentLimit}</span>
              </button>

              {documents.length > recentLimit && (
                <button
                  onClick={() => setShowAllDocuments((v) => !v)}
                  className="px-2.5 py-1.5 rounded-xl bg-amber-50 dark:bg-amber-950/50 border border-amber-200 dark:border-amber-900/60 text-xs font-semibold text-amber-700 dark:text-amber-300 hover:bg-amber-100 transition-colors"
                >
                  {showAllDocuments ? `Show ${recentLimit}` : `All (${documents.length})`}
                </button>
              )}
            </div>
          )}
        </div>

        {/* Filter & Search Bar */}
        <div className="flex flex-col sm:flex-row items-stretch sm:items-center justify-between gap-3">
          <div className="relative w-full sm:w-72">
            <Search className="w-4 h-4 text-gray-400 absolute left-3 top-2.5" />
            <input
              type="text"
              placeholder="Search titles or filenames..."
              value={filterQuery}
              onChange={(e) => setFilterQuery(e.target.value)}
              className="w-full pl-9 pr-3 py-1.5 text-xs bg-white dark:bg-zinc-900 border border-gray-200 dark:border-zinc-800 rounded-xl focus:outline-none focus:ring-2 focus:ring-amber-500/30 focus:border-amber-500 text-gray-900 dark:text-zinc-100 placeholder-gray-400"
            />
          </div>

          <div className="flex items-center gap-1.5 overflow-x-auto pb-1 sm:pb-0">
            <Filter className="w-3.5 h-3.5 text-gray-400 hidden sm:block mr-1 shrink-0" />
            {(
              [
                { id: 'all', label: 'All' },
                { id: 'pdf', label: 'PDF' },
                { id: 'converted', label: 'Converted' },
                { id: 'md', label: 'Markdown' },
                { id: 'github', label: 'GitHub' },
              ] as const
            ).map((filter) => (
              <button
                key={filter.id}
                onClick={() => setTypeFilter(filter.id)}
                className={`px-3 py-1 text-xs font-medium rounded-lg whitespace-nowrap transition-colors ${
                  typeFilter === filter.id
                    ? 'bg-amber-500 text-white shadow-xs'
                    : 'bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-400 hover:bg-gray-200 dark:hover:bg-zinc-700'
                }`}
              >
                {filter.label}
              </button>
            ))}
          </div>
        </div>

        {/* Document Grid */}
        {isLoading ? (
          <div className="py-16 text-center text-sm text-gray-500 dark:text-zinc-400">
            Loading library...
          </div>
        ) : displayedDocuments.length > 0 ? (
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 gap-4">
            {displayedDocuments.map((doc) => (
              <DocumentCard key={doc.id} document={doc} />
            ))}
          </div>
        ) : (
          <div className="py-14 text-center border border-dashed border-gray-200 dark:border-zinc-800 rounded-2xl bg-gray-50/50 dark:bg-zinc-900/30 p-6 sm:p-8">
            <div className="w-12 h-12 rounded-2xl bg-amber-100 dark:bg-zinc-800 text-amber-600 dark:text-amber-400 flex items-center justify-center mx-auto mb-3">
              <BookOpen className="w-6 h-6" />
            </div>
            <h3 className="font-semibold text-gray-800 dark:text-zinc-200 text-sm mb-1">
              {filterQuery
                ? 'No documents match your search'
                : currentFolder
                ? `No documents inside "${currentFolder.name}" yet`
                : 'Your reading library is empty'}
            </h3>
            <p className="text-xs text-gray-500 dark:text-zinc-400 max-w-sm mx-auto mb-4">
              Drop a PDF, DOCX, Markdown, EPUB / Apple Book, or load our interactive System Design guide.
            </p>
            <button
              onClick={handleOpenSample}
              className="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-xl bg-amber-500 hover:bg-amber-600 text-white text-xs font-medium shadow-xs transition-colors"
            >
              <Sparkles className="w-3.5 h-3.5" />
              <span>Open Sample Technical Docs</span>
            </button>
          </div>
        )}
      </section>

      <GitHubImportModal isOpen={isGitHubModalOpen} onClose={() => setIsGitHubModalOpen(false)} />
      <FolderModal
        isOpen={showFolderModal}
        initialFolder={editingFolder}
        parentFolderName={!editingFolder ? currentFolder?.name : undefined}
        onSave={async (name, iconKey, colorHex) => {
          if (editingFolder) {
            await updateFolder(editingFolder.id, { name, iconKey, colorHex });
          } else {
            await createFolder(name, iconKey, colorHex, currentFolderId);
          }
        }}
        onClose={() => {
          setShowFolderModal(false);
          setEditingFolder(null);
        }}
      />
      <RecentLimitModal
        isOpen={showRecentLimitModal}
        currentLimit={recentLimit}
        onSave={(limit) => void setRecentBooksLimit(limit)}
        onClose={() => setShowRecentLimitModal(false)}
      />
    </div>
  );
};
