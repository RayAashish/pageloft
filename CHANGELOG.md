# Changelog

All notable releases and architectural milestones for **PageLoft** are documented in this file.

## [4.0.0-web] - 2026-12-23 (Web & Tauri-Ready Release)

### Added
- **Live Vercel Web Hosting (`https://pageloft-bay.vercel.app`) & Tauri Desktop Readiness:**
  - Engineered `src/services/platform-bridge.ts`, `vite.config.ts`, `desktop/tauri.conf.example.json`, and client-side translation fallback in `LookupService` so the same codebase builds for Vercel Web PWA and Tauri 2.0 Desktop.
  - Added `.vercelignore` to isolate the lightweight web bundle from `android/` and desktop scaffolding.
- **Universal Client-Side File-to-PDF Engine (`document-converter.ts`):** Converts `.md`, `.docx`, `.doc`, `.rtf`, DRM-free Apple Books (`.ibooks`, `.epub`), `.html`, `.txt`/code files, and images cleanly into paginated A4 PDFs using `pdf-lib` and `jszip`.
- **Annotated PDF Download & Share (`pdf-export-service.ts`, `ExportModal.tsx`):** Bakes vector ink strokes, highlights, underlines, and notes into portable PDFs (**Current Page**, **Annotated Pages**, or **Entire Book**) with Web Share API & native download support.
- **Optional Google Drive Sync (`google-drive-sync.ts`, `AccountSyncModal.tsx`):** Cross-device `appDataFolder` sync sharing `pageloft_manifest_v1.json` schema with PageLoft Android, while keeping Local Guest Mode enabled by default.
- **Daily Dynamic Logos, Tri-Mode Themes, Folders & `Recent (1–50)`:** Added 4 daily-rotating SVGs + live dynamic browser favicon, Eye-Care sepia paper filters + Dark PDF inversion/ink contrast adaptation, hierarchical Study Folders, customizable Recent limit (`1–50`, default `7`), and `Resume: ON / Start: Page 1` toggle.

## [4.0.0] - 2026-12-23 (`pageloft-v4.0` Android Release)

### Added
- **Standalone Git Repository & CI/CD**: Extracted PageLoft into its own dedicated repository with GitHub Actions workflow (`.github/workflows/pageloft-ci-cd.yml`) running unit tests, R8 release builds, and automated GitHub Releases.
- **Optional Google Sign-In & Google Drive Multi-Device Sync**:
  - Guest / Local-Only mode preserved by default with zero login prompt.
  - Optional Sign in with Google (`CredentialManager` + Play Services `AuthorizationClient` with `drive.appdata` scope).
  - Bidirectional merge (`DriveSyncEngine`) across folders, `lastPage` / `lastReadTime`, vocabulary SM-2 cards, deletion tombstones, binary `.ink` strokes, and PDF binaries with optional Wi-Fi-only download control.
- **Universal File-to-PDF Conversion Engine (`DocumentConverterEngine`)**: Converts Markdown (`.md`), Word (`.docx`, `.doc`, `.rtf`), DRM-free Apple Books / EPUB (`.ibooks`, `.epub`), HTML, plain text/source code, and images directly into local paginated A4 PDFs.
- **Annotated PDF Download & Share (`PdfExportEngine` & `ExportPdfDialog`)**: Exports current page, annotated pages only, or entire books with pen strokes and `MULTIPLY` highlights baked directly into pages, saving to `Downloads/PageLoft/` via `MediaStore` or sharing via `FileProvider`.
- **Tri-Mode Theme System (`AppThemeMode`)**: Added **Light**, **Dark** (luminance-inverted PDFs + `SCREEN` highlights + high-contrast pen ink remapping), and **Eye-Care Reading** (warm sepia UI + low-blue-light paper tint).
- **4 Daily Rotating App Logos (`DailyLogoManager` & `DailyLogoWorker`)**: Automatically rotates both launcher icon (`<activity-alias>`) and in-app header emblem daily across Coral, Emerald Green, Sapphire Blue, and Berry Magenta variants, with instant manual preview/override.
- **Customizable `Recent` Library Section**: Replaced "All Reading Materials" with **Recent**, defaulting to 7 last-read documents and customizable from **1 to 50**, plus an optional **All** toggle.
- **Room Database `MIGRATION_3_4`**: Non-destructive schema upgrade tracking `contentHash`, `sourceFormat`, `updatedAt`, `localCached`, and `VocabularyEntity.syncKey`.
