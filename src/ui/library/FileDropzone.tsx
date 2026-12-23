import React, { useRef, useState } from 'react';
import { Upload, FileText, Loader2, AlertCircle, Sparkles } from 'lucide-react';
import { useLibraryStore } from '../../stores/library-store';
import { useReaderStore } from '../../stores/reader-store';

export const FileDropzone: React.FC = () => {
  const [isDragOver, setIsDragOver] = useState(false);
  const [convertMarkdownToPdf, setConvertMarkdownToPdf] = useState(true);
  const [localError, setLocalError] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);
  const { importFile, isImporting } = useLibraryStore();
  const { openDocument } = useReaderStore();

  const handleFiles = async (files: FileList | null) => {
    if (!files || files.length === 0) return;
    setLocalError(null);
    const file = files[0];
    try {
      const doc = await importFile(file, { convertMarkdownToPdf });
      await openDocument(doc.id);
    } catch (err: unknown) {
      setLocalError(err instanceof Error ? err.message : 'File import failed.');
    }
  };

  const handleDrop = (e: React.DragEvent) => {
    e.preventDefault();
    setIsDragOver(false);
    handleFiles(e.dataTransfer.files);
  };

  return (
    <div className="space-y-2">
      <div
        onDragOver={(e) => {
          e.preventDefault();
          setIsDragOver(true);
        }}
        onDragLeave={() => setIsDragOver(false)}
        onDrop={handleDrop}
        onClick={() => fileInputRef.current?.click()}
        className={`relative border-2 border-dashed rounded-2xl p-5 sm:p-7 text-center cursor-pointer transition-all duration-200 ${
          isDragOver
            ? 'border-amber-500 bg-amber-50/50 dark:bg-amber-950/20 scale-[1.01]'
            : 'border-gray-200 dark:border-zinc-800 hover:border-amber-400/80 dark:hover:border-zinc-700 bg-white/70 dark:bg-zinc-900/50 hover:bg-white dark:hover:bg-zinc-900'
        }`}
      >
        <input
          ref={fileInputRef}
          type="file"
          accept=".pdf,.docx,.doc,.rtf,.md,.markdown,.epub,.ibooks,.html,.htm,.txt,.csv,.json,.py,.js,.ts,.tsx,.java,.kt,.png,.jpg,.jpeg,.webp"
          className="hidden"
          onChange={(e) => handleFiles(e.target.files)}
        />

        <div className="flex flex-col items-center justify-center max-w-lg mx-auto">
          <div
            className={`w-11 h-11 rounded-xl flex items-center justify-center mb-2.5 transition-colors ${
              isDragOver
                ? 'bg-amber-500 text-white shadow-md shadow-amber-500/20'
                : 'bg-amber-100 dark:bg-zinc-800 text-amber-600 dark:text-amber-400'
            }`}
          >
            {isImporting ? <Loader2 className="w-5 h-5 animate-spin" /> : <Upload className="w-5 h-5" />}
          </div>

          <h3 className="font-semibold text-gray-900 dark:text-zinc-100 text-sm mb-1">
            {isImporting
              ? 'Converting & importing file to PDF...'
              : 'Drop any PDF, DOCX, Markdown, or DRM-free Apple Book (.ibooks / .epub)'}
          </h3>
          <p className="text-xs text-gray-500 dark:text-zinc-400 mb-3">
            Built-in client converter turns documents into unified ink-ready PDFs automatically
          </p>

          <div className="flex flex-wrap items-center justify-center gap-1.5">
            <span className="inline-flex items-center gap-1 text-[11px] font-medium px-2 py-0.5 rounded-full bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-400">
              <FileText className="w-3 h-3 text-red-500" /> PDF
            </span>
            <span className="inline-flex items-center gap-1 text-[11px] font-medium px-2 py-0.5 rounded-full bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-400">
              <FileText className="w-3 h-3 text-indigo-500" /> DOCX / DOC / RTF
            </span>
            <span className="inline-flex items-center gap-1 text-[11px] font-medium px-2 py-0.5 rounded-full bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-400">
              <FileText className="w-3 h-3 text-emerald-500" /> EPUB / .ibooks
            </span>
            <span className="inline-flex items-center gap-1 text-[11px] font-medium px-2 py-0.5 rounded-full bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-400">
              <FileText className="w-3 h-3 text-blue-500" /> MD / HTML / TXT / Img
            </span>
            <span className="text-xs text-amber-600 dark:text-amber-400 font-semibold ml-1">
              Browse →
            </span>
          </div>

          <div
            onClick={(e) => {
              e.stopPropagation();
              setConvertMarkdownToPdf((v) => !v);
            }}
            className="mt-3 inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full border border-gray-200 dark:border-zinc-700 bg-gray-50 dark:bg-zinc-800/70 text-[11px] text-gray-600 dark:text-zinc-300 hover:border-amber-400 transition-colors"
          >
            <Sparkles className="w-3 h-3 text-amber-500" />
            <span>Convert local Markdown (.md) to Ink-Ready PDF:</span>
            <strong className={convertMarkdownToPdf ? 'text-emerald-600 dark:text-emerald-400' : 'text-gray-500'}>
              {convertMarkdownToPdf ? 'ON' : 'Raw MD'}
            </strong>
          </div>
        </div>
      </div>

      {localError && (
        <div className="p-3 rounded-xl bg-red-50 dark:bg-red-950/30 border border-red-200 dark:border-red-900/60 text-xs text-red-700 dark:text-red-300 flex items-start gap-2">
          <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
          <span>{localError}</span>
        </div>
      )}
    </div>
  );
};
