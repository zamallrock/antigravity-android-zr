<p align="center">
  <img src="branding/ic_launcher_source.png" width="128" height="128" alt="Antigravity ZR logo">
</p>

<h1 align="center">Antigravity ZR for Android</h1>

<p align="center">
  <strong>English</strong> | <a href="README.id.md">Bahasa Indonesia</a> | <a href="https://zamallrock.github.io/antigravity-android-zr/">Website</a>
</p>

<p align="center">
  Unofficial standalone Android host for Google Antigravity, built from the official Linux ARM64 release with native live <strong>ZR Theme</strong> support, modular <strong>ZRagy</strong> Gemini Web login, and a 9-plugin ARM64 catalog.
</p>

<p align="center">
  <a href="https://github.com/zamallrock/antigravity-android-zr/releases/latest"><img src="https://img.shields.io/github/v/release/zamallrock/antigravity-android-zr?label=release&color=8B5CF6" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20ARM64-22D3EE" alt="Android 7.0+ ARM64">
  <img src="https://img.shields.io/badge/root-not%20required-64748B" alt="No root required">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache%202.0-FBBF24" alt="Apache 2.0 License"></a>
  <a href="https://x.com/zamallrock"><img src="https://img.shields.io/badge/X-%40zamallrock-000000?logo=x&logoColor=white" alt="X @zamallrock"></a>
</p>

---

Antigravity ZR runs the official Google Antigravity `language_server` and Web UI directly on an Android phone. It does not use PRoot, QEMU, root, or any helper app. The package ID is `com.agy.zr` and the local engine listens on `127.0.0.1:45167`, so it can sit next to other Antigravity builds on the same device.

## Download

