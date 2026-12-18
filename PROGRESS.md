# Antigravity ZR for Android (Unofficial) — Durable Progress Tracker

> **Resume Instructions (for any new session / account switch):**
> Read this file and `STATE.json` first. Continue strictly from the first `[ ]` item under **Current Phase** without redoing `[x]` items unless verification fails.

## Locked Specifications
- **App Label (Launcher):** `Antigravity ZR`
- **Full Name:** `Antigravity ZR for Android (Unofficial)`
- **Package ID:** `com.agy.zr` (exact 10 chars, matches `com.termux` length for ELF rewrite; side-by-side safe)
- **Loopback Port:** `45167` (dev: `45168`)
- **GitHub Repos:**
  - App: `zamallrock/antigravity-android-zr` (Public, GitHub Releases OTA + GitHub Actions)
  - Plugins: `zamallrock/antigravity-android-zr-plugins` (Public, `catalog.json` + 6 ZR plugins)
- **Installer Mode:** Native Android System PackageInstaller via `UpdateApkProvider` (no root or extra helper apps)
- **Data Preservation Guarantee:** Fixed `com.agy.zr` + fixed Release Keystore + update only replaces `files/runtime/` & `files/web/`; NEVER touches `files/.gemini/` or `files/usr/`.
- **Staged OTA Test Strategy:** Build & install a LOWER version first (e.g., `v2.41.x` or `v2.42.0-r0`), verify login + chat data, then publish `v2.42.0` to GitHub Releases and verify real in-place OTA update keeps 100% of user data.
- **Selected 6 ZR Plugins (Stage 5):**
  1. `zr-github` (native ARM64 GitHub MCP from `github/github-mcp-server`)
  2. `zr-remotion` (Remotion 4.0 React/TS video studio ARM64)
  3. `zr-video-studio` (2D/3D video + Blender 5.0 Headless + `h264_mediacodec`)
  4. `zr-peakcut` (VOD/live 9:16 clipper + `sherpa-onnx` / Cloud Whisper)
  5. `zr-craft-anything` (static RE MCP + on-demand Ghidra 12.1.4 ARM64)
  6. `zr-office-studio` (native ARM64 `.docx`/`.xlsx`/`.pptx`/`.pdf`)

## Checklist
### Phase 1: Toolchain, Upstream Fetch & Inspection
- [x] Install/verify host build tools (`aapt`, `zip`, `zipalign`, `javac`, `java`, `d8`, `apksigner`, `keytool`, `python3`, `git`, `gh`, `node`, `clang`)
- [x] Fetch official Google Antigravity Linux ARM64 tarballs (`v2.41.1` build `6030960702128128` + `v2.42.0` build `6194469217894400`) & extract embedded `web_official/` ZIPs
- [x] Fetch official Android-compatible Termux `glibc 2.44` + `gcc-libs-glibc` + Debian `ca-certificates.crt` (142 certs) + official Google `android.jar` (API 34)
- [x] Fetch official Termux ARM64 bootstrap (`bootstrap-2026.12.13-r1+apt.android-7`)
- [x] Inspect `v2.41.1` & `v2.42.0` `language_server` ELFs using Craft Anything (`pclntab`, syscalls, userns, resolv, sigill)

### Phase 2: AOT Binary Patcher (`patches/`) & Web Bridge (`web/`)
- [x] Write dynamic `pclntab`-based `patches/patch_runner.py` (no fixed offsets, fail-closed, idempotent, no auth/region gate bypass)
- [x] Verify `patch_runner.py --dry-run`, `--verify`, `ld-linux --list` (0 missing `.so`), and LIVE `--stamp` + HTTP `200 OK` server boot on this phone for `v2.41.1` (CL 1044616450) and `v2.42.0` (CL 1047352452)
- [x] Write `web/zr/bridge.js` (`window.electronUpdater`, mobile OTA banner, `zrTools`, touch submenu ergonomics, theme sync, zero-patch ConnectRPC Smart Marketplace hook)
- [x] Verify `web/zr/bridge.js` passes `node --check`

