import { PDFDocument, StandardFonts, rgb } from 'pdf-lib';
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

function rgba(r: number, g: number, b: number, a: number): string {
  return `rgba(${r}, ${g}, ${b}, ${Math.max(0, Math.min(1, a)).toFixed(3)})`;
}

function buildSmoothPath(ctx: CanvasRenderingContext2D, stroke: ParsedStroke): void {
  const pts = stroke.points;
  ctx.beginPath();
  if (pts.length === 1) {
    ctx.moveTo(pts[0].x, pts[0].y);
    ctx.lineTo(pts[0].x + 0.1, pts[0].y + 0.1);
    return;
  }
  ctx.moveTo(pts[0].x, pts[0].y);
  for (let i = 1; i < pts.length - 1; i++) {
    const midX = (pts[i].x + pts[i + 1].x) * 0.5;
    const midY = (pts[i].y + pts[i + 1].y) * 0.5;
    ctx.quadraticCurveTo(pts[i].x, pts[i].y, midX, midY);
  }
  const last = pts[pts.length - 1];
  ctx.lineTo(last.x, last.y);
}

function drawPaperTemplate(ctx: CanvasRenderingContext2D, template: PaperTemplateName, g: PageGeometry): void {
  const { minX, minY, width, height } = g;
  const maxX = minX + width;
  const maxY = minY + height;
  const topStart = minY === 0 ? 136 : minY + 48;
  const bottomEnd = maxY === A4_HEIGHT ? maxY - 80 : maxY - 24;

  if (template === 'BLANK') return;
  if (template === 'RULED') {
    ctx.strokeStyle = 'rgba(74,52,32,0.12)';
    ctx.lineWidth = 1.4;
    ctx.beginPath();
    for (let y = Math.ceil(topStart / 64) * 64; y < bottomEnd; y += 64) {
      ctx.moveTo(minX, y);
      ctx.lineTo(maxX, y);
    }
    ctx.stroke();
    ctx.strokeStyle = 'rgba(181,74,20,0.30)';
    ctx.lineWidth = 2.4;
    ctx.beginPath();
    ctx.moveTo(180, minY);
    ctx.lineTo(180, maxY);
    ctx.stroke();
    return;
  }
  if (template === 'GRID') {
    const spacing = 36;
    ctx.strokeStyle = 'rgba(74,52,32,0.12)';
    ctx.lineWidth = 1.2;
    ctx.beginPath();
    for (let y = Math.floor(minY / spacing) * spacing; y < bottomEnd; y += spacing) {
      if (y >= topStart - 18) {
        ctx.moveTo(minX, y);
        ctx.lineTo(maxX, y);
      }
    }
    for (let x = Math.floor(minX / spacing) * spacing; x < maxX; x += spacing) {
      ctx.moveTo(x, minY);
      ctx.lineTo(x, maxY);
    }
    ctx.stroke();
    return;
  }
  if (template === 'DOT') {
    ctx.fillStyle = 'rgba(74,52,32,0.25)';
    for (let y = Math.ceil(topStart / 64) * 64; y < bottomEnd; y += 64) {
      for (let x = Math.ceil(minX / 64) * 64; x < maxX; x += 64) {
        ctx.beginPath();
        ctx.arc(x, y, 2.6, 0, Math.PI * 2);
        ctx.fill();
      }
    }
    return;
  }
  if (template === 'CORNELL') {
    const cueX = 400;
    const summaryY = Math.max(600, maxY - 800);
    ctx.strokeStyle = 'rgba(181,74,20,0.30)';
    ctx.lineWidth = 2.4;
    ctx.beginPath();
    ctx.moveTo(cueX, 140);
    ctx.lineTo(cueX, summaryY);
    ctx.moveTo(minX, 140);
    ctx.lineTo(maxX, 140);
    ctx.moveTo(minX, summaryY);
    ctx.lineTo(maxX, summaryY);
    ctx.stroke();
    ctx.strokeStyle = 'rgba(74,52,32,0.12)';
    ctx.lineWidth = 1.3;
    ctx.beginPath();
    for (let y = 204; y < summaryY; y += 64) {
      ctx.moveTo(cueX, y);
      ctx.lineTo(maxX, y);
    }
    ctx.stroke();
    return;
  }
  if (template === 'HEX') {
    const h = (42 * Math.sqrt(3)) / 2;
    ctx.strokeStyle = 'rgba(74,52,32,0.12)';
    ctx.lineWidth = 1.25;
    ctx.beginPath();
    for (let y = Math.ceil(minY / h) * h; y < maxY; y += h) {
      ctx.moveTo(minX, y);
      ctx.lineTo(maxX, y);
    }
    ctx.stroke();
  }
}

