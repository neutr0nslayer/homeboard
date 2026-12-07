# Android TV & Wall Display Guide

HomeBoard is designed to run on both Android tablets and Android TV devices without requiring a touchscreen or Leanback-only hardware.

> **Verification status:** Android TV support (`LEANBACK_LAUNCHER` intent, non-required touchscreen, D-pad/arrow-key focus navigation in the web UI, and high-contrast theme) is implemented in code, but **has not yet been verified on physical Android TV hardware or an Android TV emulator**. Hardware-specific behavior may vary by vendor.

## Android Manifest & Launcher Support

- `android.hardware.touchscreen` is declared `required="false"`.
- `android.software.leanback` is declared `required="false"`.
- `MainActivity` declares both `LAUNCHER` and `LEANBACK_LAUNCHER` intent categories so it appears in standard and TV launchers.

## Installing on Android TV (ADB Sideload)

1. Enable **Developer options** and **USB debugging** (or **Network debugging**) on your Android TV device.
2. Connect via ADB from your computer:
   ```powershell
   adb connect <tv-ip-address>:5555
   adb install -r android/app/build/outputs/apk/debug/app-debug.apk
   ```
3. Launch **HomeBoard** from the TV app drawer and start the embedded server.

## In-App Wall Dashboard & Android TV Screen Saver (Idle Mode)

HomeBoard includes both an in-app fullscreen dashboard and an Android **Screen Saver (`DreamService`)** so your TV or tablet can display HomeBoard instead of the default idle slideshow:

1. **Open the Dashboard Directly Inside HomeBoard:**
   - Start the embedded server in the HomeBoard Android app, then tap **Open Wall Dashboard**.
   - Pair this built-in view once (using a standard or **Display-Only** pairing code). Its session cookie is stored locally in Android's WebView cookie store.
2. **Use HomeBoard as Your Android TV / Tablet Screen Saver:**
   - Because `HomeBoardDreamService` shares the same WebView cookie store, pairing once in **Open Wall Dashboard** automatically authenticates the screensaver.
   - **On Android TV:** Go to **Settings -> Device Preferences -> Screen saver -> Screen saver** and select **HomeBoard**.
   - **On Google TV** (where third-party screensavers are hidden from the Settings UI), set it once over ADB:
     ```bash
     adb shell settings put secure screensaver_components com.homeboard.android/.dream.HomeBoardDreamService
     ```
   - *Note:* The screensaver replaces the **idle slideshow / Ambient Mode** while the TV is awake. When the TV is powered completely off (deep standby / display off), no app can draw on the screen.

## Wall Display & D-Pad Navigation

- In the HomeBoard web UI, open the **Wall Display** tab and click **Fullscreen** for a clean landscape wall-display view.
- Use **Generate Display-Only Code (Read-Only)** to pair a dedicated wall display or TV browser with a 365-day read-only session that cannot modify calendars, events, tasks, or settings.
- The Wall Dashboard supports keyboard / D-pad arrow navigation with high-contrast `:focus-visible` focus rings and a **High-Contrast** theme option.
- In the Android host app, enable **Keep Screen On** to prevent the screen from sleeping while HomeBoard is open.

## Known Android TV & OEM Caveats

- **Background service & boot-start behavior varies by vendor**: Some Android TV devices and OEM tablet ROMs aggressively kill background services or block `BOOT_COMPLETED` foreground service starts.
- If you enable **Start Server on Boot**, disable battery optimization for HomeBoard in Android Settings (`Settings -> Apps -> HomeBoard -> Battery -> Unrestricted`) for best reliability.
- **Local network IP changes**: Configure a DHCP reservation for your HomeBoard tablet/TV on your home router so its LAN URL (`http://<lan-ip>:<port>`) stays consistent.
