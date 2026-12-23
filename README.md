# PageLoft — Universal Bilingual PDF Reader, File Converter & Active Stylus Engine

<p align="center">
  <em>Universal PDF, Document, Markdown & Apple Books Reader with Sub-2ms Active Stylus Inking, Annotated PDF Export & Share, Google Drive Multi-Device Sync, Daily Dynamic Logos, Light/Dark/Eye-Care Themes, and Bilingual EN → HI/NE Lookup across all Android devices (5.0" to 14.6").</em>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Version-v4.0.0-emerald?style=for-the-badge" alt="Version" />
  <img src="https://img.shields.io/badge/Platform-Android%2013%2B%20(API%2033%E2%80%9336)-6366F1?style=for-the-badge&logo=android&logoColor=white" alt="Platform" />
  <img src="https://img.shields.io/badge/Kotlin-2.0-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/AndroidX%20Ink-Active%20Stylus-00C853?style=for-the-badge" alt="AndroidX Ink" />
  <img src="https://img.shields.io/badge/License-MIT-amber?style=for-the-badge" alt="License" />
</p>

<p align="center">
  <a href="https://github.com/RayAashish/pageloft/releases/download/pageloft-v4.0/PageLoft.apk">
    <img src="https://img.shields.io/badge/Download-PageLoft.apk%20(v4.0.0)-25D366?style=for-the-badge&logo=android&logoColor=white" alt="Download PageLoft.apk" />
  </a>
  &nbsp;&nbsp;
  <a href="https://github.com/RayAashish/pageloft/releases/tag/pageloft-v4.0">
    <img src="https://img.shields.io/badge/Release-pageloft--v4.0-1F2937?style=for-the-badge&logo=github&logoColor=white" alt="Release Notes" />
  </a>
</p>

---

## Overview

**PageLoft** is a standalone offline-first reading and stylus annotation platform engineered with **Jetpack Compose**, **AndroidX Ink**, **Room SQLite (`MIGRATION_3_4`)**, **Google Credential Manager + Drive AppData Sync**, **ML Kit Text Recognition**, and **Android Text-to-Speech**.

It adapts smoothly from compact 5" smartphones up to 14.6" ultra tablets, keeping the native PDF reading/inking pipeline unified by converting imported `.docx`, `.doc`, `.rtf`, `.md`, `.epub`, `.ibooks` (DRM-free), `.html`, source/text files, and images directly into local paginated PDFs.

---

## Key Features (v4.0.0)

* **Optional Google OAuth & Google Drive Sync (`GoogleAuthManager.kt`, `DriveSyncEngine.kt`):**
  * Choose **Local-Only Mode** (no login, 100% offline) OR **Sign in with Google** (`CredentialManager` + `AuthorizationClient`) to sync folders, reading progress (`lastPage` & timestamps), SM-2 vocabulary flashcards, `.ink` vector notes, deletion tombstones, and PDF binaries across devices inside isolated Google Drive `appDataFolder` storage.
  * Existing local books and notes automatically merge into Google Drive on first login; toggle auto-download vs. tap-to-download for Wi-Fi bandwidth control.
* **Universal File-to-PDF Engine (`DocumentConverterEngine.kt`):**
  * Imports `.pdf` directly or converts `.md`, `.docx`, `.doc`, `.rtf`, DRM-free Apple Books (`.ibooks`/`.epub`), `.html`, `.txt`/source code, and images into paginated A4 PDFs stored in `filesDir/pdfs/`.
* **Download & Share Annotated PDFs (`PdfExportEngine.kt`, `ExportPdfDialog.kt`):**
  * Bake your pen strokes and `MULTIPLY` highlights into downloadable PDFs saved to `Downloads/PageLoft/` (via `MediaStore`) or share directly through Android's Share Sheet (`FileProvider`), choosing **Current Page**, **Annotated Pages Only**, or **Entire Book**.
* **Light, Dark & Eye-Care Reading Themes (`Theme.kt`, `DryInkCanvasView.kt`, `PdfPageEngine.kt`):**
  * **Light:** Crisp daylight paper and UI.
  * **Dark:** Deep slate UI + smart PDF luminance inversion, Screen-blended highlights, and automatic off-white display mapping for black pen strokes.
  * **Eye-Care Reading:** Warm parchment UI + reduced-blue-light sepia tint across rendered PDF pages.
* **4 Daily Dynamic Logos (`DailyLogoManager.kt`, `DailyLogoWorker.kt`):**
  * Rotates automatically every calendar day across four PageLoft book emblem variants (**Terracotta Coral**, **Forest Emerald**, **Ocean Sapphire**, **Berry Magenta**) via `<activity-alias>` launcher entries and `WorkManager`, plus instant manual preview/locking.
* **Customizable `Recent (1–50)` Library View (`LibraryScreen.kt`):**
  * Displays your last **7** recently read documents by default, customizable anywhere from **1 to 50** via slider and quick presets, with a one-tap **All** toggle and hierarchical Study Folders.
* **Precision Stylus, Book Curl, PDF Links & Liquid-Glass Lookup:**
  * Sub-2ms `StockBrushes.marker()` strokes, `MULTIPLY` highlighter, simultaneous **Book + Highlight** mode, realistic 3D page-curl swipes, dual `/Annots` + Android 15 PDFium hyperlink navigation, anchored text selection action bar, and squarish ~11% liquid-glass EN → Hindi/Nepali dictionary dialog.

---