Grab the latest APK from [Releases](https://github.com/zamallrock/antigravity-android-zr/releases/latest) and install it. Once installed, the app checks this repository for new releases and updates itself in place.

| Requirement | Value |
| :--- | :--- |
| Android version | 7.0 or newer (`minSdk 24`) |
| CPU | ARM64 (`aarch64`) |
| Root | Not required |
| Package ID | `com.agy.zr` |
| Engine port | `127.0.0.1:45167` |

> **Google Play Protect note:** Like Termux, this APK intentionally targets Android 9 (`targetSdkVersion 28`) so `bash`, `pkg`, and ARM64 plugin binaries can execute from app storage without root. On Android 14+, if Play Protect warns that the app was built for an older version of Android, tap **Install anyway**.

## Features

### ZR Theme & Live Expressive Robot
Antigravity ZR includes built-in host support for [ZR Theme](https://github.com/zamallrock/antigravity-zr-theme) (installable in one tap from the Marketplace, with zero `app.asar` patching):

<p align="center">
  <img src="docs/images/zr-theme-android.jpg" alt="Antigravity ZR Android live ZR Theme screenshots" width="100%">
</p>

- **Three dark presets with WCAG AA body, syntax & button-fill contrast**: **ZR Obsidian** (`#0E0F16`), **ZR Slate Purple** (`#12101C`), and **ZR Titanium** (`#111319`), tuned for readable code and long mobile sessions.
- **True transparent RGBA artwork**: a static crossed-arms Robot ZR greets you on Mobile Home (`home-zr-0-mobile.webp`), while the app preloads the live WebP assets at startup so switching into Chat opens the dual-monitor Desk Robot with no static-wallpaper flash.
- **Real-time live reactions on Android**: driven by a short-lived pure-Rust hook (`bin/zr-theme-hook`, exits after each event) plus live composer and UI signals:
  - **Idle**: natural visor eye blinks and calm Monitor 2 cursor.
  - **Thinking**: crossfades to the hand-on-chin thinking pose with animated thinking dots.
  - **Typing & Tool Calls**: subtle keyboard finger taps, scrolling code clipped strictly inside Monitor 2's bezel, and a pulsing antenna LED.
  - **Done**: happy `^ ^` eyes and a glowing emerald checkmark on Monitor 2 before settling back to idle.
- **Low overhead when turned off**: active by default once **ZR Theme** is installed; turn it off anytime in **Settings > Application ZR** to stop the chat canvas, animation loop, and background polling.
- **Cross-platform theme repo**: the same [antigravity-zr-theme](https://github.com/zamallrock/antigravity-zr-theme) plugin also installs on Antigravity Desktop (Windows, macOS, Linux) with dedicated `16:9` Home framing and a transparent Animated WebP Chat robot.

### Official engine, native on Android
The build takes `language_server` and the Web UI from Google's Linux ARM64 tarball and runs them with an Android-compatible glibc. On first launch, the app unpacks a Termux-based Bionic userspace into `files/usr` so the agent has `bash`, `pkg`, `curl`, `git`, and standard shell utilities.

Because it connects directly to the official Google Antigravity engine using your own login, **all Antigravity models are available based on your account plan** (**Free**, **Plus**, **Pro**, or **Ultra**).

### Updates that keep your data
`ZrUpdateManager` reads the latest GitHub Release, downloads the APK in the background, checks its size, ZIP header, and package name, then hands it to Android's package installer. An update only replaces `files/runtime/` and `files/web/`. Your chats, login, settings, and plugins in `files/.gemini/` and your installed packages in `files/usr/` stay where they are.

### Application ZR settings
A separate **Application ZR** screen inside Settings holds the Android-specific options:

- **ZRagy (Gemini Web)** panel (modular, shown automatically at the top when the `zragy` plugin is enabled): sign in to Gemini Web accounts via the built-in Android WebView (`ZragyLoginDialog`) or `cookies.txt` import, switch active accounts, view daily request counts and `429` cooldown status, and toggle **Auto-enable on new chats**
- App language: Auto, English, Indonesian, Spanish, Russian, Arabic, Simplified Chinese, Traditional Chinese
- Manual update check and OTA status
- Backup and restore of conversations, skills, plugins, and project settings to `Download/`
- **ZR Typing Robot** toggle (live Chat robot when `ZR Theme` is installed; stops the chat canvas and animation loop when off)
- **Show ZR Ponytail Band** toggle (show or hide the Ponytail status band directly from Settings without typing `/zrponytail band`)
- Toggles to hide the permissions selector and voice button in the chat input bar
- Power controls: idle auto-stop (default 10 minutes), stop on swipe-away, CPU wake lock, and Stop & Exit

### Light on memory
The Go engine gets a `GOMEMLIMIT` based on the phone's RAM:

| Device RAM | `GOMEMLIMIT` |
| :--- | :--- |
| up to 4.2 GB | 256 MiB |
| up to 6.4 GB | 384 MiB |
| up to 8.6 GB | 512 MiB |
| above 8.6 GB | 768 MiB |

When the app is in the background with no agent activity, the engine stops after the idle timeout you pick.

### Plugin marketplace
The Marketplace includes a **Built for Antigravity ZR** shelf with nine native ARM64 plugins (**ZRagy**, **ZR Theme**, **ZR GitHub**, **ZR Ponytail**, **ZR Remotion**, **ZR Video 3D**, **ZR PeakCut**, **ZR Craft Anything**, and **ZR Office**). The catalog lives in [antigravity-android-zr-plugins](https://github.com/zamallrock/antigravity-android-zr-plugins).

When **[ZRagy](https://zamallrock.github.io/zragy/)** ([zamallrock/zragy](https://github.com/zamallrock/zragy)) is enabled, daily chat, Q&A, web search, and file discussions run on your separate Gemini Web quota at `0` Antigravity tokens through a clean-room Pure Rust (`std`-only) hook, keeping each conversation bound 1-to-1 and synced two-way with local coding (`@local` Auto-Handoff).

When **ZR Ponytail** is enabled, a compact 1-line **ZR Ponytail Band** appears above the chat composer showing the active mode (`LITE`, `FULL`, `ULTRA`, `OFF`), live token usage from `transcript.jsonl`, turn count, reuse ratio, and quick shortcuts (`Review`, `Audit`, `Debt`, `Help`, `Hide`). When the plugin is not installed or disabled, the Band stays unmounted (only lightweight event listeners remain registered).

### Permissions on demand
At startup the app only asks for notification permission (Android 13+). Backup and Restore use Android's system file picker (SAF, defaulting to `Download/`), so no runtime storage permission prompt is required.

## Where your data lives

| Path | Contents | Kept on update | Kept on uninstall |
| :--- | :--- | :---: | :---: |
| `files/.gemini/` | Chats, artifacts, login, settings, plugins | Yes | No, export a backup first |
| `files/usr/` | Shell and packages installed with `pkg` | Yes | No |
| `files/runtime/`, `files/web/` | Engine and Web UI | Replaced | No |
| `/storage/emulated/0/...` | Project folders you add yourself | Yes | Yes |

Conversations started without a project folder run inside `files/` and are saved under `files/.gemini/antigravity-app/brain/`.

<details>
<summary><strong>Developer Reference: Building from Source, GitHub Actions & Project Layout</strong></summary>

### Building

`build.sh` runs on Android (Termux-style shell) or Linux. This repository does not store upstream binaries. Place them under `vendor/` and `core/` first (see `.github/workflows/auto-release.yml` for the exact download steps).

**Required tools:** `aapt`, `javac`, `java`, `d8`, `zipalign`, `apksigner`, `zip`, `unzip`, `python3`, `sha256sum`, and `keytool` (plus `clang` on `aarch64` when rebuilding `env/zr_deb_rewrite.c`), and the Android platform JAR at `tools/android.jar`. Set `KEY_PASS` (or place it in `$HOME/.keys/antigravity-zr.pass` with `chmod 600`) before building.

```bash
# Build latest version from config/app.env
bash build.sh

# Build a specific version
bash build.sh --version 2.42.0
bash build.sh --version 2.43.0

# Build a revision of the same upstream version (versionCode 2430001)
bash build.sh --version 2.43.0-zr1
```

`build.sh` writes the signed APK (`v2+v3`) to `dist/`. During the build, `patches/patch_runner.py` resolves Go function bounds dynamically from `pclntab` (no fixed offsets) and aborts if any patch fails verification.

#### Automatic releases (GitHub Actions)

`.github/workflows/auto-release.yml` runs daily at `04:00 UTC`, or whenever you start it manually from the **Actions** tab:

1. Checks `antigravity.google/download` for the latest Linux ARM64 version.
2. Skips if a GitHub Release for that version already exists.
3. Downloads upstream Antigravity, Termux bootstrap, Android-compatible `glibc`, and CA certificates.
4. Builds, signs with the keystore stored in encrypted GitHub Actions secrets (`ZR_KEYSTORE_B64`, `ZR_KEY_ALIAS`, `ZR_KEY_PASS`), and publishes a new release.

### Project layout

| Path | Purpose |
| :--- | :--- |
| `app/src/main/java/com/agy/zr/backup/` | Selective backup and restore (`Download/`) |
| `app/src/main/java/com/agy/zr/bridge/` | JavaScript bridge, theme asset routing, ZRagy account helpers, and atomic Marketplace installer |
| `app/src/main/java/com/agy/zr/core/` | Engine supervisor, foreground service, power & RAM limits |
| `app/src/main/java/com/agy/zr/runtime/` | Asset verification, Bionic bootstrap unpacker, sandbox paths |
| `app/src/main/java/com/agy/zr/ui/` | WebView host, splash overlay, local asset server, and modular `ZragyLoginDialog` |
| `app/src/main/java/com/agy/zr/update/` | GitHub Releases OTA checker and APK installer provider |
| `app/src/main/res/` | Adaptive launcher icons, splash logo, notification icon |
| `web/zr/` | Injected `bridge.js`, `zr_settings.js` (7-language Application ZR & ZRagy panel), `zr_band.js` (Ponytail Band), and `zr_robot.js` (Live ZR Theme host) |
| `patches/` | Fail-closed AOT binary patcher for `language_server` |
| `env/` | Termux bootstrap prefix rewriter (`com.termux` -> `com.agy.zr`) |
| `config/app.env` | App metadata, package ID, port, and catalog URL |
| `.github/workflows/` | Automated daily build and release workflow |

</details>

<details>
<summary><strong>Credits</strong></summary>

- [Google Antigravity](https://antigravity.google): official Linux ARM64 `language_server` and Web UI.
- [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) (Apache-2.0) and [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android): inspiration for the native non-root Android ARM64 porting approach without PRoot or QEMU.
- [Termux](https://github.com/termux/termux-packages) and [termux-glibc](https://packages.termux.dev/apt/termux-glibc/): Bionic userspace bootstrap and Android-compatible glibc libraries.
- [DietrichGebert/ponytail](https://github.com/DietrichGebert/ponytail): inspiration for the optional ZR Ponytail Band above the chat input.

</details>

## License

The original source code in this repository uses the [Apache License 2.0](LICENSE). Google Antigravity, Termux packages, and glibc are third-party components under their own terms; see [NOTICE](NOTICE).

## Disclaimer

Antigravity ZR is an unofficial community project by [zamallrock](https://github.com/zamallrock). It is not affiliated with, endorsed by, or supported by Google. "Google" and "Antigravity" are trademarks of Google LLC.
