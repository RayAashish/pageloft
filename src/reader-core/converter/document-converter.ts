import JSZip from 'jszip';
import { PDFDocument, StandardFonts, rgb, PDFFont } from 'pdf-lib';

export type DocBlockKind = 'title' | 'h1' | 'h2' | 'h3' | 'quote' | 'code' | 'bullet' | 'body';

export interface DocBlock {
  kind: DocBlockKind;
  text: string;
}

export class DrmProtectedBookException extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'DrmProtectedBookException';
  }
}

export class UnsupportedFormatException extends Error {
  constructor(message: string) {
    super(message);
    this.name = 'UnsupportedFormatException';
  }
}

export interface ConvertedDocumentResult {
  pdfBytes: Uint8Array;
  sourceFormat: string;
  pageCount: number;
  title: string;
}

const A4_WIDTH = 595.28;
const A4_HEIGHT = 841.89;
const PAGE_MARGIN_X = 48;
const PAGE_MARGIN_TOP = 54;
const PAGE_MARGIN_BOTTOM = 52;
const CONTENT_WIDTH = A4_WIDTH - PAGE_MARGIN_X * 2;

const MONOSPACE_EXTS = new Set([
  'c', 'cpp', 'h', 'hpp', 'java', 'kt', 'kts', 'py', 'js', 'jsx', 'ts', 'tsx',
  'go', 'rs', 'rb', 'sh', 'bash', 'zsh', 'sql', 'json', 'yaml', 'yml', 'toml',
  'xml', 'css', 'scss', 'csv', 'log', 'conf', 'ini', 'gradle', 'properties',
]);

const IMAGE_EXTS = new Set(['png', 'jpg', 'jpeg', 'webp']);

const COMMON_CHAR_REPLACEMENTS: Record<string, string> = {
  '\u2018': "'",
  '\u2019': "'",
  '\u201C': '"',
  '\u201D': '"',
  '\u2013': '-',
  '\u2014': '--',
  '\u2026': '...',
  '\u2022': '*',
  '\u25E6': '-',
  '\u2192': '->',
  '\u2190': '<-',
  '\u2194': '<->',
  '\u21D2': '=>',
  '\u2264': '<=',
  '\u2265': '>=',
  '\u2260': '!=',
  '\u2248': '~=',
  '\u00A0': ' ',
  '\u200B': '',
  '\uFEFF': '',
  '\u2713': '[x]',
  '\u2714': '[x]',
  '\u2715': '[ ]',
  '\t': '    ',
};

/**
 * Normalizes typography and strips characters outside WinAnsi (CP1252) so pdf-lib StandardFonts
 * never throw encoding errors on real-world Markdown, DOCX, EPUB, or Apple Books files.
 */
export function toPdfWinAnsiSafe(input: string): string {
  let out = '';
  for (const ch of input) {
    if (ch in COMMON_CHAR_REPLACEMENTS) {
      out += COMMON_CHAR_REPLACEMENTS[ch];
      continue;
    }
    const code = ch.charCodeAt(0);
    // Keep printable ASCII + common Latin-1 supplement glyphs supported by WinAnsi
    if ((code >= 32 && code <= 126) || (code >= 160 && code <= 255)) {
      out += ch;
    } else if (code === 10 || code === 13) {
      out += ch;
    } else {
      // Fallback placeholder only for stray symbols/emojis so spacing stays legible
      out += '';
    }
  }
  return out;
}

export function getExtension(fileName: string): string {
  const idx = fileName.lastIndexOf('.');
  if (idx < 0 || idx === fileName.length - 1) return '';
  return fileName.slice(idx + 1).toLowerCase();
}

export function isLikelyPdfBytes(bytes: Uint8Array): boolean {
  if (bytes.length < 5) return false;
  return (
    bytes[0] === 0x25 && // %
    bytes[1] === 0x50 && // P
    bytes[2] === 0x44 && // D
    bytes[3] === 0x46 && // F
    bytes[4] === 0x2d // -
  );
}

