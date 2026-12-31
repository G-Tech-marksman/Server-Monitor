using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net.NetworkInformation;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using Microsoft.Win32;

namespace GTech.ServerMonitor {
    internal sealed class Sample {
        public Sample() {}
        public DateTime Time;
        public double Cpu = -1, Ram = -1, Read = -1, Write = -1, Rx = -1, Tx = -1;
    }
    internal sealed class Volume {
        public Volume() {}
        public string Name, Label; public long Total, Free;
        public double Used { get { return Total > 0 ? Math.Max(0, Math.Min(100, 100.0 * (Total - Free) / Total)) : 0; } }
    }
    internal sealed class ProcRow {
        public ProcRow() {}
        public string Name; public int Pid; public double Cpu = -1; public long Ram = -1;
    }
    internal sealed class ServiceRow {
        public ServiceRow() {} public string Name, State; }
    internal sealed class Snapshot {
        public Snapshot() {}
        public Sample Now = new Sample();
        public string Host = Environment.MachineName, OS = "Windows", CPUName = "Processor", GPU = "No NVIDIA sensor data";
        public int Logical = Environment.ProcessorCount, ProcessCount = -1, Adapters = -1;
        public ulong TotalMemory, UsedMemory, Uptime;
        public bool VolumesOK;
        public Volume[] Volumes = new Volume[0];
        public ProcRow[] Processes = new ProcRow[0];
        public ServiceRow[] Services = new ServiceRow[0];
        public Sample[] History = new Sample[0];
    }

    internal static class Format {
        public static string Size(double b) {
            if (b < 0 || Double.IsNaN(b)) return "\u2014";
            string[] units = {"B","KiB","MiB","GiB","TiB","PiB"}; int i = 0;
            while (b >= 1024 && i < units.Length - 1) { b /= 1024; i++; }
            return b.ToString(i == 0 ? "0" : "0.0", CultureInfo.InvariantCulture) + " " + units[i];
        }
        public static string Rate(double b) { return b < 0 ? "\u2014" : Size(b) + "/s"; }
        public static string Pct(double n) { return n < 0 ? "\u2014" : n.ToString("0.0", CultureInfo.InvariantCulture) + "%"; }
        public static string Uptime(ulong ms) {
            ulong s=ms/1000; return String.Format("{0}d {1:00}h {2:00}m",s/86400,(s/3600)%24,(s/60)%60);
        }
        public static string CsvNumber(double n) { return n < 0 ? "" : n.ToString("0.00", CultureInfo.InvariantCulture); }
        public static string CsvText(string s) { return "\"" + (s ?? "").Replace("\"", "\"\"") + "\""; }
        public static void Export(TextWriter w, Snapshot s) {
            w.WriteLine("timestamp,hostname,cpu_percent,ram_percent,disk_read_bytes_per_sec,disk_write_bytes_per_sec,network_receive_bytes_per_sec,network_send_bytes_per_sec");
            foreach (Sample v in s.History) {
                w.WriteLine(String.Join(",", new string[]{v.Time.ToString("o"),CsvText(s.Host),CsvNumber(v.Cpu),CsvNumber(v.Ram),CsvNumber(v.Read),CsvNumber(v.Write),CsvNumber(v.Rx),CsvNumber(v.Tx)}));
            }
        }
    }

