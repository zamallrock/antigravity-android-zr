<p align="center">
  <img src="branding/ic_launcher_source.png" width="128" height="128" alt="Logo Antigravity ZR">
</p>

<h1 align="center">Antigravity ZR for Android</h1>

<p align="center">
  <a href="README.md">English</a> | <strong>Bahasa Indonesia</strong> | <a href="https://zamallrock.github.io/antigravity-android-zr/">Website</a>
</p>

<p align="center">
  Host Android mandiri tidak resmi untuk Google Antigravity, dibangun dari rilis resmi Linux ARM64 dengan dukungan native live <strong>ZR Theme</strong>, login Gemini Web modular <strong>ZRagy</strong>, dan katalog 9 plugin ARM64.
</p>

<p align="center">
  <a href="https://github.com/zamallrock/antigravity-android-zr/releases/latest"><img src="https://img.shields.io/github/v/release/zamallrock/antigravity-android-zr?label=release&color=8B5CF6" alt="Rilis terbaru"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20ARM64-22D3EE" alt="Android 7.0+ ARM64">
  <img src="https://img.shields.io/badge/root-not%20required-64748B" alt="Tanpa root">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache%202.0-FBBF24" alt="Lisensi Apache 2.0"></a>
</p>

---

Antigravity ZR menjalankan `language_server` dan Web UI resmi Google Antigravity langsung di ponsel Android. Aplikasi ini tidak memakai PRoot, QEMU, root, atau aplikasi pendamping. Package ID-nya adalah `com.agy.zr` dan engine lokal berjalan di `127.0.0.1:45167`, sehingga bisa dipasang berdampingan dengan build Antigravity lain di perangkat yang sama.

## Unduh

