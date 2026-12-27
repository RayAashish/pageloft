import { getApiUrl } from './api-config';
import {
  DesktopOAuthRequest,
  DesktopOAuthResult,
  isTauriRuntime,
  registerTauriHostAdapter,
} from './platform-bridge';

function bytesToBase64Url(bytes: Uint8Array): string {
  let binary = '';
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

function randomBase64Url(byteLen: number): string {
  const buf = new Uint8Array(byteLen);
  crypto.getRandomValues(buf);
  return bytesToBase64Url(buf);
}

async function sha256Base64Url(input: string): Promise<string> {
  const encoded = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest('SHA-256', encoded);
  return bytesToBase64Url(new Uint8Array(digest));
}

function buildFilters(defaultFilename: string, mimeType: string) {
  const ext = defaultFilename.split('.').pop()?.toLowerCase();
  if (ext === 'pdf' || mimeType === 'application/pdf') {
    return [{ name: 'PDF Document', extensions: ['pdf'] }];
  }
  if (ext === 'md' || mimeType.includes('markdown')) {
    return [{ name: 'Markdown', extensions: ['md', 'markdown'] }];
  }
  if (ext === 'csv' || mimeType.includes('csv')) {
    return [{ name: 'CSV Spreadsheet', extensions: ['csv'] }];
  }
  if (ext === 'json' || mimeType.includes('json')) {
    return [{ name: 'JSON Backup', extensions: ['json'] }];
  }
  return undefined;
}

/**
 * Lazily wires native Tauri v2 dialogs, filesystem saves, OS external links,
 * window titles, and RFC 8252 loopback Google OAuth 2.0 + PKCE inside Desktop.
 */
export function initializeTauriHostAdapter(): void {
  if (!isTauriRuntime()) return;

  registerTauriHostAdapter({
    async saveBinaryFile(bytes: Uint8Array, defaultFilename: string, mimeType: string): Promise<boolean> {
      try {
        const [{ save }, { writeFile }] = await Promise.all([
          import('@tauri-apps/plugin-dialog'),
          import('@tauri-apps/plugin-fs'),
        ]);
        const targetPath = await save({
          defaultPath: defaultFilename,
          filters: buildFilters(defaultFilename, mimeType),
        });
        // User dismissed the native Save dialog: treat as handled so no duplicate Blob download runs
        if (!targetPath) return true;
        await writeFile(targetPath, bytes);
        return true;
      } catch (err) {
        console.warn('Tauri native save fallback triggered:', err);
        return false;
      }
    },

    async openExternalUrl(url: string): Promise<void> {
      const trimmed = (url || '').trim();
      if (!/^(https?:|mailto:)/i.test(trimmed)) return;
      try {
        const { openUrl } = await import('@tauri-apps/plugin-opener');
        await openUrl(trimmed);
      } catch {
        window.open(trimmed, '_blank', 'noopener,noreferrer');
      }
    },

    async setWindowTitle(title: string): Promise<void> {
      try {
        const { getCurrentWindow } = await import('@tauri-apps/api/window');
        await getCurrentWindow().setTitle(title);
      } catch {
        // Non-fatal
      }
    },

    async authorizeGoogleDesktop(opts: DesktopOAuthRequest): Promise<DesktopOAuthResult> {
      const [{ invoke }, { openUrl }] = await Promise.all([
        import('@tauri-apps/api/core'),
        import('@tauri-apps/plugin-opener'),
      ]);

      const codeVerifier = randomBase64Url(48);
      const codeChallenge = await sha256Base64Url(codeVerifier);
      const state = randomBase64Url(24);

      const loopback = await invoke<{ port: number; redirectUri: string }>('begin_desktop_oauth_loopback').catch(
        (err: unknown) => {
          throw new Error(
            err instanceof Error
              ? err.message
              : typeof err === 'string'
              ? err
              : 'Failed to start local OAuth callback listener.'
          );
        }
      );
      const authParams = new URLSearchParams({
        client_id: opts.clientId,
        redirect_uri: loopback.redirectUri,
        response_type: 'code',
        scope: opts.scopes,
        code_challenge: codeChallenge,
        code_challenge_method: 'S256',
        state,
        access_type: 'online',
        prompt: opts.prompt || 'select_account',
      });

      await openUrl(`https://accounts.google.com/o/oauth2/v2/auth?${authParams.toString()}`).catch(
        (err: unknown) => {
          throw new Error(
            err instanceof Error
              ? err.message
              : typeof err === 'string'
              ? err
              : 'Unable to open your default browser for Google Sign-In.'
          );
        }
      );

      const callback = await invoke<{ code: string; state: string }>('wait_desktop_oauth_callback', {
        expectedState: state,
      }).catch((err: unknown) => {
        throw new Error(
          err instanceof Error
            ? err.message
            : typeof err === 'string'
            ? err
            : 'Failed waiting for Google Sign-In callback.'
        );
      });

      const exchangeRes = await fetch(getApiUrl('/api/oauth/desktop-exchange'), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          code: callback.code,
          codeVerifier,
          redirectUri: loopback.redirectUri,
        }),
      });

      const exchangeData = (await exchangeRes.json().catch(() => ({}))) as {
        access_token?: string;
        expires_in?: number;
        error?: string;
      };
      if (!exchangeRes.ok || !exchangeData.access_token) {
        throw new Error(exchangeData.error || `Desktop OAuth token exchange failed (${exchangeRes.status}).`);
      }

      return {
        accessToken: exchangeData.access_token,
        expiresIn: exchangeData.expires_in ?? 3600,
      };
    },
  });
}
