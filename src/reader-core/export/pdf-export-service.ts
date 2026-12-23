import { PDFDocument, LineCapStyle, rgb } from 'pdf-lib';
import { AnnotationRecord } from '../../types';

export type PdfExportScope = 'current' | 'annotated' | 'all';

export interface PdfExportOptions {
  scope: PdfExportScope;
  currentPage?: number;
}

export interface PdfExportResult {
  bytes: Uint8Array;
  exportedPageCount: number;
  annotatedPageCount: number;
}

function hexToRgbTuple(hex: string): { r: number; g: number; b: number } {
  const clean = hex.replace('#', '').trim();
  const normalized =
    clean.length === 3
      ? clean
          .split('')
          .map((c) => c + c)
          .join('')
      : clean.slice(0, 6).padEnd(6, '0');

  const n = parseInt(normalized, 16);
  if (Number.isNaN(n)) {
    return { r: 0.96, g: 0.62, b: 0.04 };
  }
  return {
    r: ((n >> 16) & 255) / 255,
    g: ((n >> 8) & 255) / 255,
    b: (n & 255) / 255,
  };
}

/**
 * Bakes PageLoft text highlights, underlines, strikethroughs, comments, and freehand vector ink
 * directly onto PDF pages using pdf-lib, completely client-side (works on Web PWA & Tauri Desktop).
 */
export async function exportAnnotatedPdf(
  sourcePdf: ArrayBuffer | Uint8Array,
  annotations: AnnotationRecord[],
  options: PdfExportOptions = { scope: 'all', currentPage: 1 }
): Promise<PdfExportResult> {
  const srcBytes = sourcePdf instanceof Uint8Array ? sourcePdf : new Uint8Array(sourcePdf);
  const srcDoc = await PDFDocument.load(srcBytes, { ignoreEncryption: true });
  const totalPages = srcDoc.getPageCount();

  // Group active PDF annotations by 1-based page number
  const byPage = new Map<number, AnnotationRecord[]>();
  for (const ann of annotations) {
    if (ann.deletedAt || ann.anchor?.type !== 'pdf') continue;
    const p = ann.anchor.page;
    if (p < 1 || p > totalPages) continue;
    const list = byPage.get(p) ?? [];
    list.push(ann);
    byPage.set(p, list);
  }

  let targetPageNumbers: number[];
  if (options.scope === 'current') {
    const p = Math.max(1, Math.min(options.currentPage ?? 1, totalPages));
    targetPageNumbers = [p];
  } else if (options.scope === 'annotated') {
    targetPageNumbers = Array.from(byPage.keys()).sort((a, b) => a - b);
    if (targetPageNumbers.length === 0) {
      targetPageNumbers = [Math.max(1, Math.min(options.currentPage ?? 1, totalPages))];
    }
  } else {
    targetPageNumbers = Array.from({ length: totalPages }, (_, i) => i + 1);
  }

  const outDoc = await PDFDocument.create();
  const copiedPages = await outDoc.copyPages(
    srcDoc,
    targetPageNumbers.map((p) => p - 1)
  );

  let annotatedCount = 0;

  copiedPages.forEach((page, idx) => {
    outDoc.addPage(page);
    const pageNum = targetPageNumbers[idx];
    const pageAnnotations = byPage.get(pageNum);
    if (!pageAnnotations || pageAnnotations.length === 0) return;

    annotatedCount++;
    const box = page.getCropBox() || page.getMediaBox();
    const ox = box.x || 0;
    const oy = box.y || 0;
    const pw = box.width || page.getWidth();
    const ph = box.height || page.getHeight();

    for (const ann of pageAnnotations) {
      if (ann.anchor.type !== 'pdf') continue;
      const { r, g, b } = hexToRgbTuple(ann.color || '#fef08a');
      const color = rgb(r, g, b);

      if (ann.kind === 'ink' && ann.strokes?.length) {
        for (const stroke of ann.strokes) {
          if (!stroke.points || stroke.points.length === 0) continue;
          const sc = hexToRgbTuple(stroke.color || '#ef4444');
          const strokeRgb = rgb(sc.r, sc.g, sc.b);
          const thickness = Math.max(
            0.75,
            ((stroke.size || 3) * (stroke.isHighlighter ? 2.5 : 0.85) * pw) / 612
          );
          const opacity = stroke.isHighlighter ? 0.36 : 0.94;

          if (stroke.points.length === 1) {
            const pt = stroke.points[0];
            page.drawCircle({
              x: ox + pt.x * pw,
              y: oy + (1 - pt.y) * ph,
              size: thickness / 2,
              color: strokeRgb,
              opacity,
            });
            continue;
          }

          for (let i = 1; i < stroke.points.length; i++) {
            const p0 = stroke.points[i - 1];
            const p1 = stroke.points[i];
            page.drawLine({
              start: { x: ox + p0.x * pw, y: oy + (1 - p0.y) * ph },
              end: { x: ox + p1.x * pw, y: oy + (1 - p1.y) * ph },
              thickness,
              color: strokeRgb,
              opacity,
              lineCap: LineCapStyle.Round,
            });
          }
        }
        continue;
      }

      // Highlight, comment, underline, strikethrough
      for (const rect of ann.anchor.normalizedRects || []) {
        const rx = ox + rect.x * pw;
        const rw = rect.width * pw;
        const rh = rect.height * ph;
        const ry = oy + (1 - rect.y - rect.height) * ph;

        if (ann.kind === 'underline') {
          page.drawLine({
            start: { x: rx, y: ry },
            end: { x: rx + rw, y: ry },
            thickness: Math.max(1.2, ph * 0.0022),
            color,
            opacity: 0.9,
          });
        } else if (ann.kind === 'strikethrough') {
          page.drawLine({
            start: { x: rx, y: ry + rh / 2 },
            end: { x: rx + rw, y: ry + rh / 2 },
            thickness: Math.max(1.2, ph * 0.0022),
            color,
            opacity: 0.9,
          });
        } else {
          page.drawRectangle({
            x: rx,
            y: ry,
            width: rw,
            height: rh,
            color,
            opacity: ann.kind === 'comment' ? 0.28 : 0.38,
          });
        }
      }
    }
  });

  const savedBytes = await outDoc.save();
  return {
    bytes: savedBytes,
    exportedPageCount: targetPageNumbers.length,
    annotatedPageCount: annotatedCount,
  };
}