export function decodeHtmlEntities(input: string): string {
  return input
    .replace(/&nbsp;/gi, ' ')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&quot;/gi, '"')
    .replace(/&#39;|&apos;/gi, "'")
    .replace(/&#(\d+);/g, (_m, dec) => String.fromCharCode(parseInt(dec, 10) || 32))
    .replace(/&#x([0-9a-f]+);/gi, (_m, hex) => String.fromCharCode(parseInt(hex, 16) || 32));
}

function cleanInlineMarkdown(text: string): string {
  return text
    .replace(/!\[([^\]]*)\]\([^)]+\)/g, '[Image: $1]')
    .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
    .replace(/`([^`]+)`/g, '$1')
    .replace(/\*\*([^*]+)\*\*/g, '$1')
    .replace(/__([^_]+)__/g, '$1')
    .replace(/\*([^*]+)\*/g, '$1')
    .replace(/~~([^~]+)~~/g, '$1')
    .trim();
}

export function parseMarkdownToBlocks(markdown: string, title?: string): DocBlock[] {
  const blocks: DocBlock[] = [];
  if (title) blocks.push({ kind: 'title', text: title });

  const lines = markdown.replace(/\r\n/g, '\n').split('\n');
  let inCodeFence = false;
  let codeLines: string[] = [];
  let paraLines: string[] = [];

  const flushPara = () => {
    const joined = paraLines.join(' ').trim();
    if (joined) {
      blocks.push({ kind: 'body', text: cleanInlineMarkdown(joined) });
    }
    paraLines = [];
  };

  for (const rawLine of lines) {
    const trimmed = rawLine.trim();

    if (trimmed.startsWith('```')) {
      flushPara();
      if (inCodeFence) {
        if (codeLines.length > 0) {
          blocks.push({ kind: 'code', text: codeLines.join('\n') });
        }
        codeLines = [];
        inCodeFence = false;
      } else {
        inCodeFence = true;
      }
      continue;
    }

    if (inCodeFence) {
      codeLines.push(rawLine);
      continue;
    }

    if (!trimmed) {
      flushPara();
      continue;
    }

    if (trimmed.startsWith('# ')) {
      flushPara();
      blocks.push({ kind: 'h1', text: cleanInlineMarkdown(trimmed.slice(2)) });
    } else if (trimmed.startsWith('## ')) {
      flushPara();
      blocks.push({ kind: 'h2', text: cleanInlineMarkdown(trimmed.slice(3)) });
    } else if (trimmed.startsWith('### ') || trimmed.startsWith('#### ')) {
      flushPara();
      blocks.push({ kind: 'h3', text: cleanInlineMarkdown(trimmed.replace(/^#+\s*/, '')) });
    } else if (trimmed.startsWith('> ')) {
      flushPara();
      blocks.push({ kind: 'quote', text: cleanInlineMarkdown(trimmed.slice(2)) });
    } else if (/^[-*+]\s+/.test(trimmed) || /^\d+\.\s+/.test(trimmed)) {
      flushPara();
      const bulletText = trimmed.replace(/^([-*+]|\d+\.)\s+/, '');
      blocks.push({ kind: 'bullet', text: cleanInlineMarkdown(bulletText) });
    } else if (/^[-*_]{3,}$/.test(trimmed)) {
      flushPara();
      blocks.push({ kind: 'body', text: '----------------------------------------' });
    } else {
      paraLines.push(trimmed);
    }
  }

  flushPara();
  if (inCodeFence && codeLines.length > 0) {
    blocks.push({ kind: 'code', text: codeLines.join('\n') });
  }

  return blocks;
}

export function parsePlainTextToBlocks(
  text: string,
  title?: string,
  monospace = false
): DocBlock[] {
  const blocks: DocBlock[] = [];
  if (title) blocks.push({ kind: 'title', text: title });

  const normalized = text.replace(/\r\n/g, '\n');
  if (monospace) {
    const lines = normalized.split('\n');
    const chunkSize = 35;
    for (let i = 0; i < lines.length; i += chunkSize) {
      blocks.push({ kind: 'code', text: lines.slice(i, i + chunkSize).join('\n') });
    }
    return blocks;
  }

  const paragraphs = normalized.split(/\n{2,}/);
  for (const para of paragraphs) {
    const clean = para.replace(/\s*\n\s*/g, ' ').trim();
    if (clean) blocks.push({ kind: 'body', text: clean });
  }
  return blocks;
}

export function stripRtfToText(rtf: string): string {
  // Simple state-machine RTF control-word stripper (matching Android DocumentConverterEngine)
  let out = '';
  let depth = 0;
  let ignoreGroupDepth = -1;
  const ignoredDestinations = new Set(['fonttbl', 'colortbl', 'stylesheet', 'info', 'pict', 'object']);

  for (let i = 0; i < rtf.length; i++) {
    const ch = rtf[i];
    if (ch === '{') {
      depth++;
      // Peek destination like {\fonttbl ...}
      const slice = rtf.slice(i + 1, i + 24);
      const destMatch = slice.match(/^\\\*?([a-zA-Z]+)/);
      if (destMatch && ignoredDestinations.has(destMatch[1]) && ignoreGroupDepth < 0) {
        ignoreGroupDepth = depth;
      }
      continue;
    }
    if (ch === '}') {
      if (depth === ignoreGroupDepth) ignoreGroupDepth = -1;
      depth = Math.max(0, depth - 1);
      continue;
    }
    if (ignoreGroupDepth >= 0 && depth >= ignoreGroupDepth) {
      continue;
    }
    if (ch === '\\') {
      const next = rtf[i + 1];
      if (!next) break;
      if (next === '\\' || next === '{' || next === '}') {
        out += next;
        i++;
        continue;
      }
      if (next === "'") {
        const hex = rtf.slice(i + 2, i + 4);
        const code = parseInt(hex, 16);
        if (!Number.isNaN(code)) out += String.fromCharCode(code);
        i += 3;
        continue;
      }
      const wordMatch = rtf.slice(i + 1).match(/^([a-zA-Z]+)(-?\d+)? ?/);
      if (wordMatch) {
        const cmd = wordMatch[1];
        if (cmd === 'par' || cmd === 'line') out += '\n';
        else if (cmd === 'tab') out += '    ';
        i += wordMatch[0].length;
        continue;
      }
    }
    if (ch !== '\r' && ch !== '\n') {
      out += ch;
    }
  }
  return out;
}

export function parseHtmlToBlocks(html: string, title?: string): DocBlock[] {
  const blocks: DocBlock[] = [];
  if (title) blocks.push({ kind: 'title', text: title });

  const stripped = html
    .replace(/<script[\s\S]*?<\/script>/gi, ' ')
    .replace(/<style[\s\S]*?<\/style>/gi, ' ')
    .replace(/<svg[\s\S]*?<\/svg>/gi, ' ');

  const tokenRegex = /<(h[1-6]|p|li|blockquote|pre|code|div|tr)[^>]*>([\s\S]*?)<\/\1>/gi;
  let matchedAny = false;
  let m: RegExpExecArray | null;

  while ((m = tokenRegex.exec(stripped)) !== null) {
    const tag = m[1].toLowerCase();
    const innerText = decodeHtmlEntities(m[2].replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim());
    if (!innerText) continue;
    matchedAny = true;

    if (tag === 'h1') blocks.push({ kind: 'h1', text: innerText });
    else if (tag === 'h2') blocks.push({ kind: 'h2', text: innerText });
    else if (tag.startsWith('h')) blocks.push({ kind: 'h3', text: innerText });
    else if (tag === 'blockquote') blocks.push({ kind: 'quote', text: innerText });
    else if (tag === 'li') blocks.push({ kind: 'bullet', text: innerText });
    else if (tag === 'pre' || tag === 'code') blocks.push({ kind: 'code', text: innerText });
    else blocks.push({ kind: 'body', text: innerText });
  }

  if (!matchedAny) {
    const fallbackText = decodeHtmlEntities(stripped.replace(/<[^>]+>/g, '\n'));
    return parsePlainTextToBlocks(fallbackText, title, false);
  }

  return blocks;
}

export function parseDocxXmlToBlocks(xmlText: string, title?: string): DocBlock[] {
  const blocks: DocBlock[] = [];
  if (title) blocks.push({ kind: 'title', text: title });

  const paraRegex = /<w:p\b[^>]*>([\s\S]*?)<\/w:p>/g;
  let paraMatch: RegExpExecArray | null;

  while ((paraMatch = paraRegex.exec(xmlText)) !== null) {
    const paraXml = paraMatch[1];
    const styleMatch = paraXml.match(/<w:pStyle\b[^>]*w:val="([^"]+)"/);
    const styleVal = (styleMatch?.[1] || '').toLowerCase();

    const textParts: string[] = [];
    const textRegex = /<w:t\b[^>]*>([\s\S]*?)<\/w:t>/g;
    let tMatch: RegExpExecArray | null;
    while ((tMatch = textRegex.exec(paraXml)) !== null) {
      textParts.push(decodeHtmlEntities(tMatch[1]));
    }
    const text = textParts.join('').trim();
    if (!text) continue;

    if (styleVal.includes('title')) blocks.push({ kind: 'title', text });
    else if (styleVal.includes('heading1') || styleVal === 'h1') blocks.push({ kind: 'h1', text });
    else if (styleVal.includes('heading2') || styleVal === 'h2') blocks.push({ kind: 'h2', text });
    else if (styleVal.includes('heading') || styleVal === 'h3') blocks.push({ kind: 'h3', text });
    else if (styleVal.includes('quote')) blocks.push({ kind: 'quote', text });
    else if (styleVal.includes('list') || paraXml.includes('<w:numPr')) {
      blocks.push({ kind: 'bullet', text });
    } else {
      blocks.push({ kind: 'body', text });
    }
  }

  return blocks;
}

function extractReadableTextFromLegacyDoc(bytes: Uint8Array): string {
  // Scan UTF-16LE runs & ASCII runs safely from binary .doc
  const chunks: string[] = [];
  let asciiBuf = '';
  for (let i = 0; i < bytes.length; i++) {
    const b = bytes[i];
    if ((b >= 32 && b <= 126) || b === 10 || b === 13 || b === 9) {
      asciiBuf += String.fromCharCode(b);
    } else {
      if (asciiBuf.trim().length >= 8) {
        chunks.push(asciiBuf.trim());
      }
      asciiBuf = '';
    }
  }
  if (asciiBuf.trim().length >= 8) {
    chunks.push(asciiBuf.trim());
  }
  return chunks.join('\n\n').slice(0, 200_000);
}

async function parseDocxBytesToBlocks(bytes: Uint8Array, title?: string): Promise<DocBlock[]> {
  const zip = await JSZip.loadAsync(bytes);
  const docXmlFile = zip.file('word/document.xml');
  if (!docXmlFile) {
    throw new UnsupportedFormatException('DOCX archive does not contain word/document.xml.');
  }
  const xmlText = await docXmlFile.async('string');
  return parseDocxXmlToBlocks(xmlText, title);
}

async function parseEpubOrIbooksToBlocks(bytes: Uint8Array, fallbackTitle?: string): Promise<DocBlock[]> {
  const zip = await JSZip.loadAsync(bytes);
  const entryNames = Object.keys(zip.files).map((k) => k.toLowerCase());

  if (
    entryNames.some(
      (n) => n === 'meta-inf/encryption.xml' || n.endsWith('sinf.xml') || n.endsWith('rights.xml')
    )
  ) {
    throw new DrmProtectedBookException(
      'This Apple Books / EPUB file uses FairPlay or ADEPT DRM encryption. Only DRM-free EPUB / iBooks files can be converted to PDF.'
    );
  }

  let bookTitle = fallbackTitle;
  const contentFiles: string[] = [];

  const containerXml = await zip.file('META-INF/container.xml')?.async('string');
  let opfPath = containerXml?.match(/full-path="([^"]+)"/)?.[1];
  if (!opfPath) {
    opfPath = Object.keys(zip.files).find((k) => k.toLowerCase().endsWith('.opf'));
  }

  if (opfPath) {
    const opfXml = await zip.file(opfPath)?.async('string');
    if (opfXml) {
      const titleTag = opfXml.match(/<dc:title[^>]*>([\s\S]*?)<\/dc:title>/i)?.[1];
      if (titleTag) {
        bookTitle = decodeHtmlEntities(titleTag.replace(/<[^>]+>/g, '').trim()) || bookTitle;
      }

      const opfDir = opfPath.includes('/') ? opfPath.slice(0, opfPath.lastIndexOf('/') + 1) : '';
      const idToHref = new Map<string, string>();
      const itemRegex = /<item\b[^>]*id="([^"]+)"[^>]*href="([^"]+)"[^>]*>/gi;
      let im: RegExpExecArray | null;
      while ((im = itemRegex.exec(opfXml)) !== null) {
        idToHref.set(im[1], opfDir + im[2]);
      }

      const itemRefRegex = /<itemref\b[^>]*idref="([^"]+)"/gi;
      let rm: RegExpExecArray | null;
      while ((rm = itemRefRegex.exec(opfXml)) !== null) {
        const href = idToHref.get(rm[1]);
        if (href && !zip.files[href]?.dir) {
          contentFiles.push(href);
        }
      }
    }
  }

  if (contentFiles.length === 0) {
    Object.keys(zip.files)
      .filter((k) => /\.(xhtml|html|htm)$/i.test(k))
      .sort()
      .forEach((k) => contentFiles.push(k));
  }

  const allBlocks: DocBlock[] = [];
  if (bookTitle) {
    allBlocks.push({ kind: 'title', text: bookTitle });
  }

  for (const path of contentFiles.slice(0, 120)) {
    const html = await zip.file(path)?.async('string');
    if (!html) continue;
    const chapterBlocks = parseHtmlToBlocks(html);
    allBlocks.push(...chapterBlocks);
  }

  return allBlocks;
}

