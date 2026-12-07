# Importing Private Google Calendar iCal (ICS) Feeds

HomeBoard imports external calendars using **private iCal (`.ics`) URLs** without requiring Google Sign-In, OAuth, or any cloud credentials.

## How to Get Your Private Google Calendar iCal URL

1. Open [Google Calendar](https://calendar.google.com/) in a desktop browser.
2. In the left sidebar, hover over the calendar you want to display on HomeBoard, click the **three dots (⋮)**, and choose **Settings and sharing**.
3. Scroll down to the **Integrate calendar** section.
4. Copy the **Secret address in iCal format** (a URL ending in `.ics`).
   - Treat this URL like a password: anyone with the URL can read your calendar.
   - If you ever suspect the URL was leaked, click **Reset** in Google Calendar to invalidate the old URL.

## Adding the Feed to HomeBoard

1. Sign in to HomeBoard from a browser as an `OWNER` or `ADMIN`.
2. Open the **External iCal** section.
3. Enter a display name, choose a color and sync interval (e.g., 30 minutes), and paste the secret `.ics` URL.
4. Click **Add Feed** and optionally trigger **Sync Now**.

## Read-Only & Privacy Guarantees

- **Read-only**: Imported events are visibly marked as read-only (`EXT · Read-only`) and cannot be edited or deleted from HomeBoard.
- **Encrypted at rest**: On Android, feed URLs are encrypted using Android Keystore AES-256-GCM before being stored in SQLite.
- **Never exposed**: `GET /api/v1/external-calendars` never returns the URL (only `urlConfigured: true`). Sync errors are sanitized so the URL is never leaked in logs or UI messages.
- **Excluded from backups**: Backups intentionally omit private iCal URLs; re-enter them if restoring onto a new device.
- **SSRF & size protections**: Only HTTPS URLs on public hosts are allowed by default, with a 10-second timeout, 2 MB response cap, and at most 3 redirects.
