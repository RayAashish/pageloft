import { isTauriRuntime, registerTauriHostAdapter } from './platform-bridge';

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
 * and window title updates strictly inside the Desktop shell.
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
  });
}