function wrapTextToLines(text: string, font: PDFFont, fontSize: number, maxWidth: number): string[] {
  const safe = toPdfWinAnsiSafe(text);
  const words = safe.split(/\s+/).filter(Boolean);
  if (words.length === 0) return [];

  const lines: string[] = [];
  let current = '';

  for (const word of words) {
    const candidate = current ? `${current} ${word}` : word;
    if (font.widthOfTextAtSize(candidate, fontSize) <= maxWidth) {
      current = candidate;
    } else {
      if (current) lines.push(current);
      // If a single long token exceeds maxWidth, hard-split gracefully
      if (font.widthOfTextAtSize(word, fontSize) > maxWidth) {
        let part = '';
        for (const ch of word) {
          const nextPart = part + ch;
          if (font.widthOfTextAtSize(nextPart, fontSize) > maxWidth && part) {
            lines.push(part);
            part = ch;
          } else {
            part = nextPart;
          }
        }
        current = part;
      } else {
        current = word;
      }
    }
  }
  if (current) lines.push(current);
  return lines;
}

export async function renderBlocksToPdfBytes(blocks: DocBlock[]): Promise<Uint8Array> {
  const pdfDoc = await PDFDocument.create();
  const fontRegular = await pdfDoc.embedFont(StandardFonts.Helvetica);
  const fontBold = await pdfDoc.embedFont(StandardFonts.HelveticaBold);
  const fontMono = await pdfDoc.embedFont(StandardFonts.Courier);

  let page = pdfDoc.addPage([A4_WIDTH, A4_HEIGHT]);
  let cursorY = A4_HEIGHT - PAGE_MARGIN_TOP;

  const ensureSpace = (neededHeight: number) => {
    if (cursorY - neededHeight < PAGE_MARGIN_BOTTOM) {
      page = pdfDoc.addPage([A4_WIDTH, A4_HEIGHT]);
      cursorY = A4_HEIGHT - PAGE_MARGIN_TOP;
    }
  };

  for (const block of blocks) {
    if (!block.text.trim()) continue;

    if (block.kind === 'code') {
      const codeLines = toPdfWinAnsiSafe(block.text).split('\n');
      const fontSize = 9.2;
      const lineHeight = 13.2;

      for (const rawCodeLine of codeLines) {
        // Wrap overly long code lines at ~86 chars so they stay within A4 margins
        const wrapped: string[] = [];
        for (let i = 0; i < Math.max(1, rawCodeLine.length); i += 86) {
          wrapped.push(rawCodeLine.slice(i, i + 86));
        }

        for (const line of wrapped) {
          ensureSpace(lineHeight + 6);
          page.drawRectangle({
            x: PAGE_MARGIN_X - 4,
            y: cursorY - 3,
            width: CONTENT_WIDTH + 8,
            height: lineHeight,
            color: rgb(0.95, 0.96, 0.97),
          });
          page.drawText(line, {
            x: PAGE_MARGIN_X + 4,
            y: cursorY,
            size: fontSize,
            font: fontMono,
            color: rgb(0.15, 0.19, 0.24),
          });
          cursorY -= lineHeight;
        }
      }
      cursorY -= 8;
      continue;
    }

    const font =
      block.kind === 'title' || block.kind === 'h1' || block.kind === 'h2' || block.kind === 'h3'
        ? fontBold
        : fontRegular;

    const fontSize =
      block.kind === 'title'
        ? 20
        : block.kind === 'h1'
        ? 16
        : block.kind === 'h2'
        ? 13.5
        : block.kind === 'h3'
        ? 11.8
        : block.kind === 'quote'
        ? 10.5
        : 10.8;

    const lineHeight = fontSize * 1.48;
    const indentX =
      block.kind === 'bullet' ? 16 : block.kind === 'quote' ? 14 : 0;

    const prefix = block.kind === 'bullet' ? '* ' : '';
    const wrappedLines = wrapTextToLines(
      prefix + block.text,
      font,
      fontSize,
      CONTENT_WIDTH - indentX
    );

    if (block.kind === 'title' || block.kind === 'h1' || block.kind === 'h2') {
      cursorY -= 6;
    }

    for (const line of wrappedLines) {
      ensureSpace(lineHeight);
      if (block.kind === 'quote') {
        page.drawRectangle({
          x: PAGE_MARGIN_X,
          y: cursorY - 2,
          width: 2.5,
          height: fontSize + 2,
          color: rgb(0.85, 0.47, 0.02),
        });
      }
      page.drawText(line, {
        x: PAGE_MARGIN_X + indentX,
        y: cursorY,
        size: fontSize,
        font,
        color:
          block.kind === 'quote'
            ? rgb(0.32, 0.35, 0.42)
            : block.kind === 'title' || block.kind === 'h1'
            ? rgb(0.06, 0.09, 0.16)
            : rgb(0.12, 0.16, 0.23),
      });
      cursorY -= lineHeight;
    }

    cursorY -= block.kind === 'title' ? 12 : block.kind === 'h1' || block.kind === 'h2' ? 8 : 5;
  }

  return pdfDoc.save();
}