Ambil APK terbaru dari [Releases](https://github.com/zamallrock/antigravity-android-zr/releases/latest) lalu pasang. Setelah terpasang, aplikasi memeriksa rilis baru dari repositori ini dan memperbarui dirinya secara langsung.

| Kebutuhan | Nilai |
| :--- | :--- |
| Versi Android | 7.0 atau lebih baru (`minSdk 24`) |
| CPU | ARM64 (`aarch64`) |
| Root | Tidak diperlukan |
| Package ID | `com.agy.zr` |
| Port engine | `127.0.0.1:45167` |

> **Catatan Google Play Protect:** Seperti Termux, APK ini sengaja menargetkan Android 9 (`targetSdkVersion 28`) agar `bash`, `pkg`, dan binary plugin ARM64 dapat dieksekusi dari penyimpanan aplikasi tanpa root. Di Android 14+, jika Play Protect menampilkan peringatan bahwa aplikasi dibuat untuk versi Android lebih lama, ketuk **Tetap pasang**.

## Fitur

### ZR Theme & Robot Ekspresif Live
Antigravity ZR menyertakan dukungan host bawaan untuk [ZR Theme](https://github.com/zamallrock/antigravity-zr-theme) (pasang satu ketuk dari Marketplace, tanpa patch `app.asar`):

<p align="center">
  <img src="docs/images/zr-theme-android.jpg" alt="Tangkapan layar live ZR Theme di Antigravity ZR Android" width="100%">
</p>

- **Tiga preset gelap dengan kontras teks, sintaks, dan tombol berstandar WCAG AA**: **ZR Obsidian** (`#0E0F16`), **ZR Slate Purple** (`#12101C`), dan **ZR Titanium** (`#111319`), disesuaikan untuk keterbacaan kode dan sesi mobile yang panjang.
- **Aset RGBA transparan asli**: Robot ZR bersedekap statis menyambut di Mobile Home (`home-zr-0-mobile.webp`), sementara aplikasi memuat lebih awal aset WebP live saat startup sehingga saat masuk ke Chat, robot meja dua monitor langsung tampil tanpa kedipan wallpaper statis.
- **Reaksi live real-time di Android**: digerakkan oleh hook pure-Rust berumur pendek (`bin/zr-theme-hook`, keluar setelah tiap event) beserta sinyal composer dan UI langsung:
  - **Idle**: kedipan mata visor alami dan kursor Monitor 2 yang tenang.
  - **Thinking**: beralih halus ke pose tangan di dagu dengan animasi titik berpikir.
  - **Typing & Tool Calls**: ketukan jari halus di keyboard, guliran kode terpotong rapi di dalam bezel Monitor 2, dan LED antena berdenyut.
  - **Done**: mata senang `^ ^` dan centang hijau emerald di Monitor 2 sebelum kembali ke idle.
- **Beban ringan saat dimatikan**: aktif otomatis setelah **ZR Theme** terpasang; matikan kapan saja di **Settings > Application ZR** untuk menghentikan canvas chat, loop animasi, dan polling latar belakang.
- **Repo tema lintas platform**: plugin [antigravity-zr-theme](https://github.com/zamallrock/antigravity-zr-theme) yang sama juga dapat dipasang di Antigravity Desktop (Windows, macOS, Linux) dengan framing Home `16:9` khusus dan robot Chat Animated WebP transparan.

### Engine resmi, native di Android
Build ini mengambil `language_server` dan Web UI dari tarball resmi Linux ARM64 Google lalu menjalankannya memakai glibc kompatibel Android. Pada peluncuran pertama, aplikasi mengekstrak userspace Bionic berbasis Termux ke `files/usr` agar agent memiliki `bash`, `pkg`, `curl`, `git`, dan utilitas shell standar.

Karena terhubung langsung ke engine resmi Google Antigravity memakai login Anda sendiri, **seluruh model Antigravity tersedia sesuai paket akun** (**Free**, **Plus**, **Pro**, atau **Ultra**).

### Pembaruan tanpa menghapus data
`ZrUpdateManager` membaca GitHub Release terbaru, mengunduh APK di latar belakang, memverifikasi ukuran, header ZIP, dan nama paket, lalu menyerahkannya ke installer paket Android. Pembaruan hanya mengganti `files/runtime/` dan `files/web/`. Percakapan, login, pengaturan, dan plugin di `files/.gemini/` serta paket yang dipasang di `files/usr/` tetap utuh.

### Pengaturan Application ZR
Layar **Application ZR** terpisah di dalam Settings berisi opsi khusus Android:

- Panel **ZRagy (Gemini Web)** (modular, tampil otomatis di paling atas saat plugin `zragy` aktif): login akun Gemini Web lewat Android WebView bawaan (`ZragyLoginDialog`) atau impor `cookies.txt`, ganti akun aktif, lihat jumlah request harian serta status cooldown `429`, dan toggle **Aktif otomatis di chat baru**
- Bahasa aplikasi: Auto, English, Indonesian, Spanish, Russian, Arabic, Simplified Chinese, Traditional Chinese
- Pemeriksaan pembaruan manual dan status OTA
- Backup dan restore percakapan, skill, plugin, dan pengaturan proyek ke `Download/`
- Toggle **ZR Typing Robot** (robot Chat live saat `ZR Theme` terpasang; menghentikan canvas chat dan loop animasi saat dimatikan)
- Toggle **Show ZR Ponytail Band** (tampilkan atau sembunyikan pita status Ponytail langsung dari Settings tanpa mengetik `/zrponytail band`)
- Toggle untuk menyembunyikan pemilih izin dan tombol suara pada kolom input chat
- Kontrol daya: auto-stop saat idle (default 10 menit), stop saat di-swipe dari recents, CPU wake lock, dan Stop & Exit

### Hemat memori
Engine Go mendapat batas `GOMEMLIMIT` berdasarkan RAM perangkat:

| RAM Perangkat | `GOMEMLIMIT` |
| :--- | :--- |
| hingga 4.2 GB | 256 MiB |
| hingga 6.4 GB | 384 MiB |
| hingga 8.6 GB | 512 MiB |
| di atas 8.6 GB | 768 MiB |

Saat aplikasi berada di latar belakang tanpa aktivitas agent, engine berhenti otomatis sesuai durasi idle yang Anda pilih.

### Marketplace plugin
Marketplace menyediakan rak **Built for Antigravity ZR** berisi sembilan plugin native ARM64 (**ZRagy**, **ZR Theme**, **ZR GitHub**, **ZR Ponytail**, **ZR Remotion**, **ZR Video 3D**, **ZR PeakCut**, **ZR Craft Anything**, dan **ZR Office**). Katalognya dikelola di [antigravity-android-zr-plugins](https://github.com/zamallrock/antigravity-android-zr-plugins).

Saat **[ZRagy](https://zamallrock.github.io/zragy/)** ([zamallrock/zragy](https://github.com/zamallrock/zragy)) aktif, obrolan harian, tanya jawab, pencarian web, dan diskusi file berjalan memakai kuota Gemini Web terpisah dengan `0` token Antigravity lewat hook Pure Rust (`std`-only) *clean-room*, sambil menjaga setiap percakapan terikat 1-ke-1 dan tersinkron dua arah dengan coding lokal (`@local` Auto-Handoff).

Saat **ZR Ponytail** aktif, **ZR Ponytail Band** 1 baris yang ringkas muncul di atas kolom input chat untuk menampilkan mode aktif (`LITE`, `FULL`, `ULTRA`, `OFF`), pemakaian token aktual dari `transcript.jsonl`, jumlah giliran, rasio reuse, dan pintasan cepat (`Review`, `Audit`, `Debt`, `Help`, `Hide`). Saat plugin tidak terpasang atau dinonaktifkan, Band tidak dipasang (hanya listener event ringan yang tetap terdaftar).

### Izin sesuai kebutuhan
Saat startup, aplikasi hanya meminta izin notifikasi (Android 13+). Backup dan Restore memakai pemilih file sistem Android (SAF, default ke `Download/`), sehingga tidak perlu izin penyimpanan runtime tambahan.

## Lokasi penyimpanan data

| Path | Isi | Disimpan saat update | Disimpan saat uninstall |
| :--- | :--- | :---: | :---: |
| `files/.gemini/` | Chat, artefak, login, pengaturan, plugin | Ya | Tidak, ekspor backup terlebih dahulu |
| `files/usr/` | Shell dan paket yang dipasang dengan `pkg` | Ya | Tidak |
| `files/runtime/`, `files/web/` | Engine dan Web UI | Diganti | Tidak |
| `/storage/emulated/0/...` | Folder proyek yang Anda tambahkan sendiri | Ya | Ya |

Percakapan yang dimulai tanpa folder proyek berjalan di dalam `files/` dan disimpan di `files/.gemini/antigravity-app/brain/`.

<details>
<summary><strong>Referensi Developer: Cara Build, GitHub Actions & Struktur Proyek</strong></summary>

### Cara Build

`build.sh` berjalan di Android (shell bergaya Termux) atau Linux. Repositori ini tidak menyimpan binary upstream. Letakkan dulu di bawah `vendor/` dan `core/` (lihat `.github/workflows/auto-release.yml` untuk langkah unduhan persisnya).

**Tool yang dibutuhkan:** `aapt`, `javac`, `java`, `d8`, `zipalign`, `apksigner`, `zip`, `unzip`, `python3`, `sha256sum`, dan `keytool` (ditambah `clang` pada `aarch64` saat membangun ulang `env/zr_deb_rewrite.c`), serta JAR platform Android di `tools/android.jar`. Set `KEY_PASS` (atau simpan di `$HOME/.keys/antigravity-zr.pass` dengan `chmod 600`) sebelum build.

```bash
# Build versi terbaru dari config/app.env
bash build.sh

# Build versi tertentu
bash build.sh --version 2.42.0
bash build.sh --version 2.43.0

# Build revisi dari versi upstream yang sama (versionCode 2430001)
bash build.sh --version 2.43.0-zr1
```

`build.sh` menulis APK bertanda tangan (`v2+v3`) ke `dist/`. Selama build, `patches/patch_runner.py` mencari batas fungsi Go secara dinamis dari `pclntab` (tanpa offset tetap) dan membatalkan build jika ada patch yang gagal verifikasi.

#### Rilis otomatis (GitHub Actions)

`.github/workflows/auto-release.yml` berjalan setiap hari pada `04:00 UTC`, atau kapan saja saat dijalankan manual dari tab **Actions**:

1. Memeriksa `antigravity.google/download` untuk versi terbaru Linux ARM64.
2. Melewati proses jika GitHub Release untuk versi tersebut sudah tersedia.
3. Mengunduh Antigravity upstream, bootstrap Termux, `glibc` kompatibel Android, dan sertifikat CA.
4. Membangun, menandatangani dengan keystore yang tersimpan di GitHub Actions secrets terenkripsi (`ZR_KEYSTORE_B64`, `ZR_KEY_ALIAS`, `ZR_KEY_PASS`), lalu memublikasikan rilis baru.

### Struktur proyek

| Path | Fungsi |
| :--- | :--- |
| `app/src/main/java/com/agy/zr/backup/` | Backup dan restore selektif (`Download/`) |
| `app/src/main/java/com/agy/zr/bridge/` | Bridge JavaScript, routing aset tema, helper akun ZRagy, dan installer atomik Marketplace |
| `app/src/main/java/com/agy/zr/core/` | Supervisor engine, foreground service, batas daya & RAM |
| `app/src/main/java/com/agy/zr/runtime/` | Verifikasi aset, ekstraktor bootstrap Bionic, path sandbox |
| `app/src/main/java/com/agy/zr/ui/` | Host WebView, splash overlay, server aset lokal, dan `ZragyLoginDialog` modular |
| `app/src/main/java/com/agy/zr/update/` | Pemeriksa OTA GitHub Releases dan provider installer APK |
| `app/src/main/res/` | Ikon launcher adaptif, logo splash, ikon notifikasi |
| `web/zr/` | Injeksi `bridge.js`, `zr_settings.js` (panel Application ZR & ZRagy 7 bahasa), `zr_band.js` (Ponytail Band), dan `zr_robot.js` (host ZR Theme live) |
| `patches/` | Patcher binary AOT fail-closed untuk `language_server` |
| `env/` | Penulis ulang prefix bootstrap Termux (`com.termux` -> `com.agy.zr`) |
| `config/app.env` | Metadata aplikasi, package ID, port, dan URL katalog |
| `.github/workflows/` | Alur kerja build dan rilis otomatis harian |

</details>

<details>
<summary><strong>Kredit</strong></summary>

- [Google Antigravity](https://antigravity.google): `language_server` dan Web UI resmi Linux ARM64.
- [werdio325-png/antigravity-android](https://github.com/werdio325-png/antigravity-android) (Apache-2.0) dan [Yhoanes/antigravity-android](https://github.com/Yhoanes/antigravity-android): inspirasi pendekatan port native Android ARM64 tanpa root, PRoot, maupun QEMU.
- [Termux](https://github.com/termux/termux-packages) dan [termux-glibc](https://packages.termux.dev/apt/termux-glibc/): bootstrap userspace Bionic dan pustaka glibc kompatibel Android.
- [DietrichGebert/ponytail](https://github.com/DietrichGebert/ponytail): inspirasi ZR Ponytail Band opsional di atas input chat.

</details>

## Lisensi

Kode sumber asli di repositori ini menggunakan [Apache License 2.0](LICENSE). Google Antigravity, paket Termux, dan glibc adalah komponen pihak ketiga dengan ketentuan masing-masing; lihat [NOTICE](NOTICE).

## Penafian

Antigravity ZR adalah proyek komunitas tidak resmi oleh [zamallrock](https://github.com/zamallrock). Proyek ini tidak berafiliasi dengan, didukung oleh, atau disponsori oleh Google. "Google" dan "Antigravity" adalah merek dagang Google LLC.
