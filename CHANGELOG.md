# Changelog

All notable releases and architectural milestones for **PageLoft** are documented in this file.

## [4.3.0] - 2026-12-30 (`pageloft-v4.3` Android 17+ Pure-Vector Stroke Renderer Release)

### Fixed & Improved
- **Fixed Corrupted/Jagged Handwritten Ink on Android 17 (`VectorStrokeRenderer.kt`, `docs/ANDROID_17_STROKE_FIX.md`):**
  - Replaced every `androidx.ink` `CanvasStrokeRenderer.draw(...)` call across `DryInkCanvasView.kt`, `InkflowSyncEngine.kt`, `PdfExportEngine.kt`, and `ExportPdfDialog.kt` with a shared `Paint.Style.STROKE` quadratic-midpoint Bézier `Path` renderer (`Cap.ROUND`/`Join.ROUND` for pen & marker, `Cap.BUTT`/`Join.ROUND` for highlighter, `drawCircle` for single-point taps/dots).
  - Eliminates Android 17 HWUI/Skia filled-mesh winding/tessellation corruption across tight curves and loops (`a`, `d`, `e`, `o`, `p`, `0`, `2`, `6`, rounded boxes, cursive loops) with zero migration needed for saved strokes.
  - Preserved all 3 highlighter blend modes (`BlendMode.MULTIPLY` at `alpha = 255` in Light & Reading Sepia, `BlendMode.SCREEN` at `alpha = 185` in Dark).
- **Zero-Allocation Caching & Low-Latency Guardrails (`DryInkCanvasView.kt`, `InkCanvasView.kt`, `RenderingAndPerformanceGuardTest.kt`):**
  - Cached Bézier `Path`s and single-point dot metadata in `IdentityHashMap<Stroke, ...>` evicted on erase, replace, clear, and reload.
  - Replaced `darkStrokeRemapCache` JNI `Stroke` copies with pure-integer `resolveThemeStrokeColor` and pre-allocated all `Paint` instances used in `drawPageStrokes` and `drawPageCurl` (zero per-frame `Paint()` allocations).
  - Confirmed `DryInkCanvasView` uses no redundant `LAYER_TYPE_HARDWARE` layer and set `inProgressStrokesView.maskPath = null`, `eagerInit()`, and `handoffDebounceTimeMs = 280L`.
  - Bumped `InkflowSyncEngine.CURRENT_RENDER_VERSION = 3` so cached InkFlow PDFs rebuild automatically using pure `Paint.Style.STROKE` paths transformed with `pdfStrokeMatrix`.
  - Added `RenderingAndPerformanceGuardTest` JVM regression suite.

## [4.2.3] - 2026-12-27 (`pageloft-desktop-v4.2.3` Desktop Opener Scope Fix)

### Fixed
- **Fixed Desktop Google Sign-In Browser Launch (`src-tauri/capabilities/default.json`, `src/services/tauri-host-init.ts`, `src/ui/components/AccountSyncModal.tsx`):**
  - Added missing `opener:allow-default-urls` scope alongside `opener:allow-open-url` so Tauri v2 allows opening `https://accounts.google.com/...` (and external `https://`, `http://`, `mailto:` PDF links) in the default OS browser.
  - Surfaced string rejections from Tauri IPC commands instead of masking them as `"Failed to connect Google account."`.

## [4.2.2] - 2026-12-27 (`pageloft-desktop-v4.2.2` Native Desktop Google OAuth 2.0 + PKCE)

### Added
- **Native Loopback Google OAuth 2.0 + PKCE for Desktop (`src-tauri/src/lib.rs`, `src/services/tauri-host-init.ts`, `server/app.ts`):**
  - Replaced blocked `tauri://localhost` WebView popups with **RFC 8252 default-browser OAuth 2.0 + PKCE** using a temporary `127.0.0.1:<port>/oauth/callback` Rust loopback server and `tauri-plugin-opener`.
  - Added `POST /api/oauth/desktop-exchange` on Vercel holding `GOOGLE_DESKTOP_CLIENT_SECRET` strictly server-side (zero client secrets in Git or desktop installers) and returning only short-lived access tokens.
  - Added Desktop Client ID `505127151715-89ei28n68iv1i4prtlt7adafoemlr44c.apps.googleusercontent.com` to Inkflow Cloudflare Worker `ALLOWED_AUDIENCES` and `READ_ONLY_AUDIENCES` so Google Drive and read-only Inkflow sync work together in one click on macOS, Windows, and Linux.

## [4.2.1] - 2026-12-27 (`pageloft-desktop-v4.2.1` Desktop Release & PWA Cache Fix)

