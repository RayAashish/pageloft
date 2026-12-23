import { LogoVariantId } from '../types';

export interface LogoVariantSpec {
  id: LogoVariantId;
  label: string;
  bookHex: string;
  barsHex: string;
  softBgHex: string;
  borderHex: string;
}

export const LOGO_VARIANTS: LogoVariantSpec[] = [
  {
    id: 'coral',
    label: 'Terracotta Coral',
    bookHex: '#DE532E',
    barsHex: '#FAF3E8',
    softBgHex: '#FFF5F1',
    borderHex: '#FCD6C9',
  },
  {
    id: 'green',
    label: 'Forest Emerald',
    bookHex: '#176338',
    barsHex: '#FCE68B',
    softBgHex: '#F0FDF4',
    borderHex: '#BBF7D0',
  },
  {
    id: 'blue',
    label: 'Ocean Sapphire',
    bookHex: '#0369A1',
    barsHex: '#FFFFFF',
    softBgHex: '#F0F9FF',
    borderHex: '#BAE6FD',
  },
  {
    id: 'magenta',
    label: 'Berry Magenta',
    bookHex: '#BC175C',
    barsHex: '#FFFFFF',
    softBgHex: '#FDF2F8',
    borderHex: '#FBCFE8',
  },
];

export function getLogoSpecById(id?: LogoVariantId | null): LogoVariantSpec {
  return LOGO_VARIANTS.find((v) => v.id === id) ?? LOGO_VARIANTS[0];
}

export function getEpochDay(date: Date = new Date()): number {
  const localMidnight = new Date(date.getFullYear(), date.getMonth(), date.getDate());
  return Math.floor(localMidnight.getTime() / 86_400_000);
}

/**
 * Deterministically selects 1 of the 4 PageLoft book emblem colors per calendar day,
 * synchronized with Android's DailyLogoManager.dailyVariantForEpochDay formula.
 */
export function getDailyLogoForEpochDay(epochDay: number): LogoVariantSpec {
  const n = LOGO_VARIANTS.length;
  const idx = ((epochDay % n) + n) % n;
  return LOGO_VARIANTS[idx];
}

export function resolveActiveLogoVariant(
  autoRotate: boolean,
  manualVariant?: LogoVariantId | null,
  date: Date = new Date()
): LogoVariantSpec {
  if (autoRotate) {
    return getDailyLogoForEpochDay(getEpochDay(date));
  }
  return getLogoSpecById(manualVariant);
}

export function buildLogoSvgMarkup(spec: LogoVariantSpec): string {
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 120" fill="none">
  <rect x="6" y="6" width="108" height="108" rx="28" fill="#FFFFFF" stroke="#E5E7EB" stroke-width="4"/>
  <path d="M22 33 C36 28, 50 32, 60 41 C70 32, 84 28, 98 33 L98 84 C84 79, 70 83, 60 92 C50 83, 36 79, 22 84 Z" fill="${spec.bookHex}"/>
  <line x1="60" y1="41" x2="60" y2="91" stroke="#FFFFFF" stroke-width="3.2" stroke-linecap="round"/>
  <rect x="68" y="48" width="21" height="6.5" rx="3.25" fill="${spec.barsHex}"/>
  <rect x="68" y="60" width="15" height="6.5" rx="3.25" fill="${spec.barsHex}"/>
</svg>`;
}

export function applyDynamicFavicon(spec: LogoVariantSpec): void {
  if (typeof document === 'undefined') return;
  const svg = buildLogoSvgMarkup(spec);
  const dataUri = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`;
  let link = document.querySelector<HTMLLinkElement>('link[rel="icon"]');
  if (!link) {
    link = document.createElement('link');
    link.rel = 'icon';
    document.head.appendChild(link);
  }
  link.type = 'image/svg+xml';
  link.href = dataUri;
}