    internal sealed class PdhReader : IDisposable {
        [DllImport("pdh.dll", EntryPoint="PdhOpenQueryW", CharSet=CharSet.Unicode, ExactSpelling=true)]
        private static extern uint PdhOpenQuery(string source, IntPtr user, out IntPtr query);
        [DllImport("pdh.dll", EntryPoint="PdhAddEnglishCounterW", CharSet=CharSet.Unicode, ExactSpelling=true)]
        private static extern uint AddCounter(IntPtr query, string path, IntPtr user, out IntPtr counter);
        [DllImport("pdh.dll")] private static extern uint PdhCollectQueryData(IntPtr query);
        [DllImport("pdh.dll")] private static extern uint PdhCloseQuery(IntPtr query);
        [StructLayout(LayoutKind.Explicit, Size=16)]
        private struct CounterValue {
            [FieldOffset(0)] public uint Status;
            [FieldOffset(8)] public double Value;
        }
        [DllImport("pdh.dll")] private static extern uint PdhGetFormattedCounterValue(IntPtr counter, uint format, IntPtr type, out CounterValue value);
        private IntPtr query, cpu, read, write;
        private bool primed;
        public PdhReader() {
            try {
                if (PdhOpenQuery(null, IntPtr.Zero, out query) != 0) { query=IntPtr.Zero; return; }
                if (AddCounter(query, @"\Processor Information(_Total)\% Processor Time", IntPtr.Zero, out cpu)!=0) cpu=IntPtr.Zero;
                if (cpu==IntPtr.Zero && AddCounter(query, @"\Processor(_Total)\% Processor Time",IntPtr.Zero,out cpu)!=0) cpu=IntPtr.Zero;
                if (AddCounter(query, @"\PhysicalDisk(_Total)\Disk Read Bytes/sec",IntPtr.Zero,out read)!=0) read=IntPtr.Zero;
                if (AddCounter(query, @"\PhysicalDisk(_Total)\Disk Write Bytes/sec",IntPtr.Zero,out write)!=0) write=IntPtr.Zero;
                primed=PdhCollectQueryData(query)==0;
            } catch { Dispose(); }
        }
        private double Get(IntPtr h) {
            CounterValue v;
            if (h==IntPtr.Zero || PdhGetFormattedCounterValue(h,0x00000200,IntPtr.Zero,out v)!=0 || v.Status>1 || Double.IsNaN(v.Value) || Double.IsInfinity(v.Value)) return -1;
            return Math.Max(0,v.Value);
        }
        public void Read(Sample s) {
            if(query==IntPtr.Zero) return;
            try {
                if(PdhCollectQueryData(query)!=0) {primed=false;return;}
                if(primed) {s.Cpu=Get(cpu);if(s.Cpu>=0)s.Cpu=Math.Min(100,s.Cpu);s.Read=Get(read);s.Write=Get(write);}
                primed=true;
            } catch { primed=false; }
        }
        public void Dispose() {
            if(query!=IntPtr.Zero) { try{PdhCloseQuery(query);}catch{} query=IntPtr.Zero; }
        }
    }

    internal sealed class Collector : IMonitorSource {
        [StructLayout(LayoutKind.Sequential)]
        private struct MemoryInfo {
            public uint Length, Load; public ulong Total, Available, PageTotal, PageAvailable, VirtualTotal, VirtualAvailable, Extended;
        }
        [DllImport("kernel32.dll", SetLastError=true)] private static extern bool GlobalMemoryStatusEx(ref MemoryInfo m);
        [DllImport("kernel32.dll", SetLastError=true)] private static extern bool GetSystemTimes(out ulong idle, out ulong kernel, out ulong user);
        [DllImport("kernel32.dll")] private static extern ulong GetTickCount64();

        private readonly Thread worker;
        private readonly ManualResetEvent stop=new ManualResetEvent(false);
        private readonly object gate=new object();
        private Snapshot current=new Snapshot();
        private readonly List<Sample> history=new List<Sample>();
        private readonly Dictionary<string,long[]> previousNet=new Dictionary<string,long[]>();
        private long netTime;
        private ulong lastIdle,lastTotal; private bool cpuPrimed;
        private readonly Dictionary<int,long[]> previousProc=new Dictionary<int,long[]>();
        private long procTime;
        private string host=Environment.MachineName, os="Windows", cpuName="Processor", gpu;
        private Volume[] volumes=new Volume[0];
        private bool volumesOK;
        private ProcRow[] processes=new ProcRow[0];
        private ServiceRow[] services=new ServiceRow[0];
        private int processCount=-1;
        private string smi;