## System Architecture

```mermaid
graph TD
    subgraph UI["Presentation Layer (Jetpack Compose)"]
        Lib["LibraryScreen\n• Recent (1-50) + Folders\n• Sync & Theme Switchers"]
        Reader["ReaderScreen\n• Zen Mode + Tool Dock\n• Anchored Text Action Bar"]
        Lookup["WordLookupDialog\n• 11% Liquid Glass Window"]
        Dialogs["ExportPdfDialog · AccountSyncDialog\nAppearanceAndLogoDialog · RecentLimitDialog"]
    end

    subgraph Engines["Core Document, Ink & Conversion Engines"]
        Conv["DocumentConverterEngine\n• DOCX/DOC/RTF/MD/EPUB/HTML/IMG → PDF"]
        PdfEng["PdfPageEngine & PdfLinkExtractor\n• PdfRenderer + ML Kit OCR + Links"]
        Canvas["InkCanvasView & DryInkCanvasView\n• AndroidX Ink + 3D Book Curl + Themes"]
        Export["PdfExportEngine\n• Bakes Strokes into PDF (MediaStore + FileProvider)"]
    end

    subgraph Data["Persistence, Auth & Cloud Sync"]
        Room["ReadMasterDatabase (Room v4)\n• Folders · Documents · Vocabulary"]
        InkStore["StrokeStorage (INK1)\n• Atomic Per-Page Binary Strokes"]
        DriveSync["GoogleAuthManager & DriveSyncEngine\n• CredentialManager + AuthorizationClient\n• Drive appDataFolder JSON + Binaries"]
    end

    Lib --> Conv --> PdfEng
    Lib --> DriveSync --> Room
    DriveSync --> InkStore
    Reader --> Canvas --> PdfEng
    Canvas --> InkStore
    Reader --> Export
    Reader --> Lookup
```

---

## Project Structure

```text
pageloft/
├── .github/workflows/pageloft-ci-cd.yml   # Automated unit tests, release APK & GitHub Release workflow
├── CHANGELOG.md                           # Ongoing release history
├── README.md                              # Repository architecture & setup guide
├── LICENSE                                # MIT License
└── android/
    ├── gradle/libs.versions.toml          # Compose, Ink, Room, CredentialManager, WorkManager
    ├── settings.gradle.kts                # rootProject.name = "PageLoft"
    └── app/src/
        ├── main/
        │   ├── AndroidManifest.xml        # 4 <activity-alias> daily launcher icons + FileProvider
        │   ├── java/com/readmaster/app/
        │   │   ├── MainActivity.kt        # Session restore, theme/logo state, Google Drive sync host
        │   │   ├── data/
        │   │   │   ├── converter/DocumentConverterEngine.kt
        │   │   │   ├── db/{ReadMasterDatabase.kt, Daos.kt}
        │   │   │   ├── dictionary/BilingualDictionary.kt
        │   │   │   ├── model/{Entities.kt, FolderIcons.kt}
        │   │   │   ├── storage/{StrokeStorage.kt, PdfExportEngine.kt}
        │   │   │   ├── sync/{GoogleAuthManager.kt, GoogleDriveRestClient.kt, DriveSyncEngine.kt}
        │   │   │   └── translation/TranslationService.kt
        │   │   ├── engine/                # canvas, eraser, lasso, palm, pdf
        │   │   ├── speech/TtsManager.kt
        │   │   └── ui/
        │   │       ├── theme/{Theme.kt, DailyLogoManager.kt}
        │   │       ├── library/LibraryScreen.kt
        │   │       ├── reader/ReaderScreen.kt
        │   │       └── dialogs/           # ExportPdf, AccountSync, Appearance, RecentLimit, WordLookup...
        │   └── res/                       # Adaptive launcher foregrounds/backgrounds, FileProvider paths
        └── test/java/com/readmaster/app/  # JVM unit tests (Converter, Sync, DailyLogo, Links, Geometry, Translation)
```

---

## Building & Running Locally

### Prerequisites
* **Android Studio Ladybug** or newer
* **JDK 21**
* **Android SDK**: `compileSdk = 36`, `targetSdk = 36`, `minSdk = 33`

```bash
git clone https://github.com/RayAashish/pageloft.git
cd pageloft/android

# Run all JVM unit tests
./gradlew testDebugUnitTest --console=plain

# Build R8-minified Release APK
./gradlew assembleRelease --console=plain

# Install on connected Android device
adb install -r app/build/outputs/apk/release/app-release.apk
```

---

## Security, Privacy & Upgrade Compatibility
* **No Secrets Committed:** Only public OAuth Client IDs (`GOOGLE_WEB_CLIENT_ID` / `GOOGLE_ANDROID_CLIENT_ID`) are referenced in Gradle config; no OAuth Client Secrets, keystores, `.env.local`, or `local.properties` files are tracked in Git.
* **Guest Mode Safe:** All features—reading, file conversion, inking, export/share, and offline lookup—work without signing in.
* **Private Drive Scope:** When signed in, PageLoft uses `drive.appdata` (`spaces=appDataFolder`) so synced files remain isolated to PageLoft's private Drive container.
* **Seamless Upgrade Path:** Package ID `com.readmaster.app`, Room database `readmaster_database` (`MIGRATION_3_4`), preferences, and `filesDir/strokes/*.ink` are preserved cleanly.

---

## License
Distributed under the **MIT License**. See [`LICENSE`](LICENSE).
