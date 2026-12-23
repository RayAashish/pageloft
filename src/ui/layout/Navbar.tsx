import React, { useState, useEffect } from 'react';
import {
  Sun,
  Moon,
  Eye,
  ArrowLeft,
  HelpCircle,
  Bookmark,
  Languages,
  Download,
  Flame,
  Sparkles,
  Search,
  Cloud,
  BookOpenCheck,
} from 'lucide-react';
import { useReaderStore } from '../../stores/reader-store';
import { useSettingsStore } from '../../stores/settings-store';
import { useVocabStore } from '../../stores/vocab-store';
import { KeyboardShortcutsModal } from '../components/KeyboardShortcutsModal';
import { VocabNotebookModal } from '../vocab/VocabNotebookModal';
import { ExportModal } from '../export/ExportModal';
import { FlashcardReviewModal } from '../flashcards/FlashcardReviewModal';
import { ReadingInsightsModal } from '../insights/ReadingInsightsModal';
import { GlobalSearchModal } from '../search/GlobalSearchModal';
import { AppearanceModal } from '../components/AppearanceModal';
import { AccountSyncModal } from '../components/AccountSyncModal';
import { PageLoftLogo } from '../components/PageLoftLogo';
import { isCardDueForReview } from '../../reader-core/srs/sm2';
import { insightsService } from '../../services/insights-service';
import { resolveActiveLogoVariant } from '../../services/daily-logo-service';
import { getSavedGoogleAccount, GoogleAccountProfile } from '../../services/google-drive-sync';
import { TargetLanguage, ReadingStatsRecord, DEFAULT_STATS } from '../../types';

