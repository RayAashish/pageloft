import React from 'react';
import { X, Sun, Moon, Eye, Sparkles, BookOpenCheck, RotateCcw } from 'lucide-react';
import { useSettingsStore } from '../../stores/settings-store';
import { LOGO_VARIANTS, resolveActiveLogoVariant } from '../../services/daily-logo-service';
import { getPlatformDisplayLabel } from '../../services/platform-bridge';
import { PageLoftLogo } from './PageLoftLogo';
import { ThemeMode } from '../../types';

interface Props {
  isOpen: boolean;
  onClose: () => void;
}

const THEMES: Array<{
  id: ThemeMode;
  title: string;
  subtitle: string;
  icon: React.ReactNode;
  previewBg: string;
  previewText: string;
}> = [
  {
    id: 'light',
    title: 'Light',
    subtitle: 'Crisp daylight paper',
    icon: <Sun className="w-4 h-4 text-amber-500" />,
    previewBg: 'bg-white border-gray-200',
    previewText: 'text-gray-900',
  },
  {
    id: 'dark',
    title: 'Dark',
    subtitle: 'Inverted dark canvas',
    icon: <Moon className="w-4 h-4 text-indigo-400" />,
    previewBg: 'bg-zinc-900 border-zinc-700',
    previewText: 'text-zinc-100',
  },
  {
    id: 'sepia',
    title: 'Eye-Care Reading',
    subtitle: 'Warm low-blue parchment',
    icon: <Eye className="w-4 h-4 text-amber-700" />,
    previewBg: 'bg-[#FBF0D9] border-[#DFCEB0]',
    previewText: 'text-[#433422]',
  },
];

