# PageLoft — Cross-Platform PDF Reader, Universal File Converter & Stylus Engine

<p align="center">
  <em>Universal PDF, Document, Markdown & Apple Books Reader with Web PWA + Tauri-Ready Desktop Architecture, Sub-2ms Active Stylus Inking, Annotated PDF Export & Share, Google Drive Multi-Device Sync, Daily Dynamic Logos, Light/Dark/Eye-Care Themes, and Bilingual EN → HI/NE Lookup.</em>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Version-v4.3.0-emerald?style=for-the-badge" alt="Version" />
  <img src="https://img.shields.io/badge/Web-React%20%2B%20Vite%20%2B%20Vercel-000000?style=for-the-badge&logo=vercel&logoColor=white" alt="Web Vercel" />
  <img src="https://img.shields.io/badge/Desktop-macOS%20%C2%B7%20Windows%20%C2%B7%20Linux-FFC131?style=for-the-badge&logo=tauri&logoColor=black" alt="Tauri Desktop" />
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-7F52FF?style=for-the-badge&logo=android&logoColor=white" alt="Android" />
  <img src="https://img.shields.io/badge/License-MIT-amber?style=for-the-badge" alt="License" />
</p>

<p align="center">
  <a href="https://pageloft-bay.vercel.app">
    <img src="https://img.shields.io/badge/Launch-Web%20App%20(Vercel)-0070F3?style=for-the-badge&logo=googlechrome&logoColor=white" alt="Launch Web App" />
  </a>
  &nbsp;&nbsp;
  <a href="https://github.com/RayAashish/pageloft/releases/tag/pageloft-desktop-v4.2.3">
    <img src="https://img.shields.io/badge/Download-Desktop%20(Mac%20%C2%B7%20Win%20%C2%B7%20Linux)-7C3AED?style=for-the-badge&logo=tauri&logoColor=white" alt="Download Desktop" />
  </a>
  &nbsp;&nbsp;
  <a href="https://github.com/RayAashish/pageloft/releases/download/pageloft-v4.3/PageLoft.apk">
    <img src="https://img.shields.io/badge/Download-PageLoft.apk%20(v4.3.0)-25D366?style=for-the-badge&logo=android&logoColor=white" alt="Download PageLoft.apk" />
  </a>
  &nbsp;&nbsp;
  <a href="https://github.com/RayAashish/pageloft/releases/tag/pageloft-v4.3">
    <img src="https://img.shields.io/badge/Release-pageloft--v4.3-1F2937?style=for-the-badge&logo=github&logoColor=white" alt="Release Notes" />
  </a>
</p>

---

## Overview

**PageLoft** is a multi-platform, offline-first study reader engineered with a shared **React + TypeScript + IndexedDB (Dexie)** frontend (hosted live on **Vercel**, packaged cleanly for **Tauri Desktop** via `src/services/platform-bridge.ts`, and paired with a native **Android Kotlin + Jetpack Compose + AndroidX Ink** app).

It seamlessly adapts from **5" phones up to 14.6" ultra tablets & desktop monitors**, unifying every imported `.pdf`, `.docx`, `.doc`, `.rtf`, `.md`, `.epub`, DRM-free Apple Books (`.ibooks`), `.html`, source file, and image into an ink-ready, searchable PDF reading environment synced optionally via **Google Drive `appDataFolder`**.

---

## Key Features (v4.2.0 — Pure-Vector Rendering + Hi-DPI Tiling + Inkflow Bridge)

* **Razor-Sharp Vector PDFs, Hi-DPI Tiled Zoom (up to 10x) & Screen-Space Ink AA:**
  * **Android (`PdfPageEngine.kt`, `DryInkCanvasView.kt`, `InkCanvasView.kt`):** Dynamically scales whole-page PDF bitmaps inside a 15MP OOM-safe budget, switches seamlessly to **512px 1:1 viewport-cropped zoom tiles** up to **10x magnification**, passes exact `scratchPageToScreenMatrix` transforms into AndroidX Ink (`CanvasStrokeRenderer.draw`) so shader anti-aliasing runs in physical screen pixels, and normalizes stylus nib presets against page point width (`612pt` vs `1050pt+` Inkflow pages).
  * **Web & Tauri (`inkpage-parser.ts`, `PdfPage.tsx`, `ink-engine.ts`):** Emits Inkflow paper grids, ruled lines, smooth quadratic Bezier ink curves, highlighters (`Multiply` blend mode), and styled text boxes as **true native PDF vectors in `pdf-lib`** (zero low-DPI PNG downsampling) paired with `>= 2x` Hi-DPI supersampled PDF.js/stylus canvases and zoom-scaled Freehand nib widths.
  * **Automatic v2 Cache Upgrade:** Cache render versioning (`renderVersion = 2`) transparently regenerates any previously synced blurry Inkflow PDFs on next sync while keeping all PageLoft annotations intact.

