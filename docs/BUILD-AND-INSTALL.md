# Build and Installation Guide

This guide documents the exact, verified commands used to build, test, and install HomeBoard.

## Prerequisites

- **JDK 21** (required for Gradle 8.13 and Android Gradle Plugin; JDK 25 is not supported by Gradle 8.13).
- **Android SDK** (compileSdk 35, minSdk 26) — installed via Android Studio or command-line tools.
- **Node.js LTS (v20+) and npm** — build-time dependency only for compiling the React SPA.
- **ADB** (Android Debug Bridge) — for installing APKs onto a tablet or Android TV.

## 1. Build the React Web UI and Copy into Android Assets

From the repository root:

**Windows (PowerShell):**
```powershell
Set-Location web
npm install
npm run build
Set-Location ..
Remove-Item -Recurse -Force android\app\src\main\assets\web\* -ErrorAction SilentlyContinue
Copy-Item -Recurse -Force web\dist\* android\app\src\main\assets\web\
```

**macOS / Linux:**
```bash
./scripts/build-web.sh
./scripts/copy-web-to-android.sh
```

## 2. Run Server Tests & Build the Debug APK

Set `JAVA_HOME` to JDK 21 if your system default is a different JDK:

**Windows (PowerShell):**
```powershell
$env:JAVA_HOME = "C:\Path\To\jdk-21"
Set-Location android
.\gradlew.bat :server:test :app:assembleDebug
```

**macOS / Linux:**
```bash
cd android
./gradlew :server:test :app:assembleDebug
```

The debug APK is generated at:
`android/app/build/outputs/apk/debug/app-debug.apk`

## 3. Install on an Android Tablet or Android TV

```powershell
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

## 4. Building a Signed Release APK

Never commit signing keystores or passwords to source control.

1. Generate a keystore (one-time):
   ```bash
   keytool -genkey -v -keystore homeboard-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias homeboard
   ```
2. Configure signing credentials via local Gradle properties (outside git) or Android Studio's **Build -> Generate Signed Bundle / APK** wizard.
3. Run:
   ```powershell
   .\gradlew.bat :app:assembleRelease
   ```
4. Verify the signed APK is located at `android/app/build/outputs/apk/release/app-release.apk`.

## 5. First-Run Setup Walkthrough

1. Open **HomeBoard** on your Android tablet or TV.
2. Choose a port (default `8080`) and tap **Start Server**.
3. Open one of the displayed LAN URLs (e.g., `http://192.168.1.50:8080`) from another browser on the same Wi-Fi network.
4. Complete the first-run **Owner** setup form.
5. Pair additional browsers or read-only wall displays using 6-digit pairing codes or QR codes.