function renderInkPageToPngCanvas(
  page: ParsedInkPage,
  hints: InkflowPageMetadataHints,
  loadedImages: Map<string, HTMLImageElement>
): { pngPromise: Promise<Uint8Array>; geometry: PageGeometry } {
  const layoutMode = hints.notebookLayoutMode || 'NOTEBOOK_A4';
  const geometry = classifyPageGeometry(page, layoutMode);

  const maxSide = 2100;
  const scale = Math.min(0.68, maxSide / Math.max(geometry.width, geometry.height));
  const w = Math.max(1, Math.round(geometry.width * scale));
  const h = Math.max(1, Math.round(geometry.height * scale));

  const canvas = document.createElement('canvas');
  canvas.width = w;
  canvas.height = h;
  const ctx = canvas.getContext('2d')!;

  ctx.save();
  ctx.setTransform(scale, 0, 0, scale, 0, 0);
  ctx.translate(-geometry.minX, -geometry.minY);

  // Archival paper base so PageLoft Dark & Eye-Care filters adapt naturally
  ctx.fillStyle = '#FFFFFF';
  ctx.fillRect(geometry.minX, geometry.minY, geometry.width, geometry.height);

  const sortedImgs = [...page.images].sort((a, b) => a.zIndex - b.zIndex);
  const bgImages = sortedImgs.filter((i) => i.type === 'page_bg');
  const fgImages = sortedImgs.filter((i) => i.type !== 'page_bg');
  const hasPageBg = bgImages.length > 0;

  if (!hasPageBg) {
    drawPaperTemplate(ctx, page.template, geometry);
  }

  for (const img of bgImages) {
    const el = loadedImages.get(img.assetRef);
    if (!el) continue;
    ctx.save();
    ctx.drawImage(el, img.x, img.y, img.width, img.height);
    ctx.restore();
  }

  if (!hasPageBg && !geometry.isInfinite) {
    ctx.strokeStyle = 'rgba(181,74,20,0.22)';
    ctx.lineWidth = 2.2;
    ctx.beginPath();
    ctx.moveTo(88, 108);
    ctx.lineTo(geometry.width - 88, 108);
    ctx.stroke();

    const titleText = hints.pageTitle || page.title;
    if (titleText) {
      ctx.fillStyle = 'rgba(88,63,44,0.75)';
      ctx.font = "700 28px Georgia, 'Times New Roman', serif";
      ctx.textBaseline = 'alphabetic';
      ctx.textAlign = 'left';
      ctx.fillText(titleText.slice(0, 58), 92, 84);
    }
    if (hints.pageNumberText) {
      ctx.fillStyle = 'rgba(110,85,64,0.65)';
      ctx.font = '400 24px monospace';
      ctx.textAlign = 'right';
      ctx.fillText(hints.pageNumberText, geometry.width - 92, geometry.height - 34);
      ctx.textAlign = 'left';
    }
  }

  for (const img of fgImages) {
    const el = loadedImages.get(img.assetRef);
    if (!el) continue;
    ctx.drawImage(el, img.x, img.y, img.width, img.height);
  }

  const drawOneStroke = (s: ParsedStroke) => {
    if (s.points.length === 0) return;
    const raw = argbParts(s.colorArgb);
    const adapted = adaptNeutralForPaper(
      raw.r,
      raw.g,
      raw.b,
      hasPageBg || s.family === 'HIGHLIGHTER' || s.family === 'NEON_GLOW'
    );
    ctx.save();
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';
    if (s.family === 'HIGHLIGHTER') {
      ctx.globalCompositeOperation = 'multiply';
      ctx.strokeStyle = rgba(adapted.r, adapted.g, adapted.b, raw.a > 0.7 ? 0.34 : Math.max(0.22, raw.a));
      ctx.lineWidth = Math.max(s.size, 8);
      buildSmoothPath(ctx, s);
      ctx.stroke();
    } else if (s.family === 'NEON_GLOW') {
      buildSmoothPath(ctx, s);
      ctx.strokeStyle = rgba(adapted.r, adapted.g, adapted.b, 0.25);
      ctx.lineWidth = s.size * 2.6;
      ctx.stroke();
      ctx.strokeStyle = rgba(adapted.r, adapted.g, adapted.b, 0.96);
      ctx.lineWidth = s.size * 1.1;
      ctx.stroke();
    } else {
      ctx.strokeStyle = rgba(adapted.r, adapted.g, adapted.b, s.family === 'PENCIL' ? raw.a * 0.78 : raw.a);
      ctx.lineWidth = Math.max(1.2, s.size);
      buildSmoothPath(ctx, s);
      ctx.stroke();
    }
    ctx.restore();
  };

  for (const s of page.strokes) {
    if (s.family === 'HIGHLIGHTER') drawOneStroke(s);
  }
  for (const s of page.strokes) {
    if (s.family !== 'HIGHLIGHTER') drawOneStroke(s);
  }

  for (const tb of [...page.textBoxes].sort((a, b) => a.zIndex - b.zIndex)) {
    ctx.save();
    const tc = argbParts(tb.textColorArgb);
    const adaptedText = adaptNeutralForPaper(tc.r, tc.g, tc.b, hasPageBg);
    ctx.fillStyle = rgba(adaptedText.r, adaptedText.g, adaptedText.b, tc.a);
    const fontSizePx = Math.max(16, tb.fontSizeSp * 2.15);
    ctx.font = `${tb.isBold ? '700' : '400'} ${fontSizePx}px sans-serif`;
    ctx.textBaseline = 'top';
    const lines = tb.text.split(/\r?\n/);
    lines.slice(0, 24).forEach((ln, idx) => {
      ctx.fillText(ln, tb.x + 14, tb.y + 14 + idx * fontSizePx * 1.3);
    });
    ctx.restore();
  }

  ctx.restore();

  const pngPromise = new Promise<Uint8Array>((resolve, reject) => {
    canvas.toBlob((blob) => {
      if (!blob) {
        reject(new Error('Failed to rasterize Inkflow page canvas to PNG.'));
        return;
      }
      blob.arrayBuffer().then((buf) => resolve(new Uint8Array(buf))).catch(reject);
    }, 'image/png');
  });

  return { pngPromise, geometry };
}

