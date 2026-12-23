# DESIGN.md — Telegram Cloud Drive

Visual language and interaction specification for the Android client. Aesthetic direction: **Obsidian Dark**, OLED-first, high-contrast utility with restrained glass accents.

## 1. Color System (Obsidian Dark, OLED-First)

| Token | Hex | Usage |
| --- | --- | --- |
| `background.base` | `#09090B` | True near-black OLED canvas / screen background |
| `surface.card` | `#121216` | Primary cards, list rows, grouped containers |
| `surface.elevated` | `#1A1A21` | Raised surfaces, sheets, input fields, chips |
| `border.hairline` | `#26262F` | `1dp` hairline borders separating cards and surfaces |
| `accent.primary` | `#38BDF8` | Primary interactive accent (focus, active states, progress, links) |
| `semantic.success` | `#10B981` (Emerald) | Completed transfers, encrypted/verified status, online state |
| `semantic.warning` | `#F59E0B` (Amber) | `FLOOD_WAIT` backoff, paused/queued transfers, offline notice |
| `semantic.error` | `#F43F5E` (Rose) | Failed transfers, destructive actions, authentication errors |

- Maintain strong foreground contrast on `#09090B` / `#121216` / `#1A1A21`.
- Prefer `1dp` `#26262F` hairline strokes over heavy drop shadows for depth separation.

## 2. Frosted Glass Usage (Strict Boundary)

Frosted glass / translucent blur (`RenderEffect` / backdrop tint with `1dp` hairline border) is permitted **ONLY** on:

1. **Floating pill bottom navigation bar** containing the four top-level tabs:
   - `Drive`
   - `Media`
   - `Transfers`
   - `Vault`
2. **Modal overlays** (bottom sheets, dialogs, confirmation/action overlays, fullscreen preview chrome).

All standard content screens, file lists, grids, cards, headers, and transfer rows stay opaque on Obsidian Dark surfaces for crisp readability, scroll performance, and OLED efficiency.

## 3. Typography & Tabular Numerals

- Use clean Material 3 typographic hierarchy with concise labels and scannable metadata.
- Enable OpenType tabular numerals (`fontFeatureSettings = "tnum"`) for **all**:
  - File sizes (e.g., `12.4 MB`, `1.08 GB`)
  - Transfer speeds (e.g., `4.8 MB/s`)
  - Timers, durations, ETAs, and progress percentages (e.g., `00:42`, `67%`)
  - Counts and indices that update live

This prevents horizontal jitter during active uploads, downloads, and media playback.

## 4. Motion, Haptics & Loading

- **Spring animations**: Use damped spring physics for tab switches, floating pill indicator movement, modal entry/exit, expand/collapse sections, and item state transitions.
- **Haptics**: Trigger subtle, purposeful haptic feedback for primary actions (tab selection ticks, upload/download start, lock/unlock Vault, swipe actions, completion/error cues).
- **Shimmer skeletons**: Display Obsidian-tinted shimmer skeletons matching final row/grid geometry while directory listings, media thumbnails, or search results load. Never flash blank screens.

## 5. Required View States

Every primary screen (`Drive`, `Media`, `Transfers`, `Vault`) and search/detail view must implement explicit, styled states:

- **Empty**: Clear monochrome icon, concise title, one-line explanation, and direct primary CTA (e.g., upload file, clear filters, unlock/add to Vault).
- **Offline**: Subtle persistent Amber banner/chip indicating offline mode, preserving access to cached metadata/index and clearly marking actions that require connectivity.
- **Error**: Rose-accented inline state or card with human-readable error message (including `FLOOD_WAIT` countdown in `tnum` when applicable) and an explicit Retry action. Never swallow failures silently or show raw stack traces.
