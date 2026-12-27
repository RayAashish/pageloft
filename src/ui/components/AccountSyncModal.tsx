import React, { useState } from 'react';
import {
  X,
  Cloud,
  RefreshCw,
  LogOut,
  CheckCircle2,
  ShieldCheck,
  Loader2,
  AlertCircle,
  DownloadCloud,
} from 'lucide-react';
import {
  authorizeGoogleDrive,
  getInMemoryDriveAccessToken,
  getSavedGoogleAccount,
  performDriveFullSync,
  signOutGoogleDrive,
  GoogleAccountProfile,
  SyncSummary,
  GOOGLE_DESKTOP_CLIENT_ID,
  GOOGLE_WEB_CLIENT_ID,
} from '../../services/google-drive-sync';
import {
  InkflowSyncSummary,
  syncInkflowToPageLoft,
} from '../../services/inkflow-sync-service';
import { useSettingsStore } from '../../stores/settings-store';
import { useLibraryStore } from '../../stores/library-store';
import { useReaderStore } from '../../stores/reader-store';
import { useVocabStore } from '../../stores/vocab-store';
import { isTauriRuntime } from '../../services/platform-bridge';

function toErrorMessage(err: unknown, fallback: string): string {
  if (err instanceof Error && err.message.trim()) return err.message;
  if (typeof err === 'string' && err.trim()) return err;
  return fallback;
}

interface Props {
  isOpen: boolean;
  onClose: () => void;
  onAccountChanged?: (account: GoogleAccountProfile | null) => void;
}

