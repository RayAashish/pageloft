import { create } from 'zustand';
import {
  ThemeMode,
  FontSize,
  FontFamily,
  TargetLanguage,
  LogoVariantId,
  ReaderSettingsRecord,
  DEFAULT_SETTINGS,
} from '../types';
import { settingsRepository } from '../storage';
import { themeService } from '../services/theme-service';
import { applyDynamicFavicon, resolveActiveLogoVariant } from '../services/daily-logo-service';

interface SettingsState {
  settings: ReaderSettingsRecord;
  isLoading: boolean;
  loadSettings: () => Promise<void>;
  setTheme: (theme: ThemeMode) => Promise<void>;
  setFontSize: (fontSize: FontSize) => Promise<void>;
  setFontFamily: (fontFamily: FontFamily) => Promise<void>;
  setTargetLanguage: (language: TargetLanguage) => Promise<void>;
  setResumeReadingPosition: (enabled: boolean) => Promise<void>;
  setRecentBooksLimit: (limit: number) => Promise<void>;
  setLogoAutoRotate: (enabled: boolean) => Promise<void>;
  setLogoManualVariant: (variant: LogoVariantId) => Promise<void>;
  setDriveAutoDownloadPdfs: (enabled: boolean) => Promise<void>;
}

function syncLogoFavicon(settings: ReaderSettingsRecord): void {
  const spec = resolveActiveLogoVariant(settings.logoAutoRotate, settings.logoManualVariant);
  applyDynamicFavicon(spec);
}

export const useSettingsStore = create<SettingsState>((set, get) => ({
  settings: DEFAULT_SETTINGS,
  isLoading: true,

  loadSettings: async () => {
    try {
      const stored = await settingsRepository.getSettings();
      themeService.applyTheme(stored.theme);
      syncLogoFavicon(stored);
      set({ settings: stored, isLoading: false });
    } catch (err) {
      console.error('Failed to load settings:', err);
      set({ isLoading: false });
    }
  },

  setTheme: async (theme: ThemeMode) => {
    themeService.applyTheme(theme);
    set((state) => ({ settings: { ...state.settings, theme } }));
    await settingsRepository.updateSettings({ theme });
  },

  setFontSize: async (fontSize: FontSize) => {
    set((state) => ({ settings: { ...state.settings, fontSize } }));
    await settingsRepository.updateSettings({ fontSize });
  },

  setFontFamily: async (fontFamily: FontFamily) => {
    set((state) => ({ settings: { ...state.settings, fontFamily } }));
    await settingsRepository.updateSettings({ fontFamily });
  },

  setTargetLanguage: async (targetLanguage: TargetLanguage) => {
    set((state) => ({ settings: { ...state.settings, targetLanguage } }));
    await settingsRepository.updateSettings({ targetLanguage });
  },

  setResumeReadingPosition: async (resumeReadingPosition: boolean) => {
    set((state) => ({ settings: { ...state.settings, resumeReadingPosition } }));
    await settingsRepository.updateSettings({ resumeReadingPosition });
  },

  setRecentBooksLimit: async (limit: number) => {
    const recentBooksLimit = Math.min(50, Math.max(1, Math.round(limit)));
    set((state) => ({ settings: { ...state.settings, recentBooksLimit } }));
    await settingsRepository.updateSettings({ recentBooksLimit });
  },

  setLogoAutoRotate: async (logoAutoRotate: boolean) => {
    const next = { ...get().settings, logoAutoRotate };
    syncLogoFavicon(next);
    set({ settings: next });
    await settingsRepository.updateSettings({ logoAutoRotate });
  },

  setLogoManualVariant: async (logoManualVariant: LogoVariantId) => {
    const next = { ...get().settings, logoAutoRotate: false, logoManualVariant };
    syncLogoFavicon(next);
    set({ settings: next });
    await settingsRepository.updateSettings({ logoAutoRotate: false, logoManualVariant });
  },

  setDriveAutoDownloadPdfs: async (driveAutoDownloadPdfs: boolean) => {
    set((state) => ({ settings: { ...state.settings, driveAutoDownloadPdfs } }));
    await settingsRepository.updateSettings({ driveAutoDownloadPdfs });
  },
}));
