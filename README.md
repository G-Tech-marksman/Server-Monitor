# G-Tech Server Monitor — 1.0.0

A read-only Windows Server performance dashboard, designed for Windows Server 2019 x64 with Desktop Experience. The finished Windows executable is portable and does not need a separate installer, a Python runtime, Node, NuGet packages, or a cloud account. It uses the Windows .NET Framework 4.7.2 or newer runtime.

## BuildDesk (Windows build agent)

1. Check out this repository on a **64-bit Windows** build agent with .NET Framework 4.7.2 or newer.
2. Use the build command from the repository root:

   ```cmd
   build.cmd
   ```

   From PowerShell, run `.\build.ps1` or `cmd /c build.cmd`.
3. The build runs a lightweight formatting/CSV self-test and outputs:

   ```
   dist\G-Tech-Server-Monitor.exe
   ```

   Set BuildDesk's artifact/output path to `dist/G-Tech-Server-Monitor.exe`.

If your build agent has Visual Studio/MSBuild and the .NET Framework 4.7.2 targeting pack, another option is:

```cmd
msbuild G-Tech.ServerMonitor.csproj /p:Configuration=Release /p:Platform=x64
```

A Linux-only BuildDesk runner cannot use the included .NET Framework build script; select a Windows agent.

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
