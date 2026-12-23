import { describe, it, expect, beforeEach } from 'vitest';
import { PDFDocument } from 'pdf-lib';
import JSZip from 'jszip';
import {
  LOGO_VARIANTS,
  getDailyLogoForEpochDay,
  resolveActiveLogoVariant,
} from '../services/daily-logo-service';
import {
  convertFileBytesToPdf,
  DrmProtectedBookException,
  parseDocxXmlToBlocks,
  stripRtfToText,
  toPdfWinAnsiSafe,
} from '../reader-core/converter/document-converter';
import { exportAnnotatedPdf } from '../reader-core/export/pdf-export-service';
import { mergeSyncManifests, SyncManifest } from '../services/google-drive-sync';
import { detectRuntimePlatform, isTauriRuntime } from '../services/platform-bridge';
import { ReadMasterDB } from '../storage/db';
import { DexieFolderRepository } from '../storage/FolderRepository';
import { DexieSettingsRepository } from '../storage/SettingsRepository';
import { AnnotationRecord } from '../types';

describe('PageLoft Multi-Platform Features', () => {
  describe('Daily Dynamic Logo Rotation', () => {
    it('cycles deterministically through 4 PageLoft brand logos by calendar epoch day', () => {
      const seen = new Set<string>();
      for (let d = 0; d < 4; d++) {
        seen.add(getDailyLogoForEpochDay(19000 + d).id);
      }
      expect(seen).toEqual(new Set(['coral', 'green', 'blue', 'magenta']));
      expect(getDailyLogoForEpochDay(19000).id).toBe(getDailyLogoForEpochDay(19004).id);
      expect(LOGO_VARIANTS).toHaveLength(4);
    });

    it('respects manual logo lock when autoRotate is disabled', () => {
      const locked = resolveActiveLogoVariant(false, 'magenta', new Date('2026-12-23T12:00:00Z'));
      expect(locked.id).toBe('magenta');
    });
  });

  describe('Universal File-to-PDF Converter Engine', () => {
    it('sanitizes emojis, arrows, and Devanagari safely for WinAnsi StandardFonts', () => {
      const cleaned = toPdfWinAnsiSafe('Chapter 1 → Concurrency — “Fast” 🧠 हिंदी');
      expect(cleaned).toContain('Chapter 1 -> Concurrency -- "Fast"');
      expect(() => toPdfWinAnsiSafe(cleaned)).not.toThrow();
    });

    it('converts Markdown with code blocks and headings into a readable paginated PDF', async () => {
      const md = `# Distributed Systems\n\nLocks coordinate access → threads wait.\n\n\`\`\`ts\nconst lock = true;\n\`\`\`\n\n- Quorum\n- Consensus`;
      const result = await convertFileBytesToPdf(
        new TextEncoder().encode(md),
        'distributed-notes.md',
        'text/markdown'
      );
      expect(result.sourceFormat).toBe('MD');
      expect(result.pageCount).toBeGreaterThanOrEqual(1);
      const loaded = await PDFDocument.load(result.pdfBytes);
      expect(loaded.getPageCount()).toBe(result.pageCount);
    });

    it('parses DOCX XML paragraphs and converts a DOCX zip package to PDF', async () => {
      const docXml = `<w:document><w:body>
        <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Architecture Notes</w:t></w:r></w:p>
        <w:p><w:r><w:t>Clean separation of Web and Tauri adapters.</w:t></w:r></w:p>
      </w:body></w:document>`;
      const parsedBlocks = parseDocxXmlToBlocks(docXml);
      expect(parsedBlocks.some((b) => b.kind === 'h1' && b.text === 'Architecture Notes')).toBe(true);

      const zip = new JSZip();
      zip.file('word/document.xml', docXml);
      const docxBytes = await zip.generateAsync({ type: 'uint8array' });
      const converted = await convertFileBytesToPdf(docxBytes, 'architecture.docx');
      expect(converted.sourceFormat).toBe('DOCX');
      expect(converted.pageCount).toBe(1);
    });

    it('strips RTF control groups into clean text and blocks DRM-protected Apple Books', async () => {
      const plain = stripRtfToText('{\\rtf1{\\fonttbl\\f0 Arial;}Hello\\par PageLoft!}');
      expect(plain).toContain('Hello');
      expect(plain).toContain('PageLoft!');

      const drmZip = new JSZip();
      drmZip.file('META-INF/encryption.xml', '<encryption/>');
      const ibooksBytes = await drmZip.generateAsync({ type: 'uint8array' });
      await expect(convertFileBytesToPdf(ibooksBytes, 'locked-book.ibooks')).rejects.toThrow(
        DrmProtectedBookException
      );
    });
  });

  describe('Annotated PDF Export (Highlights & Vector Ink)', () => {
    it('exports annotated PDF with highlights and vector ink across current, annotated, and all scopes', async () => {
      const base = await PDFDocument.create();
      base.addPage([600, 800]);
      base.addPage([600, 800]);
      base.addPage([600, 800]);
      const baseBytes = await base.save();

      const annotations: AnnotationRecord[] = [
        {
          id: 'hl-1',
          docId: 'doc-1',
          kind: 'highlight',
          color: '#fef08a',
          anchor: {
            type: 'pdf',
            page: 2,
            textQuote: 'Key insight',
            normalizedRects: [{ x: 0.1, y: 0.2, width: 0.4, height: 0.04 }],
          },
          createdAt: '2026-12-23T00:00:00Z',
          updatedAt: '2026-12-23T00:00:00Z',
        },
        {
          id: 'ink-1',
          docId: 'doc-1',
          kind: 'ink',
          color: '#ef4444',
          anchor: { type: 'pdf', page: 2, textQuote: 'Ink', normalizedRects: [] },
          strokes: [
            {
              id: 's1',
              color: '#ef4444',
              size: 4,
              points: [
                { x: 0.2, y: 0.3, pressure: 0.5 },
                { x: 0.5, y: 0.35, pressure: 0.6 },
              ],
            },
          ],
          createdAt: '2026-12-23T00:00:00Z',
          updatedAt: '2026-12-23T00:00:00Z',
        },
      ];

      const onlyAnnotated = await exportAnnotatedPdf(baseBytes, annotations, {
        scope: 'annotated',
      });
      expect(onlyAnnotated.exportedPageCount).toBe(1);
      expect(onlyAnnotated.annotatedPageCount).toBe(1);

      const fullBook = await exportAnnotatedPdf(baseBytes, annotations, { scope: 'all' });
      expect(fullBook.exportedPageCount).toBe(3);
      const reloaded = await PDFDocument.load(fullBook.bytes);
      expect(reloaded.getPageCount()).toBe(3);
    });
  });

  describe('Google Drive Manifest Sync Merger & Folder/Settings Storage v2', () => {
    let db: ReadMasterDB;

    beforeEach(() => {
      db = new ReadMasterDB();
    });

    it('merges folders, latest progress, vocabulary, and deletion tombstones accurately', () => {
      const local: SyncManifest = {
        version: 1,
        updatedAt: 1000,
        folders: [
          { id: 'f1', name: 'Local Old', iconKey: 'book', colorHex: '#4F46E5', createdAt: 100, updatedAt: 100 },
          { id: 'f-del', name: 'Deleted Remote', iconKey: 'book', colorHex: '#4F46E5', createdAt: 100, updatedAt: 200 },
        ],
        documents: [
          {
            id: 'd1',
            title: 'OSTEP',
            pageCount: 500,
            lastPage: 42,
            lastReadTime: 500,
            fileSize: 1024,
            contentHash: 'abc',
            sourceFormat: 'PDF',
            updatedAt: 500,
            inkUpdatedAt: 100,
            pdfRemoteName: 'pdf_d1.pdf',
            inkRemoteName: 'ink_d1.ink',
          },
        ],
        vocabulary: [],
        deletedFolders: [],
        deletedDocuments: [],
        deletedVocab: [],
      };

      const remote: SyncManifest = {
        version: 1,
        updatedAt: 2000,
        folders: [
          { id: 'f1', name: 'Systems Updated', iconKey: 'building', colorHex: '#10B981', createdAt: 100, updatedAt: 900 },
        ],
        documents: [
          {
            id: 'd1',
            title: 'OSTEP',
            pageCount: 500,
            lastPage: 88,
            lastReadTime: 1800,
            fileSize: 1024,
            contentHash: 'abc',
            sourceFormat: 'PDF',
            updatedAt: 1800,
            inkUpdatedAt: 100,
            pdfRemoteName: 'pdf_d1.pdf',
            inkRemoteName: 'ink_d1.ink',
          },
        ],
        vocabulary: [],
        deletedFolders: [{ key: 'f-del', deletedAt: 1500 }],
        deletedDocuments: [],
        deletedVocab: [],
      };

      const { merged } = mergeSyncManifests(local, remote, 2500);
      expect(merged.folders.map((f) => f.id)).toEqual(['f1']);
      expect(merged.folders[0].name).toBe('Systems Updated');
      expect(merged.documents[0].lastPage).toBe(88);
    });

    it('persists folders and clamps recentBooksLimit strictly between 1 and 50', async () => {
      const folderRepo = new DexieFolderRepository(db);
      const settingsRepo = new DexieSettingsRepository(db);

      const folder = await folderRepo.saveFolder({
        id: 'folder-1',
        name: 'Spring Boot',
        iconKey: 'coffee',
        colorHex: '#10B981',
      });
      expect((await folderRepo.listFolders()).map((f) => f.id)).toContain(folder.id);

      const clampedHigh = await settingsRepo.updateSettings({ recentBooksLimit: 120 });
      expect(clampedHigh.recentBooksLimit).toBe(50);

      const clampedLow = await settingsRepo.updateSettings({ recentBooksLimit: 0 });
      expect(clampedLow.recentBooksLimit).toBe(1);
    });
  });

  describe('Tauri & Web Platform Bridge Detection', () => {
    it('detects Web by default and Tauri when __TAURI_INTERNALS__ is injected', () => {
      expect(detectRuntimePlatform()).toBe('web');
      expect(isTauriRuntime()).toBe(false);

      (window as unknown as Record<string, unknown>).__TAURI_INTERNALS__ = {};
      try {
        expect(detectRuntimePlatform()).toBe('tauri');
        expect(isTauriRuntime()).toBe(true);
      } finally {
        delete (window as unknown as Record<string, unknown>).__TAURI_INTERNALS__;
      }
    });
  });
});