### Added
- **Native Cross-Platform Desktop App (`src-tauri/`, `docs/DESKTOP.md`):**
  - Packaged PageLoft with **Tauri v2** for **macOS Apple Silicon (`aarch64`)**, **macOS Intel (`x86_64`)**, **Windows (`x64` `.msi` & NSIS `.exe`)**, and **Linux (`x64` `.AppImage` & `.deb`)**.
  - Added `src/services/tauri-host-init.ts` lazily wiring native OS Save dialogs (`@tauri-apps/plugin-dialog` + `@tauri-apps/plugin-fs`), external hyperlink opening (`@tauri-apps/plugin-opener`), and window titles (`@tauri-apps/api/window`) with least-privilege `src-tauri/capabilities/default.json`.
  - Generated crisp PageLoft desktop icon set (`icon.icns`, `icon.ico`, PNG matrix) from `src-tauri/app-icon.png` (4x supersampled Coral Book emblem).
  - Added automated GitHub Actions multi-platform desktop release workflow (`.github/workflows/pageloft-desktop-release.yml`) producing installers and `SHA256SUMS.txt`.
  - Skipped Service Worker registration inside desktop runtimes and added a clear offline/OAuth notice in `AccountSyncModal.tsx`.

### Fixed
- **Stale PWA Cache Causing Brave `Error 401: invalid_client / no registered origin` (`public/sw.js`, `src/main.tsx`, `vercel.json`):**
  - Replaced cache-first `readmaster-v1` with network-first `pageloft-v4.2.1` (`no-store` on HTML/`sw.js`, automatic cache eviction & controller reload), skipped cross-origin requests, and excluded `/assets/` from Vercel's SPA rewrite so stale hashed assets return `404` instead of `text/html`.

## [4.2.0] - 2026-12-25 (`pageloft-v4.2` Razor-Sharp Vector & Hi-DPI Zoom Release)

### Fixed & Improved
- **Eliminated Blurry Inkflow Imported Notes (`inkpage-parser.ts`, `InkflowSyncEngine.kt`):**
  - Replaced Web `0.68x` canvas PNG rasterization with **100% pure-vector `pdf-lib` PDF path emission** (grid/ruled/dot/Cornell/hex templates, quadratic Bezier handwriting strokes, `Multiply` blend highlighters, neon glow strokes, styled/searchable text boxes, and lossless native-resolution embedded images).
  - Enabled `CanvasStrokeRenderer.create(forcePathRendering = true)` with exact PDF CTM (`pdfStrokeMatrix`), stroke-inclusive infinite page bounds, and crisp template rules in Android `InkflowSyncEngine.renderNotebookPdf`.
  - Bumped Inkflow cache version (`INKFLOW_PDF_RENDER_VERSION = 2` / `CURRENT_RENDER_VERSION = 2`) so existing blurry cached Inkflow notebooks upgrade automatically on next sync without losing PageLoft highlights.
- **Eliminated Blurry Zoomed PDFs & Blurry Stylus Writing on Android (`PdfPageEngine.kt`, `DryInkCanvasView.kt`, `InkCanvasView.kt`, `ReaderScreen.kt`):**
  - Removed the `2.6f` render scale ceiling in `PdfPageEngine`; added dynamic OOM-safe whole-page scaling (`15MP` / `4096px` max) plus an LRU-cached **512px viewport-cropped zoom tile renderer** for razor-sharp PDF reading up to `10x` zoom.
  - Passed true `scratchPageToScreenMatrix` (`worldToScreenMatrix` + vertical page offset) to `CanvasStrokeRenderer.draw(...)` and removed the redundant intermediate hardware layer on `DryInkCanvasView`, eliminating wide world-space AA feather blur on fine stylus writing.
  - Raised default pen preset widths (`1.1f / 1.6f / 2.5f / 3.8f`, default `1.6f`) and normalized brush width + `epsilon` against actual page point width (`612pt` vs `1050pt+` Inkflow/infinite pages).
- **Web Hi-DPI PDF.js & Freehand Ink Scaling (`PdfPage.tsx`, `PdfInkOverlay.tsx`, `ink-engine.ts`):**
  - Enforced `>= 2x` Hi-DPI backing scale (safely bounded within `4096px` max canvas dimension) and proportional stroke width scaling across zoom levels.

## [4.1.0] - 2026-12-25 (`pageloft-v4.1` Cross-Platform Inkflow Sync Release)

### Added
- **Inkflow -> PageLoft Live Read-Only Bridge (`inkflow-sync-service.ts`, `InkflowSyncEngine.kt`):**
  - Connects PageLoft (Android, Web, and Tauri-ready Desktop) with `RayAashish/inkflow` via Inkflow's Cloudflare R2 Worker (`https://inkflow-sync.inkflow-sync-worker.workers.dev`) using the same Google account.
  - Creates a dedicated **`Inkflow`** Study Folder mirroring Inkflow subfolders and incrementally converts `.inkpage` (v1–v4) streams, templates, images, and typed boxes into multi-page PDFs cached per page hash.
  - Enforces strict read-only access on Cloudflare (`READ_ONLY_AUDIENCES` returns `403 READ_ONLY_BRIDGE_CLIENT` on `PUT`/`DELETE`) so PageLoft highlights and stylus writing never mutate original Inkflow notes.
  - Remaps PageLoft highlights, comments, and `.ink` strokes automatically by `inkflowPageId` whenever new or continuation pages are added or reordered inside Inkflow.
  - Streams live Durable Object WebSocket deltas on PageLoft Web so edits made on a tablet appear cleanly within seconds.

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