export const AppearanceModal: React.FC<Props> = ({ isOpen, onClose }) => {
  const {
    settings,
    setTheme,
    setLogoAutoRotate,
    setLogoManualVariant,
    setResumeReadingPosition,
  } = useSettingsStore();

  if (!isOpen) return null;

  const activeSpec = resolveActiveLogoVariant(settings.logoAutoRotate, settings.logoManualVariant);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 backdrop-blur-sm p-3 sm:p-4">
      <div className="bg-white dark:bg-zinc-900 border border-gray-200 dark:border-zinc-800 rounded-2xl shadow-2xl max-w-lg w-full max-h-[90vh] overflow-y-auto animate-in fade-in zoom-in-95 duration-150">
        {/* Header */}
        <div className="flex items-center justify-between px-5 py-4 border-b border-gray-100 dark:border-zinc-800">
          <div className="flex items-center gap-3">
            <PageLoftLogo variant={activeSpec} size={36} />
            <div>
              <h3 className="font-bold text-gray-900 dark:text-zinc-100 text-sm">
                Appearance, Reading & Daily Logo
              </h3>
              <p className="text-[11px] text-gray-500 dark:text-zinc-400">
                {getPlatformDisplayLabel()} • Active emblem: {activeSpec.label}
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

        <div className="p-5 space-y-6">
          {/* Theme Mode Selector */}
          <section className="space-y-2.5">
            <div className="text-xs font-semibold uppercase tracking-wider text-gray-500 dark:text-zinc-400">
              Reading Theme
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
              {THEMES.map((t) => {
                const selected = settings.theme === t.id;
                return (
                  <button
                    key={t.id}
                    onClick={() => setTheme(t.id)}
                    className={`p-3 rounded-xl border text-left transition-all flex flex-col gap-1.5 ${
                      selected
                        ? 'ring-2 ring-amber-500 border-amber-500 shadow-sm'
                        : 'border-gray-200 dark:border-zinc-800 hover:border-amber-400/60'
                    } ${t.previewBg} ${t.previewText}`}
                  >
                    <div className="flex items-center justify-between">
                      {t.icon}
                      {selected && (
                        <span className="text-[10px] font-bold px-1.5 py-0.5 rounded bg-amber-500 text-white">
                          Active
                        </span>
                      )}
                    </div>
                    <div className="font-semibold text-xs">{t.title}</div>
                    <div className="text-[11px] opacity-75">{t.subtitle}</div>
                  </button>
                );
              })}
            </div>
          </section>

          {/* Daily Dynamic Logo Section */}
          <section className="space-y-3">
            <div className="flex items-center justify-between gap-3">
              <div>
                <div className="text-xs font-semibold uppercase tracking-wider text-gray-500 dark:text-zinc-400 flex items-center gap-1.5">
                  <Sparkles className="w-3.5 h-3.5 text-amber-500" />
                  <span>Daily Dynamic Logo (4 Colors)</span>
                </div>
                <p className="text-[11px] text-gray-500 dark:text-zinc-400 mt-0.5">
                  Rotates PageLoft navbar icon & browser favicon automatically every calendar day.
                </p>
              </div>
              <button
                onClick={() => setLogoAutoRotate(!settings.logoAutoRotate)}
                className={`px-3 py-1.5 rounded-xl text-xs font-semibold transition-all shrink-0 flex items-center gap-1.5 ${
                  settings.logoAutoRotate
                    ? 'bg-amber-500 text-white shadow-xs'
                    : 'bg-gray-100 dark:bg-zinc-800 text-gray-700 dark:text-zinc-300'
                }`}
              >
                <RotateCcw className="w-3.5 h-3.5" />
                <span>{settings.logoAutoRotate ? 'Auto Daily: ON' : 'Manual Pick'}</span>
              </button>
            </div>

            <div className="grid grid-cols-2 sm:grid-cols-4 gap-2.5">
              {LOGO_VARIANTS.map((variant) => {
                const isActive = activeSpec.id === variant.id;
                return (
                  <button
                    key={variant.id}
                    onClick={() => setLogoManualVariant(variant.id)}
                    className={`p-2.5 rounded-xl border flex flex-col items-center gap-2 transition-all ${
                      isActive
                        ? 'border-amber-500 bg-amber-50/50 dark:bg-amber-950/30 ring-2 ring-amber-500/40'
                        : 'border-gray-200 dark:border-zinc-800 hover:bg-gray-50 dark:hover:bg-zinc-800/50'
                    }`}
                  >
                    <PageLoftLogo variant={variant} size={44} />
                    <span className="text-[11px] font-medium text-gray-800 dark:text-zinc-200 text-center leading-tight">
                      {variant.label}
                    </span>
                  </button>
                );
              })}
            </div>
          </section>

          {/* Resume Page Behavior */}
          <section className="p-3.5 rounded-xl border border-gray-200 dark:border-zinc-800 bg-gray-50/70 dark:bg-zinc-950/40 flex items-center justify-between gap-3">
            <div className="flex items-start gap-2.5">
              <BookOpenCheck className="w-4 h-4 text-emerald-600 dark:text-emerald-400 mt-0.5 shrink-0" />
              <div>
                <div className="text-xs font-semibold text-gray-900 dark:text-zinc-100">
                  Resume PDF on Last Read Page
                </div>
                <p className="text-[11px] text-gray-500 dark:text-zinc-400">
                  When OFF, opening any book always starts cleanly from Page 1.
                </p>
              </div>
            </div>
            <button
              onClick={() => setResumeReadingPosition(!settings.resumeReadingPosition)}
              className={`px-3 py-1.5 rounded-xl text-xs font-semibold shrink-0 transition-colors ${
                settings.resumeReadingPosition
                  ? 'bg-emerald-600 text-white'
                  : 'bg-gray-200 dark:bg-zinc-800 text-gray-700 dark:text-zinc-300'
              }`}
            >
              {settings.resumeReadingPosition ? 'Resume: ON' : 'Start: Page 1'}
            </button>
          </section>
        </div>
      </div>
    </div>
  );
};
