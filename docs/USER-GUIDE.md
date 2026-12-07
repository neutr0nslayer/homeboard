# HomeBoard User Guide

Welcome to **HomeBoard** — your self-hosted, local-first family calendar and wall-display dashboard. This guide walks you through installing HomeBoard on an Android tablet or Android TV and using every feature with your family.

---

## 1. Install HomeBoard on Your Host Device

1. Download the latest `app-release.apk` from the [GitHub Releases](https://github.com/neutr0nslayer/homeboard/releases) page.
2. Install it on an Android tablet or Android TV running **Android 8.0 (API 26) or higher**:
   - **Direct install (tablet):** Open the downloaded APK and allow installation from your browser/file manager when prompted.
   - **Via ADB (tablet or Android TV):**
     ```bash
     adb install -r app-release.apk
     ```
3. Make sure your host device is connected to your **home Wi-Fi or Ethernet network**.
   - *Tip:* Set a DHCP reservation for this device in your home router so its local IP address stays the same.

---

## 2. Start the Embedded Server

1. Open the **HomeBoard** app on your Android tablet or TV.
2. Choose an HTTP port (default: `8080`, valid range `1024–65535`).
3. Tap **Start Server**.
   - Grant the notification permission when prompted so HomeBoard can keep its foreground service running reliably.
4. Once running, the **Network & Status** card displays your **LAN URL** (for example, `http://192.168.1.50:8080`).

### Optional Host Settings
In the **Host & Wall Display Settings** card on the Android app:
- **Keep Screen On:** Prevents the tablet or TV screen from sleeping while HomeBoard is open.
- **Start Server on Boot:** Attempts to start the server automatically after a reboot. For best reliability, disable battery optimization for HomeBoard in Android Settings (`Settings -> Apps -> HomeBoard -> Battery -> Unrestricted`).

---

## 3. First-Run Family & Owner Setup

1. On a phone, laptop, or tablet connected to the **same Wi-Fi network**, open a web browser and visit the LAN URL shown in the Android app (e.g., `http://192.168.1.50:8080`).
2. Complete the **First-Run Setup** form:
   - **Family Name** (e.g., `The Smith Family`)
   - **Timezone** (e.g., `America/New_York`, `Europe/London`, `UTC`)
   - **Owner Display Name, Email, and Password** (at least 10 characters)
   - **Device Name** (e.g., `Living Room Laptop`)
3. Click **Create Family & Owner Account**. You are now signed in as the Family **Owner**.

---

## 4. Pair Additional Browsers & Family Devices

### Standard Browser Pairing
1. On the Android host app (or in the web app under **Devices**), click **Generate 6-Digit Pairing Code**.
2. On the new device's browser, scan the QR code or open `http://<lan-ip>:<port>/pair`.
3. Enter the 6-digit code, your email and password, and a device name (e.g., `Alex's Phone`).
   - Pairing codes are **single-use** and expire quickly.

### Read-Only Wall Display Pairing
For a dedicated wall tablet or TV browser that should only *display* the dashboard without editing anything:
1. In the web app, click **Generate Display-Only Code (Read-Only)**.
2. Claim the code on the wall-display browser.
3. That browser receives a long-lived (365-day) **read-only** session that cannot create, edit, or delete calendars, events, tasks, notes, or settings.

### Revoking Devices
- Go to **Devices** in the web app (or the **Pairing & Connected Browsers** card on the Android host app) to rename a device, revoke an individual device, or click **Revoke All Sessions**.

---

## 5. Invite Family Members & Share Calendars

1. Open the **Family** tab as an `OWNER` or `ADMIN`.
2. Create an **Invitation** with the member's name, email, and role:
   - `OWNER` — Full control including backups and member management.
   - `ADMIN` — Manage members, calendars, and external iCal feeds.
   - `MEMBER` — Create/edit events, tasks, and notes on permitted calendars.
   - `VIEWER` — Read-only access to shared calendars and dashboard.
3. Share the single-use invitation link/token with your family member so they can set their own password.
4. Open the **Calendars** tab to create separate calendars (e.g., *Family*, *Work*, *Kids*) and configure per-member sharing permissions.

---

## 6. Create & Manage Events

1. Open the **Calendar** tab and switch between **Month**, **Week**, and **Agenda** views.
2. Use the calendar checkboxes to show or hide specific calendars.
3. Click **New Event** to add a title, start/end time, all-day toggle, location, description, and optional recurrence rule (daily, weekly, monthly, yearly).
4. Changes sync in **real time** across all connected browsers via WebSockets.

---

## 7. Import Private Google Calendar iCal Feeds (No OAuth)

1. In Google Calendar (desktop web), open your calendar's **Settings and sharing** -> **Integrate calendar** and copy the **Secret address in iCal format** (`.ics` URL).
2. In HomeBoard, open the **External iCal** section (as `OWNER` or `ADMIN`), paste the URL, choose a name/color/sync interval, and click **Add Feed**.
3. Click **Sync Now** to import immediately.
   - Imported events are marked **Read-only** and refresh automatically without creating duplicates.
   - Your private `.ics` URL is encrypted on the Android device and never shown again.

---

## 8. Use the Wall Dashboard (Tablet & Android TV)

### Directly on the Host Tablet or Android TV
1. Start the embedded server in the **HomeBoard** Android app and tap **Open Wall Dashboard**.
2. Pair this built-in fullscreen view once (recommended: use a **Display-Only** pairing code so the wall display is read-only).

### Replace the Android TV Idle Slideshow (Screen Saver)
Because the HomeBoard Screen Saver (`HomeBoardDreamService`) shares the same session as **Open Wall Dashboard**, pairing once above automatically signs in the screensaver:
- **Android TV:** Go to **Settings -> Device Preferences -> Screen saver -> Screen saver** and select **HomeBoard**.
- **Google TV:** Set it once via ADB:
  ```bash
  adb shell settings put secure screensaver_components com.homeboard.android/.dream.HomeBoardDreamService
  ```
- *Note:* This replaces the idle slideshow while the TV is awake; when the TV is powered completely off, no app can display on the screen.

### From Any Browser
1. Open the **Wall Display** tab in the web app.
2. Click **Fullscreen** for a clean, distraction-free wall display showing:
   - Live 12h/24h clock and date
   - Month calendar with visibility toggles
   - Upcoming agenda (native + read-only iCal events)
   - Family tasks and pinned notes
   - Optional local weather (configure latitude/longitude in **Settings**; works gracefully offline)
3. Switch between **Dark** and **High-Contrast** themes in **Settings**.
4. On **Android TV**, use the remote's D-pad / arrow keys to navigate between controls.

---

## 9. Backup & Restore

- **Export (Owner-only):** Call `GET /api/v1/backup/export` while signed in as the Owner to download a JSON backup of your family's calendars, native events, tasks, notes, and settings.
- **Restore (Owner-only):** `POST /api/v1/backup/restore` with your backup JSON restores items idempotently without creating duplicates.
- **Important:** For security, backups never include passwords, session tokens, or private iCal URLs. If restoring onto a new device, create your Owner account first, restore the backup, and re-add any private iCal feed URLs.

---

## Troubleshooting

- **Can't open the LAN URL from another device:** Ensure both devices are on the same Wi-Fi network (not a guest network with client isolation) and that the server status in the Android app says **Running**.
- **Server stops when the screen turns off:** Disable battery optimization for HomeBoard in Android Settings and ensure the foreground notification is allowed.
- **Remote access outside your home:** Do not port-forward HomeBoard directly to the public internet. Use your own self-managed VPN or HTTPS reverse proxy (see [docs/SECURITY.md](SECURITY.md)).
