import {
  BlendMode,
  LineCapStyle,
  LineJoinStyle,
  PDFDocument,
  PDFImage,
  PDFPage,
  StandardFonts,
  appendQuadraticCurve,
  degrees,
  lineTo,
  moveTo,
  popGraphicsState,
  pushGraphicsState,
  rgb,
  setLineCap,
  setLineJoin,
  setLineWidth,
  setStrokingRgbColor,
  stroke,
} from 'pdf-lib';
import { toPdfWinAnsiSafe } from '../converter/document-converter';

export const INKPAGE_MAGIC = 0x494e4b31; // "INK1"
export const MAX_SUPPORTED_VERSION = 4;

export const A4_WIDTH = 2100;
export const A4_HEIGHT = 2970;
const A4_OVERFLOW_TOLERANCE = 120;
const INFINITE_PADDING = 260;

export type PaperTemplateName = 'BLANK' | 'RULED' | 'GRID' | 'DOT' | 'CORNELL' | 'HEX';
export const PAPER_TEMPLATES: PaperTemplateName[] = ['BLANK', 'RULED', 'GRID', 'DOT', 'CORNELL', 'HEX'];

export type StrokeFamily = 'PEN' | 'HIGHLIGHTER' | 'MARKER' | 'NEON_GLOW' | 'PENCIL';
export type FontStyleType = 'SANS' | 'SERIF' | 'MONOSPACE';

export interface StrokePoint {
  x: number;
  y: number;
  pressure: number;
}

export interface ParsedStroke {
  strokeId: string;
  family: StrokeFamily;
  colorArgb: number;
  size: number;
  epsilon: number;
  points: StrokePoint[];
}

export interface CanvasImage {
  id: string;
  type: string; // 'image' | 'page_bg'
  assetRef: string;
  x: number;
  y: number;
  width: number;
  height: number;
  rotation: number;
  zIndex: number;
}

export interface CanvasTextBox {
  id: string;
  type: string;
  text: string;
  x: number;
  y: number;
  width: number;
  height: number;
  fontSizeSp: number;
  fontStyle: FontStyleType;
  isBold: boolean;
  isItalic: boolean;
  isUnderline: boolean;
  textColorArgb: number;
  isFilled: boolean;
  fillColorArgb: number;
  isBordered: boolean;
  borderColorArgb: number;
  rotation: number;
  zIndex: number;
}

export interface ParsedInkPage {
  version: number;
  pageId: string;
  notebookId: string;
  pageIndex: number;
  title: string;
  template: PaperTemplateName;
  createdAt: number;
  modifiedAt: number;
  strokes: ParsedStroke[];
  images: CanvasImage[];
  textBoxes: CanvasTextBox[];
}

export interface InkflowPageMetadataHints {
  pageTitle?: string;
  pageNumberText?: string;
  notebookLayoutMode?: string;
  isProblemPage?: boolean;
  tags?: string;
  approachSummary?: string;
  codeSnippet?: string;
}

const BRUSH_HIGHLIGHTER = 1;
const BRUSH_MARKER = 2;
const BRUSH_NEON_GLOW = 3;
const BRUSH_PENCIL = 4;
const ENCODING_NATIVE_INK_PROTO = 0;

// IEEE 802.3 CRC-32 lookup table matching java.util.zip.CRC32
const CRC32_TABLE = new Uint32Array(256);
for (let i = 0; i < 256; i++) {
  let c = i;
  for (let k = 0; k < 8; k++) {
    c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  }
  CRC32_TABLE[i] = c >>> 0;
}

