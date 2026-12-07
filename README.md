# HomeBoard

[![GitHub stars](https://img.shields.io/github/stars/neutr0nslayer/homeboard?style=flat)](https://github.com/neutr0nslayer/homeboard/stargazers)
[![GitHub watchers](https://img.shields.io/github/watchers/neutr0nslayer/homeboard?style=flat)](https://github.com/neutr0nslayer/homeboard/watchers)
[![GitHub forks](https://img.shields.io/github/forks/neutr0nslayer/homeboard?style=flat)](https://github.com/neutr0nslayer/homeboard/network/members)
[![GitHub issues](https://img.shields.io/github/issues/neutr0nslayer/homeboard?style=flat)](https://github.com/neutr0nslayer/homeboard/issues)
[![GitHub release](https://img.shields.io/github/v/release/neutr0nslayer/homeboard?style=flat)](https://github.com/neutr0nslayer/homeboard/releases)
[![GitHub downloads](https://img.shields.io/github/downloads/neutr0nslayer/homeboard/total?style=flat)](https://github.com/neutr0nslayer/homeboard/releases)
[![Last commit](https://img.shields.io/github/last-commit/neutr0nslayer/homeboard?style=flat)](https://github.com/neutr0nslayer/homeboard/commits/main)

![Platform](https://img.shields.io/badge/platform-Android%208.0%2B%20%7C%20Android%20TV-3DDC84?style=flat&logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?style=flat&logo=kotlin&logoColor=white)
![Ktor](https://img.shields.io/badge/Ktor-087CFA?style=flat&logo=ktor&logoColor=white)
![React](https://img.shields.io/badge/React-20232A?style=flat&logo=react&logoColor=61DAFB)
![TypeScript](https://img.shields.io/badge/TypeScript-3178C6?style=flat&logo=typescript&logoColor=white)
![SQLite](https://img.shields.io/badge/SQLite-003B57?style=flat&logo=sqlite&logoColor=white)

HomeBoard is a self-hosted, local-first family calendar and wall-display dashboard that runs natively on an Android tablet or Android TV. It embeds a Ktor HTTP/WebSocket server, a local SQLite database, and a compiled React web interface directly inside a single Android application—requiring no external server, cloud account, telemetry, or OAuth integration.

---

## Key Features

- **Native Android Host**: Runs on Android tablets and Android TV (API 26+) via a foreground service with a configurable HTTP port, live status/uptime, LAN URL display, **Keep Screen On**, and optional **Start Server on Boot**.
- **Embedded Web Client**: Serves a compiled React + TypeScript single-page application over your local network for desktop, mobile, tablet, and TV browsers.
- **Secure Pairing & Session Management**:
  - Guided first-run family and `OWNER` setup.
  - Cryptographically random, single-use, short-lived 6-digit pairing codes with QR code support (no secrets embedded in QR URLs).
  - PBKDF2-HMAC-SHA256 password hashing, `HttpOnly` + `SameSite=Lax` session cookies, CSRF token and same-origin validation, and rate-limited authentication.
  - Paired device management with naming, individual device revocation, and revoke-all sessions.
- **Family Roles & Shared Calendars**:
  - Role-based access control (`OWNER`, `ADMIN`, `MEMBER`, `VIEWER`) enforced on every API endpoint.
  - Single-use, expiring family member invitations and per-calendar sharing permissions (`READ`, `CREATE`, `EDIT_OWN`, `EDIT_ALL`, `DELETE_OWN`, `DELETE_ALL`, `MANAGE_SHARING`).
- **Editable Events & Real-Time Sync**:
  - Month, Week, and Agenda views with calendar visibility toggles.
  - Timezone-aware RFC 5545 `RRULE` recurrence expansion with single-occurrence and series editing/deletion.
  - Optimistic concurrency control (`version`), audit logging, and authenticated WebSocket (`/ws`) live updates across connected browsers.
- **Read-Only Private iCal / ICS Imports**:
  - Import external calendars (including Google Calendar private `.ics` URLs) without OAuth or Google Sign-In.
  - Feed URLs are encrypted at rest with Android Keystore AES-256-GCM and never exposed in API responses, logs, or backups.
  - Manual and scheduled background sync with conditional HTTP (`ETag`/`Last-Modified`), SSRF/redirect/size/timeout protections, event de-duplication, and read-only UI badges.
- **Wall Dashboard & Display Mode**:
  - Landscape-first large-screen layout with a live 12h/24h clock and date, month calendar, upcoming agenda, family tasks, pinned notes, and optional Open-Meteo weather with graceful offline fallback.
  - Built-in fullscreen **Open Wall Dashboard** mode inside the Android host app and an Android TV / tablet **Screen Saver (`DreamService`)** to display HomeBoard instead of the default idle slideshow.
  - Fullscreen mode, Dark and High-Contrast themes, Android TV D-pad/arrow-key focus navigation, and long-lived read-only display-device pairing (`displayOnly`).
- **Owner-Only Backup & Restore**:
  - JSON backup export (`GET /api/v1/backup/export`) and idempotent restore (`POST /api/v1/backup/restore`) for calendars, native events, tasks, notes, and settings—intentionally excluding password hashes, session tokens, pairing codes, and private iCal URLs.

---

## Repository Structure

```text
homeboard/
├── android/          # Native Kotlin + Jetpack Compose Android host app (tablet & Android TV)
├── server/           # Pure JVM Ktor HTTP/WebSocket server, domain services, and automated tests
├── web/              # React + Vite + TypeScript web client (compiled into Android assets)
├── scripts/          # Build and web-asset copy helper scripts
└── docs/             # Architecture, security, API, iCal, Android TV, and build documentation
```

---

## Quick Start

### Prerequisites

- **JDK 21** (required by Gradle 8.13 and Android Gradle Plugin)
- **Android SDK** (`compileSdk 35`, `minSdk 26`)
- **Node.js LTS & npm** (build-time dependency only for compiling the React SPA)

### 1. Build the Web Client & Copy Assets

**macOS / Linux:**
```bash
./scripts/build-web.sh
./scripts/copy-web-to-android.sh
```

**Windows (PowerShell):**
```powershell
Set-Location web; npm ci; npm run build; Set-Location ..
New-Item -ItemType Directory -Force -Path android\app\src\main\assets\web | Out-Null
Copy-Item -Recurse -Force web\dist\* android\app\src\main\assets\web\
```

### 2. Run Server Tests & Build the APK

```powershell
cd android
.\gradlew.bat :server:test :app:assembleDebug
```

The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`.
For signed release APK instructions and ADB installation steps, see [docs/BUILD-AND-INSTALL.md](docs/BUILD-AND-INSTALL.md).

---

## Security & Network Model

- **Trusted LAN Only**: HomeBoard serves plain HTTP intended strictly for a private, trusted home network. Do not forward its port to the public internet.
- **Remote Access**: If you need access away from home, route traffic through your own self-managed VPN or an HTTPS reverse proxy on your local network.
- **Authentication Everywhere**: Every private API and WebSocket endpoint requires an authenticated session; LAN reachability alone never grants access.

---

## Documentation

- [User Guide](docs/USER-GUIDE.md) — Step-by-step setup, pairing, calendars, iCal imports, wall display, and troubleshooting
- [Architecture](docs/ARCHITECTURE.md) — Module layout, SQLite schema v5 migrations, and data flow
- [Security Model](docs/SECURITY.md) — Auth, RBAC, CSRF, iCal SSRF/encryption, backups, and LAN vs. remote access
- [API Reference](docs/API.md) — REST `/api/v1/*` and WebSocket `/ws` endpoints
- [Google Calendar Private iCal Guide](docs/GOOGLE-ICAL.md) — Importing private `.ics` feeds without OAuth
- [Android TV & Wall Display Guide](docs/ANDROID-TV.md) — Sideloading, D-pad navigation, and vendor caveats
- [Build & Install Guide](docs/BUILD-AND-INSTALL.md) — Verified build commands and signed release APK setup
