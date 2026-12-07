# HomeBoard Architecture

HomeBoard is a self-hosted, local-first family calendar and wall-display dashboard that runs natively on an Android tablet or Android TV.

## High-Level Design

```
┌──────────────────────────────────────────────────────────┐
│                  Android Host Device                     │
│  ┌────────────────────┐      ┌────────────────────────┐  │
│  │ Jetpack Compose UI │◄────►│ HomeBoardServerService │  │
│  │ (MainActivity)     │      │ (Foreground Service)   │  │
│  └────────────────────┘      └──────────┬─────────────┘  │
│                                         │                │
│                              ┌──────────▼─────────────┐  │
│                              │ Embedded Ktor Server   │  │
│                              │ (:server, pure JVM)    │  │
│                              │ - /api/v1/* REST API   │  │
│                              │ - /ws WebSocket hub    │  │
│                              │ - Static React SPA     │  │
│                              └────┬──────────────┬────┘  │
│                                   │              │       │
│                     ┌─────────────▼───┐   ┌──────▼─────┐ │
│                     │ SQLite Database │   │ Android    │ │
│                     │ (Schema v5)     │   │ Keystore   │ │
│                     └─────────────────┘   │ AES-256-GCM│ │
│                                           └────────────┘ │
└──────────────────────────────────────────────────────────┘
                         ▲
                         │ LAN HTTP / WebSocket
         ┌───────────────┴───────────────┐
         │                               │
   Family Browsers              Wall Display / TV Browser
   (Desktop / Mobile)           (Read-Only Display Mode)
```

## Module Breakdown

- **`android/app` (`:app`)**: Native Android host application built with Kotlin and Jetpack Compose.
  - Manages the `HomeBoardServerService` foreground service and persistent notification.
  - Provides `AndroidSqliteHomeBoardRepository` (SQLite schema v5 with incremental migrations from v1).
  - Provides `AndroidKeystoreSecretEncryptor` (AES-256-GCM backed by Android Keystore) for encrypting private iCal URLs at rest.
  - Serves compiled React assets from `android/app/src/main/assets/web/` via `AndroidWebAssetProvider`.
  - Hosts `BootCompletedReceiver` for optional start-on-boot behavior and `FLAG_KEEP_SCREEN_ON` for wall display mode.
  - Includes `WallDashboardActivity` (in-app fullscreen `WebView` pointing at `http://127.0.0.1:<port>/`) and `HomeBoardDreamService` (Android `DreamService` screensaver for Android TV and tablet idle display), sharing a single WebView cookie store.

- **`server/` (`:server`)**: Pure JVM Kotlin module using Ktor (Netty engine).
  - Decoupled from Android APIs via `HomeBoardRepository`, `WebAssetProvider`, and `SecretEncryptor`.
  - Enables fast JVM unit and integration testing (`:server:test`) without requiring an Android emulator.
  - Implements authentication, pairing, RBAC, calendar sharing, RFC 5545 recurrence (`RRULE`), WebSocket real-time broadcasts (`RealtimeHub`), iCal parsing/sync (`IcsParser`, `ExternalCalendarService`), wall dashboard APIs (`DashboardService`), and owner-only backups (`BackupService`).

- **`web/`**: React + Vite + TypeScript single-page application.
  - Node.js / Vite is a **build-time dependency only**; no Node runtime runs on Android.
  - Compiled production assets (`web/dist/`) are copied into `android/app/src/main/assets/web/` and served directly by Ktor.

## Database & Migrations

HomeBoard uses a single SQLite database (`homeboard.db`) managed exclusively by `AndroidSqliteHomeBoardRepository` with foreign keys enabled (`PRAGMA foreign_keys = ON`).

- **v1**: `families`, `members`, `password_credentials`, `sessions`, `browser_devices`, `pairing_codes`, `audit_log`
- **v2**: `invitations`, `calendars`, `calendar_shares`
- **v3**: `events`, `event_reminders`
- **v4**: `external_calendars`, `external_calendar_events`, `sync_runs`
- **v5**: `tasks`, `notes`, `app_settings`, plus `display_only` columns on `browser_devices`, `sessions`, and `pairing_codes`