async function imageBytesToPngOrJpg(
  bytes: Uint8Array,
  ext: string
): Promise<{ format: 'png' | 'jpg'; data: Uint8Array }> {
  if (ext === 'png') return { format: 'png', data: bytes };
  if (ext === 'jpg' || ext === 'jpeg') return { format: 'jpg', data: bytes };

  // Convert WEBP to PNG via Canvas in browser/webview runtime
  if (typeof document !== 'undefined') {
    const bufferCopy = new Uint8Array(bytes.byteLength);
    bufferCopy.set(bytes);
    const blob = new Blob([bufferCopy.buffer], { type: `image/${ext}` });
    const url = URL.createObjectURL(blob);
    try {
      const img = await new Promise<HTMLImageElement>((resolve, reject) => {
        const el = new Image();
        el.onload = () => resolve(el);
        el.onerror = reject;
        el.src = url;
      });
      const canvas = document.createElement('canvas');
      canvas.width = img.width || 800;
      canvas.height = img.height || 1000;
      const ctx = canvas.getContext('2d');
      if (!ctx) throw new Error('Canvas 2D unavailable');
      ctx.drawImage(img, 0, 0);
      const pngBlob = await new Promise<Blob | null>((res) => canvas.toBlob(res, 'image/png'));
      if (!pngBlob) throw new Error('Failed to encode PNG');
      return { format: 'png', data: new Uint8Array(await pngBlob.arrayBuffer()) };
    } finally {
      URL.revokeObjectURL(url);
    }
  }

  throw new UnsupportedFormatException(`Unsupported image conversion for .${ext} outside browser runtime.`);
}

