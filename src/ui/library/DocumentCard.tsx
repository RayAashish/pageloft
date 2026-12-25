import React, { useState } from 'react';
import { Github, Trash2, Clock, Check, FolderInput, DownloadCloud, Download, Loader2 } from 'lucide-react';
import { DocumentRecord } from '../../types';
import { useReaderStore } from '../../stores/reader-store';
import { useLibraryStore } from '../../stores/library-store';
import { documentRepository, annotationRepository } from '../../storage';
import { exportAnnotatedPdf } from '../../reader-core/export/pdf-export-service';
import { saveBinaryFile } from '../../services/platform-bridge';

interface Props {
  document: DocumentRecord;
}

export const DocumentCard: React.FC<Props> = ({ document: doc }) => {
  const { openDocument } = useReaderStore();
  const { deleteDocument, folders, moveDocumentToFolder } = useLibraryStore();
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [showFolderPicker, setShowFolderPicker] = useState(false);
  const [isExporting, setIsExporting] = useState(false);

  const formatFileSize = (bytes: number) => {
    if (!bytes) return 'Cloud';
    if (bytes < 1024) return `${bytes} B`;
    if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  };

  const getPositionText = () => {
    if (doc.source === 'drive' && doc.metadata?.driveDownloaded === false) {
      return 'Tap to download';
    }
    if (!doc.lastPosition) return 'Unread';
    if (doc.lastPosition.type === 'pdf') {
      return `Page ${doc.lastPosition.page}`;
    }
    if (doc.lastPosition.type === 'md' && doc.lastPosition.scrollRatio) {
      return `${Math.round(doc.lastPosition.scrollRatio * 100)}% read`;
    }
    return 'In progress';
  };

  const formatBadge = String(doc.metadata?.sourceFormat || doc.type).toUpperCase();
  const currentFolder = folders.find((f) => f.id === doc.folderId);

  const handleDelete = (e: React.MouseEvent) => {
    e.stopPropagation();
    if (!confirmDelete) {
      setConfirmDelete(true);
      setTimeout(() => setConfirmDelete(false), 3000);
      return;
    }
    void deleteDocument(doc.id);
  };

  const handleQuickDownloadPdf = async (e: React.MouseEvent) => {
    e.stopPropagation();
    if (doc.type !== 'pdf' || isExporting) return;
    setIsExporting(true);
    try {
      const blob = await documentRepository.getDocumentBlob(doc.id);
      if (!blob || !(blob.data instanceof ArrayBuffer) || blob.data.byteLength === 0) return;
      const anns = await annotationRepository.listAnnotations(doc.id);
      const { bytes } = await exportAnnotatedPdf(blob.data, anns, { scope: 'all' });
      const cleanName = doc.title.replace(/[^\w\s-]/g, '').trim() || 'document';
      await saveBinaryFile(bytes, `${cleanName}-pageloft.pdf`, 'application/pdf');
    } finally {
      setIsExporting(false);
    }
  };

  return (
    <div
      onClick={() => void openDocument(doc.id)}
      className="group relative bg-white dark:bg-zinc-900 border border-gray-200 dark:border-zinc-800 rounded-2xl p-4 hover:shadow-md hover:border-amber-400/60 dark:hover:border-zinc-700 transition-all cursor-pointer flex flex-col justify-between"
    >
      <div>
        <div className="flex items-start justify-between gap-2 mb-3">
          <div className="flex flex-wrap items-center gap-1.5">
            <span
              className={`px-2 h-7 rounded-lg flex items-center justify-center text-[11px] font-bold ${
                doc.type === 'pdf'
                  ? 'bg-red-50 dark:bg-red-950/50 text-red-600 dark:text-red-400 border border-red-200 dark:border-red-900/60'
                  : 'bg-blue-50 dark:bg-blue-950/50 text-blue-600 dark:text-blue-400 border border-blue-200 dark:border-blue-900/60'
              }`}
            >
              {formatBadge}
            </span>

            {doc.source === 'github' && (
              <span className="inline-flex items-center gap-1 text-[10px] font-medium px-1.5 py-0.5 rounded bg-gray-100 dark:bg-zinc-800 text-gray-700 dark:text-zinc-300">
                <Github className="w-3 h-3" /> GitHub
              </span>
            )}

            {doc.source === 'drive' && (
              <span className="inline-flex items-center gap-1 text-[10px] font-medium px-1.5 py-0.5 rounded bg-sky-50 dark:bg-sky-950/50 text-sky-700 dark:text-sky-300">
                <DownloadCloud className="w-3 h-3" /> Drive
              </span>
            )}

            {doc.source === 'inkflow' && (
              <span className="inline-flex items-center gap-1 text-[10px] font-semibold px-1.5 py-0.5 rounded bg-blue-50 dark:bg-blue-950/60 text-blue-700 dark:text-blue-300 border border-blue-200 dark:border-blue-900/60">
                Inkflow Sync
              </span>
            )}

            {currentFolder && (
              <span
                style={{ backgroundColor: `${currentFolder.colorHex}18`, color: currentFolder.colorHex }}
                className="text-[10px] font-semibold px-1.5 py-0.5 rounded max-w-[110px] truncate"
              >
                {currentFolder.name}
              </span>
            )}
          </div>

          <div className="flex items-center gap-0.5 opacity-100 sm:opacity-0 sm:group-hover:opacity-100 transition-opacity">
            {doc.type === 'pdf' && doc.fileSize > 0 && (
              <button
                type="button"
                onClick={handleQuickDownloadPdf}
                title="Download PDF (with ink & highlights)"
                className="p-1.5 rounded-lg text-gray-400 hover:text-amber-600 hover:bg-gray-100 dark:hover:bg-zinc-800"
              >
                {isExporting ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Download className="w-3.5 h-3.5" />}
              </button>
            )}

            {folders.length > 0 && (
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  setShowFolderPicker((v) => !v);
                }}
                title="Move to Study Folder"
                className="p-1.5 rounded-lg text-gray-400 hover:text-indigo-500 hover:bg-gray-100 dark:hover:bg-zinc-800"
              >
                <FolderInput className="w-3.5 h-3.5" />
              </button>
            )}

            <button
              type="button"
              onClick={handleDelete}
              title={confirmDelete ? 'Click again to confirm delete' : 'Delete document'}
              className={`p-1.5 rounded-lg text-xs transition-colors ${
                confirmDelete
                  ? 'bg-red-500 text-white font-medium flex items-center gap-1 px-2'
                  : 'text-gray-400 hover:text-red-500 hover:bg-gray-100 dark:hover:bg-zinc-800'
              }`}
            >
              {confirmDelete ? (
                <>
                  <Check className="w-3.5 h-3.5" />
                  <span>Confirm</span>
                </>
              ) : (
                <Trash2 className="w-3.5 h-3.5" />
              )}
            </button>
          </div>
        </div>

        {showFolderPicker && (
          <div
            onClick={(e) => e.stopPropagation()}
            className="mb-3 p-2 rounded-xl bg-gray-50 dark:bg-zinc-800/80 border border-gray-200 dark:border-zinc-700 space-y-1 text-xs"
          >
            <div className="text-[10px] font-semibold uppercase text-gray-400">Move to Folder</div>
            <div className="flex flex-wrap gap-1">
              <button
                type="button"
                onClick={() => {
                  void moveDocumentToFolder(doc.id, null);
                  setShowFolderPicker(false);
                }}
                className={`px-2 py-0.5 rounded text-[11px] ${
                  !doc.folderId ? 'bg-amber-500 text-white' : 'bg-white dark:bg-zinc-900 text-gray-600 dark:text-zinc-300'
                }`}
              >
                None
              </button>
              {folders.map((f) => (
                <button
                  key={f.id}
                  type="button"
                  onClick={() => {
                    void moveDocumentToFolder(doc.id, f.id);
                    setShowFolderPicker(false);
                  }}
                  className={`px-2 py-0.5 rounded text-[11px] ${
                    doc.folderId === f.id
                      ? 'bg-amber-500 text-white'
                      : 'bg-white dark:bg-zinc-900 text-gray-600 dark:text-zinc-300'
                  }`}
                >
                  {f.name}
                </button>
              ))}
            </div>
          </div>
        )}

        <h3 className="font-medium text-sm text-gray-900 dark:text-zinc-100 line-clamp-2 mb-1 group-hover:text-amber-600 dark:group-hover:text-amber-400 transition-colors">
          {doc.title}
        </h3>
        <p className="text-xs text-gray-400 dark:text-zinc-500 truncate mb-3">
          {doc.fileName}
        </p>
      </div>

      <div className="pt-3 border-t border-gray-100 dark:border-zinc-800/80 flex items-center justify-between text-xs text-gray-500 dark:text-zinc-400">
        <span className="font-medium text-amber-600 dark:text-amber-400">
          {getPositionText()}
        </span>
        <div className="flex items-center gap-2 text-[11px]">
          <span>{formatFileSize(doc.fileSize)}</span>
          <span>•</span>
          <span className="inline-flex items-center gap-1">
            <Clock className="w-3 h-3" />
            {new Date(doc.updatedAt).toLocaleDateString(undefined, { month: 'short', day: 'numeric' })}
          </span>
        </div>
      </div>
    </div>
  );
};
