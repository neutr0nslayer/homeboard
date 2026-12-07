# Build and Install Guide

## Prerequisites

- **Android Studio** with Android SDK Platform 35 (`compileSdk = 35`, `minSdk = 26`).
- **JDK 17 or JDK 21** for running Gradle 8.13 (note: Gradle 8.13 does not support JDK 25).
- **Node.js LTS & npm** (used starting in Milestone 2 for building the React web client).

## Building and Testing (Milestone 1)

From `android/`:

### Windows (PowerShell)
```powershell
# Point JAVA_HOME to JDK 17 or JDK 21 if your default Java is different
$env:JAVA_HOME = "$env:USERPROFILE\.jdks\jbr-21.0.11"

cd android
.\gradlew.bat :server:test
.\gradlew.bat :app:assembleDebug
```

The debug APK is generated at:
`android/app/build/outputs/apk/debug/app-debug.apk`

## Installing on a Tablet or Android TV

1. Enable **Developer options** and **USB debugging** (or Wireless debugging) on the device.
2. Install via ADB:
   ```powershell
   adb install -r android/app/build/outputs/apk/debug/app-debug.apk
   ```
3. Launch **HomeBoard**, choose a port (default `8080`), and tap **Start Server**.
4. From another device on the same LAN, open `http://<displayed-ip>:8080/api/v1/health`.