export function computeCrc32(bytes: Uint8Array, start = 0, length = bytes.length - start): number {
  let crc = 0xffffffff;
  const end = start + length;
  for (let i = start; i < end; i++) {
    crc = CRC32_TABLE[(crc ^ bytes[i]) & 0xff] ^ (crc >>> 8);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

async function decompressGzip(bytes: Uint8Array): Promise<Uint8Array> {
  if (typeof DecompressionStream !== 'undefined') {
    const copy = new Uint8Array(bytes);
    const stream = new Blob([copy]).stream().pipeThrough(new DecompressionStream('gzip'));
    const buf = await new Response(stream).arrayBuffer();
    return new Uint8Array(buf);
  }
  throw new Error('Gzip decompression is not supported in this runtime.');
}

function readVarint(bytes: Uint8Array, startIdx: number): { value: number; nextIdx: number } {
  let value = 0;
  let shift = 0;
  let i = startIdx;
  while (i < bytes.length) {
    const b = bytes[i++];
    value |= (b & 0x7f) << shift;
    if (!(b & 0x80)) break;
    shift += 7;
    if (shift >= 35) break;
  }
  return { value: value >>> 0, nextIdx: i };
}

function parseAxis(bytes: Uint8Array): { start: number; scale: number; raw: Uint8Array | null } {
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  let i = 0;
  let raw: Uint8Array | null = null;
  let scale = 1.0;
  let start = 0.0;

  while (i < bytes.length) {
    const keyRes = readVarint(bytes, i);
    i = keyRes.nextIdx;
    const fieldNumber = keyRes.value >>> 3;
    const wireType = keyRes.value & 7;

    if (wireType === 2) {
      const lenRes = readVarint(bytes, i);
      i = lenRes.nextIdx;
      const len = lenRes.value;
      const sub = bytes.subarray(i, i + len);
      i += len;
      if (fieldNumber === 1) raw = sub;
    } else if (wireType === 5) {
      if (i + 4 > bytes.length) break;
      const f = view.getFloat32(i, true);
      i += 4;
      if (fieldNumber === 2) scale = f;
      else if (fieldNumber === 3) start = f;
    } else if (wireType === 0) {
      i = readVarint(bytes, i).nextIdx;
    } else if (wireType === 1) {
      i += 8;
    } else {
      break;
    }
  }
  return { start, scale, raw };
}

function decodeZigZagDeltas(bytes: Uint8Array | null): number[] {
  if (!bytes || bytes.length === 0) return [];
  const deltas: number[] = [];
  let i = 0;
  while (i < bytes.length) {
    let val = 0;
    let shift = 0;
    while (i < bytes.length) {
      const b = bytes[i++];
      val |= (b & 0x7f) << shift;
      if (!(b & 0x80)) break;
      shift += 7;
    }
    deltas.push((val >>> 1) ^ -(val & 1));
  }
  return deltas;
}

export function decodeProtoStrokePoints(buf: Uint8Array): StrokePoint[] {
  let i = 0;
  let xInfo: { start: number; scale: number; raw: Uint8Array | null } | null = null;
  let yInfo: { start: number; scale: number; raw: Uint8Array | null } | null = null;

  while (i < buf.length) {
    const keyRes = readVarint(buf, i);
    i = keyRes.nextIdx;
    const fieldNumber = keyRes.value >>> 3;
    const wireType = keyRes.value & 7;

    if (wireType === 2) {
      const lenRes = readVarint(buf, i);
      i = lenRes.nextIdx;
      const len = lenRes.value;
      const sub = buf.subarray(i, i + len);
      i += len;
      if (fieldNumber === 1) xInfo = parseAxis(sub);
      else if (fieldNumber === 2) yInfo = parseAxis(sub);
    } else if (wireType === 0) {
      i = readVarint(buf, i).nextIdx;
    } else if (wireType === 5) {
      i += 4;
    } else if (wireType === 1) {
      i += 8;
    } else {
      break;
    }
  }

  if (!xInfo || !yInfo) return [];
  const xDeltas = decodeZigZagDeltas(xInfo.raw);
  const yDeltas = decodeZigZagDeltas(yInfo.raw);
  const count = Math.min(xDeltas.length, yDeltas.length);

  let curX = xInfo.start;
  let curY = yInfo.start;
  const pts: StrokePoint[] = [];
  for (let p = 0; p < count; p++) {
    curX += xDeltas[p] * xInfo.scale;
    curY += yDeltas[p] * yInfo.scale;
    pts.push({ x: curX, y: curY, pressure: 0.72 });
  }
  return pts;
}

function resolveFamily(familyId: number): StrokeFamily {
  switch (familyId) {
    case BRUSH_HIGHLIGHTER:
      return 'HIGHLIGHTER';
    case BRUSH_MARKER:
      return 'MARKER';
    case BRUSH_NEON_GLOW:
      return 'NEON_GLOW';
    case BRUSH_PENCIL:
      return 'PENCIL';
    default:
      return 'PEN';
  }
}

function parseCanvasImageJson(json: string): CanvasImage | null {
  try {
    const parsed = JSON.parse(json) as Partial<CanvasImage>;
    if (!parsed.assetRef) return null;
    return {
      id: parsed.id || crypto.randomUUID(),
      type: parsed.type || 'image',
      assetRef: parsed.assetRef,
      x: Number.isFinite(parsed.x) ? Number(parsed.x) : 0,
      y: Number.isFinite(parsed.y) ? Number(parsed.y) : 0,
      width: Number.isFinite(parsed.width) ? Number(parsed.width) : 400,
      height: Number.isFinite(parsed.height) ? Number(parsed.height) : 300,
      rotation: Number.isFinite(parsed.rotation) ? Number(parsed.rotation) : 0,
      zIndex: Number.isFinite(parsed.zIndex) ? Number(parsed.zIndex) : 0,
    };
  } catch {
    return null;
  }
}

function parseCanvasTextBoxJson(json: string): CanvasTextBox | null {
  const validFont = (f: string | undefined): FontStyleType =>
    f === 'SERIF' || f === 'MONOSPACE' ? f : 'SANS';
  try {
    const p = JSON.parse(json) as Partial<CanvasTextBox>;
    return {
      id: p.id || crypto.randomUUID(),
      type: p.type || 'text',
      text: typeof p.text === 'string' ? p.text : '',
      x: Number.isFinite(p.x) ? Number(p.x) : 0,
      y: Number.isFinite(p.y) ? Number(p.y) : 0,
      width: Number.isFinite(p.width) ? Number(p.width) : 280,
      height: Number.isFinite(p.height) ? Number(p.height) : 90,
      fontSizeSp: Number.isFinite(p.fontSizeSp) ? Number(p.fontSizeSp) : 18,
      fontStyle: validFont(p.fontStyle),
      isBold: Boolean(p.isBold),
      isItalic: Boolean(p.isItalic),
      isUnderline: Boolean(p.isUnderline),
      textColorArgb: Number.isFinite(p.textColorArgb) ? Number(p.textColorArgb) | 0 : -1,
      isFilled: Boolean(p.isFilled),
      fillColorArgb: Number.isFinite(p.fillColorArgb) ? Number(p.fillColorArgb) | 0 : 0x1affffff,
      isBordered: p.isBordered !== false,
      borderColorArgb: Number.isFinite(p.borderColorArgb) ? Number(p.borderColorArgb) | 0 : 0x40ffffff,
      rotation: Number.isFinite(p.rotation) ? Number(p.rotation) : 0,
      zIndex: Number.isFinite(p.zIndex) ? Number(p.zIndex) : 0,
    };
  } catch {
    return null;
  }
}

/**
 * Pure TypeScript parser for InkFlow `.inkpage` (v1-v4) binary format.
 */
export async function parseInkPage(
  input: ArrayBuffer | Uint8Array,
  options: { verifyChecksum?: boolean } = {}
): Promise<ParsedInkPage> {
  const verifyChecksum = options.verifyChecksum !== false;
  const fullBytes = input instanceof Uint8Array ? input : new Uint8Array(input);
  if (fullBytes.byteLength < 8) {
    throw new Error(`Invalid .inkpage file: too short (${fullBytes.byteLength} bytes)`);
  }

  const fullView = new DataView(fullBytes.buffer, fullBytes.byteOffset, fullBytes.byteLength);
  const magic = fullView.getInt32(0, false);
  if (magic !== INKPAGE_MAGIC) {
    throw new Error(`Invalid .inkpage magic header: 0x${(magic >>> 0).toString(16).toUpperCase()}`);
  }

  const version = fullView.getInt32(4, false);
  if (version < 1 || version > MAX_SUPPORTED_VERSION) {
    throw new Error(`Unsupported .inkpage format version: ${version}`);
  }

  let payloadBytes = fullBytes;
  if (version >= 3) {
    if (fullBytes.byteLength < 16) {
      throw new Error(`Invalid v${version} .inkpage file: missing CRC32 trailer`);
    }
    const contentLen = fullBytes.byteLength - 8;
    const expectedCrc = fullView.getBigInt64(contentLen, false);
    const computedCrc = BigInt(computeCrc32(fullBytes, 0, contentLen));
    if (verifyChecksum && expectedCrc !== computedCrc) {
      throw new Error(`Corrupted .inkpage checksum: expected ${expectedCrc}, got ${computedCrc}`);
    }
    payloadBytes = fullBytes.subarray(0, contentLen);
  }

  const view = new DataView(payloadBytes.buffer, payloadBytes.byteOffset, payloadBytes.byteLength);
  const decoder = new TextDecoder('utf-8');
  let offset = 8;

  const ensureBytes = (n: number) => {
    if (offset + n > payloadBytes.byteLength) {
      throw new Error(`Unexpected end of .inkpage at offset ${offset}`);
    }
  };
  const readUTF = (): string => {
    ensureBytes(2);
    const len = view.getUint16(offset, false);
    offset += 2;
    ensureBytes(len);
    const str = decoder.decode(payloadBytes.subarray(offset, offset + len));
    offset += len;
    return str;
  };
  const readInt32 = (): number => {
    ensureBytes(4);
    const v = view.getInt32(offset, false);
    offset += 4;
    return v;
  };
  const readFloat32 = (): number => {
    ensureBytes(4);
    const v = view.getFloat32(offset, false);
    offset += 4;
    return v;
  };
  const readInt64Number = (): number => {
    ensureBytes(8);
    const v = view.getBigInt64(offset, false);
    offset += 8;
    return Number(v);
  };
  const readUint8 = (): number => {
    ensureBytes(1);
    return view.getUint8(offset++);
  };

  const pageId = readUTF();
  const notebookId = readUTF();
  const pageIndex = readInt32();
  const title = readUTF();
  const templateOrdinal = readInt32();
  const template: PaperTemplateName = PAPER_TEMPLATES[templateOrdinal] ?? 'GRID';
  const createdAt = readInt64Number();
  const modifiedAt = readInt64Number();

  const strokeCount = readInt32();
  const strokes: ParsedStroke[] = [];
  const seenIds = new Set<string>();

  for (let i = 0; i < strokeCount; i++) {
    let strokeId = '';
    let family: StrokeFamily = 'PEN';
    let colorArgb = 0xff000000 | 0;
    let size = 3;
    let epsilon = 0.1;

    if (version >= 3) {
      strokeId = readUTF();
      family = resolveFamily(readUint8());
      colorArgb = readInt32();
      size = readFloat32();
      epsilon = readFloat32();
    } else if (version === 2) {
      family = resolveFamily(readUint8());
      colorArgb = readInt32();
      size = readFloat32();
      epsilon = readFloat32();
    } else {
      colorArgb = readInt32();
      size = readFloat32();
      epsilon = readFloat32();
      const alpha = (colorArgb >>> 24) & 0xff;
      family = alpha <= 0x80 ? 'HIGHLIGHTER' : 'PEN';
    }

    const encodingType = readUint8();
    const payloadLen = readInt32();
    ensureBytes(payloadLen);
    const strokePayload = payloadBytes.subarray(offset, offset + payloadLen);
    offset += payloadLen;

    const resolvedId = strokeId || `stroke_${i}_${colorArgb}_${payloadLen}`;
    if (seenIds.has(resolvedId)) continue;
    seenIds.add(resolvedId);

    let points: StrokePoint[] = [];
    if (encodingType === ENCODING_NATIVE_INK_PROTO) {
      try {
        const inflated = await decompressGzip(strokePayload);
        points = decodeProtoStrokePoints(inflated);
      } catch {
        points = [];
      }
    } else {
      const rawView = new DataView(strokePayload.buffer, strokePayload.byteOffset, strokePayload.byteLength);
      let rOff = 0;
      if (rawView.byteLength >= 4) {
        const ptCount = rawView.getInt32(rOff, false);
        rOff += 4;
        for (let p = 0; p < ptCount && rOff + 36 <= rawView.byteLength; p++) {
          const x = rawView.getFloat32(rOff, false);
          const y = rawView.getFloat32(rOff + 4, false);
          const pressure = rawView.getFloat32(rOff + 24, false);
          rOff += 36;
          points.push({
            x,
            y,
            pressure: pressure > 0 && pressure <= 2 ? Math.min(1.2, pressure) : 0.72,
          });
        }
      }
    }

    if (points.length > 0) {
      strokes.push({
        strokeId: resolvedId,
        family,
        colorArgb,
        size: size > 0 ? size : 3,
        epsilon,
        points,
      });
    }
  }

  const images: CanvasImage[] = [];
  const textBoxes: CanvasTextBox[] = [];

  if (version >= 4 && offset < payloadBytes.byteLength) {
    try {
      const imgCount = readInt32();
      for (let i = 0; i < imgCount; i++) {
        const json = readUTF();
        const img = parseCanvasImageJson(json);
        if (img) images.push(img);
      }
      if (offset < payloadBytes.byteLength) {
        const tbCount = readInt32();
        for (let i = 0; i < tbCount; i++) {
          const json = readUTF();
          const tb = parseCanvasTextBoxJson(json);
          if (tb) textBoxes.push(tb);
        }
      }
    } catch {
      // ignore trailing optional sections
    }
  }

  return {
    version,
    pageId,
    notebookId,
    pageIndex,
    title,
    template,
    createdAt,
    modifiedAt,
    strokes,
    images,
    textBoxes,
  };
}

export interface PageGeometry {
  minX: number;
  minY: number;
  width: number;
  height: number;
  isInfinite: boolean;
}

export function classifyPageGeometry(page: ParsedInkPage, layoutMode = 'NOTEBOOK_A4'): PageGeometry {
  let minX = Infinity;
  let minY = Infinity;
  let maxX = -Infinity;
  let maxY = -Infinity;
  const include = (x: number, y: number) => {
    if (!Number.isFinite(x) || !Number.isFinite(y)) return;
    if (x < minX) minX = x;
    if (y < minY) minY = y;
    if (x > maxX) maxX = x;
    if (y > maxY) maxY = y;
  };
  for (const s of page.strokes) {
    for (const pt of s.points) include(pt.x, pt.y);
  }
  for (const img of page.images) {
    include(img.x, img.y);
    include(img.x + img.width, img.y + img.height);
  }
  for (const tb of page.textBoxes) {
    include(tb.x, tb.y);
    include(tb.x + tb.width, tb.y + tb.height);
  }

  const hasContent = Number.isFinite(minX);
  const spills =
    hasContent &&
    (minX < -A4_OVERFLOW_TOLERANCE ||
      minY < -A4_OVERFLOW_TOLERANCE ||
      maxX > A4_WIDTH + A4_OVERFLOW_TOLERANCE ||
      maxY > A4_HEIGHT + A4_OVERFLOW_TOLERANCE);

  const isInfinite = layoutMode === 'INFINITE' || (layoutMode === 'BOOK_INFINITE' && spills) || spills;
  if (!isInfinite) {
    return { minX: 0, minY: 0, width: A4_WIDTH, height: A4_HEIGHT, isInfinite: false };
  }
  const bMinX = hasContent ? Math.min(0, minX - INFINITE_PADDING) : 0;
  const bMinY = hasContent ? Math.min(0, minY - INFINITE_PADDING) : 0;
  const bMaxX = hasContent ? Math.max(A4_WIDTH, maxX + INFINITE_PADDING) : A4_WIDTH;
  const bMaxY = hasContent ? Math.max(A4_HEIGHT, maxY + INFINITE_PADDING) : A4_HEIGHT;
  return {
    minX: bMinX,
    minY: bMinY,
    width: Math.min(9000, Math.max(A4_WIDTH, bMaxX - bMinX)),
    height: Math.min(14000, Math.max(A4_HEIGHT, bMaxY - bMinY)),
    isInfinite: true,
  };
}

function argbParts(argb: number): { a: number; r: number; g: number; b: number } {
  const u = argb >>> 0;
  return {
    a: ((u >>> 24) & 0xff) / 255,
    r: (u >>> 16) & 0xff,
    g: (u >>> 8) & 0xff,
    b: u & 0xff,
  };
}

function adaptNeutralForPaper(r: number, g: number, b: number, skip = false): { r: number; g: number; b: number } {
  if (skip) return { r, g, b };
  const lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255;
  const isNeutral = Math.max(r, g, b) - Math.min(r, g, b) < 26;
  // White ink authored on a dark tablet theme adapts cleanly to warm charcoal ink on white/ivory PDF paper
  if (isNeutral && lum > 0.88) {
    return { r: 35, g: 26, b: 19 };
  }
  return { r, g, b };
}

function strokePointsToSvgPath(
  strokeObj: ParsedStroke,
  minX: number,
  minY: number,
  scale: number
): string {
  const pts = strokeObj.points;
  if (pts.length === 0) return '';
  const tx = (x: number) => ((x - minX) * scale).toFixed(2);
  const ty = (y: number) => ((y - minY) * scale).toFixed(2);
  if (pts.length === 1) {
    const x0 = tx(pts[0].x);
    const y0 = ty(pts[0].y);
    return `M ${x0} ${y0} L ${(Number(x0) + 0.1).toFixed(2)} ${(Number(y0) + 0.1).toFixed(2)}`;
  }
  const cmds: string[] = [`M ${tx(pts[0].x)} ${ty(pts[0].y)}`];
  for (let i = 1; i < pts.length - 1; i++) {
    const midX = (pts[i].x + pts[i + 1].x) * 0.5;
    const midY = (pts[i].y + pts[i + 1].y) * 0.5;
    cmds.push(`Q ${tx(pts[i].x)} ${ty(pts[i].y)} ${tx(midX)} ${ty(midY)}`);
  }
  const last = pts[pts.length - 1];
  cmds.push(`L ${tx(last.x)} ${ty(last.y)}`);
  return cmds.join(' ');
}

function drawVectorPaperTemplate(
  pdfPage: PDFPage,
  template: PaperTemplateName,
  g: PageGeometry,
  pdfW: number,
  pdfH: number,
  s: number
): void {
  const { minX, minY, width, height } = g;
  const maxX = minX + width;
  const maxY = minY + height;
  const topStart = minY === 0 ? 136 : minY + 48;
  const bottomEnd = maxY === A4_HEIGHT ? maxY - 80 : maxY - 24;
  const toPdfX = (wx: number) => (wx - minX) * s;
  const toPdfY = (wy: number) => pdfH - (wy - minY) * s;
  const gridColor = rgb(74 / 255, 52 / 255, 32 / 255);
  const marginColor = rgb(181 / 255, 74 / 255, 20 / 255);

  if (template === 'BLANK') return;
  if (template === 'RULED') {
    for (let y = Math.ceil(topStart / 64) * 64; y < bottomEnd; y += 64) {
      pdfPage.drawLine({
        start: { x: 0, y: toPdfY(y) },
        end: { x: pdfW, y: toPdfY(y) },
        thickness: Math.max(0.45, 1.5 * s),
        color: gridColor,
        opacity: 0.16,
      });
    }
    if (180 >= minX && 180 <= maxX) {
      pdfPage.drawLine({
        start: { x: toPdfX(180), y: 0 },
        end: { x: toPdfX(180), y: pdfH },
        thickness: Math.max(0.7, 2.4 * s),
        color: marginColor,
        opacity: 0.34,
      });
    }
    return;
  }
  if (template === 'GRID') {
    const spacing = 36;
    for (let y = Math.floor(minY / spacing) * spacing; y < bottomEnd; y += spacing) {
      if (y >= topStart - 18) {
        pdfPage.drawLine({
          start: { x: 0, y: toPdfY(y) },
          end: { x: pdfW, y: toPdfY(y) },
          thickness: Math.max(0.42, 1.35 * s),
          color: gridColor,
          opacity: 0.16,
        });
      }
    }
    for (let x = Math.floor(minX / spacing) * spacing; x < maxX; x += spacing) {
      pdfPage.drawLine({
        start: { x: toPdfX(x), y: 0 },
        end: { x: toPdfX(x), y: pdfH },
        thickness: Math.max(0.42, 1.35 * s),
        color: gridColor,
        opacity: 0.16,
      });
    }
    return;
  }
  if (template === 'DOT') {
    for (let y = Math.ceil(topStart / 64) * 64; y < bottomEnd; y += 64) {
      for (let x = Math.ceil(minX / 64) * 64; x < maxX; x += 64) {
        pdfPage.drawCircle({
          x: toPdfX(x),
          y: toPdfY(y),
          size: Math.max(0.75, 2.6 * s),
          color: gridColor,
          opacity: 0.28,
        });
      }
    }
    return;
  }
  if (template === 'CORNELL') {
    const cueX = 400;
    const summaryY = Math.max(600, maxY - 800);
    if (cueX >= minX && cueX <= maxX) {
      pdfPage.drawLine({
        start: { x: toPdfX(cueX), y: toPdfY(summaryY) },
        end: { x: toPdfX(cueX), y: toPdfY(140) },
        thickness: Math.max(0.7, 2.4 * s),
        color: marginColor,
        opacity: 0.34,
      });
    }
    pdfPage.drawLine({
      start: { x: 0, y: toPdfY(140) },
      end: { x: pdfW, y: toPdfY(140) },
      thickness: Math.max(0.7, 2.4 * s),
      color: marginColor,
      opacity: 0.34,
    });
    pdfPage.drawLine({
      start: { x: 0, y: toPdfY(summaryY) },
      end: { x: pdfW, y: toPdfY(summaryY) },
      thickness: Math.max(0.7, 2.4 * s),
      color: marginColor,
      opacity: 0.34,
    });
    for (let y = 204; y < summaryY; y += 64) {
      pdfPage.drawLine({
        start: { x: toPdfX(cueX), y: toPdfY(y) },
        end: { x: pdfW, y: toPdfY(y) },
        thickness: Math.max(0.42, 1.35 * s),
        color: gridColor,
        opacity: 0.16,
      });
    }
    return;
  }
  if (template === 'HEX') {
    const h = (42 * Math.sqrt(3)) / 2;
    for (let y = Math.ceil(minY / h) * h; y < maxY; y += h) {
      pdfPage.drawLine({
        start: { x: 0, y: toPdfY(y) },
        end: { x: pdfW, y: toPdfY(y) },
        thickness: Math.max(0.42, 1.35 * s),
        color: gridColor,
        opacity: 0.16,
      });
    }
  }
}

export type InkflowAssetInput =
  | HTMLImageElement
  | { bytes: Uint8Array; mimeType?: string };

async function embedInkflowAsset(
  pdfDoc: PDFDocument,
  asset: InkflowAssetInput | undefined
): Promise<PDFImage | null> {
  if (!asset) return null;
  if ('bytes' in asset) {
    const b = asset.bytes;
    if (b.byteLength < 8) return null;
    // PNG magic bytes: 89 50 4E 47
    if (b[0] === 0x89 && b[1] === 0x50 && b[2] === 0x4e && b[3] === 0x47) {
      return pdfDoc.embedPng(b);
    }
    // JPEG magic bytes: FF D8 FF
    if (b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff) {
      return pdfDoc.embedJpg(b);
    }
    if (typeof document === 'undefined' || typeof Image === 'undefined') {
      return null;
    }
    // Decode other bitmap formats (e.g. WebP) at full native resolution into PNG
    const copy = new Uint8Array(b.byteLength);
    copy.set(b);
    const url = URL.createObjectURL(new Blob([copy.buffer]));
    try {
      const img = await new Promise<HTMLImageElement>((resolve, reject) => {
        const el = new Image();
        el.onload = () => resolve(el);
        el.onerror = reject;
        el.src = url;
      });
      return embedHtmlImageLossless(pdfDoc, img);
    } catch {
      return null;
    } finally {
      URL.revokeObjectURL(url);
    }
  }
  return embedHtmlImageLossless(pdfDoc, asset);
}

async function embedHtmlImageLossless(
  pdfDoc: PDFDocument,
  img: HTMLImageElement
): Promise<PDFImage | null> {
  if (typeof document === 'undefined') return null;
  const maxNative = 2800;
  const natW = img.naturalWidth || img.width || 1;
  const natH = img.naturalHeight || img.height || 1;
  const downscale = Math.min(1, maxNative / Math.max(natW, natH));
  const c = document.createElement('canvas');
  c.width = Math.max(1, Math.round(natW * downscale));
  c.height = Math.max(1, Math.round(natH * downscale));
  const ctx = c.getContext('2d');
  if (!ctx) return null;
  ctx.drawImage(img, 0, 0, c.width, c.height);
  const pngBytes = await new Promise<Uint8Array>((resolve, reject) => {
    c.toBlob((blob) => {
      if (!blob) reject(new Error('Image PNG encode failed'));
      else blob.arrayBuffer().then((buf) => resolve(new Uint8Array(buf))).catch(reject);
    }, 'image/png');
  });
  return pdfDoc.embedPng(pngBytes);
}

function drawVectorInkStroke(
  pdfPage: PDFPage,
  s: ParsedStroke,
  g: PageGeometry,
  pdfH: number,
  scale: number,
  hasPageBg: boolean
): void {
  if (s.points.length === 0) return;
  const raw = argbParts(s.colorArgb);
  const adapted = adaptNeutralForPaper(
    raw.r,
    raw.g,
    raw.b,
    hasPageBg || s.family === 'HIGHLIGHTER' || s.family === 'NEON_GLOW'
  );
  const color = rgb(adapted.r / 255, adapted.g / 255, adapted.b / 255);
  const r = adapted.r / 255;
  const gr = adapted.g / 255;
  const b = adapted.b / 255;

  if (s.family === 'HIGHLIGHTER') {
    const svgD = strokePointsToSvgPath(s, g.minX, g.minY, scale);
    if (!svgD) return;
    pdfPage.drawSvgPath(svgD, {
      x: 0,
      y: pdfH,
      scale: 1,
      borderColor: color,
      borderWidth: Math.max(s.size, 8) * scale,
      borderOpacity: raw.a > 0.7 ? 0.34 : Math.max(0.22, raw.a),
      borderLineCap: LineCapStyle.Round,
      blendMode: BlendMode.Multiply,
    });
    return;
  }

  if (s.family === 'NEON_GLOW') {
    const svgD = strokePointsToSvgPath(s, g.minX, g.minY, scale);
    if (!svgD) return;
    pdfPage.drawSvgPath(svgD, {
      x: 0,
      y: pdfH,
      scale: 1,
      borderColor: color,
      borderWidth: Math.max(1.2, s.size * 2.5) * scale,
      borderOpacity: 0.26,
      borderLineCap: LineCapStyle.Round,
    });
    pdfPage.drawSvgPath(svgD, {
      x: 0,
      y: pdfH,
      scale: 1,
      borderColor: color,
      borderWidth: Math.max(0.75, s.size * 1.1) * scale,
      borderOpacity: 0.96,
      borderLineCap: LineCapStyle.Round,
    });
    return;
  }

  // Opaque/Pencil vector curves emitted directly as PDF path operators for razor-sharp infinite zoom
  const alpha = s.family === 'PENCIL' ? raw.a * 0.82 : raw.a;
  const baseWidth = Math.max(1.8, s.size) * scale;
  if (alpha < 0.96) {
    const svgD = strokePointsToSvgPath(s, g.minX, g.minY, scale);
    if (!svgD) return;
    pdfPage.drawSvgPath(svgD, {
      x: 0,
      y: pdfH,
      scale: 1,
      borderColor: color,
      borderWidth: baseWidth,
      borderOpacity: Math.max(0.15, alpha),
      borderLineCap: LineCapStyle.Round,
    });
    return;
  }

  const pts = s.points;
  const px = (wx: number) => (wx - g.minX) * scale;
  const py = (wy: number) => pdfH - (wy - g.minY) * scale;
  const ops = [
    pushGraphicsState(),
    setLineCap(LineCapStyle.Round),
    setLineJoin(LineJoinStyle.Round),
    setStrokingRgbColor(r, gr, b),
    setLineWidth(baseWidth),
    moveTo(px(pts[0].x), py(pts[0].y)),
  ];

  if (pts.length === 1) {
    ops.push(lineTo(px(pts[0].x) + 0.06, py(pts[0].y) + 0.06));
  } else {
    for (let i = 1; i < pts.length - 1; i++) {
      const midX = (pts[i].x + pts[i + 1].x) * 0.5;
      const midY = (pts[i].y + pts[i + 1].y) * 0.5;
      ops.push(appendQuadraticCurve(px(pts[i].x), py(pts[i].y), px(midX), py(midY)));
    }
    const last = pts[pts.length - 1];
    ops.push(lineTo(px(last.x), py(last.y)));
  }

  ops.push(stroke(), popGraphicsState());
  pdfPage.pushOperators(...ops);
}

/**
 * Renders a single ParsedInkPage into a standalone PURE VECTOR PDF (`Uint8Array`) for crisp
 * infinite-zoom readability, caching & splicing — zero low-DPI PNG rasterization of strokes/grids/text.
 */
export async function buildSingleInkPagePdf(
  page: ParsedInkPage,
  hints: InkflowPageMetadataHints,
  loadedImages: Map<string, InkflowAssetInput>
): Promise<Uint8Array> {
  const layoutMode = hints.notebookLayoutMode || 'NOTEBOOK_A4';
  const geometry = classifyPageGeometry(page, layoutMode);

  const pdfDoc = await PDFDocument.create();
  const pdfW = 595.28;
  const scale = pdfW / geometry.width;
  const pdfH = Math.max(420, Math.min(2200, geometry.height * scale));
  const pdfPage = pdfDoc.addPage([pdfW, pdfH]);

  const toPdfX = (wx: number) => (wx - geometry.minX) * scale;
  const toPdfY = (wy: number) => pdfH - (wy - geometry.minY) * scale;

  // Clean archival white paper base
  pdfPage.drawRectangle({ x: 0, y: 0, width: pdfW, height: pdfH, color: rgb(1, 1, 1) });

  const sortedImgs = [...page.images].sort((a, b) => a.zIndex - b.zIndex);
  const bgImages = sortedImgs.filter((i) => i.type === 'page_bg');
  const fgImages = sortedImgs.filter((i) => i.type !== 'page_bg');
  const hasPageBg = bgImages.length > 0;

  if (!hasPageBg) {
    drawVectorPaperTemplate(pdfPage, page.template, geometry, pdfW, pdfH, scale);
  }

  for (const img of bgImages) {
    const embedded = await embedInkflowAsset(pdfDoc, loadedImages.get(img.assetRef));
    if (!embedded) continue;
    const drawW = img.width * scale;
    const drawH = img.height * scale;
    pdfPage.drawImage(embedded, {
      x: toPdfX(img.x),
      y: toPdfY(img.y) - drawH,
      width: drawW,
      height: drawH,
      rotate: img.rotation ? degrees(-img.rotation) : undefined,
    });
  }

  const boldFont = await pdfDoc.embedFont(StandardFonts.HelveticaBold);
  const regularFont = await pdfDoc.embedFont(StandardFonts.Helvetica);

  if (!hasPageBg && !geometry.isInfinite) {
    pdfPage.drawLine({
      start: { x: toPdfX(88), y: toPdfY(108) },
      end: { x: toPdfX(geometry.width - 88), y: toPdfY(108) },
      thickness: Math.max(0.65, 2.2 * scale),
      color: rgb(181 / 255, 74 / 255, 20 / 255),
      opacity: 0.25,
    });

    const headerTitle = toPdfWinAnsiSafe(hints.pageTitle || page.title || '').trim();
    if (headerTitle) {
      pdfPage.drawText(headerTitle.slice(0, 58), {
        x: toPdfX(92),
        y: toPdfY(84),
        size: Math.max(7.5, 26 * scale),
        font: boldFont,
        color: rgb(74 / 255, 52 / 255, 36 / 255),
        opacity: 0.85,
      });
    }
    const pageNumSafe = toPdfWinAnsiSafe(hints.pageNumberText || '').trim();
    if (pageNumSafe) {
      const sizePt = Math.max(7, 22 * scale);
      const numWidth = regularFont.widthOfTextAtSize(pageNumSafe, sizePt);
      pdfPage.drawText(pageNumSafe, {
        x: toPdfX(geometry.width - 92) - numWidth,
        y: toPdfY(geometry.height - 34),
        size: sizePt,
        font: regularFont,
        color: rgb(100 / 255, 78 / 255, 60 / 255),
        opacity: 0.72,
      });
    }
  }

  for (const img of fgImages) {
    const embedded = await embedInkflowAsset(pdfDoc, loadedImages.get(img.assetRef));
    if (!embedded) continue;
    const drawW = img.width * scale;
    const drawH = img.height * scale;
    pdfPage.drawImage(embedded, {
      x: toPdfX(img.x),
      y: toPdfY(img.y) - drawH,
      width: drawW,
      height: drawH,
      rotate: img.rotation ? degrees(-img.rotation) : undefined,
    });
  }

  // Render Highlighters beneath opaque/pen strokes so handwriting & text stay crystal sharp
  for (const s of page.strokes) {
    if (s.family === 'HIGHLIGHTER') {
      drawVectorInkStroke(pdfPage, s, geometry, pdfH, scale, hasPageBg);
    }
  }
  for (const s of page.strokes) {
    if (s.family !== 'HIGHLIGHTER') {
      drawVectorInkStroke(pdfPage, s, geometry, pdfH, scale, hasPageBg);
    }
  }

  // Vector visible + searchable CanvasTextBoxes
  for (const tb of [...page.textBoxes].sort((a, b) => a.zIndex - b.zIndex)) {
    const boxW = Math.max(40, tb.width * scale);
    const boxH = Math.max(18, tb.height * scale);
    const boxX = toPdfX(tb.x);
    const boxBottomY = toPdfY(tb.y) - boxH;

    if (tb.isFilled) {
      const fc = argbParts(tb.fillColorArgb);
      pdfPage.drawRectangle({
        x: boxX,
        y: boxBottomY,
        width: boxW,
        height: boxH,
        color: rgb(fc.r / 255, fc.g / 255, fc.b / 255),
        opacity: Math.max(0.15, fc.a),
      });
    }
    if (tb.isBordered) {
      const bc = argbParts(tb.borderColorArgb);
      pdfPage.drawRectangle({
        x: boxX,
        y: boxBottomY,
        width: boxW,
        height: boxH,
        borderColor: rgb(bc.r / 255, bc.g / 255, bc.b / 255),
        borderWidth: 0.75,
        borderOpacity: Math.max(0.25, bc.a),
      });
    }

    const tc = argbParts(tb.textColorArgb);
    const adaptedText = adaptNeutralForPaper(tc.r, tc.g, tc.b, hasPageBg);
    const fontSizePt = Math.max(6.5, tb.fontSizeSp * 2.1 * scale);
    const font = tb.isBold ? boldFont : regularFont;
    const safeLines = toPdfWinAnsiSafe(tb.text || '').split(/\r?\n/);
    safeLines.slice(0, 24).forEach((ln, idx) => {
      if (!ln) return;
      const py = Math.max(6, Math.min(pdfH - 8, toPdfY(tb.y + 14) - fontSizePt - idx * fontSizePt * 1.28));
      pdfPage.drawText(ln.slice(0, 160), {
        x: Math.max(4, Math.min(pdfW - 12, toPdfX(tb.x + 14))),
        y: py,
        size: fontSizePt,
        font,
        color: rgb(adaptedText.r / 255, adaptedText.g / 255, adaptedText.b / 255),
        opacity: tc.a > 0 ? Math.max(0.2, tc.a) : 1,
      });
    });
  }

  return pdfDoc.save();
}

/**
 * Splices an ordered list of cached single-page PDFs into a multi-page book PDF.
 */
export async function assembleInkflowNotebookPdf(singlePagePdfs: Uint8Array[]): Promise<Uint8Array> {
  const outDoc = await PDFDocument.create();
  for (const pageBytes of singlePagePdfs) {
    const src = await PDFDocument.load(pageBytes);
    const [copied] = await outDoc.copyPages(src, [0]);
    outDoc.addPage(copied);
  }
  return outDoc.save();
}

/**
 * Maps old 1-based PDF page numbers to new 1-based PDF page numbers using stable Inkflow pageIds.
 * Ensures PageLoft highlights and handwritten ink stay attached to the right content page even
 * when pages are inserted, removed, or reordered in Inkflow.
 */
export function computeAnnotationPageRemap(
  oldOrderedPageIds: string[],
  newOrderedPageIds: string[]
): Map<number, number> {
  const remap = new Map<number, number>();
  const newIndexById = new Map<string, number>();
  newOrderedPageIds.forEach((id, idx) => {
    newIndexById.set(id, idx + 1);
  });

  oldOrderedPageIds.forEach((id, oldIdx) => {
    const newPageNum = newIndexById.get(id);
    if (newPageNum !== undefined) {
      remap.set(oldIdx + 1, newPageNum);
    }
  });
  return remap;
}