export const Navbar: React.FC = () => {
  const { activeDocument, closeDocument } = useReaderStore();
  const { settings, setTheme, setTargetLanguage, setResumeReadingPosition } = useSettingsStore();
  const { vocabEntries, loadVocab } = useVocabStore();

  const [showShortcuts, setShowShortcuts] = useState(false);
  const [showVocabModal, setShowVocabModal] = useState(false);
  const [showExportModal, setShowExportModal] = useState(false);
  const [showFlashcards, setShowFlashcards] = useState(false);
  const [showInsights, setShowInsights] = useState(false);
  const [showGlobalSearch, setShowGlobalSearch] = useState(false);
  const [showAppearance, setShowAppearance] = useState(false);
  const [showAccountSync, setShowAccountSync] = useState(false);
  const [googleAccount, setGoogleAccount] = useState<GoogleAccountProfile | null>(() =>
    getSavedGoogleAccount()
  );
  const [stats, setStats] = useState<ReadingStatsRecord>(DEFAULT_STATS);

  useEffect(() => {
    loadVocab();
    insightsService.getStats().then(setStats);
  }, [loadVocab]);

  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault();
        setShowGlobalSearch((prev) => !prev);
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, []);

  const dueCardsCount = vocabEntries.filter((v) => isCardDueForReview(v.srsState)).length;
  const activeLogo = resolveActiveLogoVariant(settings.logoAutoRotate, settings.logoManualVariant);

  const cycleLanguage = () => {
    const langs: TargetLanguage[] = ['both', 'hi', 'ne'];
    const currentIdx = langs.indexOf(settings.targetLanguage);
    const nextLang = langs[(currentIdx + 1) % langs.length];
    setTargetLanguage(nextLang);
  };

  const getLangBadge = () => {
    switch (settings.targetLanguage) {
      case 'hi':
        return 'EN ⇄ HI';
      case 'ne':
        return 'EN ⇄ NE';
      case 'both':
      default:
        return 'EN ⇄ HI/NE';
    }
  };

  return (
    <>
      <header className="min-h-14 pt-[env(safe-area-inset-top,0px)] border-b border-gray-200 dark:border-zinc-800 bg-white/95 dark:bg-zinc-900/95 backdrop-blur-md sticky top-0 z-40 px-2.5 sm:px-4 flex items-center justify-between gap-2 transition-colors">
        {/* Left Section: Daily PageLoft Logo or Back to Library */}
        <div className="flex items-center gap-2 sm:gap-3 min-w-0">
          {activeDocument ? (
            <button
              onClick={closeDocument}
              className="flex items-center gap-1.5 px-2.5 py-1.5 text-xs font-semibold text-gray-700 dark:text-zinc-200 hover:bg-gray-100 dark:hover:bg-zinc-800 rounded-xl transition-colors shrink-0"
              title="Return to Library"
            >
              <ArrowLeft className="w-4 h-4" />
              <span className="hidden xs:inline sm:inline">Library</span>
            </button>
          ) : (
            <button
              onClick={() => setShowAppearance(true)}
              title="Customize Theme & Daily Dynamic Logo"
              className="flex items-center gap-2 rounded-xl pr-1.5 py-0.5 hover:bg-gray-100/80 dark:hover:bg-zinc-800/80 transition-colors shrink-0"
            >
              <PageLoftLogo variant={activeLogo} size={32} />
              <span className="font-bold text-base tracking-tight text-gray-900 dark:text-zinc-100">
                PageLoft
              </span>
              <span className="hidden md:inline-flex text-[10px] uppercase tracking-wider font-semibold px-1.5 py-0.5 rounded bg-amber-100 dark:bg-amber-950 text-amber-800 dark:text-amber-300 border border-amber-200 dark:border-amber-800">
                EN ⇄ HI/NE
              </span>
            </button>
          )}

          {activeDocument && (
            <div className="flex items-center gap-2 min-w-0 pl-2 border-l border-gray-200 dark:border-zinc-800">
              <span className="text-[10px] uppercase font-bold px-1.5 py-0.5 rounded bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-400 shrink-0">
                {String(activeDocument.metadata?.sourceFormat || activeDocument.type).toUpperCase()}
              </span>
              <h2
                className="text-xs sm:text-sm font-semibold text-gray-800 dark:text-zinc-200 truncate max-w-[130px] sm:max-w-[260px] md:max-w-md"
                title={activeDocument.title}
              >
                {activeDocument.title}
              </h2>
            </div>
          )}
        </div>

        {/* Right Section (Responsive compact on 5" phone -> rich toolbar on tablets/desktop) */}
        <div className="flex items-center gap-1 sm:gap-1.5 shrink-0">
          {/* Universal Search (Cmd+K) */}
          <button
            onClick={() => setShowGlobalSearch(true)}
            title="Global Search (Cmd+K)"
            className="flex items-center gap-1.5 px-2 py-1.5 text-xs font-medium text-gray-600 dark:text-zinc-300 hover:bg-gray-100 dark:hover:bg-zinc-800 rounded-lg transition-colors border border-gray-200 dark:border-zinc-800"
          >
            <Search className="w-3.5 h-3.5 text-gray-400" />
            <span className="hidden lg:inline text-[11px] text-gray-400">Search</span>
            <kbd className="hidden xl:inline text-[10px] font-mono px-1 rounded bg-gray-100 dark:bg-zinc-800 text-gray-400">
              ⌘K
            </kbd>
          </button>

          {/* Resume vs Start Page 1 Toggle */}
          <button
            onClick={() => setResumeReadingPosition(!settings.resumeReadingPosition)}
            title={
              settings.resumeReadingPosition
                ? 'Resume ON: Opening books jumps back to your last read page'
                : 'Start Page 1: Opening any book starts at Page 1'
            }
            className={`hidden sm:flex items-center gap-1 px-2 py-1 rounded-lg text-[11px] font-semibold border transition-colors ${
              settings.resumeReadingPosition
                ? 'bg-emerald-50 dark:bg-emerald-950/50 text-emerald-700 dark:text-emerald-300 border-emerald-200 dark:border-emerald-800/70'
                : 'bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-300 border-gray-200 dark:border-zinc-700'
            }`}
          >
            <BookOpenCheck className="w-3.5 h-3.5" />
            <span className="hidden lg:inline">
              {settings.resumeReadingPosition ? 'Resume: ON' : 'Start: Page 1'}
            </span>
          </button>

          {/* Google Drive Cloud Sync / Guest Mode Pill */}
          <button
            onClick={() => setShowAccountSync(true)}
            title={
              googleAccount
                ? `Cloud Sync: ${googleAccount.email}`
                : 'Local Guest Mode — Click to sign in with Google Drive Sync'
            }
            className={`flex items-center gap-1.5 px-2 py-1 rounded-lg text-[11px] font-semibold border transition-colors ${
              googleAccount
                ? 'bg-sky-50 dark:bg-sky-950/50 text-sky-700 dark:text-sky-300 border-sky-200 dark:border-sky-800'
                : 'bg-gray-100 dark:bg-zinc-800 text-gray-600 dark:text-zinc-300 border-gray-200 dark:border-zinc-700 hover:bg-gray-200 dark:hover:bg-zinc-700'
            }`}
          >
            <Cloud className="w-3.5 h-3.5" />
            <span className="hidden md:inline">
              {googleAccount ? 'Synced' : 'Local'}
            </span>
          </button>

          {/* Target Language Switcher Toggle */}
          <button
            onClick={cycleLanguage}
            title={`Active Lookup Language: ${settings.targetLanguage} (Click to switch)`}
            className="hidden md:flex items-center gap-1 px-2 py-1 rounded-lg text-[11px] font-semibold bg-amber-50 dark:bg-amber-950/60 text-amber-800 dark:text-amber-300 border border-amber-200 dark:border-amber-800/80 hover:bg-amber-100 transition-colors"
          >
            <Languages className="w-3.5 h-3.5" />
            <span>{getLangBadge()}</span>
          </button>

          {/* Vocabulary Notebook */}
          <button
            onClick={() => setShowVocabModal(true)}
            title="Open Vocabulary Notebook"
            className="flex items-center gap-1 px-1.5 sm:px-2 py-1 text-xs font-medium text-gray-700 dark:text-zinc-300 hover:bg-gray-100 dark:hover:bg-zinc-800 rounded-lg transition-colors"
          >
            <Bookmark className="w-4 h-4 text-amber-500 fill-amber-500/20" />
            <span className="hidden lg:inline">Notebook</span>
            {vocabEntries.length > 0 && (
              <span className="px-1.5 py-0.2 rounded-full bg-amber-500 text-white font-bold text-[10px]">
                {vocabEntries.length}
              </span>
            )}
          </button>

          {/* Flashcards SM-2 Review */}
          <button
            onClick={() => setShowFlashcards(true)}
            title="Flashcard Review (Spaced Repetition)"
            className="hidden sm:flex items-center gap-1 px-2 py-1 text-xs font-medium text-gray-700 dark:text-zinc-300 hover:bg-gray-100 dark:hover:bg-zinc-800 rounded-lg transition-colors"
          >
            <Sparkles className="w-4 h-4 text-amber-500" />
            <span className="hidden lg:inline">Cards</span>
            {dueCardsCount > 0 && (
              <span className="px-1.5 py-0.2 rounded-full bg-emerald-500 text-white font-bold text-[10px]">
                {dueCardsCount}
              </span>
            )}
          </button>

          {/* Streak */}
          <button
            onClick={() => setShowInsights(true)}
            title="Reading Streaks & Insights"
            className="hidden md:flex items-center gap-1 px-2 py-1 text-xs font-semibold text-orange-600 dark:text-orange-400 bg-orange-50 dark:bg-orange-950/40 rounded-lg border border-orange-200 dark:border-orange-900/60 hover:bg-orange-100 transition-colors"
          >
            <Flame className="w-3.5 h-3.5 fill-current" />
            <span>{stats.currentStreakDays}d</span>
          </button>

          {/* Export Annotated PDF / Notes */}
          {activeDocument && (
            <button
              onClick={() => setShowExportModal(true)}
              title="Download / Share Annotated PDF, Notes & Flashcards"
              className="flex items-center gap-1 px-2 py-1 text-xs font-semibold text-amber-700 dark:text-amber-300 bg-amber-50 dark:bg-amber-950/40 border border-amber-200 dark:border-amber-900/60 hover:bg-amber-100 rounded-lg transition-colors"
            >
              <Download className="w-3.5 h-3.5" />
              <span className="hidden md:inline">Export</span>
            </button>
          )}

          {/* Tri-Mode Theme Switcher */}
          <div className="flex items-center bg-gray-100 dark:bg-zinc-800 p-0.5 rounded-lg border border-gray-200 dark:border-zinc-700/60">
            <button
              onClick={() => setTheme('light')}
              title="Light Theme"
              className={`p-1 sm:p-1.5 rounded-md transition-all ${
                settings.theme === 'light'
                  ? 'bg-white text-amber-600 shadow-xs'
                  : 'text-gray-500 dark:text-zinc-400 hover:text-gray-900 dark:hover:text-zinc-100'
              }`}
            >
              <Sun className="w-3.5 h-3.5 sm:w-4 sm:h-4" />
            </button>
            <button
              onClick={() => setTheme('sepia')}
              title="Eye-Care Reading Theme (Warm Sepia)"
              className={`p-1 sm:p-1.5 rounded-md transition-all ${
                settings.theme === 'sepia'
                  ? 'bg-amber-100 text-amber-900 shadow-xs'
                  : 'text-gray-500 dark:text-zinc-400 hover:text-gray-900 dark:hover:text-zinc-100'
              }`}
            >
              <Eye className="w-3.5 h-3.5 sm:w-4 sm:h-4" />
            </button>
            <button
              onClick={() => setTheme('dark')}
              title="Dark Theme"
              className={`p-1 sm:p-1.5 rounded-md transition-all ${
                settings.theme === 'dark'
                  ? 'bg-zinc-700 text-amber-400 shadow-xs'
                  : 'text-gray-500 dark:text-zinc-400 hover:text-gray-900 dark:hover:text-zinc-100'
              }`}
            >
              <Moon className="w-3.5 h-3.5 sm:w-4 sm:h-4" />
            </button>
          </div>

          <button
            onClick={() => setShowShortcuts(true)}
            title="Keyboard shortcuts (?)"
            className="hidden sm:block p-1.5 text-gray-500 dark:text-zinc-400 hover:text-gray-800 dark:hover:text-zinc-200 hover:bg-gray-100 dark:hover:bg-zinc-800 rounded-lg transition-colors"
          >
            <HelpCircle className="w-4 h-4" />
          </button>
        </div>
      </header>

      <KeyboardShortcutsModal isOpen={showShortcuts} onClose={() => setShowShortcuts(false)} />
      <VocabNotebookModal isOpen={showVocabModal} onClose={() => setShowVocabModal(false)} />
      <ExportModal isOpen={showExportModal} onClose={() => setShowExportModal(false)} />
      <FlashcardReviewModal isOpen={showFlashcards} onClose={() => setShowFlashcards(false)} />
      <ReadingInsightsModal isOpen={showInsights} onClose={() => setShowInsights(false)} />
      <GlobalSearchModal isOpen={showGlobalSearch} onClose={() => setShowGlobalSearch(false)} />
      <AppearanceModal isOpen={showAppearance} onClose={() => setShowAppearance(false)} />
      <AccountSyncModal
        isOpen={showAccountSync}
        onClose={() => setShowAccountSync(false)}
        onAccountChanged={setGoogleAccount}
      />
    </>
  );
};
