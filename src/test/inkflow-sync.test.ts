import { describe, it, expect, beforeEach } from 'vitest';
import { PDFDocument } from 'pdf-lib';
import {
  buildSingleInkPagePdf,
  classifyPageGeometry,
  computeAnnotationPageRemap,
  computeCrc32,
  INKPAGE_MAGIC,
  parseInkPage,
} from '../reader-core/inkflow/inkpage-parser';
import {
  ensureInkflowFolderTree,
  INKFLOW_PDF_RENDER_VERSION,
  INKFLOW_ROOT_FOLDER_ID,
  remapDocAnnotationsForInkflow,
} from '../services/inkflow-sync-service';
import { annotationRepository, folderRepository } from '../storage';

function buildMinimalV4InkPage(): Uint8Array {
  const chunks: number[] = [];
  const pushU8 = (v: number) => chunks.push(v & 0xff);
  const pushI32 = (v: number) => {
    chunks.push((v >>> 24) & 0xff, (v >>> 16) & 0xff, (v >>> 8) & 0xff, v & 0xff);
  };
  const pushF32 = (v: number) => {
    const buf = new ArrayBuffer(4);
    new DataView(buf).setFloat32(0, v, false);
    const bytes = new Uint8Array(buf);
    bytes.forEach((b) => chunks.push(b));
  };
  const pushI64 = (v: number) => {
    const big = BigInt(v);
    for (let s = 56n; s >= 0n; s -= 8n) {
      chunks.push(Number((big >> s) & 0xffn));
    }
  };
  const pushUTF = (s: string) => {
    const b = new TextEncoder().encode(s);
    chunks.push((b.length >>> 8) & 0xff, b.length & 0xff);
    b.forEach((byte) => chunks.push(byte));
  };

  pushI32(INKPAGE_MAGIC);
  pushI32(4); // v4
  pushUTF('pg-1');
  pushUTF('nb-1');
  pushI32(0);
  pushUTF('Binary Search Tree');
  pushI32(2); // GRID
  pushI64(1700000000000);
  pushI64(1700000005000);

  // 1 raw stroke with 2 points
  pushI32(1);
  pushUTF('stroke-1');
  pushU8(0); // PEN
  pushI32(0xff111111 | 0);
  pushF32(4.0);
  pushF32(0.1);
  pushU8(1); // ENCODING_RAW_INPUT_STREAM
  const rawStrokeLen = 4 + 2 * 36;
  pushI32(rawStrokeLen);
  pushI32(2);
  for (let p = 0; p < 2; p++) {
    pushF32(100 + p * 80);
    pushF32(200 + p * 40);
    pushI64(0);
    pushI32(0);
    pushI32(0);
    pushF32(0.65);
    pushF32(0);
    pushF32(0);
  }

  // 0 images, 1 textbox
  pushI32(0);
  pushI32(1);
  pushUTF(JSON.stringify({ id: 'tb-1', type: 'text', text: 'O(log N)', x: 150, y: 120 }));

  const content = new Uint8Array(chunks);
  const crc = computeCrc32(content, 0, content.length);
  const withTrailer = new Uint8Array(content.length + 8);
  withTrailer.set(content, 0);
  new DataView(withTrailer.buffer).setBigInt64(content.length, BigInt(crc), false);
  return withTrailer;
}

