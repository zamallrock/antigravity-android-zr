# Antigravity ZR for Android (Unofficial)

Standalone native ARM64 Android host for Google Antigravity (`com.agy.zr`), built directly from official Google Antigravity Linux ARM64 releases with GitHub Releases OTA auto-updates that preserve all user data across upgrades.

## Highlights

- **Direct Upstream Parity:** Runs official Google Antigravity Linux ARM64 `language_server` and Web Workbench natively on Android via Android-compatible glibc (`targetSdkVersion 28`, no PRoot/QEMU virtualization).
- **Standalone Native Execution:** Full engine runtime, OAuth login, terminal Bionic userspace (`/data/data/com.agy.zr/files/usr`), Backup/Restore, and OTA updates run directly on stock Android without root or external bridge apps.
- **In-Place OTA Updates Without Data Loss:** `ZrUpdateManager` checks `zamallrock/antigravity-android-zr` GitHub Releases, verifies APK size/ZIP/package signature, and installs via Android's System PackageInstaller (`UpdateApkProvider`). Only `files/runtime/` and `files/web/` are updated; `files/.gemini/` (chats, auth tokens, settings, plugins) and `files/usr/` remain untouched.
- **Dynamic AOT Patcher (`patches/patch_runner.py`):** Resolves Go `pclntab` function bounds dynamically (no fixed offsets, fail-closed, idempotent) for Android seccomp (`faccessat2`, `fchmodat2`, `pidfd_open`, `copy_file_range`), `CONFIG_USER_NS=n` fallback, and relative DNS (`etc//resolv.conf`).
- **Side-by-Side Safe:** Uses `com.agy.zr` (exact 10-character package ID matching `com.termux` for ELF prefix rewriting) on dedicated loopback port `45167`.

## Building Locally

```bash
# Build v2.41.1 (lower version for OTA upgrade verification)
bash build.sh --version 2.41.1

# Build v2.42.0 (latest upstream)
bash build.sh --version 2.42.0
```

> Unofficial community project by `zamallrock`. Not affiliated with or endorsed by Google.