* **Read-Only Inkflow Cloud Sync Bridge (`inkflow-sync-service.ts`, `InkflowSyncEngine.kt`):**
  * Automatically pulls notebooks from **[Inkflow](https://github.com/RayAashish/inkflow)** (`meta/library.json`, `.inkpage` v1–v4 streams, images/PDF assets) into a dedicated **`Inkflow`** Study Folder inside PageLoft (preserving Inkflow subfolders) whenever signed in with the same Google account.
  * Converts updated pages incrementally into searchable PDFs while protecting upstream Inkflow notes cleanly via Worker-enforced `READ_ONLY_AUDIENCES` guardrails (`403` on `PUT`/`DELETE`).
  * Automatically remaps existing PageLoft highlights and pen notes (`remapPageMap` / `computeAnnotationPageRemap`) by `inkflowPageId` whenever pages are inserted or reordered in Inkflow.

* **Web App + Tauri-Ready Shared Core (`vite.config.ts`, `src/services/platform-bridge.ts`, `desktop/tauri.conf.example.json`):**
  * Zero hard Node/Vercel runtime coupling in `src/`: client-side translation proxy cleanly falls back to direct client neural translation (`translate.googleapis.com`) when running offline or inside a Tauri desktop shell.
  * Clean `platform-bridge.ts` runtime detection (`detectRuntimePlatform()`) and optional `registerTauriHostAdapter` hooks for native desktop save dialogs, external URL openers, and window titles.
* **Optional Google OAuth & Google Drive Multi-Device Sync (`google-drive-sync.ts`, `DriveSyncEngine.kt`):**
  * **Guest / Local-Only Mode** active by default with zero sign-in required.
  * **Google Drive `appDataFolder` Sync** uses shared `pageloft_manifest_v1.json` across Web, Desktop, and Android to merge folders, `lastPage` / `lastReadTime` progress, SM-2 vocabulary cards, deletion tombstones, and PDF binaries (auto-download or on-demand tap-to-download).
* **Universal Client-Side File-to-PDF Engine (`document-converter.ts`, `DocumentConverterEngine.kt`):**
  * Imports `.pdf` directly or converts `.md`, `.docx`, `.doc`, `.rtf`, DRM-free Apple Books (`.ibooks` / `.epub`), `.html`, `.txt` / code files, and images (`.png`, `.jpg`, `.webp`) into paginated A4 PDFs client-side via `pdf-lib` + `jszip`.
* **Annotated PDF Download & Share (`pdf-export-service.ts`, `ExportModal.tsx`):**
  * Bakes highlights, underlines, strikethroughs, notes, and vector ink strokes directly into portable PDFs (**Current Page**, **Annotated Pages Only**, or **Entire Book**) with Web Share API & native download support, plus Markdown (Obsidian/Notion), Anki CSV, and JSON backups.
* **Tri-Mode Appearance (`Light`, `Dark`, `Eye-Care Reading`):**
  * Smart PDF canvas luminance inversion + high-contrast ink adaptation in Dark mode, and warm low-blue sepia tinting in Eye-Care Reading mode.
* **4 Daily Dynamic Logos (`daily-logo-service.ts`, `DailyLogoManager.kt`):**
  * Rotates Navbar emblem, Android launcher icon, and dynamic SVG browser `<link rel="icon">` favicon daily across **Terracotta Coral**, **Forest Emerald**, **Ocean Sapphire**, and **Berry Magenta**, with manual preview/locking.
* **Study Folders, Customizable `Recent (1–50)` & `Resume` Toggle:**
  * Nested hierarchical folders with custom emojis & accent colors, customizable Recent books count (`1–50`, default `7`) + `All` toggle, and one-tap **Resume: ON / Start: Page 1** control.

---

## System Architecture

```mermaid
graph TD
    subgraph Platforms["Target Runtimes"]
        Web["Vercel Web PWA\nhttps://pageloft-bay.vercel.app"]
        Tauri["Tauri 2.0 Desktop\n(Same React/TS dist/)"]
        Android["Native Android App\n(Jetpack Compose + AndroidX Ink)"]
    end

    subgraph SharedWeb["Shared React + TypeScript Frontend (src/)"]
        Bridge["platform-bridge.ts\n• Save / Web Share / Window Title\n• Tauri Host Adapter Hook"]
        Conv["document-converter.ts\n• pdf-lib + jszip Universal PDF Engine"]
        PdfExport["pdf-export-service.ts\n• Bake Ink + Highlights into PDF"]
        DriveWeb["google-drive-sync.ts\n• GIS OAuth2 + pageloft_manifest_v1.json"]
        Store["Dexie IndexedDB v2 + Zustand\n• Folders · Docs · Ink · SRS Vocab"]
    end

    subgraph Serverless["Optional Vercel /api & Inkflow Bridge"]
        Api["/api/translate & /api/explain\n(With client-side fallback for Tauri)"]
        InkflowR2["Inkflow Cloudflare Worker (Read-Only)\n• .inkpage v1-v4 + Assets -> PDF\n• Auto Page-ID Highlight Remapping"]
    end

    Web --> Bridge --> Store
    Tauri --> Bridge
    Conv --> Store
    PdfExport --> Bridge
    DriveWeb <-->|"Drive appDataFolder"| Android
    SharedWeb --> Api
    SharedWeb -.->|"Same Google Account (GET only)"| InkflowR2
    Android -.->|"Same Google Account (GET only)"| InkflowR2
```

---

## Project Structure

```text
pageloft/
├── .github/workflows/
│   ├── pageloft-ci-cd.yml                 # Web Vitest/Vite build + Android JVM tests & Release CI/CD
│   └── pageloft-desktop-release.yml       # macOS (arm64/x64), Windows (x64) & Linux (x64) Tauri CI/CD
├── docs/DESKTOP.md                        # Desktop install, Gatekeeper/SmartScreen & build guide
├── vercel.json / .vercelignore            # Vercel Web + /api serverless config (excludes native builds)
├── vite.config.ts                         # Tauri + Vercel compatible Vite & Vitest config
├── src-tauri/                             # Tauri v2 desktop wrapper (Rust, capabilities, icons, config)
├── desktop/tauri.conf.example.json        # Legacy starter Tauri config reference
├── server/ & api/                         # Express/Vercel serverless translation & AI explanation API
├── src/                                   # Cross-platform React + TypeScript application
│   ├── reader-core/
│   │   ├── converter/document-converter.ts # Client-side MD/DOCX/DOC/RTF/EPUB/iBooks/HTML/IMG -> PDF
│   │   ├── export/{export-service.ts, pdf-export-service.ts} # Annotated PDF, MD, Anki CSV, JSON export
│   │   ├── ink/                           # perfect-freehand strokes, lasso & dark-mode ink contrast
│   │   └── pdf/ & markdown/               # pdfjs-dist renderer, search, outline, GFM markdown
│   ├── services/
│   │   ├── platform-bridge.ts             # Web vs Tauri vs Capacitor abstraction
│   │   ├── google-drive-sync.ts           # Google Drive appDataFolder sync + manifest LWW merge
│   │   ├── daily-logo-service.ts          # 4 daily-rotating SVGs + dynamic favicon switcher
│   │   └── library-service.ts             # Unified folder + converted PDF import service
│   ├── storage/                           # Dexie IndexedDB v2 schema (folders, docs, ink, vocab, settings)
│   └── ui/                                # Responsive Phone-to-Ultra-Tablet & Desktop React views
└── android/                               # Standalone Kotlin + Jetpack Compose + AndroidX Ink app
```

---

## Getting Started (Web, Tauri Desktop & Android)

### 1. Web App (Local Dev & Vercel Production)
```bash
git clone https://github.com/RayAashish/pageloft.git
cd pageloft
npm install
npm test
npm run build
npm run dev       # http://localhost:5180 (or `npm start` with Express API on :3050)
```

Live production deployment: **[https://pageloft-bay.vercel.app](https://pageloft-bay.vercel.app)**

> **Google Drive & Inkflow Web OAuth Setup:** Browser Sign-In uses Web Client ID `505127151715-r381go9r38tffcvou96kfb33haqbvstr.apps.googleusercontent.com` configured for `https://pageloft-bay.vercel.app` and `http://localhost:5180` inside the shared PageLoft Google Cloud project (`505127151715`). Local Guest Mode works immediately without login.

### 2. Native Desktop App — macOS (Apple Silicon & Intel), Windows & Linux (`src-tauri/`)
Full install, unsigned-app first-launch instructions, architecture, and build docs live in **[`docs/DESKTOP.md`](docs/DESKTOP.md)**.
```bash
npm run desktop:dev                 # Live Tauri desktop window backed by Vite (:5180)
npm run desktop:build:mac-arm64     # Build Apple Silicon macOS .dmg / .app (M1–M4)
npm run desktop:build               # Build native installer for current OS (.dmg / .msi / .exe / .AppImage / .deb)
```
Prebuilt installers for **macOS (Apple Silicon & Intel)**, **Windows (`.exe` / `.msi`)**, and **Linux (`.AppImage` / `.deb`)** publish automatically via `.github/workflows/pageloft-desktop-release.yml` on **[`pageloft-desktop-v4.2.3`](https://github.com/RayAashish/pageloft/releases/tag/pageloft-desktop-v4.2.3)**.

### 3. Android Native App (`android/`)
```bash
cd pageloft/android
./gradlew testDebugUnitTest --console=plain
./gradlew assembleRelease --console=plain
```

---

## Security & Privacy
* **No Secrets Committed:** Only public OAuth Client IDs are referenced; OAuth Client Secrets, keystores, `.env.local`, `.vercel/`, and `local.properties` are excluded via `.gitignore` and `.vercelignore`.
* **Guest Mode First:** Reading, universal file conversion, ink annotations, PDF export/share, and offline vocabulary flashcards work locally with zero account required.
* **Private Drive Scope:** When Google Sign-In is enabled, sync operates solely inside `spaces=appDataFolder`.

---

## License
Distributed under the **MIT License**. See [`LICENSE`](LICENSE).
