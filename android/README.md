# G-Tech Server Monitor Android client 2.2.0

Native Android Java client for the Windows Server Monitor 2.0 service. No AndroidX or external app libraries are required.

## BuildDesk project

- Repository: https://github.com/G-Tech-marksman/Server-Monitor
- Branch: main
- Project directory: leave empty (repository root). The root gradlew launcher runs the Android project.
- Target: Android Gradle APK
- Standard build: `sh gradlew --no-daemon assembleDebug` from the repository root. The launcher delegates to the official Gradle Wrapper in android/.
- Debug output: `android/app/build/outputs/apk/debug/app-debug.apk` from the repository root.

The project uses JDK 17, Android Gradle Plugin 8.7.3, Gradle 8.11.1 (official embedded Wrapper JAR with a pinned distribution SHA-256), Android SDK 35, and minSdk 26. The first build needs access to the official Gradle distribution and standard Android dependencies or a pre-provisioned trusted cache. A separately installed Gradle executable is not necessary. The Wrapper files originate from https://github.com/gradle/gradle/tree/v8.11.1 and use Gradle's Apache-2.0 licensing. A production release must be signed with the user's own stable Android signing key; no signing secret is included in the repository.

## Connect

Install the Windows server service first. On the Android phone, use its LAN or private VPN, enter the server IP/hostname and port (default 9443), then paste the full private GTM1 pairing code from Windows setup. Data is read-only and encrypted with TLS 1.2. The pairing code pins the server certificate and authenticates the session. The code is held in memory only; reopening the app requires entering it again. The app reconnects while open and stops polling when backgrounded. Android device and actual network behavior require testing.

## Mobile dashboard

Version 2.1.0 adds a responsive dark dashboard for phones, foldables and tablets, compatible with the unchanged Windows monitor service 2.0.0:

- Live CPU and RAM usage with sparklines, disk read/write and network receive/send rates.
- Switchable CPU/RAM, disk I/O and network charts covering up to 120 server readings.
- Connection status (connecting, live, stale, offline or paused) and latest reading.
- Uptime, processor, GPU availability, process counts, active adapter counts, selected Windows services and storage volume usage.
- Visible warnings at 90% CPU, physical RAM or visible volume utilization. These are indicative counter warnings, not a full hardware health diagnosis.
- Top 5 or 20 processes, sortable by CPU or RAM.
- Pause/resume updates and export recent history to a user-selected CSV file through the Android document picker. The exported CSV contains timestamps, hostname and resource metrics, not pairing credentials.

No server-side update or protocol change is needed. Live updates run only while the dashboard is in the foreground and not paused. The APK still requires a working BuildDesk Android toolchain; if the worker cannot resolve services.gradle.org, pre-provision the verified Gradle distribution, Android SDK and Android Gradle Plugin dependencies in its permitted cache. No APK was compiled or device-tested in the editing environment.

## Android device dashboard (2.2.0)

The app now opens to a local Android device dashboard. The Windows server button opens the secure existing remote-monitoring screen. No Windows service upgrade is required.

- Live RAM, internal storage, battery, network rates and totals, OS version, hardware information, uptime, battery temperature and Android thermal state.
- System CPU utilization and CPU frequency are shown only when the OS exposes those readings. Modern Android devices frequently restrict these counters; unavailable values show a dash. The monitor's own process CPU share and PSS memory are explicitly separate from the whole device.
- Optional Android Usage Access lets the user view recent foreground activity time for apps. This is not per-process CPU or RAM monitoring; no root, accessibility service or device administrator is used.
- Pause/resume, CSV export of recent local samples, and visible installed app version. Sampling runs in the foreground only. Local device metrics and app activity are not uploaded to the Windows service or GitHub.

### GitHub in-app updates

The dashboard's **Check update** button reads the public HTTPS manifest:
https://raw.githubusercontent.com/G-Tech-marksman/Server-Monitor/main/updates/android.json

An available newer version is confirmed by the user, downloaded with progress, checked against the manifest's size and SHA-256, checked for the same package and signing certificate as the installed APK, and passed to Android's package installer. Android must allow installs from this app and the user must confirm installation. No automatic/silent installation.

For each future release, increment versionCode, retain applicationId and the same signing identity, publish the signed APK to updates/ with its versioned filename, and update android.json atomically with its exact version, byte length and SHA-256. Never put signing keys or passwords in GitHub. The 2.2.0 APK uses the same test signing key as the locally built 2.1.0 APK. A production release requires a separately secured release signing strategy; switching identities may require reinstalling. The locally compiled APK has been checked with SDK tools, but device installation, counters and end-to-end updating have not yet been tested on hardware.