export const AccountSyncModal: React.FC<Props> = ({ isOpen, onClose, onAccountChanged }) => {
  const { settings, setDriveAutoDownloadPdfs } = useSettingsStore();
  const { loadDocuments } = useLibraryStore();
  const { activeDocument, openDocument } = useReaderStore();
  const { loadVocab } = useVocabStore();

  const [account, setAccount] = useState<GoogleAccountProfile | null>(() => getSavedGoogleAccount());
  const [isSyncing, setIsSyncing] = useState(false);
  const [statusMessage, setStatusMessage] = useState<string>('');
  const [lastSummary, setLastSummary] = useState<SyncSummary | null>(null);
  const [inkflowSummary, setInkflowSummary] = useState<InkflowSyncSummary | null>(null);
  const [error, setError] = useState<string | null>(null);

  if (!isOpen) return null;

  const runSync = async (overrideToken?: string) => {
    setIsSyncing(true);
    setError(null);
    setStatusMessage('Preparing Google Drive & Inkflow sync...');
    try {
      let token = overrideToken || getInMemoryDriveAccessToken();
      if (!token) {
        const auth = await authorizeGoogleDrive('consent');
        token = auth.accessToken;
        setAccount(auth.account);
        onAccountChanged?.(auth.account);
      }

      const driveSummary = await performDriveFullSync({
        autoDownloadPdfs: settings.driveAutoDownloadPdfs,
        onStatus: setStatusMessage,
      });
      setLastSummary(driveSummary);

      try {
        const infSummary = await syncInkflowToPageLoft(token, {
          onStatus: setStatusMessage,
          activeDocumentId: activeDocument?.id,
          onActiveDocumentUpdated: (id) => void openDocument(id),
        });
        setInkflowSummary(infSummary);
      } catch (infErr: unknown) {
        // Keep Drive sync successful even if user doesn't have an Inkflow R2 vault on this email
        const infMsg = infErr instanceof Error ? infErr.message : '';
        if (infMsg.includes('EMAIL_NOT_ALLOWLISTED')) {
          setInkflowSummary(null);
        } else {
          console.warn('Inkflow bridge notice:', infErr);
        }
      }

      setStatusMessage('Sync completed (Drive + Inkflow notes up to date).');
      await Promise.all([loadDocuments(), loadVocab()]);
    } catch (err: unknown) {
      setError(toErrorMessage(err, 'Cloud sync failed.'));
      setStatusMessage('');
    } finally {
      setIsSyncing(false);
    }
  };

  const handleSignInAndSync = async () => {
    setIsSyncing(true);
    setError(null);
    setStatusMessage('Opening Google Sign-In...');
    try {
      const auth = await authorizeGoogleDrive('consent');
      setAccount(auth.account);
      onAccountChanged?.(auth.account);
      await runSync(auth.accessToken);
    } catch (err: unknown) {
      setError(toErrorMessage(err, 'Failed to connect Google account.'));
      setStatusMessage('');
      setIsSyncing(false);
    }
  };

  const handleSignOut = () => {
    signOutGoogleDrive();
    setAccount(null);
    setLastSummary(null);
    setInkflowSummary(null);
    setStatusMessage('');
    setError(null);
    onAccountChanged?.(null);
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 backdrop-blur-sm p-3 sm:p-4">
      <div className="bg-white dark:bg-zinc-900 border border-gray-200 dark:border-zinc-800 rounded-2xl shadow-2xl max-w-md w-full overflow-hidden animate-in fade-in zoom-in-95 duration-150">
        {/* Header */}
        <div className="flex items-center justify-between px-5 py-4 border-b border-gray-100 dark:border-zinc-800">
          <div className="flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-xl bg-sky-500 text-white flex items-center justify-center">
              <Cloud className="w-4 h-4" />
            </div>
            <div>
              <h3 className="font-bold text-gray-900 dark:text-zinc-100 text-sm">
                PageLoft Cloud & Inkflow Sync
              </h3>
              <p className="text-[11px] text-gray-500 dark:text-zinc-400">
                Google Drive AppData + Read-Only Inkflow PDF Bridge
              </p>
            </div>
          </div>
          <button
            onClick={onClose}
            className="p-1.5 rounded-lg text-gray-400 hover:text-gray-700 dark:hover:text-zinc-200 hover:bg-gray-100 dark:hover:bg-zinc-800"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="p-5 space-y-4">
          {account ? (
            <div className="p-3.5 rounded-xl bg-sky-50/70 dark:bg-sky-950/30 border border-sky-200 dark:border-sky-900/60 flex items-center justify-between gap-3">
              <div className="flex items-center gap-3 min-w-0">
                {account.picture ? (
                  <img
                    src={account.picture}
                    alt={account.name}
                    className="w-10 h-10 rounded-full border border-white shadow-xs shrink-0"
                  />
                ) : (
                  <div className="w-10 h-10 rounded-full bg-sky-600 text-white font-bold flex items-center justify-center text-sm shrink-0">
                    {account.name.charAt(0).toUpperCase()}
                  </div>
                )}
                <div className="min-w-0">
                  <div className="font-semibold text-xs text-gray-900 dark:text-zinc-100 truncate">
                    {account.name}
                  </div>
                  <div className="text-[11px] text-gray-500 dark:text-zinc-400 truncate">
                    {account.email}
                  </div>
                </div>
              </div>
              <button
                onClick={handleSignOut}
                title="Disconnect Google Account (keeps all local files)"
                className="p-2 rounded-lg text-gray-500 hover:text-red-600 hover:bg-white dark:hover:bg-zinc-800 transition-colors shrink-0"
              >
                <LogOut className="w-4 h-4" />
              </button>
            </div>
          ) : (
            <div className="p-4 rounded-xl bg-emerald-50/60 dark:bg-emerald-950/20 border border-emerald-200 dark:border-emerald-900/50 space-y-2">
              <div className="flex items-center gap-2 text-emerald-700 dark:text-emerald-300 font-semibold text-xs">
                <ShieldCheck className="w-4 h-4" />
                <span>Local Guest Mode Active (No Account Required)</span>
              </div>
              <p className="text-[11px] text-gray-600 dark:text-zinc-400 leading-relaxed">
                Sign in with the same Google account used in <strong>Inkflow</strong> to sync your Inkflow
                notebooks into a read-safe <code className="font-mono">Inkflow</code> PDF folder automatically, alongside PageLoft Google Drive sync.
              </p>
            </div>
          )}

          {/* Auto-download Drive PDFs toggle */}
          <div className="p-3 rounded-xl border border-gray-200 dark:border-zinc-800 flex items-center justify-between gap-3">
            <div className="flex items-start gap-2.5">
              <DownloadCloud className="w-4 h-4 text-sky-500 mt-0.5 shrink-0" />
              <div>
                <div className="text-xs font-medium text-gray-800 dark:text-zinc-200">
                  Auto-download remote PDFs
                </div>
                <p className="text-[11px] text-gray-500 dark:text-zinc-400">
                  When OFF, remote PDFs download on-demand when clicked.
                </p>
              </div>
            </div>
            <button
              onClick={() => setDriveAutoDownloadPdfs(!settings.driveAutoDownloadPdfs)}
              className={`px-2.5 py-1 rounded-lg text-xs font-semibold shrink-0 transition-colors ${
                settings.driveAutoDownloadPdfs
                  ? 'bg-sky-600 text-white'
                  : 'bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-300'
              }`}
            >
              {settings.driveAutoDownloadPdfs ? 'ON' : 'On-Demand'}
            </button>
          </div>

          {statusMessage && (
            <div className="p-2.5 rounded-xl bg-gray-50 dark:bg-zinc-800 text-xs text-gray-700 dark:text-zinc-300 flex items-center gap-2">
              {isSyncing ? (
                <Loader2 className="w-3.5 h-3.5 animate-spin text-sky-500 shrink-0" />
              ) : (
                <CheckCircle2 className="w-3.5 h-3.5 text-emerald-500 shrink-0" />
              )}
              <span>{statusMessage}</span>
            </div>
          )}

          {(lastSummary || inkflowSummary) && (
            <div className="space-y-2">
              {lastSummary && (
                <div className="grid grid-cols-3 gap-2 text-center text-[11px]">
                  <div className="p-2 rounded-lg bg-gray-50 dark:bg-zinc-800/80">
                    <div className="font-bold text-gray-900 dark:text-zinc-100">{lastSummary.totalFolders}</div>
                    <div className="text-gray-500">Folders</div>
                  </div>
                  <div className="p-2 rounded-lg bg-gray-50 dark:bg-zinc-800/80">
                    <div className="font-bold text-gray-900 dark:text-zinc-100">{lastSummary.totalDocs}</div>
                    <div className="text-gray-500">Drive Books</div>
                  </div>
                  <div className="p-2 rounded-lg bg-gray-50 dark:bg-zinc-800/80">
                    <div className="font-bold text-gray-900 dark:text-zinc-100">{lastSummary.totalVocab}</div>
                    <div className="text-gray-500">Vocab Terms</div>
                  </div>
                </div>
              )}
              {inkflowSummary && (
                <div className="p-2.5 rounded-xl bg-blue-50/70 dark:bg-blue-950/30 border border-blue-200 dark:border-blue-900/50 text-[11px] text-blue-800 dark:text-blue-300 flex items-center justify-between">
                  <span>
                    <strong>Inkflow Folder:</strong> {inkflowSummary.totalNotebooks} notebook(s) ({inkflowSummary.updatedNotebooks} updated)
                  </span>
                  <span className="font-mono">rev {inkflowSummary.currentRev}</span>
                </div>
              )}
            </div>
          )}

          {error && (
            <div className="p-3 rounded-xl bg-red-50 dark:bg-red-950/30 border border-red-200 dark:border-red-900/50 text-xs text-red-700 dark:text-red-300 space-y-1">
              <div className="flex items-center gap-1.5 font-semibold">
                <AlertCircle className="w-3.5 h-3.5 shrink-0" />
                <span>Sync Notice</span>
              </div>
              <p className="leading-relaxed">{error}</p>
              <p className="text-[10px] opacity-80">
                {isTauriRuntime() ? (
                  <>
                    Desktop OAuth uses Client ID <code className="font-mono">{GOOGLE_DESKTOP_CLIENT_ID.slice(0, 18)}...</code> via your default browser and <code className="font-mono">127.0.0.1</code> loopback.
                  </>
                ) : (
                  <>
                    Origin <code className="font-mono">{typeof window !== 'undefined' ? window.location.origin : ''}</code> must be allowlisted under Web Client ID <code className="font-mono">{GOOGLE_WEB_CLIENT_ID.slice(0, 18)}...</code>.
                  </>
                )}
              </p>
            </div>
          )}

          {isTauriRuntime() && !account && !error && (
            <div className="p-2.5 rounded-xl bg-sky-50/70 dark:bg-sky-950/20 border border-sky-200 dark:border-sky-900/40 text-[11px] text-sky-800 dark:text-sky-300 leading-relaxed">
              <strong>Desktop Sign-In:</strong> Clicking <strong>Sign in with Google</strong> opens your default browser using secure OAuth 2.0 + PKCE loopback (<code className="font-mono">127.0.0.1</code>) to sync both Google Drive and Inkflow notes.
            </div>
          )}

          <div className="flex items-center justify-end gap-2 pt-1">
            <button
              onClick={onClose}
              className="px-3.5 py-2 rounded-xl text-xs font-medium text-gray-600 dark:text-zinc-300 hover:bg-gray-100 dark:hover:bg-zinc-800"
            >
              {account ? 'Close' : 'Continue Offline'}
            </button>
            {account ? (
              <button
                onClick={() => void runSync()}
                disabled={isSyncing}
                className="flex items-center gap-1.5 px-4 py-2 rounded-xl bg-sky-600 hover:bg-sky-700 text-white text-xs font-semibold shadow-xs disabled:opacity-50"
              >
                <RefreshCw className={`w-3.5 h-3.5 ${isSyncing ? 'animate-spin' : ''}`} />
                <span>{isSyncing ? 'Syncing...' : 'Sync Drive & Inkflow'}</span>
              </button>
            ) : (
              <button
                onClick={() => void handleSignInAndSync()}
                disabled={isSyncing}
                className="flex items-center gap-1.5 px-4 py-2 rounded-xl bg-gray-900 dark:bg-white text-white dark:text-zinc-900 hover:opacity-90 text-xs font-semibold shadow-xs disabled:opacity-50"
              >
                <Cloud className="w-3.5 h-3.5" />
                <span>Sign in with Google</span>
              </button>
            )}
          </div>
        </div>
      </div>
    </div>
  );
};
