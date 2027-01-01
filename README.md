# G-Tech Server Monitor — Windows 2.0.0 / Android 2.5.0
A read-only Windows Server 2019 x64 performance dashboard with Windows service installation, a Windows remote client and an Android client.

## Build with BuildDesk

Create two separate BuildDesk projects using the same GitHub repository **https://github.com/G-Tech-marksman/Server-Monitor** and branch **main**.

| Project | Build target | Project directory | Artifact |
| --- | --- | --- | --- |
| Server Monitor Windows | Windows · .NET x64 EXE | empty (root) | G-Tech-Server-Monitor.exe |
| Server Monitor Android | Android Gradle APK | empty (root) | android/app/build/outputs/apk/debug/app-debug.apk |

No GitHub token is needed while the repository is public. No server password, pairing code, certificate or signing key belongs in GitHub.

The Windows SDK-style project uses BuildDesk's existing .NET 8 publish command:
```sh
dotnet publish G-Tech.ServerMonitor.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:EnableWindowsTargeting=true -o published
```
The EXE contains the runtime. Single-file compression remains enabled. If a Linux worker returns SIGXFSZ, an administrator should inspect its bounded per-file resource limit. Windows Forms is not trimmed. To build manually on a Windows machine with a compatible SDK, run `build.cmd`; this publishes to dist and runs a lightweight self-test.

The Android Gradle project is in android/. The repository-root gradlew launcher delegates to that directory when BuildDesk runs its fixed root-level build command. The checked-in official Gradle 8.11.1 Wrapper downloads and verifies its distribution when not already cached; no system-wide Gradle installation is necessary. See the Android README for toolchain and APK signing notes.

## Install the Windows server

1. Copy the published G-Tech-Server-Monitor.exe to your Windows Server 2019 Desktop Experience machine.
2. Open it and choose **Install / manage server service**, then accept the UAC administrator prompt.
3. Set the listen address (default 0.0.0.0 for IPv4), TCP port (default 9443), and the allowed LAN/VPN source. LocalSubnet works for directly connected networks; for a routed VPN enter a specific client IP or CIDR (e.g. 192.168.50.0/24). The installer validates the source list and can add a Windows Firewall rule restricted to this executable, TCP port and allowed sources. A public Any rule is not supported.
4. Click **Install / update and start**. The installer copies the EXE into `C:\Program Files\G-Tech\Server Monitor\`, registers the **G-Tech Server Monitor** service (internal name GTechServerMonitor) with automatic startup, and verifies a local authenticated TLS connection.
5. Copy the private GTM1 pairing code. Keep it confidential; it combines the identity pin and a randomly generated access token. The setup window shows local addresses to help identify the correct LAN/VPN IP.

The service runs without user logon under Windows **LocalService**, not LocalSystem. Some protected process and performance counters may be unavailable under that account; their values are shown as missing. The configuration and PKCS#12 certificate are stored in an ACL-restricted folder under `C:\ProgramData\G-Tech Server Monitor\`. The service log is in its Logs subfolder. No remote write, shell, process termination or service-control endpoint is provided.

## Windows remote client

Use the same portable EXE on another Windows x64 PC, select **Connect to a remote server**, and enter the server's reachable LAN/VPN address, port and complete GTM1 pairing code. The Windows client uses the same detailed dashboard as local mode. It reconnects automatically. To launch directly, use:
```cmd
G-Tech-Server-Monitor.exe --client
```
You may also rename a copy to G-Tech-Server-Monitor-Client.exe (opens connection directly). A copy named G-Tech-Server-Monitor-Setup.exe opens Windows service setup. These are role aliases of the same single-file binary, not different builds. No client installation is required.

## Android dashboard and remote client — 2.5.0

Install the APK from the android project or the versioned APK in updates/. It opens to a local Android device monitor with CPU (when available), RAM, internal storage, battery, thermal state, network rates, uptime, optional recent app activity with actual app names/icons and CSV export. Select Windows server on the dashboard, connect over your LAN/VPN, and enter the same address, port and pairing code. The responsive dark dashboard supports phones, foldables and tablets. It provides CPU, RAM, disk and network metric cards with sparklines; switchable history graphs; live/stale/offline/paused status; uptime, GPU readings if available, selected services and storage; and top 5 or 20 CPU/RAM processes. It shows indicative utilization warnings, supports pause/resume and exports recent sample history as CSV through the Android document picker. It refreshes automatically while visible and unpaused and stops polling when backgrounded. The Windows service 2.0.0 and pairing protocol are unchanged. Optional, explicitly authorized Shizuku CPU diagnostics are available when normal CPU counters are restricted. The new Android 16+ native CPU headroom API provides an explicitly labelled available-capacity estimate without Shizuku when supported. The built-in installer downloads and verifies the official companion and guides the user through setup; Android installation and pairing still require confirmation. The local dashboard also shows the installed version and provides a verified GitHub in-app updater with user-confirmed installation. See [Android build and dashboard notes](android/README.md).

## Security and administration

- Both clients require the pairing code, verify the pinned SHA-256 certificate before sending credentials, and use TLS 1.2. The server checks the 256-bit random token in constant time and independently restricts connections to allowed source networks. Do not forward TCP 9443 directly to the internet; use your private VPN.
- The service stores recent readings in memory and only returns read-only monitoring snapshots. No credentials are stored by either client after closing, and the server never sends its pairing token in telemetry.
- Reopen setup to change the port or source range. Upgrades retain the certificate and pairing token when valid. Selecting **Rotate pairing key** revokes prior codes; existing clients must receive the new code. Certificate renewal also requires re-pairing.
- The installer registers the program in Windows Programs and Features. Uninstall stops/removes the service, its named firewall rule and program registration. It retains ACL-protected pairing data for reinstall. If the running EXE cannot be deleted, deletion is scheduled on reboot; reboot before reinstalling.
- For users running the same EXE directly, **Open local dashboard** reads performance without exposing any network port.

## Metrics and limitations

CPU, RAM, physical disk throughput, fixed volume space, active network throughput, 120-sample CPU/RAM/disk/network history, uptime, process and selected service statuses, and optional NVIDIA GPU telemetry. Network totals may double count VPN or virtual adapters. GPU telemetry requires a compatible NVIDIA utility. CPU temperature and SMART disk health are not collected. The warning threshold is 90% CPU/RAM/visible disk utilization; it is not a comprehensive health diagnosis. Remote process data is limited to the top 20 CPU and top 20 memory consumers. Windows and Android support pause and CSV export from the displayed snapshot.

The repository's build configuration is prepared for BuildDesk. Windows install/service and TLS behavior must be verified on the target server; Android compilation, APK signing and actual device/network behavior require BuildDesk and device testing.
