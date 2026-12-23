# AGENTS.md — Telegram Cloud Drive

Engineering guidelines for all contributors and coding agents working in this repository.

## 1. 100% Cloud-Build Policy

- **Zero local toolchains**: NEVER install Rust (`rustup`, `cargo`), JDK, or Android SDK/NDK on the local machine.
- **Zero local builds**: NEVER run `cargo` or `gradle` locally.
- **CI as source of truth**: All compilation, linting, tests, and APK/AAB builds run exclusively on GitHub Actions.
- **Observing CI**:
  - When `gh` CLI is installed and authenticated, monitor workflow runs with `gh run watch` and inspect failures with `gh run view --log-failed`.
  - When `gh` is unavailable, direct the user to the repository's GitHub Actions tab and ask for failed logs if needed.

## 2. Monorepo Architecture

```text
.
├── Cargo.toml                 # Workspace root (resolver = "2")
├── crates/
│   ├── drive-core/            # Pure Rust engine
│   └── drive-ffi/             # UniFFI bridge (cdylib + rlib)
├── apps/
│   └── android/               # Native Android client
├── docs/                      # Architecture and protocol docs
└── .github/workflows/         # Cloud CI/CD pipelines
```

### Layer Responsibilities

- **`crates/drive-core`** (pure Rust):
  - Telegram MTProto transport via `grammers`.
  - Local index and full-text search via `rusqlite` (bundled SQLite with WAL mode and FTS5).
  - Streaming file I/O using bounded `512KB` / `1MB` buffers (never buffer entire files in memory).
  - End-to-end encryption for Vault items using `AES-256-GCM`.
  - Must remain platform-agnostic with no Android/JNI imports.
- **`crates/drive-ffi`**:
  - Thin FFI surface exposing `drive-core` via UniFFI proc-macros.
  - Built as `["cdylib", "rlib"]`.
  - Keep business logic out of this crate; translate types, errors, and callbacks cleanly.
- **`apps/android`**:
  - Kotlin + Jetpack Compose + Material 3.
  - Media playback with Media3; image/thumbnail loading with Coil 3.
  - Manual dependency injection (no heavy DI codegen framework unless explicitly approved).
  - SDK targets: `minSdk = 26`, `compileSdk = 35`.

## 3. Performance & Concurrency Rules

- **Compose state**: Mark UI state models with `@Immutable` (or `@Stable` where strictly required) and pass immutable collections to minimize recompositions.
- **Zero main-thread I/O**: All FFI calls, SQLite queries, disk I/O, crypto operations, and network calls must execute off the main thread on appropriate dispatchers/executors.
- **Bounded transfer concurrency**:
  - Maximum **2 concurrent uploads**.
  - Maximum **3 concurrent downloads**.
- **Rate-limit handling**: Respect Telegram `FLOOD_WAIT` responses with jittered/explicit wait-duration backoff; never spin-retry.
- **Bounded memory**: Stream chunks using `512KB` / `1MB` buffers for uploads, downloads, hashing, and encryption.

## 4. Security & Privacy Rules (Public Repository)

This repository is **public**. Treat every commit as world-readable:

- **Zero hardcoded credentials**: Never commit Telegram `api_id` / `api_hash`, bot tokens, OAuth secrets, `.env` files, or signing passwords.
- **Zero sensitive artifacts**: Never commit `*.session`, `*.db`, `*.db-wal`, `*.db-shm`, `*.jks`, `*.keystore`, `*.apk`, `*.aab`, or `local.properties`.
- **Verify before committing**: Always inspect `git status` and staged diffs before committing and pushing.
- **Proxy support from Phase 1**: SOCKS5 proxy configuration must be wired into the MTProto transport layer from Phase 1 onward, with credentials kept exclusively in secure device storage (never logged or persisted in plain text).
- **Safe logging**: Never log session bytes, encryption keys, auth codes, 2FA passwords, proxy credentials, or decrypted file contents.