/**
 * Renders a single ParsedInkPage into a standalone single-page PDF (`Uint8Array`) for caching & splicing.
 * Embeds hidden selectable text for typed CanvasTextBoxes and page metadata so PageLoft search & EN->HI/NE lookup work.
 */
export async function buildSingleInkPagePdf(
  page: ParsedInkPage,
  hints: InkflowPageMetadataHints,
  loadedImages: Map<string, HTMLImageElement>
): Promise<Uint8Array> {
  const { pngPromise, geometry } = renderInkPageToPngCanvas(page, hints, loadedImages);
  const pngBytes = await pngPromise;

  const pdfDoc = await PDFDocument.create();
  const pdfW = 595.28;
  const pdfH = Math.max(420, Math.min(1600, Math.round((pdfW * geometry.height) / geometry.width)));
  const pdfPage = pdfDoc.addPage([pdfW, pdfH]);

  const embeddedPng = await pdfDoc.embedPng(pngBytes);
  pdfPage.drawImage(embeddedPng, { x: 0, y: 0, width: pdfW, height: pdfH });

  // Invisible searchable/selectable text layer for typed boxes & title
  const font = await pdfDoc.embedFont(StandardFonts.Helvetica);
  const sx = pdfW / geometry.width;
  const sy = pdfH / geometry.height;

  const safeTitle = toPdfWinAnsiSafe(hints.pageTitle || page.title || '').trim();
  if (safeTitle) {
    pdfPage.drawText(safeTitle.slice(0, 120), {
      x: 24,
      y: pdfH - 22,
      size: 9,
      font,
      color: rgb(0, 0, 0),
      opacity: 0,
    });
  }

  for (const tb of page.textBoxes) {
    const safeLines = toPdfWinAnsiSafe(tb.text || '').split(/\r?\n/).filter(Boolean);
    safeLines.slice(0, 20).forEach((ln, idx) => {
      const px = Math.max(4, Math.min(pdfW - 20, (tb.x - geometry.minX + 14) * sx));
      const py = Math.max(6, Math.min(pdfH - 12, pdfH - (tb.y - geometry.minY + 14 + idx * 24) * sy));
      pdfPage.drawText(ln.slice(0, 140), {
        x: px,
        y: py,
        size: 8,
        font,
        color: rgb(0, 0, 0),
        opacity: 0,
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