async function renderImageToPdfBytes(bytes: Uint8Array, ext: string): Promise<Uint8Array> {
  const { format, data } = await imageBytesToPngOrJpg(bytes, ext);
  const pdfDoc = await PDFDocument.create();
  const page = pdfDoc.addPage([A4_WIDTH, A4_HEIGHT]);
  const embedded = format === 'png' ? await pdfDoc.embedPng(data) : await pdfDoc.embedJpg(data);
  const dims = embedded.scaleToFit(A4_WIDTH - 48, A4_HEIGHT - 48);

  page.drawImage(embedded, {
    x: (A4_WIDTH - dims.width) / 2,
    y: (A4_HEIGHT - dims.height) / 2,
    width: dims.width,
    height: dims.height,
  });

  return pdfDoc.save();
}

/**
 * Universal client-side Document-to-PDF conversion engine.
 * Converts PDF, Markdown, DOCX, DOC, RTF, EPUB, DRM-free Apple Books (.ibooks),
 * HTML, source code, TXT, and images into standardized paginated A4 PDF bytes.
 */
export async function convertFileBytesToPdf(
  bytes: Uint8Array,
  fileName: string,
  mimeType = ''
): Promise<ConvertedDocumentResult> {
  const ext = getExtension(fileName);
  const cleanTitle = fileName.replace(/\.[^/.]+$/, '').trim() || 'Untitled Document';

  if (ext === 'pdf' || mimeType === 'application/pdf' || isLikelyPdfBytes(bytes)) {
    let pageCount = 1;
    try {
      const parsed = await PDFDocument.load(bytes, { ignoreEncryption: true });
      pageCount = Math.max(1, parsed.getPageCount());
    } catch {
      pageCount = 1;
    }
    return { pdfBytes: bytes, sourceFormat: 'PDF', pageCount, title: cleanTitle };
  }

  if (IMAGE_EXTS.has(ext) || mimeType.startsWith('image/')) {
    const pdfBytes = await renderImageToPdfBytes(bytes, ext || 'png');
    return { pdfBytes, sourceFormat: 'IMAGE', pageCount: 1, title: cleanTitle };
  }

  let blocks: DocBlock[];
  let sourceFormat: string;

  if (ext === 'docx' || mimeType.includes('wordprocessingml')) {
    sourceFormat = 'DOCX';
    blocks = await parseDocxBytesToBlocks(bytes, cleanTitle);
  } else if (ext === 'doc' || mimeType === 'application/msword') {
    sourceFormat = 'DOC';
    const text = extractReadableTextFromLegacyDoc(bytes);
    blocks = parsePlainTextToBlocks(text || 'Legacy DOC binary text could not be extracted.', cleanTitle);
  } else if (ext === 'epub' || ext === 'ibooks' || mimeType.includes('epub')) {
    sourceFormat = ext === 'ibooks' ? 'IBOOKS' : 'EPUB';
    blocks = await parseEpubOrIbooksToBlocks(bytes, cleanTitle);
  } else if (ext === 'rtf' || mimeType.includes('rtf')) {
    sourceFormat = 'RTF';
    const raw = new TextDecoder().decode(bytes);
    blocks = parsePlainTextToBlocks(stripRtfToText(raw), cleanTitle);
  } else if (ext === 'md' || ext === 'markdown' || mimeType.includes('markdown')) {
    sourceFormat = 'MD';
    const raw = new TextDecoder().decode(bytes);
    blocks = parseMarkdownToBlocks(raw, cleanTitle);
  } else if (ext === 'html' || ext === 'htm' || mimeType.includes('html')) {
    sourceFormat = 'HTML';
    const raw = new TextDecoder().decode(bytes);
    blocks = parseHtmlToBlocks(raw, cleanTitle);
  } else if (MONOSPACE_EXTS.has(ext) || ext === 'txt' || mimeType.startsWith('text/')) {
    sourceFormat = ext ? ext.toUpperCase() : 'TXT';
    const raw = new TextDecoder().decode(bytes);
    blocks = parsePlainTextToBlocks(raw, cleanTitle, MONOSPACE_EXTS.has(ext));
  } else {
    throw new UnsupportedFormatException(
      `Unsupported file format ".${ext || 'unknown'}". Supported: PDF, DOCX, DOC, RTF, Markdown, EPUB, Apple Books (.ibooks), HTML, TXT, Code, and PNG/JPG/WEBP images.`
    );
  }

  if (blocks.length === 0) {
    blocks = [{ kind: 'title', text: cleanTitle }, { kind: 'body', text: '(Empty document)' }];
  }

  const pdfBytes = await renderBlocksToPdfBytes(blocks);
  const parsed = await PDFDocument.load(pdfBytes);
  return {
    pdfBytes,
    sourceFormat,
    pageCount: parsed.getPageCount(),
    title: cleanTitle,
  };
}
