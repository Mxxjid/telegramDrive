<div align="center">

# TelegramDrive

**Turn Telegram into a fast, encrypted, local-first cloud drive.**

A native Android client powered by a shared Rust MTProto core — direct device-to-Telegram communication with **zero third-party middleman servers** and **zero embedded developer API keys**.

[![Release](https://img.shields.io/github/v/release/Mxxjid/telegramDrive?style=flat-square&color=00B4D8)](https://github.com/Mxxjid/telegramDrive/releases/latest)
[![CI](https://img.shields.io/github/actions/workflow/status/Mxxjid/telegramDrive/ci.yml?branch=main&style=flat-square&label=CI)](https://github.com/Mxxjid/telegramDrive/actions/workflows/ci.yml)
[![Android Release](https://img.shields.io/badge/Android-v1.1.0%20(arm64--v8a)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/Mxxjid/telegramDrive/releases/tag/android-v1.1.0)
[![Linux Release](https://img.shields.io/badge/Linux-v0.3.0%20(.deb)-FCC624?style=flat-square&logo=linux&logoColor=black)](https://github.com/Mxxjid/telegramDrive/releases/tag/desktop-v0.3.0)
[![Windows Release](https://img.shields.io/badge/Windows-v0.3.0%20(x64--setup.exe)-0078D4?style=flat-square&logo=windows11&logoColor=white)](https://github.com/Mxxjid/telegramDrive/releases/tag/desktop-v0.3.0)
[![Core](https://img.shields.io/badge/Rust-drive--core%20%2B%20UniFFI-DEA584?style=flat-square&logo=rust&logoColor=white)](crates/drive-core)
[![UI](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](apps/android)

[Android APK (`android-v1.1.0`)](https://github.com/Mxxjid/telegramDrive/releases/tag/android-v1.1.0) · [Linux `.deb` (`desktop-v0.3.0`)](https://github.com/Mxxjid/telegramDrive/releases/tag/desktop-v0.3.0) · [Windows `setup.exe` (`desktop-v0.3.0`)](https://github.com/Mxxjid/telegramDrive/releases/tag/desktop-v0.3.0) · [Architecture](#architecture--repository-structure) · [Security (`TDV1`)](#security--vault-encryption-tdv1) · [Building from Source](#building-from-source)

</div>

---

## Overview

**TelegramDrive** turns your own Telegram **Saved Messages** or private channels into a structured, high-speed cloud drive on Android. Every heavy subsystem — MTProto networking, SQLite indexing, FTS5 search, streaming chunk I/O, and AES-256-GCM encryption — lives in a pure Rust engine (`crates/drive-core`), bridged via [UniFFI](crates/drive-ffi) into a native Kotlin + Jetpack Compose client (`apps/android`).

- **Direct MTProto:** Connects directly to Telegram servers using [`grammers`](crates/drive-core/Cargo.toml) (`0.12`). No backend relay, no analytics, no accounts beyond your own Telegram login.
- **Local-First Speed:** A bundled SQLite database with WAL mode and FTS5 powers instant browsing and offline search even when you are disconnected.
- **Bring Your Own Keys:** APKs are built with zero embedded developer `TG_API_ID` / `TG_API_HASH`. You supply your own free keys on first launch, stored encrypted on-device via Android Keystore.

---

## Features

### Local-First Drive
- **SQLite + FTS5 Instant Search:** Local metadata index with WAL journaling and full-text search across filenames.
- **Nested Virtual Folders:** Create folders, browse breadcrumbs, move files between folders or back to root (with best-effort Telegram `[td:path=...]` caption sync that preserves `[td:vault=...]` tags).
- **Flexible Browsing:** Grid and List layouts with smooth animated switching, sorting by date, name, or size, and swipe-to-refresh.
- **Universal Image Previews:** Native decoding for **JPEG, PNG, WebP, GIF, HEIC/HEIF, AVIF, BMP, and ICO** via Android `ImageDecoder` (with `BitmapFactory` fallback) and an off-main-thread `64 MiB` LRU disk thumbnail cache.
- **Built-in PDF Viewer:** Open and inspect PDF documents directly inside the app.

### High-Speed Transfers
- **Parallel Pipelined MTProto:** Streams `512 KiB` parts across up to **5 concurrent workers** per transfer (automatically throttling to **2 workers** on `FLOOD_WAIT`).
- **>2 GB Split File Support:** Transparently splits files larger than Telegram's 2 GB limit into multi-part `ChunkManifest` entries and reassembles them seamlessly on download or stream.
- **True Pause & Resume:** Persisted SQLite checkpoints (`transfer_queue` schema v3) for both **uploads** and **downloads**, with Retry and Cancel controls.
- **Background Reliability:** Runs transfers inside an Android `dataSync` foreground service with rate-limit-aware `FLOOD_WAIT` backoff and live speed readouts.

### Streaming & Gallery Media Experience
- **Zero-Download Streaming:** Media3 (ExoPlayer) streams video and audio directly from Telegram — including `>2 GB` split manifests and encrypted Vault items — using a fixed `1 MiB` read-ahead buffer.
- **Continue Watching:** Persisted playback positions surface resumable videos in a carousel on the Media tab.
- **Gallery-Grade PhotoViewer:** Pure-black full-screen canvas, pinch/double-tap zoom & pan, full-context `HorizontalPager` swipe, tap-to-toggle HUD & system bars, auto-centered thumbnail filmstrip, and actions for **Share** (via `FileProvider`), **Download**, **Move to folder**, **Info**, and **Delete**.

### Onboarding, Privacy & Flagship UI
- **Guided BYO-API Onboarding:** Step-by-step setup (`1. API` → `2. Phone` → `3. Verify`) with a direct link to `my.telegram.org/apps`, paste shortcuts, and strict validation.
- **Split Country-Code Phone Input:** Curated picker of 48 countries (including custom dial code support), instant search, pasted `+` international auto-splitting, and strict E.164 normalization.
- **Built-In SOCKS5 Proxy:** Wire a SOCKS5 proxy (with optional auth) directly into the MTProto transport from the Auth screen, Profile sheet, or Settings.
- **App Lock PIN:** Optional PIN gate hashed with `PBKDF2WithHmacSHA256` (100,000 iterations) and configurable auto-lock timeouts.
- **Adaptive Themes & Tactile Motion:** **Obsidian Dark OLED** and **Crisp Light** themes with `Plus Jakarta Sans` typography (including `ExtraBold`), floating solid-icon navigation capsule, spring press-scale feedback, native `View.performHapticFeedback` haptics (with a Settings toggle), and auto-dismiss floating toasts.

---

## Security & Vault Encryption (`TDV1`)

Sensitive files uploaded to the **Vault** tab are end-to-end encrypted on your device before leaving for Telegram. Encrypted items are hidden from regular Drive listings and search results.

| Layer | Implementation |
| :--- | :--- |
| **Container Format** | `TDV1` magic header (`33` bytes) with streaming authenticated chunks |
| **Key Derivation** | **Argon2id** passphrase-based KDF (`argon2` `0.5`) |
| **Cipher & Chunking** | **AES-256-GCM** (`aes-gcm` `0.10`) over **`1 MiB`** streaming chunks (`16`-byte authentication tag per chunk; supports random-access decryption for streaming) |
| **Key Lifetime** | Held in RAM only while the Vault is unlocked and zeroized on lock |
| **Screen Protection** | Dynamic `FLAG_SECURE` enabled automatically while viewing the unlocked Vault tab |
| **On-Device Secrets** | Telegram `api_id` / `api_hash`, SOCKS5 proxy credentials, and App Lock PIN hash stored encrypted via **Android Keystore** |
| **Public-Repo Safety** | Zero hardcoded credentials, signing keys, `.session`, `.db`, `.p12`, `.jks`, or `.apk` artifacts committed |

> **Zero-Knowledge Notice:** Your Vault passphrase is never transmitted or stored. If you forget it, **encrypted Vault files cannot be recovered**.

---

## Architecture & Repository Structure

```text
┌────────────────────────────────────────────────────────────────┐
│            Android Client  (apps/android)                      │
│   Kotlin · Jetpack Compose · Material 3 · Media3 · Coil 3      │
│   dataSync Foreground Service · Android Keystore · AppHaptics  │
└───────────────────────────┬────────────────────────────────────┘
                            │  UniFFI (async proc-macros + JNA)
┌───────────────────────────▼────────────────────────────────────┐
│            FFI Bridge  (crates/drive-ffi)                      │
│   cdylib + rlib · thin DTO / error / callback translation      │
└───────────────────────────┬────────────────────────────────────┘
                            │
┌───────────────────────────▼────────────────────────────────────┐
│            Pure Rust Core  (crates/drive-core)                 │
│   • SQLite (WAL + FTS5) local index & transfer checkpoints     │
│   • grammers MTProto transport (SOCKS5 proxy, FLOOD_WAIT)      │
│   • Parallel 512 KiB pipelined uploads/downloads & manifests   │
│   • TDV1 streaming encryption (Argon2id + AES-256-GCM)         │
└───────────────────────────┬────────────────────────────────────┘
                            │  Direct MTProto (optional SOCKS5)
                            ▼
                    Telegram Servers
```

| Path | Description |
| :--- | :--- |
| [`Cargo.toml`](Cargo.toml) | Rust workspace root (`resolver = "2"`) with tuned release profile (`opt-level = 3`, `lto = "thin"`, `codegen-units = 1`, `strip = "symbols"`). |
| [`crates/drive-core`](crates/drive-core) | Platform-agnostic Rust engine (`v1.0.0`): `config`, `crypto`, `db`, `sync`, `telegram`, and `transfer` modules plus integration tests. |
| [`crates/drive-ffi`](crates/drive-ffi) | Thin UniFFI `0.29.4` bridge (`v1.0.0`, `cdylib` + `rlib`) exposing `DriveEngine` to Kotlin/Android, plus the `uniffi-bindgen` binary. |
| [`apps/android`](apps/android) | Native Android app (`minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`, `arm64-v8a`, R8 minification & resource shrinking in release builds). |
| [`.github/workflows/ci.yml`](.github/workflows/ci.yml) | Cloud CI/CD pipeline: runs `rust-check`, generates UniFFI bindings, cross-compiles `arm64-v8a`, fetches offline `Plus Jakarta Sans` TTFs, signs release APKs, runs JVM tests, and publishes GitHub Releases. |

---

## Getting Started

1. **Download & Install:** (Android and Desktop ship on independent release tags.)
   - **Android (`8.0+`, `arm64-v8a`):** Grab `TelegramDrive-android-v1.1.0.apk` from the [`android-v1.1.0` release](https://github.com/Mxxjid/telegramDrive/releases/tag/android-v1.1.0).
     - Release builds are signed with a persistent repository CI keystore (`ciRelease`) so future updates install in place without uninstalling.
   - **Linux (`amd64`, `.deb`):** Grab `TelegramDrive-linux-v0.3.0-amd64.deb` from the [`desktop-v0.3.0` release](https://github.com/Mxxjid/telegramDrive/releases/tag/desktop-v0.3.0) and install via:
     ```bash
     sudo apt install ./TelegramDrive-linux-v0.3.0-amd64.deb
     ```
   - **Windows 10/11 (`x64-setup.exe`):** Grab `TelegramDrive-windows-v0.3.0-x64-setup.exe` from the [`desktop-v0.3.0` release](https://github.com/Mxxjid/telegramDrive/releases/tag/desktop-v0.3.0) and run the installer (per-user install, no admin UAC required, automatic Desktop & Start Menu shortcuts, and WebView2 bootstrapper if needed).
2. **Create Your Personal Telegram API Keys (free, ~1 minute):**
   1. Open [https://my.telegram.org/apps](https://my.telegram.org/apps) and sign in with your Telegram account.
   2. Tap **API development tools** and create a new app (any app title & short name work).
   3. Copy your numeric **App `api_id`** and 32-character hex **App `api_hash`**.
3. **Sign In:**
   - Launch TelegramDrive and paste your `api_id` and `api_hash` in **Step 1 (API Setup)** (or configure a SOCKS5 proxy first from the top-right **Proxy** pill).
   - Select your country code, enter your phone number, and verify with your Telegram code (and 2FA password if enabled).

---

## Building from Source

The repository follows a cloud-build workflow in [`.github/workflows/ci.yml`](.github/workflows/ci.yml) using Rust stable, `cargo-ndk`, JDK 17, Android NDK (API 26+), and Gradle `8.11.1`.

### 1. Check & Test Rust Workspace
```bash
cargo check --workspace --all-targets
cargo test --workspace
```

### 2. Generate UniFFI Kotlin Bindings & Cross-Compile for `arm64-v8a`
```bash
cargo build -p drive-ffi --lib
cargo run -p drive-ffi --features bindgen --bin uniffi-bindgen -- \
  generate --library target/debug/libdrive_ffi.so \
  --language kotlin --no-format \
  --out-dir apps/android/app/src/main/java

cargo ndk --platform 26 -t arm64-v8a -o apps/android/app/src/main/jniLibs \
  build -p drive-ffi --lib --release
```

> UniFFI bindings are generated from the unstripped host `target/debug/libdrive_ffi.so` because `[profile.release]` sets `strip = "symbols"`.

### 3. Fetch Bundled Fonts & Build the Android R8 Release APK
```bash
mkdir -p apps/android/app/src/main/res/font
BASE="https://raw.githubusercontent.com/tokotype/PlusJakartaSans/master/fonts/ttf"
for w in Regular Medium SemiBold Bold ExtraBold; do
  curl -fsSL "$BASE/PlusJakartaSans-${w}.ttf" \
    -o "apps/android/app/src/main/res/font/plus_jakarta_sans_$(echo "$w" | tr '[:upper:]' '[:lower:]').ttf"
done

gradle -p apps/android :app:testDebugUnitTest :app:assembleRelease
```

The release APK is written to:
```text
apps/android/app/build/outputs/apk/release/app-release.apk
```

If `apps/android/ci-signing.p12` is present, Gradle signs with the `ciRelease` PKCS12 config; otherwise it falls back cleanly to the `debug` signing config.

---

## Disclaimer

TelegramDrive is an **unofficial, open-source third-party MTProto client** and is not affiliated with, endorsed by, or sponsored by Telegram FZ-LLC. Please comply with Telegram's Terms of Service and applicable laws when using this software.

---

<div align="center">

Built by [**Mxxjid**](https://github.com/Mxxjid) · [Releases](https://github.com/Mxxjid/telegramDrive/releases) · [Actions](https://github.com/Mxxjid/telegramDrive/actions)

</div>
