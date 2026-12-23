import { TargetLanguage } from './lookup';

export type ThemeMode = 'light' | 'dark' | 'sepia';
export type FontSize = 'sm' | 'base' | 'lg' | 'xl';
export type FontFamily = 'sans' | 'serif' | 'mono';
export type LogoVariantId = 'coral' | 'green' | 'blue' | 'magenta';

export interface ReaderSettingsRecord {
  id: string; // 'current_settings'
  theme: ThemeMode;
  fontSize: FontSize;
  fontFamily: FontFamily;
  targetLanguage: TargetLanguage;
  neverTranslateTerms: string[];
  autoFlashcardOnSave: boolean;
  bilingualModeEnabled: boolean;
  resumeReadingPosition: boolean;
  recentBooksLimit: number; // 1..50, default 7
  logoAutoRotate: boolean;
  logoManualVariant: LogoVariantId;
  driveAutoDownloadPdfs: boolean;
  updatedAt: string;
}

export const DEFAULT_SETTINGS: ReaderSettingsRecord = {
  id: 'current_settings',
  theme: 'light',
  fontSize: 'base',
  fontFamily: 'sans',
  targetLanguage: 'both',
  neverTranslateTerms: ['thread', 'API', 'heap', 'stack', 'pointer', 'callback', 'mutex', 'DOM'],
  autoFlashcardOnSave: true,
  bilingualModeEnabled: false,
  resumeReadingPosition: true,
  recentBooksLimit: 7,
  logoAutoRotate: true,
  logoManualVariant: 'coral',
  driveAutoDownloadPdfs: false,
  updatedAt: new Date().toISOString(),
};
