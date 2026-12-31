# G-Tech Server Monitor — 1.0.1

A read-only Windows Server performance dashboard designed for Windows Server 2019 x64 with Desktop Experience.

## BuildDesk — Windows .NET x64 EXE

Set repository to `https://github.com/G-Tech-marksman/Server-Monitor`, branch `main`, project directory empty (root), and target **Windows · .NET x64 EXE**. The project now uses the SDK-style .NET 8 Windows Forms project format required by BuildDesk's dotnet publisher.

BuildDesk's standard command is:

```sh
dotnet publish G-Tech.ServerMonitor.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:EnableWindowsTargeting=true -o published
```

The intended artifact is `published/G-Tech-Server-Monitor.exe`. The project enables single-file compression, disables symbols and ReadyToRun, and bundles native runtime components. The result includes the Windows .NET runtime and does not require a separate .NET installation. It may extract bundled native runtime components into the user's runtime extraction directory on first launch. No third-party NuGet packages are required, but the .NET SDK needs access to its standard Windows targeting and runtime packs.

**BuildDesk file-size failure:** if the subprocess still terminates with `SIGXFSZ`, the Linux worker's file-size limit (RLIMIT_FSIZE) is preventing a file write. Inspect the BuildDesk worker limit and the preceding publish log. Compression may help the final artifact but will not necessarily reduce intermediate files. An administrator must choose a suitably bounded limit for the Windows .NET publish worker or use the alternative Windows Framework build; do not disable all resource limits.

### Alternative: smaller Framework EXE on a Windows build agent

From the repository root on 64-bit Windows with .NET Framework 4.7.2 or later, use `build.cmd` or `.\\build.ps1`. This compiles the same C# source with the Windows Framework compiler, runs the formatting/CSV self-test and writes `dist\\G-Tech-Server-Monitor.exe`. This small alternative uses the installed .NET Framework rather than bundling .NET 8. A Linux-only runner cannot execute this script.

## Deploy

Copy the EXE to a folder on the Windows Server 2019 machine, e.g. `C:\G-Tech\ServerMonitor\`.
Open it within an interactive Windows desktop or Remote Desktop session. Server Core without a desktop cannot host the GUI. It can run as a normal user; some protected process or performance-counter values may require elevated privileges. The app is unsigned; review the source and your organization's software execution policy before running it.

## Monitoring

- Real-time CPU percentage, physical RAM usage, disk read/write throughput, and network receive/send.
- Up to 120 recent sample points, approximately two minutes at the normal one-second cadence.
- Fixed-volume capacities, used and free space; use page arrows if there are more than four.
- Top five local processes, sorted by CPU or working-set memory; inaccessible values show a dash.
- Hostname, Windows version/build, uptime, CPU name, process count and selected service statuses.
- Optional first NVIDIA GPU utilization, VRAM and temperature if a compatible NVIDIA driver and `nvidia-smi.exe` are present in System32 or the standard NVSMI installation folder. CPU temperature and SMART disk health are not collected.
- A resource warning when CPU, RAM or a visible fixed volume reaches 90%. "Normal" is limited to those counters, not a comprehensive server-health diagnosis.
- **Pause / Resume** freezes or resumes the displayed view; the collector continues sampling in the background.
- **Export CSV** saves the displayed rolling history to a location you choose. Unavailable readings are blank in CSV and a dash in the UI.

Keyboard shortcuts: **Space** (pause/resume), **Ctrl+S** (export).

## Data and scope

This first version monitors the **local** server where it runs, not another host over the network. It makes no network connections and changes no services, registry settings, processes or firewall rules. It reads the registry only for operating-system/CPU identification. The application keeps the rolling history only in memory unless a CSV is exported. Network traffic aggregates active non-loopback interfaces for which statistics can be read; virtual or tunnel interfaces may count traffic more than once. Disk activity uses the Windows PhysicalDisk total counter; storage capacities represent visible fixed volumes, not individual hardware SMART measurements. Service status is informational: a stopped optional service may be intentional.

CPU totals use English PDH counter names, with GetSystemTimes fallback; the fallback and process CPU normalization may be limited on multi-processor-group systems or restricted CPU affinity. Disk PDH counters and process details are access/counter dependent. The sampling worker runs separately from the UI; an unavailable metric is displayed as missing rather than fabricated.
