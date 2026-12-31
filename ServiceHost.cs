using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using System.Threading;

namespace GTech.ServerMonitor {
    internal static class InstallPaths {
        public const string ServiceName="GTechServerMonitor",DisplayName="G-Tech Server Monitor";
        public const string FirewallName="G-Tech Server Monitor TCP - GTechServerMonitor";
        public const string Version="2.0.0";
        public static readonly string ProgramDir=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),"G-Tech","Server Monitor");
        public static readonly string ProgramFile=Path.Combine(ProgramDir,"G-Tech-Server-Monitor.exe");
        public static readonly string DataDir=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonApplicationData),"G-Tech Server Monitor");
        public static readonly string ConfigFile=Path.Combine(DataDir,"agent.json");
        public static readonly string CertificateFile=Path.Combine(DataDir,"agent.pfx");
        public static readonly string LogDir=Path.Combine(DataDir,"Logs");
        public static readonly string LogFile=Path.Combine(LogDir,"service.log");
        public static AgentConfig LoadConfig() {
            AgentConfig cfg=JsonSerializer.Deserialize<AgentConfig>(File.ReadAllText(ConfigFile),Wire.Json);
            if(cfg==null)throw new InvalidDataException("Server configuration is missing.");
            cfg.Validate();return cfg;
        }
        public static X509Certificate2 LoadCertificate(AgentConfig cfg) {
            // Import into this service account's key store rather than the administrator's.
            return new X509Certificate2(File.ReadAllBytes(CertificateFile),cfg.CertificatePassword,X509KeyStorageFlags.UserKeySet);
        }
        public static void Log(string message) {
            try {
                if(!Directory.Exists(LogDir))return;
                if(File.Exists(LogFile)&&(File.GetAttributes(LogFile)&FileAttributes.ReparsePoint)!=0)return;
                if(File.Exists(LogFile)&&new FileInfo(LogFile).Length>256*1024)File.Move(LogFile,LogFile+".old",true);
                File.AppendAllText(LogFile,DateTime.UtcNow.ToString("o")+" "+message+Environment.NewLine);
            }catch{}
        }
    }

    internal static class ServiceNative {
        [StructLayout(LayoutKind.Sequential)]
        internal struct Status {
            public uint ServiceType,CurrentState,ControlsAccepted,Win32ExitCode,ServiceSpecificExitCode,CheckPoint,WaitHint;
        }
        [UnmanagedFunctionPointer(CallingConvention.Winapi)]
        private delegate void ServiceMain(uint argc,IntPtr argv);
        [UnmanagedFunctionPointer(CallingConvention.Winapi)]
        private delegate uint Handler(uint control,uint eventType,IntPtr eventData,IntPtr context);
        [DllImport("advapi32.dll",EntryPoint="StartServiceCtrlDispatcherW",CharSet=CharSet.Unicode,ExactSpelling=true,SetLastError=true)]
        private static extern bool StartServiceCtrlDispatcher(IntPtr table);
        [DllImport("advapi32.dll",EntryPoint="RegisterServiceCtrlHandlerExW",CharSet=CharSet.Unicode,ExactSpelling=true,SetLastError=true)]
        private static extern IntPtr RegisterServiceCtrlHandlerEx(string name,Handler handler,IntPtr context);
        [DllImport("advapi32.dll",SetLastError=true)]
        private static extern bool SetServiceStatus(IntPtr handle,ref Status status);
        [DllImport("advapi32.dll",EntryPoint="OpenSCManagerW",CharSet=CharSet.Unicode,ExactSpelling=true,SetLastError=true)]
        private static extern IntPtr OpenSCManager(string machine,string database,uint rights);
        [DllImport("advapi32.dll",EntryPoint="OpenServiceW",CharSet=CharSet.Unicode,ExactSpelling=true,SetLastError=true)]
        private static extern IntPtr OpenService(IntPtr manager,string service,uint rights);
        [DllImport("advapi32.dll",SetLastError=true)]
        private static extern bool QueryServiceStatus(IntPtr service,out Status status);
        [DllImport("advapi32.dll",SetLastError=true)]
        private static extern bool CloseServiceHandle(IntPtr service);

        private static readonly ServiceMain mainCallback=OnMain;
        private static readonly Handler controlCallback=OnControl;
        private static readonly object statusGate=new object();
        private static IntPtr handle;
        private static Status lastStatus;
        private static CancellationTokenSource stop;
        private static int result;
        public static int Run() {
            // SERVICE_TABLE_ENTRYW is two pointer-sized fields, followed by a null entry.
            IntPtr name=Marshal.StringToHGlobalUni(InstallPaths.ServiceName);
            IntPtr table=Marshal.AllocHGlobal(4*IntPtr.Size);
            try {
                Marshal.WriteIntPtr(table,0,name);
                Marshal.WriteIntPtr(table,IntPtr.Size,Marshal.GetFunctionPointerForDelegate(mainCallback));
                Marshal.WriteIntPtr(table,2*IntPtr.Size,IntPtr.Zero);
                Marshal.WriteIntPtr(table,3*IntPtr.Size,IntPtr.Zero);
                if(!StartServiceCtrlDispatcher(table))return Marshal.GetLastWin32Error();
                return result;
            }finally{Marshal.FreeHGlobal(table);Marshal.FreeHGlobal(name);}
        }
        private static void Report(uint state,uint exit=0) {
            lock(statusGate) {
                uint checkpoint=(state==2||state==3)?lastStatus.CheckPoint+1:0;
                lastStatus=new Status{ServiceType=0x10,CurrentState=state,ControlsAccepted=state==4?0x5u:0u,
                    Win32ExitCode=exit,CheckPoint=checkpoint,WaitHint=state==2||state==3?18000u:0u};
                if(handle!=IntPtr.Zero)SetServiceStatus(handle,ref lastStatus);
            }
        }
        private static void OnMain(uint argc,IntPtr argv) {
            // Install the control callback before doing any filesystem or TLS setup.
            stop=new CancellationTokenSource();
            handle=RegisterServiceCtrlHandlerEx(InstallPaths.ServiceName,controlCallback,IntPtr.Zero);
            if(handle==IntPtr.Zero){result=Marshal.GetLastWin32Error();return;}
            Report(2);
            try {
                AgentConfig cfg=InstallPaths.LoadConfig();
                var cert=InstallPaths.LoadCertificate(cfg);
                try {
                    if(!cert.HasPrivateKey)throw new InvalidDataException("Missing private key.");
                    using(var server=new TelemetryServer(cfg,cert)) {
                        server.Start();
                        InstallPaths.Log("Started read-only TLS telemetry on "+cfg.ListenAddress+":"+cfg.Port+".");
                        Report(4);
                        server.RunAsync(stop.Token).GetAwaiter().GetResult();
                    }
                } finally {cert.Dispose();}
            } catch(Exception e) {
                result=1064;
                // Avoid dumping config contents or pairing secrets in logs.
                InstallPaths.Log("Service terminated with "+e.GetType().Name+". Verify the protected config, TLS key and listen port.");
            } finally {
                Report(1,(uint)result);
            }
        }
        private static uint OnControl(uint code,uint eventType,IntPtr data,IntPtr context) {
            if(code==1||code==5) {
                Report(3);try{stop?.Cancel();}catch{}
            } else if(code==4) {
                lock(statusGate){if(handle!=IntPtr.Zero)SetServiceStatus(handle,ref lastStatus);}
            }
            return 0;
        }
        // -1 means service does not exist; any other failure is surfaced rather than guessed.
        public static int State() {
            IntPtr manager=OpenSCManager(null,null,1);
            if(manager==IntPtr.Zero)throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());
            try {
                IntPtr service=OpenService(manager,InstallPaths.ServiceName,4);
                if(service==IntPtr.Zero){
                    int error=Marshal.GetLastWin32Error();
                    if(error==1060)return -1;
                    throw new System.ComponentModel.Win32Exception(error);
                }
                try {
                    if(!QueryServiceStatus(service,out Status status))
                        throw new System.ComponentModel.Win32Exception(Marshal.GetLastWin32Error());
                    return (int)status.CurrentState;
                } finally {CloseServiceHandle(service);}
            } finally {CloseServiceHandle(manager);}
        }
    }
}
