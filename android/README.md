# G-Tech Server Monitor Android client 2.0.0

Native Android Java client for the Windows Server Monitor 2.0 service. No AndroidX or external app libraries are required.

## BuildDesk project

- Repository: https://github.com/G-Tech-marksman/Server-Monitor
- Branch: main
- Project directory: leave empty (repository root). The root gradlew launcher runs the Android project.
- Target: Android Gradle APK
- Standard build: `sh gradlew --no-daemon assembleDebug` from the repository root. The launcher delegates to BuildDesk's installed Gradle in android/.
- Debug output: `android/app/build/outputs/apk/debug/app-debug.apk` from the repository root.

The project uses JDK 17, Android Gradle Plugin 8.7.3, compatible Gradle 8.9+, Android SDK 35, minSdk 26. A compatible installed SDK/Gradle or reachable standard dependency cache is needed on the worker. A production release must be signed with the user's own stable Android signing key; no signing secret is included in the repository.

## Connect

Install the Windows server service first. On the Android phone, use its LAN or private VPN, enter the server IP/hostname and port (default 9443), then paste the full private GTM1 pairing code from Windows setup. Data is read-only and encrypted with TLS 1.2. The pairing code pins the server certificate and authenticates the session. The code is held in memory only; reopening the app requires entering it again. The app reconnects while open and stops polling when backgrounded. Android device and actual network behavior require testing.
