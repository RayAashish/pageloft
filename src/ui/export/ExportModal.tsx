import React, { useState, useEffect } from 'react';
import {
  X,
  Download,
  Copy,
  Check,
  FileText,
  Database,
  Sparkles,
  Share2,
  FileCheck2,
  Loader2,
} from 'lucide-react';
import { useReaderStore } from '../../stores/reader-store';
import { useAnnotationStore } from '../../stores/annotation-store';
import { useVocabStore } from '../../stores/vocab-store';
import { exportService } from '../../reader-core/export/export-service';
import { exportAnnotatedPdf, PdfExportScope } from '../../reader-core/export/pdf-export-service';
import { saveBinaryFile, shareOrDownloadFile } from '../../services/platform-bridge';

interface Props {
  isOpen: boolean;
  onClose: () => void;
}

export const ExportModal: React.FC<Props> = ({ isOpen, onClose }) => {
  const { activeDocument, documentContent, currentPage } = useReaderStore();
  const { annotations } = useAnnotationStore();
  const { vocabEntries } = useVocabStore();

  const isPdfDoc = activeDocument?.type === 'pdf';
  const [activeTab, setActiveTab] = useState<'pdf' | 'md' | 'anki' | 'json'>(
    isPdfDoc ? 'pdf' : 'md'
  );
  const [pdfScope, setPdfScope] = useState<PdfExportScope>('all');
  const [isGeneratingPdf, setIsGeneratingPdf] = useState(false);
  const [pdfStatus, setPdfStatus] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    if (isOpen && activeDocument) {
      setActiveTab(activeDocument.type === 'pdf' ? 'pdf' : 'md');
      setPdfStatus(null);
    }
  }, [isOpen, activeDocument]);

  if (!isOpen || !activeDocument) return null;

  const docVocab = vocabEntries.filter(
    (v) => !v.docId || v.docId === activeDocument.id
  );

  const markdownContent = exportService.generateMarkdownExport(
    activeDocument,
    annotations,
    docVocab
  );

  const cleanFileSlug =
    activeDocument.title.replace(/[^\w\s-]/g, '').trim() || 'pageloft-document';

  const handleAnnotatedPdfAction = async (mode: 'download' | 'share') => {
    if (!isPdfDoc || !(documentContent instanceof ArrayBuffer)) return;
    setIsGeneratingPdf(true);
    setPdfStatus(null);
    try {
      const { bytes, exportedPageCount, annotatedPageCount } = await exportAnnotatedPdf(
        documentContent,
        annotations,
        { scope: pdfScope, currentPage }
      );
      const suffix =
        pdfScope === 'current'
          ? `-page-${currentPage}`
          : pdfScope === 'annotated'
          ? '-annotated-pages'
          : '-annotated';
      const filename = `${cleanFileSlug}${suffix}.pdf`;

      if (mode === 'share') {
        const result = await shareOrDownloadFile(
          bytes,
          filename,
          activeDocument.title,
          'application/pdf'
        );
        setPdfStatus(
          result === 'shared'
            ? `Shared ${exportedPageCount} page(s) (${annotatedPageCount} with annotations).`
            : `Browser Share unavailable here — downloaded ${filename} (${exportedPageCount} page(s)).`
        );
      } else {
        await saveBinaryFile(bytes, filename, 'application/pdf');
        setPdfStatus(
          `Saved ${filename} (${exportedPageCount} page(s), ${annotatedPageCount} with annotations).`
        );
      }
    } catch (err: unknown) {
      if (err && typeof err === 'object' && 'name' in err && (err as { name: string }).name === 'AbortError') {
        setPdfStatus('Share cancelled.');
      } else {
        setPdfStatus(err instanceof Error ? err.message : 'Failed to export annotated PDF.');
      }
    } finally {
      setIsGeneratingPdf(false);
    }
  };

  const handleCopyMarkdown = async () => {
    await navigator.clipboard.writeText(markdownContent);
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  };

  const handleDownloadMarkdown = () => {
    exportService.downloadFile(markdownContent, `${cleanFileSlug}-notes.md`, 'text/markdown;charset=utf-8');
  };

  const handleDownloadAnkiCsv = () => {
    const csvContent = exportService.generateAnkiCsv(docVocab, activeDocument.title);
    exportService.downloadFile(csvContent, `${cleanFileSlug}-anki.csv`, 'text/csv;charset=utf-8');
  };

  const handleDownloadJson = () => {
    const jsonContent = exportService.generateJsonExport(
      activeDocument,
      annotations,
      docVocab
    );
    exportService.downloadFile(jsonContent, `${cleanFileSlug}-backup.json`, 'application/json;charset=utf-8');
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 backdrop-blur-sm p-3 sm:p-4">
      <div className="bg-white dark:bg-zinc-900 border border-gray-200 dark:border-zinc-800 rounded-2xl shadow-2xl max-w-xl w-full flex flex-col overflow-hidden animate-in fade-in zoom-in-95 duration-150">
        {/* Header */}
        <div className="flex items-center justify-between px-5 sm:px-6 py-4 border-b border-gray-100 dark:border-zinc-800">
          <div className="flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-lg bg-amber-500 text-white flex items-center justify-center shadow-xs">
              <Download className="w-4 h-4" />
            </div>
            <div>
              <h3 className="font-semibold text-gray-900 dark:text-zinc-100 text-sm">
                Download, Share & Export Notes
              </h3>
              <p className="text-xs text-gray-500 dark:text-zinc-400">
                {annotations.length} annotation(s) • {docVocab.length} vocabulary term(s)
              </p>
            </div>
          </div>

          <button
            onClick={onClose}
            className="p-1 rounded-lg text-gray-400 hover:text-gray-600 dark:hover:text-zinc-200 hover:bg-gray-100 dark:hover:bg-zinc-800"
          >
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Format Selector Tabs */}
        <div className="flex items-center gap-3 px-5 sm:px-6 pt-3 border-b border-gray-100 dark:border-zinc-800 bg-gray-50/50 dark:bg-zinc-950/40 overflow-x-auto">
          {isPdfDoc && (
            <button
              onClick={() => setActiveTab('pdf')}
              className={`flex items-center gap-1.5 pb-2.5 px-1 border-b-2 font-medium text-xs whitespace-nowrap transition-colors ${
                activeTab === 'pdf'
                  ? 'border-amber-500 text-amber-600 dark:text-amber-400 font-semibold'
                  : 'border-transparent text-gray-500 dark:text-zinc-400 hover:text-gray-700'
              }`}
            >
              <FileCheck2 className="w-3.5 h-3.5" />
              <span>Annotated PDF</span>
            </button>
          )}

          <button
            onClick={() => setActiveTab('md')}
            className={`flex items-center gap-1.5 pb-2.5 px-1 border-b-2 font-medium text-xs whitespace-nowrap transition-colors ${
              activeTab === 'md'
                ? 'border-amber-500 text-amber-600 dark:text-amber-400 font-semibold'
                : 'border-transparent text-gray-500 dark:text-zinc-400 hover:text-gray-700'
            }`}
          >
            <FileText className="w-3.5 h-3.5" />
            <span>Markdown</span>
          </button>

          <button
            onClick={() => setActiveTab('anki')}
            className={`flex items-center gap-1.5 pb-2.5 px-1 border-b-2 font-medium text-xs whitespace-nowrap transition-colors ${
              activeTab === 'anki'
                ? 'border-amber-500 text-amber-600 dark:text-amber-400 font-semibold'
                : 'border-transparent text-gray-500 dark:text-zinc-400 hover:text-gray-700'
            }`}
          >
            <Sparkles className="w-3.5 h-3.5" />
            <span>Anki CSV</span>
          </button>

          <button
            onClick={() => setActiveTab('json')}
            className={`flex items-center gap-1.5 pb-2.5 px-1 border-b-2 font-medium text-xs whitespace-nowrap transition-colors ${
              activeTab === 'json'
                ? 'border-amber-500 text-amber-600 dark:text-amber-400 font-semibold'
                : 'border-transparent text-gray-500 dark:text-zinc-400 hover:text-gray-700'
            }`}
          >
            <Database className="w-3.5 h-3.5" />
            <span>JSON Backup</span>
          </button>
        </div>

        {/* Tab Body */}
        <div className="p-5 sm:p-6">
          {activeTab === 'pdf' && isPdfDoc && (
            <div className="space-y-4">
              <p className="text-xs text-gray-600 dark:text-zinc-400 leading-relaxed">
                Bake your stylus ink strokes, highlighter marks, underlines, and notes directly into a clean
                portable PDF ready to download or share with anyone.
              </p>

              <div className="space-y-2">
                <span className="text-[11px] font-semibold uppercase tracking-wider text-gray-500 dark:text-zinc-400">
                  Export Scope
                </span>
                <div className="grid grid-cols-1 sm:grid-cols-3 gap-2">
                  {(
                    [
                      { id: 'current', label: `Current Page (${currentPage})` },
                      { id: 'annotated', label: 'Annotated Pages Only' },
                      { id: 'all', label: 'Entire Book' },
                    ] as const
                  ).map((opt) => (
                    <button
                      key={opt.id}
                      onClick={() => setPdfScope(opt.id)}
                      className={`p-2.5 rounded-xl border text-xs font-semibold transition-all ${
                        pdfScope === opt.id
                          ? 'border-amber-500 bg-amber-50 dark:bg-amber-950/40 text-amber-700 dark:text-amber-300 ring-1 ring-amber-500/40'
                          : 'border-gray-200 dark:border-zinc-800 text-gray-600 dark:text-zinc-300 hover:bg-gray-50 dark:hover:bg-zinc-800'
                      }`}
                    >
                      {opt.label}
                    </button>
                  ))}
                </div>
              </div>

              {pdfStatus && (
                <div className="p-2.5 rounded-xl bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-900/50 text-xs text-emerald-700 dark:text-emerald-300">
                  {pdfStatus}
                </div>
              )}

              <div className="flex flex-wrap items-center justify-end gap-2 pt-2">
                <button
                  onClick={() => void handleAnnotatedPdfAction('share')}
                  disabled={isGeneratingPdf}
                  className="flex items-center gap-1.5 px-3.5 py-2 text-xs font-semibold rounded-xl border border-gray-200 dark:border-zinc-700 hover:bg-gray-100 dark:hover:bg-zinc-800 text-gray-700 dark:text-zinc-200 transition-colors disabled:opacity-50"
                >
                  <Share2 className="w-3.5 h-3.5" />
                  <span>Share PDF</span>
                </button>
                <button
                  onClick={() => void handleAnnotatedPdfAction('download')}
                  disabled={isGeneratingPdf}
                  className="flex items-center gap-1.5 px-4 py-2 text-xs font-semibold rounded-xl bg-amber-500 hover:bg-amber-600 text-white shadow-xs transition-colors disabled:opacity-50"
                >
                  {isGeneratingPdf ? (
                    <Loader2 className="w-3.5 h-3.5 animate-spin" />
                  ) : (
                    <Download className="w-3.5 h-3.5" />
                  )}
                  <span>{isGeneratingPdf ? 'Generating PDF...' : 'Download Annotated PDF'}</span>
                </button>
              </div>
            </div>
          )}

          {activeTab === 'md' && (
            <div className="space-y-4">
              <p className="text-xs text-gray-600 dark:text-zinc-400 leading-relaxed">
                Exports all highlights, comments, and vocabulary terms formatted with YAML frontmatter,
                ready to drop into Obsidian, Notion, Logseq, or GitHub.
              </p>

              <div className="p-3 bg-gray-50 dark:bg-zinc-800 rounded-xl border border-gray-200 dark:border-zinc-700 max-h-48 overflow-y-auto font-mono text-[11px] text-gray-700 dark:text-zinc-300 leading-relaxed">
                <pre>{markdownContent.slice(0, 500)}...</pre>
              </div>

              <div className="flex items-center justify-end gap-2 pt-2">
                <button
                  onClick={handleCopyMarkdown}
                  className="flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-xl border border-gray-200 dark:border-zinc-700 hover:bg-gray-100 dark:hover:bg-zinc-800 text-gray-700 dark:text-zinc-200 transition-colors"
                >
                  {copied ? <Check className="w-3.5 h-3.5 text-emerald-500" /> : <Copy className="w-3.5 h-3.5" />}
                  <span>{copied ? 'Copied!' : 'Copy Markdown'}</span>
                </button>
                <button
                  onClick={handleDownloadMarkdown}
                  className="flex items-center gap-1.5 px-4 py-1.5 text-xs font-semibold rounded-xl bg-amber-500 hover:bg-amber-600 text-white shadow-xs transition-colors"
                >
                  <Download className="w-3.5 h-3.5" />
                  <span>Download .md</span>
                </button>
              </div>
            </div>
          )}

          {activeTab === 'anki' && (
            <div className="space-y-4">
              <p className="text-xs text-gray-600 dark:text-zinc-400 leading-relaxed">
                Generates a flashcard deck CSV with UTF-8 BOM encoding for seamless Anki import,
                featuring word fronts and bilingual Hindi & Nepali senses on the back.
              </p>

              <div className="p-3 bg-amber-50/60 dark:bg-amber-950/30 rounded-xl border border-amber-200 dark:border-amber-900/60 text-xs text-amber-800 dark:text-amber-300">
                Ready to export <strong>{docVocab.length}</strong> vocabulary flashcards from this document.
              </div>

              <div className="flex items-center justify-end gap-2 pt-2">
                <button
                  onClick={handleDownloadAnkiCsv}
                  disabled={docVocab.length === 0}
                  className="flex items-center gap-1.5 px-4 py-1.5 text-xs font-semibold rounded-xl bg-amber-500 hover:bg-amber-600 text-white shadow-xs transition-colors disabled:opacity-50"
                >
                  <Download className="w-3.5 h-3.5" />
                  <span>Download Anki Deck (.csv)</span>
                </button>
              </div>
            </div>
          )}

          {activeTab === 'json' && (
            <div className="space-y-4">
              <p className="text-xs text-gray-600 dark:text-zinc-400 leading-relaxed">
                Full portable backup containing document data, text anchors, vector ink drawings,
                and vocabulary for synchronization and archiving.
              </p>

              <div className="flex items-center justify-end gap-2 pt-2">
                <button
                  onClick={handleDownloadJson}
                  className="flex items-center gap-1.5 px-4 py-1.5 text-xs font-semibold rounded-xl bg-amber-500 hover:bg-amber-600 text-white shadow-xs transition-colors"
                >
                  <Download className="w-3.5 h-3.5" />
                  <span>Download Backup (.json)</span>
                </button>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