describe('Inkflow Integration & Highlight Remapping', () => {
  beforeEach(() => {
    localStorage.clear();
  });

  it('parses v4 .inkpage binary streams with CRC32 validation, strokes, and typed textboxes', async () => {
    const raw = buildMinimalV4InkPage();
    const parsed = await parseInkPage(raw, { verifyChecksum: true });
    expect(parsed.pageId).toBe('pg-1');
    expect(parsed.notebookId).toBe('nb-1');
    expect(parsed.title).toBe('Binary Search Tree');
    expect(parsed.template).toBe('GRID');
    expect(parsed.strokes).toHaveLength(1);
    expect(parsed.strokes[0].points).toHaveLength(2);
    expect(parsed.textBoxes[0].text).toBe('O(log N)');
  });

  it('remaps PageLoft annotation page numbers cleanly when continuation pages are inserted in Inkflow', () => {
    const oldOrder = ['pg-a', 'pg-b', 'pg-c', 'pg-d'];
    const newOrder = ['pg-a', 'pg-new-1', 'pg-b', 'pg-c', 'pg-d'];
    const remap = computeAnnotationPageRemap(oldOrder, newOrder);

    expect(remap.get(1)).toBe(1); // pg-a unchanged
    expect(remap.get(2)).toBe(3); // pg-b shifted 2 -> 3
    expect(remap.get(3)).toBe(4); // pg-c shifted 3 -> 4
    expect(remap.get(4)).toBe(5); // pg-d shifted 4 -> 5
  });

  it('creates dedicated Inkflow root folder + nested subfolders and remaps stored annotations without losing them', async () => {
    const folderMap = await ensureInkflowFolderTree([
      {
        folderId: 'dsa-root',
        parentFolderId: null,
        name: 'DSA Patterns',
        colorHex: '#10B981',
        isPinned: true,
        createdAt: 1000,
        modifiedAt: 2000,
        iconKey: 'tree',
      },
    ]);

    const root = await folderRepository.getFolder(INKFLOW_ROOT_FOLDER_ID);
    const child = await folderRepository.getFolder(folderMap.get('dsa-root')!);
    expect(root?.name).toBe('Inkflow');
    expect(child?.parentFolderId).toBe(INKFLOW_ROOT_FOLDER_ID);

    const ann = await annotationRepository.saveAnnotation({
      id: 'ann-remap-test',
      docId: 'inkflow_nb-1',
      kind: 'highlight',
      color: '#fef08a',
      anchor: {
        type: 'pdf',
        page: 2,
        textQuote: 'Key DP transition',
        normalizedRects: [{ x: 0.1, y: 0.2, width: 0.5, height: 0.04 }],
      },
    });

    const moved = await remapDocAnnotationsForInkflow(
      'inkflow_nb-1',
      ['pg-1', 'pg-2'],
      ['pg-1', 'pg-inserted', 'pg-2']
    );
    expect(moved).toBe(1);

    const updated = await annotationRepository.getAnnotation(ann.id);
    expect(updated?.anchor.type).toBe('pdf');
    if (updated?.anchor.type === 'pdf') {
      expect(updated.anchor.page).toBe(3);
    }
  });

  it('builds pure-vector single-page PDFs from .inkpage strokes without PNG rasterization and bumps renderVersion', async () => {
    const raw = buildMinimalV4InkPage();
    const parsed = await parseInkPage(raw, { verifyChecksum: true });
    // Add a multi-point curved stroke + highlighter to test quadratic spline + translucent path emission
    parsed.strokes.push({
      strokeId: 'curve-1',
      family: 'PEN',
      colorArgb: 0xff111318 | 0,
      size: 5.5,
      epsilon: 0.08,
      points: [
        { x: 120, y: 400, pressure: 0.7 },
        { x: 240, y: 450, pressure: 0.8 },
        { x: 380, y: 410, pressure: 0.75 },
        { x: 510, y: 470, pressure: 0.7 },
      ],
    });
    parsed.strokes.push({
      strokeId: 'hl-1',
      family: 'HIGHLIGHTER',
      colorArgb: 0x55ffd600 | 0,
      size: 18,
      epsilon: 0.08,
      points: [
        { x: 140, y: 500, pressure: 0.5 },
        { x: 460, y: 502, pressure: 0.5 },
      ],
    });

    const pdfBytes = await buildSingleInkPagePdf(
      parsed,
      { pageTitle: 'Segment Tree Notes', pageNumberText: '1 / 1', notebookLayoutMode: 'NOTEBOOK_A4' },
      new Map()
    );
    const pdfText = new TextDecoder('latin1').decode(pdfBytes);

    expect(pdfText.startsWith('%PDF-')).toBe(true);
    // Pure vector content stream uses stroke operators without raster XObject Image for strokes/grid
    expect(pdfText).not.toContain('/Subtype /Image');
    const loaded = await PDFDocument.load(pdfBytes);
    expect(loaded.getPageCount()).toBe(1);
    expect(INKFLOW_PDF_RENDER_VERSION).toBeGreaterThanOrEqual(2);
  });

  it('expands infinite page geometry bounds to include distant strokes without clipping', async () => {
    const raw = buildMinimalV4InkPage();
    const parsed = await parseInkPage(raw, { verifyChecksum: true });
    parsed.strokes.push({
      strokeId: 'far-stroke',
      family: 'PEN',
      colorArgb: 0xff000000 | 0,
      size: 4,
      epsilon: 0.1,
      points: [{ x: 3200, y: 4100, pressure: 0.7 }],
    });
    const geo = classifyPageGeometry(parsed, 'BOOK_INFINITE');
    expect(geo.isInfinite).toBe(true);
    expect(geo.width).toBeGreaterThan(3000);
    expect(geo.height).toBeGreaterThan(4000);
  });
});
