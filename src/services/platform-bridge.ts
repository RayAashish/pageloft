import { Capacitor } from '@capacitor/core';

export type RuntimePlatform = 'tauri' | 'capacitor' | 'web';

export interface DesktopOAuthRequest {
  clientId: string;
  scopes: string;
  prompt?: string;
}

export interface DesktopOAuthResult {
  accessToken: string;
  expiresIn: number;
}

export interface TauriHostAdapter {
  saveBinaryFile?: (bytes: Uint8Array, defaultFilename: string, mimeType: string) => Promise<boolean>;
  openExternalUrl?: (url: string) => Promise<void>;
  setWindowTitle?: (title: string) => Promise<void>;
  authorizeGoogleDesktop?: (opts: DesktopOAuthRequest) => Promise<DesktopOAuthResult>;
}

let tauriHostAdapter: TauriHostAdapter | null = null;

/**
 * Allows a thin Tauri desktop wrapper (`src-tauri` entrypoint) to plug in native
 * file-save dialogs and shell openers without modifying any React components.
 */
export function registerTauriHostAdapter(adapter: TauriHostAdapter): void {
  tauriHostAdapter = adapter;
}

export function isTauriRuntime(): boolean {
  if (typeof window === 'undefined') return false;
  const win = window as unknown as Record<string, unknown>;
  return (
    Boolean(win.__TAURI_INTERNALS__ || win.__TAURI__) ||
    window.location.protocol === 'tauri:' ||
    window.location.hostname === 'tauri.localhost'
  );
}

export function isCapacitorRuntime(): boolean {
  return Capacitor.isNativePlatform();
}

export function detectRuntimePlatform(): RuntimePlatform {
  if (isTauriRuntime()) return 'tauri';
  if (isCapacitorRuntime()) return 'capacitor';
  return 'web';
}

export function getPlatformDisplayLabel(): string {
  switch (detectRuntimePlatform()) {
    case 'tauri':
      return 'Desktop (Tauri)';
    case 'capacitor':
      return 'Android App';
    case 'web':
    default:
      return 'Web App';
  }
}

async function toBlob(data: Uint8Array | Blob | string, mimeType: string): Promise<Blob> {
  if (data instanceof Blob) return data;
  if (typeof data === 'string') return new Blob([data], { type: mimeType });
  const copy = new Uint8Array(data.byteLength);
  copy.set(data);
  return new Blob([copy.buffer], { type: mimeType });
}

async function toUint8Array(data: Uint8Array | Blob | string): Promise<Uint8Array> {
  if (data instanceof Uint8Array) return data;
  if (typeof data === 'string') return new TextEncoder().encode(data);
  return new Uint8Array(await data.arrayBuffer());
}

/**
 * Cross-platform file download / save utility.
 * Uses Tauri native save adapter if registered, otherwise triggers standard Blob download
 * (which both modern browsers and Tauri's WebView handle natively).
 */
export async function saveBinaryFile(
  data: Uint8Array | Blob | string,
  filename: string,
  mimeType: string
): Promise<boolean> {
  if (isTauriRuntime() && tauriHostAdapter?.saveBinaryFile) {
    const bytes = await toUint8Array(data);
    const handled = await tauriHostAdapter.saveBinaryFile(bytes, filename, mimeType);
    if (handled) return true;
  }

  const blob = await toBlob(data, mimeType);
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  setTimeout(() => URL.revokeObjectURL(url), 1000);
  return true;
}

/**
 * Shares a file using Web Share API when supported (mobile/tablet/macOS Safari),
 * gracefully falling back to downloading the file cleanly on desktop browsers & Tauri.
 */
export async function shareOrDownloadFile(
  data: Uint8Array | Blob,
  filename: string,
  title: string,
  mimeType: string
): Promise<'shared' | 'downloaded'> {
  const blob = await toBlob(data, mimeType);
  if (typeof navigator !== 'undefined' && typeof navigator.share === 'function') {
    try {
      const file = new File([blob], filename, { type: mimeType });
      if (typeof navigator.canShare === 'function' && navigator.canShare({ files: [file] })) {
        await navigator.share({
          title,
          text: `Shared from PageLoft: ${title}`,
          files: [file],
        });
        return 'shared';
      }
    } catch (err: unknown) {
      if (err && typeof err === 'object' && 'name' in err && (err as { name: string }).name === 'AbortError') {
        throw err;
      }
      // Fall through to download
    }
  }

  await saveBinaryFile(blob, filename, mimeType);
  return 'downloaded';
}

export async function openExternalUrl(url: string): Promise<void> {
  if (isTauriRuntime() && tauriHostAdapter?.openExternalUrl) {
    await tauriHostAdapter.openExternalUrl(url);
    return;
  }
  if (typeof window !== 'undefined') {
    window.open(url, '_blank', 'noopener,noreferrer');
  }
}

export async function setHostWindowTitle(title: string): Promise<void> {
  if (typeof document !== 'undefined') {
    document.title = title;
  }
  if (isTauriRuntime() && tauriHostAdapter?.setWindowTitle) {
    await tauriHostAdapter.setWindowTitle(title);
  }
}

export async function runDesktopGoogleOAuth(opts: DesktopOAuthRequest): Promise<DesktopOAuthResult | null> {
  if (isTauriRuntime() && tauriHostAdapter?.authorizeGoogleDesktop) {
    return tauriHostAdapter.authorizeGoogleDesktop(opts);
  }
  return null;
}
