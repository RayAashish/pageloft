import { Capacitor } from '@capacitor/core';
import { isTauriRuntime } from './platform-bridge';

const envOrigin =
  (typeof import.meta !== 'undefined' &&
    (import.meta as unknown as { env?: Record<string, string | undefined> }).env?.VITE_PAGELOFT_API_ORIGIN) ||
  '';

export const PRODUCTION_API_ORIGIN = envOrigin || 'https://pageloft-bay.vercel.app';

/**
 * Returns the fully qualified API URL based on the current runtime platform.
 * - On Vercel / local Vite dev / Express (`npm start`), returns relative `/api/...`.
 * - Inside native Android/iOS Capacitor or future Tauri Desktop builds, directs API calls
 *   to the live PageLoft Vercel origin (or VITE_PAGELOFT_API_ORIGIN if customized).
 */
export function getApiUrl(path: string): string {
  const cleanPath = path.startsWith('/') ? path : `/${path}`;

  const isLocalDevServer =
    typeof window !== 'undefined' &&
    (window.location.port === '5180' || window.location.port === '3050');

  const isNative =
    Capacitor.isNativePlatform() ||
    isTauriRuntime() ||
    (typeof window !== 'undefined' &&
      (window.location.protocol === 'capacitor:' ||
        window.location.protocol === 'file:' ||
        (window.location.hostname === 'localhost' && !isLocalDevServer)));

  if (isNative) {
    return `${PRODUCTION_API_ORIGIN}${cleanPath}`;
  }

  return cleanPath;
}