        public Collector() {
            worker=new Thread(Loop); worker.IsBackground=true; worker.Name="G-Tech telemetry"; worker.Start();
        }
        public Snapshot Read() {lock(gate){return current;}}
        public bool IsRemote=>false;
        public bool IsFresh {get {lock(gate)return current.Now.Time!=DateTime.MinValue && DateTime.Now-current.Now.Time<TimeSpan.FromSeconds(6);}}
        public string Status=>IsFresh?"Local telemetry":"Waiting for local telemetry";
        private static string RegistryText(string path,string key,string fallback) {
            try{ using(RegistryKey r=Registry.LocalMachine.OpenSubKey(path)){object v=r==null?null:r.GetValue(key);return v==null?fallback:v.ToString().Trim();} }catch {return fallback;}
        }
        private void Loop() {
            try {
                os=RegistryText(@"SOFTWARE\Microsoft\Windows NT\CurrentVersion","ProductName","Windows");
                string build=RegistryText(@"SOFTWARE\Microsoft\Windows NT\CurrentVersion","CurrentBuildNumber","");
                if(build!="")os+="  |  Build "+build;
                cpuName=RegistryText(@"HARDWARE\DESCRIPTION\System\CentralProcessor\0","ProcessorNameString","Processor");
                smi=FindNvidia();gpu=smi==null?"NVIDIA telemetry unavailable":"Waiting for NVIDIA";
                using (PdhReader pdh=new PdhReader()) {
                    int tick=0;
                    while(!stop.WaitOne(0)) {
                        Stopwatch cycle=Stopwatch.StartNew();
                        Sample sample=new Sample(); sample.Time=DateTime.Now;
                        pdh.Read(sample);
                        ReadCpuFallback(sample);
                        ulong mt,mu;ReadMemory(sample,out mt,out mu);
                        int adapters=ReadNetwork(sample);
                        if(tick%3==0){ReadVolumes();ReadProcesses();}
                        if(tick%5==0)ReadServices();
                        if(tick%10==0 && smi!=null)gpu=ReadGpu();
                        Snapshot next=new Snapshot();
                        next.Host=host;next.OS=os;next.CPUName=cpuName;next.GPU=gpu;next.Now=sample;
                        next.TotalMemory=mt;next.UsedMemory=mu;next.Uptime=GetTickCount64();
                        next.Adapters=adapters;next.ProcessCount=processCount;
                        next.Volumes=volumes;next.VolumesOK=volumesOK;next.Processes=processes;next.Services=services;
                        history.Add(sample);if(history.Count>120)history.RemoveAt(0);next.History=history.ToArray();
                        lock(gate){current=next;}
                        tick++;
                        int wait=Math.Max(100,1000-(int)cycle.ElapsedMilliseconds);
                        if(stop.WaitOne(wait))break;
                    }
                }
            } catch(Exception e) {
                lock(gate){current.GPU="Collector error: "+e.GetType().Name;}
            }
        }
        private void ReadCpuFallback(Sample s) {
            try {
                ulong idle,kernel,user;
                if(!GetSystemTimes(out idle,out kernel,out user))return;
                ulong total=kernel+user;
                if(s.Cpu<0 && cpuPrimed && total>lastTotal && idle>=lastIdle) {
                    double dt=total-lastTotal,di=idle-lastIdle;
                    s.Cpu=Math.Max(0,Math.Min(100,100*(1-di/dt)));
                }
                lastIdle=idle;lastTotal=total;cpuPrimed=true;
            }catch{}
        }
        private static void ReadMemory(Sample s,out ulong total,out ulong used) {
            total=used=0;
            try{
                MemoryInfo m=new MemoryInfo();m.Length=(uint)Marshal.SizeOf(typeof(MemoryInfo));
                if(GlobalMemoryStatusEx(ref m)&&m.Total>0&&m.Available<=m.Total){total=m.Total;used=m.Total-m.Available;s.Ram=100.0*used/total;}
            }catch{}
        }
        private int ReadNetwork(Sample s) {
            long now=Stopwatch.GetTimestamp();double elapsed=netTime==0?0:((double)(now-netTime))/Stopwatch.Frequency;
            Dictionary<string,long[]> next=new Dictionary<string,long[]>();double rx=0,tx=0;int valid=0;
            try{
                foreach(NetworkInterface n in NetworkInterface.GetAllNetworkInterfaces()){
                    if(n.OperationalStatus!=OperationalStatus.Up || n.NetworkInterfaceType==NetworkInterfaceType.Loopback)continue;
                    try{
                        IPv4InterfaceStatistics a=n.GetIPv4Statistics();
                        long[] old; long[] values={a.BytesReceived,a.BytesSent};
                        next[n.Id]=values;
                        if(previousNet.TryGetValue(n.Id,out old)&&values[0]>=old[0]&&values[1]>=old[1]){
                            rx+=values[0]-old[0];tx+=values[1]-old[1];valid++;
                        }
                    }catch{}
                }
                if(elapsed>0&&(valid>0||next.Count==0)){s.Rx=rx/elapsed;s.Tx=tx/elapsed;}
                previousNet.Clear();foreach(var kv in next)previousNet[kv.Key]=kv.Value;
                netTime=now;return next.Count;
            }catch{return -1;}
        }
        private void ReadVolumes() {
            var list=new List<Volume>();bool complete=true;
            try{
                foreach(DriveInfo d in DriveInfo.GetDrives()){
                    try{
                        if(d.DriveType!=DriveType.Fixed)continue;
                        if(!d.IsReady){complete=false;continue;}
                        long size=d.TotalSize,free=d.TotalFreeSpace;
                        if(size<=0||free<0||free>size){complete=false;continue;}
                        string label="";try{label=d.VolumeLabel;}catch{}
                        list.Add(new Volume{Name=d.Name,Label=label,Total=size,Free=free});
                    }catch{complete=false;}
                }
            }catch{complete=false;}
            volumes=list.OrderBy(v=>v.Name).ToArray();volumesOK=complete&&volumes.Length>0;
        }
        private void ReadProcesses() {
            long now=Stopwatch.GetTimestamp();double elapsed=procTime==0?0:((double)(now-procTime))/Stopwatch.Frequency;
            var list=new List<ProcRow>();var next=new Dictionary<int,long[]>();
            try{
                Process[] all=Process.GetProcesses();processCount=all.Length;
                foreach(Process p in all){
                    using(p){
                        try{
                            int id=p.Id;string name=p.ProcessName;
                            if(id==0)continue;
                            var row=new ProcRow{Pid=id,Name=name};
                            try{row.Ram=p.WorkingSet64;}catch{}
                            try{
                                long cpu=p.TotalProcessorTime.Ticks, start=p.StartTime.ToUniversalTime().Ticks;
                                long[] old;next[id]=new long[]{cpu,start};
                                if(elapsed>0 && previousProc.TryGetValue(id,out old)&&old[1]==start&&cpu>=old[0])
                                    row.Cpu=Math.Min(100,100*(cpu-old[0])/(elapsed*TimeSpan.TicksPerSecond*Math.Max(1,Environment.ProcessorCount)));
                            }catch{}
                            list.Add(row);
                        }catch{}
                    }
                }
                previousProc.Clear();foreach(var p in next)previousProc[p.Key]=p.Value;
                procTime=now;processes=list.ToArray();
            }catch{processCount=-1;processes=new ProcRow[0];}
        }
        // Query Windows Service Control Manager directly. No NuGet package,
        // elevated access or service modification is required.
        [StructLayout(LayoutKind.Sequential)]
        private struct NativeServiceStatus {
            public uint Type, State, ControlsAccepted, Win32ExitCode,
                ServiceSpecificExitCode, CheckPoint, WaitHint;
        }
        [DllImport("advapi32.dll", EntryPoint="OpenSCManagerW", CharSet=CharSet.Unicode, ExactSpelling=true, SetLastError=true)]
        private static extern IntPtr OpenSCManager(string machine, string database, uint access);
        [DllImport("advapi32.dll", EntryPoint="OpenServiceW", CharSet=CharSet.Unicode, ExactSpelling=true, SetLastError=true)]
        private static extern IntPtr OpenService(IntPtr manager, string name, uint access);
        [DllImport("advapi32.dll", SetLastError=true)]
        private static extern bool QueryServiceStatus(IntPtr service, out NativeServiceStatus status);
        [DllImport("advapi32.dll", SetLastError=true)]
        private static extern bool CloseServiceHandle(IntPtr handle);
        private static string ServiceState(uint state) {
            string[] states={"Unavailable","Stopped","StartPending","StopPending","Running","ContinuePending","PausePending","Paused"};
            return state<states.Length?states[(int)state]:"Unavailable";
        }
        private void ReadServices() {
            string[] names={"EventLog","TermService","WinRM","W32Time"};
            string[] labels={"Event Log","Remote Desktop","WinRM","Windows Time"};
            var rows=new List<ServiceRow>();
            IntPtr manager=IntPtr.Zero;
            try { manager=OpenSCManager(null,null,0x0001); } catch {}
            try {
                for(int i=0;i<names.Length;i++){
                    string state="Unavailable";
                    IntPtr serviceHandle=IntPtr.Zero;
                    try {
                        if(manager!=IntPtr.Zero) {
                            serviceHandle=OpenService(manager,names[i],0x0004);
                            NativeServiceStatus status;
                            if(serviceHandle!=IntPtr.Zero && QueryServiceStatus(serviceHandle,out status))
                                state=ServiceState(status.State);
                        }
                    } catch {} finally {
                        if(serviceHandle!=IntPtr.Zero) CloseServiceHandle(serviceHandle);
                    }
                    rows.Add(new ServiceRow{Name=labels[i],State=state});
                }
            } finally {
                if(manager!=IntPtr.Zero) CloseServiceHandle(manager);
            }
            services=rows.ToArray();
        }
        private static string FindNvidia() {
            try{
                string[] root={Environment.GetFolderPath(Environment.SpecialFolder.System),Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),"NVIDIA Corporation","NVSMI")};
                foreach(string dir in root){string p=Path.Combine(dir,"nvidia-smi.exe");if(File.Exists(p))return p;}
            }catch{} return null;
        }
        private string ReadGpu() {
            try{
                var info=new ProcessStartInfo(smi,"--query-gpu=name,utilization.gpu,memory.used,memory.total,temperature.gpu --format=csv,noheader,nounits");
                info.UseShellExecute=false;info.CreateNoWindow=true;info.RedirectStandardOutput=true;info.RedirectStandardError=true;
                using(var p=new Process()){
                    var data=new StringBuilder();p.StartInfo=info;
                    p.OutputDataReceived+=(o,a)=>{if(a.Data!=null)lock(data){data.AppendLine(a.Data);}};
                    p.ErrorDataReceived+=(o,a)=>{};
                    if(!p.Start())return "NVIDIA telemetry unavailable";
                    p.BeginOutputReadLine();p.BeginErrorReadLine();
                    if(!p.WaitForExit(1400)){try{p.Kill();}catch{}return "NVIDIA sensor timed out";}
                    p.WaitForExit();
                    if(p.ExitCode!=0)return "NVIDIA telemetry unavailable";
                    string value;lock(data){value=data.ToString();}
                    string[] lines=value.Split(new[]{'\r','\n'},StringSplitOptions.RemoveEmptyEntries);
                    if(lines.Length==0)return "NVIDIA telemetry unavailable";
                    string[] v=lines[0].Split(',');
                    if(v.Length<5)return "NVIDIA telemetry unavailable";
                    string usage=v[1].Trim();string temp=v[4].Trim();string used=v[2].Trim();string total=v[3].Trim();
                    double a,b,c,d;string reading="";
                    if(Double.TryParse(usage,NumberStyles.Float,CultureInfo.InvariantCulture,out a)) reading+=usage+"% GPU";
                    if(Double.TryParse(temp,NumberStyles.Float,CultureInfo.InvariantCulture,out b)) reading+=(reading.Length>0?"  |  ":"")+temp+"\u00b0C";
                    if(Double.TryParse(used,NumberStyles.Float,CultureInfo.InvariantCulture,out c)&&Double.TryParse(total,NumberStyles.Float,CultureInfo.InvariantCulture,out d))
                        reading+=(reading.Length>0?"  |  ":"")+Format.Size(c*1048576)+"/"+Format.Size(d*1048576);
                    if(reading=="")reading="Sensor readings unavailable";
                    return reading+(lines.Length>1?"  (GPU 1/"+lines.Length+")":"");
                }
            }catch{return "NVIDIA telemetry unavailable";}
        }
        public void Dispose(){stop.Set();if(worker.Join(2000))stop.Close();}
    }
}