### Phase 3: Android Host App (`com.agy.zr`) & Build Pipeline
- [x] Write pure Java 8 Android host (`CoreServerService`, `CoreProcessSupervisor`, `CoreEnvironment`, `CoreState`, `RuntimePaths`, `RuntimeInstaller`, `ManifestVerifier`, `NetworkDnsMonitor`, `ZrUpdateManager`, `UpdateApkProvider`, `BackupManager`, `ZrAndroidBridge`, `MainActivity`, `LocalAssetServer`, `AppHtmlInjector`, `ZrWebViewClient`, `ZrWebChromeClient`, `SplashOverlay`)
- [x] Write `env/prepare_bootstrap.py` (exact 10-char rewrite `/data/data/com.termux/files/usr` -> `/data/data/com.agy.zr/files/usr`, 3487 files, 614 rewritten, 1213 symlinks)
- [x] Write `build.sh` non-Gradle 9-phase pipeline + `.github/workflows/auto-release.yml` + generate permanent release keystore (`~/.keys/antigravity-zr.keystore`, backup in `.local-secrets/antigravity-zr.keystore`, cert SHA-256 `74687e256c087576ab8b5b8961d54e9c8deeb4a66c7f4d857a5c0a5bd446610a`)
- [x] Verify `ld-linux --list`, SHA-256 `manifest.json`, `apksigner verify` (v2+v3), and Craft Anything `android_package_show`

### Phase 4: Staged Lower-Version APK Build & Device Verification
- [x] Build lower version APK `Antigravity-ZR-Android-v2.41.1.apk` (`versionCode=2410100`, SHA-256 `ca6f02a97203e94fc5f9054a4e844c8f87295db1528014efdced8ecc0824e021`) with `__APP_CONFIG__.productName="antigravity-app"` fix + copied to `/storage/emulated/0/Download/`
- [x] User installed `Antigravity-ZR-Android-v2.41.1.apk` on phone — engine booted, Web UI rendered cleanly, and Google OAuth login succeeded!
- [x] Rebuild `Antigravity-ZR-Android-v2.42.0.apk` (`versionCode=2420000`, SHA-256 `f3cab6db462e5e08093790a9d514c07e266d767cb047538ed884c33c6de1c43b`) with the verified UI fix and same release keystore

### Phase 5: GitHub Repo, Actions Auto-Release & Live OTA Upgrade Test
- [x] Authenticated `gh` as `zamallrock` & created public repo `https://github.com/zamallrock/antigravity-android-zr`
- [x] Configured permanent keystore Secrets (`ZR_KEYSTORE_B64`, `ZR_KEY_ALIAS`, `ZR_KEY_PASS`) + pushed source & `.github/workflows/auto-release.yml`
- [x] Published GitHub Release `v2.42.0` (`Antigravity-ZR-Android-v2.42.0.apk`, 152,171,658 bytes, state: `uploaded`)
- [ ] User verifies live OTA auto-update (`v2.41.1` -> `v2.42.0`) on phone and confirms login/chats persist intact

### Phase 6: 6 ZR Plugins (`zamallrock/antigravity-android-zr-plugins`)
- [ ] Create `zamallrock/antigravity-android-zr-plugins` + `catalog.json` OTA schema
- [ ] Plugin 1: `zr-github` (build + test)
- [ ] Plugin 2: `zr-remotion` (build + test)
- [ ] Plugin 3: `zr-video-studio` (build + test)
- [ ] Plugin 4: `zr-peakcut` (build + test)
- [ ] Plugin 5: `zr-craft-anything` (build + test)
- [ ] Plugin 6: `zr-office-studio` (build + test)

## Activity Log
- 2026-12-18: Initialized project tracker and locked specifications.
