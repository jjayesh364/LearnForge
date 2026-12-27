# LearnForge Windows Desktop Application

LearnForge Desktop packages the existing React + TypeScript + Vite web frontend inside **Tauri 2** using the native Windows **WebView2** runtime. It is an **online desktop client** that connects over HTTPS to the hosted LearnForge Spring Boot backend and PostgreSQL database—no backend JAR, Java runtime, Node.js, or database is bundled inside the installer.

---

## Architecture Overview

- **Desktop Shell:** Tauri 2 (`frontend/src-tauri/`) with identifier `edu.learnforge.desktop`
- **Frontend:** Existing React 18 + TypeScript + Vite SPA (`frontend/src/`)
- **Capabilities:** Minimal `core:default` permission scoped to the `main` window (`frontend/src-tauri/capabilities/default.json`)
- **Web vs. Desktop Behavior:**
  - Standard web builds (`npm run build`) continue using relative `/api/...` paths with zero behavior changes.
  - Desktop builds set `VITE_DESKTOP_APP=true` and resolve API requests via `frontend/src/config/runtimeConfig.ts`.
  - Production desktop builds require `VITE_API_BASE_URL` to be an `https://` URL and reject missing, `http://`, or `localhost` destinations.

---

## Local Development Setup

### Prerequisites (Developers Only)
- Node.js 20+ and npm
- Rust (`rustup`, `cargo`, `rustc`) with target `x86_64-pc-windows-msvc`
- **Visual Studio 2022 Build Tools** with **Desktop development with C++** (`link.exe`) and Windows 10/11 SDK
- Microsoft Edge WebView2 Runtime (preinstalled on Windows 11 and most Windows 10 systems)

### Running Desktop in Development Mode
1. Start the local PostgreSQL (`5433`), Spring Boot backend (`8081`), and execution worker as usual.
2. From `frontend/`, launch Tauri dev mode (which starts Vite on `http://127.0.0.1:5173` and proxies `/api` to `127.0.0.1:8081`):

```powershell
cd frontend
npm run tauri:dev
```

---

## Production Backend URL & Auth/CORS Requirements

When building a release installer, supply the hosted HTTPS backend URL via `VITE_API_BASE_URL`:

```powershell
$env:VITE_DESKTOP_APP = "true"
$env:VITE_API_BASE_URL = "https://api.your-university-domain.edu"
cd frontend
npm run tauri:build -- --bundles nsis
```

### Hosted Backend Checklist for Cross-Origin Desktop WebView2
Because packaged Tauri apps serve local assets from `http://tauri.localhost`, the hosted HTTPS Spring Boot backend must allow that origin when serving desktop clients:
1. Add `http://tauri.localhost` (and `https://tauri.localhost` if enabled) to `CORS_ALLOWED_ORIGINS`.
2. Ensure session and CSRF cookies support cross-site WebView2 requests (`SameSite=None; Secure` over HTTPS). Note that `frontend/src/api/client.ts` already falls back to the JSON token returned by `GET /api/v1/auth/csrf` when `document.cookie` cannot read cross-origin cookies.

---

## Building the Windows Installer Locally

From `frontend/` (with Visual Studio C++ Build Tools `link.exe` on `PATH`):

```powershell
$env:VITE_DESKTOP_APP = "true"
$env:VITE_API_BASE_URL = "https://api.your-university-domain.edu"
npm run tauri:build -- --bundles nsis
```

Generated NSIS installer output location:
- `frontend/src-tauri/target/release/bundle/nsis/LearnForge_1.0.0_x64-setup.exe`

---

## Automated GitHub Releases

The workflow [desktop-release.yml](file:///D:/CollegePlatform/learnforge-platform/.github/workflows/desktop-release.yml) runs on `windows-latest` only when:
- A semantic version tag (`v*.*.*`, e.g., `v1.0.0`) is pushed, **or**
- Manually triggered via **Actions → LearnForge Windows Desktop Release → Run workflow**.

### Setup in GitHub
1. Set repository variable **`LEARNFORGE_PROD_API_URL`** to your hosted `https://...` backend URL (or pass `api_base_url` in `workflow_dispatch`).
2. Tag and push a release:
   ```bash
   git tag v1.0.0
   git push origin v1.0.0
   ```
3. The workflow validates `tsc -b` and `vitest run`, builds `LearnForge_<version>_x64-setup.exe`, computes its SHA-256 checksum, and publishes the GitHub Release.

---

## Installation, Uninstallation & WebView2

- **Install:** Double-click `LearnForge_1.0.0_x64-setup.exe`. Installs per-user (`currentUser`), creates Start Menu and Desktop shortcuts, and registers version metadata in Windows Apps & Features.
- **WebView2:** Configured with `downloadBootstrapper` so Windows 10/11 machines without WebView2 automatically fetch Microsoft's Evergreen WebView2 bootstrapper.
- **Uninstall:** Uninstall **LearnForge** from Windows **Settings → Apps → Installed apps**.

---

## Code Signing & Future Update Strategy

- **Current Status (Unsigned):** Initial releases are unsigned unless an Authenticode certificate is configured. Users on Windows may see a **Microsoft Defender SmartScreen** warning on first launch; verify the published SHA-256 checksum before proceeding.
- **Future Signing:** Configure `TAURI_SIGNING_PRIVATE_KEY` / Windows Authenticode EV/OV certificate (`signtool.exe`) in GitHub Secrets so both the `.exe` binary and NSIS installer are signed during CI.
- **Future Auto-Updates:** Only enable `@tauri-apps/plugin-updater` after establishing signed update manifests (`latest.json` + Ed25519 signature verification) served over HTTPS.

---

## Troubleshooting

- **`linker 'link.exe' not found` during local build:** Install Visual Studio Build Tools with the **Desktop development with C++** workload and run from a Developer PowerShell, or use the GitHub Actions `windows-latest` workflow.
- **Configuration banner on startup:** Ensure the desktop release was built with `VITE_API_BASE_URL=https://...` (production desktop builds intentionally refuse to fall back to `localhost`).
- **Offline / unreachable banner:** Verify internet connectivity and that `/api/v1/health` is reachable on the configured HTTPS backend.
