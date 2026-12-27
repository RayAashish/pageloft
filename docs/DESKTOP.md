# PageLoft Desktop (Tauri v2)

Native desktop editions of **PageLoft** built with **Tauri v2**, sharing the exact React + TypeScript + Dexie IndexedDB + `pdf-lib` / `pdfjs-dist` engine as the Web app (`https://pageloft-bay.vercel.app`) with native OS Save dialogs, external URL launching, and window title integration.

## Downloads (`pageloft-desktop-v4.2.2`)

| Platform | Architecture | Installer Format | Release Asset |
| :--- | :--- | :--- | :--- |
| **macOS (Apple Silicon)** | M1 / M2 / M3 / M4 (`aarch64`) | `.dmg` | `PageLoft_4.2.2_aarch64.dmg` |
| **macOS (Intel)** | x86_64 | `.dmg` | `PageLoft_4.2.2_x64.dmg` |
| **Windows** | 64-bit (`x64`) | NSIS Setup `.exe` & `.msi` | `PageLoft_4.2.2_x64-setup.exe` / `PageLoft_4.2.2_x64_en-US.msi` |
| **Linux** | 64-bit (`amd64` / `x64`) | `.AppImage` & `.deb` | `PageLoft_4.2.2_amd64.AppImage` / `PageLoft_4.2.2_amd64.deb` |

> Check `SHA256SUMS.txt` on the GitHub Release page to verify installer integrity before installing.

## First-Launch Notes (Unsigned Community Builds)

Because these open-source builds are not signed with paid Apple Developer ID or Windows EV certificates yet, OS security screens may prompt once on first launch:

* **macOS:** Open the `.dmg`, drag **PageLoft** to **Applications**. If macOS blocks opening it, either **Right-click → Open → Open**, or run once in Terminal:
  ```bash
  xattr -cr /Applications/PageLoft.app
  ```
* **Windows:** If SmartScreen appears, click **More info → Run anyway**.
* **Linux (`.AppImage`):** Mark executable and run:
  ```bash
  chmod +x PageLoft_4.2.1_amd64.AppImage
  ./PageLoft_4.2.1_amd64.AppImage
  ```
* **Linux (`.deb` — Ubuntu/Debian):**
  ```bash
  sudo apt install ./PageLoft_4.2.1_amd64.deb
  ```

## Architecture

```mermaid
graph LR
    UI["Shared React + TypeScript Frontend\n(dist/)"] --> Bridge["platform-bridge.ts\n+ tauri-host-init.ts"]
    Bridge --> Dialog["tauri-plugin-dialog\n(Native Save / Open)"]
    Bridge --> Fs["tauri-plugin-fs\n(Direct Binary Export)"]
    Bridge --> Opener["tauri-plugin-opener\n(External PDF Links)"]
    Bridge --> Win["@tauri-apps/api/window\n(Window Title)"]
    UI --> LocalDB["IndexedDB (Dexie)\nOffline-First Local Vault"]
    UI --> Pdf["pdfjs-dist + pdf-lib\nPure-Vector Rendering & Export"]
```

* **Least-Privilege Capabilities (`src-tauri/capabilities/default.json`):** Grants only `core:default`, `core:window:allow-set-title`, `dialog:allow-save`, `dialog:allow-open`, `fs:allow-write-file`, and `opener:allow-open-url`.
* **Zero Web Overhead:** `initializeTauriHostAdapter()` dynamically imports Tauri plugins strictly when `isTauriRuntime()` is true, and PWA Service Worker registration is skipped inside the desktop shell.
* **Offline-First & Native Desktop Google OAuth 2.0 + PKCE:** Local PDF reading, universal File-to-PDF conversion (`.md`, `.docx`, `.doc`, `.rtf`, `.epub`, `.ibooks`, `.html`, `.txt`, images), vector stylus ink, highlights, annotated PDF exports, tri-mode themes, daily rotating logos, and EN → HI/NE dictionary lookup work immediately offline. Clicking **Sign in with Google** uses **RFC 8252 loopback OAuth 2.0 + PKCE** (`http://127.0.0.1:<port>/oauth/callback`) in your default browser with server-side secret exchange (`/api/oauth/desktop-exchange` on Vercel, zero client secrets embedded in Git or the desktop binary) to sync both **Google Drive `appDataFolder`** and **read-only Inkflow notes**.

## Local Development & Building from Source

### Prerequisites
* **Node.js** 20+ & **npm**
* **Rust** stable toolchain (`rustup`, `cargo`)
* **macOS:** Xcode Command Line Tools (`xcode-select --install`)
* **Linux (Ubuntu/Debian):**
  ```bash
  sudo apt-get install -y libwebkit2gtk-4.1-dev libappindicator3-dev librsvg2-dev patchelf libxdo-dev libssl-dev build-essential
  ```
* **Windows:** Microsoft C++ Build Tools + WebView2 Runtime (preinstalled on Windows 11)

### Commands
```bash
# Start desktop app in live-reload dev mode
npm run desktop:dev

# Build native installer for your current OS
npm run desktop:build

# Build explicitly for Apple Silicon macOS (M1–M4)
npm run desktop:build:mac-arm64

# Regenerate all .icns, .ico, and PNG icons from src-tauri/app-icon.png
npm run desktop:icon
```

Automated multi-platform builds (`aarch64-apple-darwin`, `x86_64-apple-darwin`, `windows-latest`, `ubuntu-22.04`) are defined in `.github/workflows/pageloft-desktop-release.yml` and publish automatically when pushing a `pageloft-desktop-v*` tag or running the workflow manually.
