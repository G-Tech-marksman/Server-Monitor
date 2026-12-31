using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Runtime.InteropServices;
using System.Security.AccessControl;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Security.Principal;
using System.Text;
using System.Text.Json;
using System.Threading;
using Microsoft.Win32;

namespace GTech.ServerMonitor {
    internal static class ServerInstaller {
        private const string UninstallKey=@"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\GTechServerMonitor";
        [DllImport("kernel32.dll",EntryPoint="MoveFileExW",CharSet=CharSet.Unicode,ExactSpelling=true,SetLastError=true)]
        private static extern bool MoveFileEx(string existing,string replacement,uint flags);
        public static bool IsAdmin() {
            using(var id=WindowsIdentity.GetCurrent())return new WindowsPrincipal(id).IsInRole(WindowsBuiltInRole.Administrator);
        }
        public static bool RequestElevation(string argument) {
            try {
                Process.Start(new ProcessStartInfo(Environment.ProcessPath,argument){UseShellExecute=true,Verb="runas"});
                return true;
            }catch(Win32Exception){return false;}
        }
        private static SecurityIdentifier Sid(WellKnownSidType type) {return new SecurityIdentifier(type,null);}
        private static void RejectReparse(string path) {
            if((File.Exists(path)||Directory.Exists(path))&&(File.GetAttributes(path)&FileAttributes.ReparsePoint)!=0)
                throw new IOException("Installation path is a reparse point: "+path);
        }
        private static void SecureDirectory(string path,bool writableByService) {
            RejectReparse(path);Directory.CreateDirectory(path);RejectReparse(path);
            var s=new DirectorySecurity();
            s.SetAccessRuleProtection(true,false);
            s.SetOwner(Sid(WellKnownSidType.BuiltinAdministratorsSid));
            InheritanceFlags inherit=InheritanceFlags.ContainerInherit|InheritanceFlags.ObjectInherit;
            s.AddAccessRule(new FileSystemAccessRule(Sid(WellKnownSidType.LocalSystemSid),FileSystemRights.FullControl,inherit,PropagationFlags.None,AccessControlType.Allow));
            s.AddAccessRule(new FileSystemAccessRule(Sid(WellKnownSidType.BuiltinAdministratorsSid),FileSystemRights.FullControl,inherit,PropagationFlags.None,AccessControlType.Allow));
            s.AddAccessRule(new FileSystemAccessRule(Sid(WellKnownSidType.LocalServiceSid),writableByService?FileSystemRights.Modify:FileSystemRights.ReadAndExecute,inherit,PropagationFlags.None,AccessControlType.Allow));
            new DirectoryInfo(path).SetAccessControl(s);
        }
        private static void ProtectFile(string path) {
            if(!File.Exists(path))return;RejectReparse(path);
            var s=new FileSecurity();s.SetAccessRuleProtection(true,false);s.SetOwner(Sid(WellKnownSidType.BuiltinAdministratorsSid));
            s.AddAccessRule(new FileSystemAccessRule(Sid(WellKnownSidType.LocalSystemSid),FileSystemRights.FullControl,AccessControlType.Allow));
            s.AddAccessRule(new FileSystemAccessRule(Sid(WellKnownSidType.BuiltinAdministratorsSid),FileSystemRights.FullControl,AccessControlType.Allow));
            s.AddAccessRule(new FileSystemAccessRule(Sid(WellKnownSidType.LocalServiceSid),FileSystemRights.ReadAndExecute,AccessControlType.Allow));
            new FileInfo(path).SetAccessControl(s);
        }
        private static void EnsureProtectedData() {
            SecureDirectory(InstallPaths.DataDir,false);
            ProtectFile(InstallPaths.ConfigFile);ProtectFile(InstallPaths.CertificateFile);
            SecureDirectory(InstallPaths.LogDir,true);
        }
        private static void AtomicWrite(string target,byte[] data) {
            RejectReparse(target);
            string path=Path.Combine(Path.GetDirectoryName(target),".tmp-"+Guid.NewGuid().ToString("N"));
            try{File.WriteAllBytes(path,data);ProtectFile(path);File.Move(path,target,true);ProtectFile(target);}
            finally{if(File.Exists(path))File.Delete(path);}
        }
        private static byte[] CreateCertificate(string password) {
            using(var rsa=RSA.Create(2048)) {
                var req=new CertificateRequest("CN=G-Tech Server Monitor",rsa,HashAlgorithmName.SHA256,RSASignaturePadding.Pkcs1);
                req.CertificateExtensions.Add(new X509BasicConstraintsExtension(false,false,0,true));
                req.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature|X509KeyUsageFlags.KeyEncipherment,true));
                var usages=new OidCollection();usages.Add(new Oid("1.3.6.1.5.5.7.3.1"));
                req.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(usages,false));
                using(var cert=req.CreateSelfSigned(DateTimeOffset.UtcNow.AddMinutes(-5),DateTimeOffset.UtcNow.AddYears(3)))
                    return cert.Export(X509ContentType.Pfx,password);
            }
        }
        private static (int,string) Command(string exe,params string[] args) {
            var info=new ProcessStartInfo(Path.Combine(Environment.SystemDirectory,exe)){
                UseShellExecute=false,CreateNoWindow=true,RedirectStandardOutput=true,RedirectStandardError=true
            };
            foreach(string arg in args)info.ArgumentList.Add(arg);
            using(var process=Process.Start(info)) {
                var stdout=process.StandardOutput.ReadToEndAsync();
                var stderr=process.StandardError.ReadToEndAsync();
                if(!process.WaitForExit(35000)) {
                    try{process.Kill();}catch{}
                    throw new TimeoutException(exe+" timed out.");
                }
                return (process.ExitCode,(stdout.GetAwaiter().GetResult()+" "+stderr.GetAwaiter().GetResult()).Trim());
            }
        }
        private static void Must(string exe,params string[] args) {
            var p=Command(exe,args);
            if(p.Item1!=0)throw new InvalidOperationException(exe+" failed (exit "+p.Item1+"):\n"+p.Item2);
        }
        private static void WaitState(int target) {
            DateTime end=DateTime.UtcNow.AddSeconds(25);
            do {
                int s=ServiceNative.State();
                if(s==target)return;
                if(target==4&&s==1)throw new InvalidOperationException("Service stopped during startup. Check "+InstallPaths.LogFile);
                Thread.Sleep(350);
            }while(DateTime.UtcNow<end);
            throw new TimeoutException("The Windows service did not reach the requested state. Check "+InstallPaths.LogFile);
        }
        private static void StopIfRunning() {
            int state=ServiceNative.State();
            if(state==-1||state==1)return;
            if(state!=3)Must("sc.exe","stop",InstallPaths.ServiceName);
            WaitState(1);
        }
        private static void Start() {
            if(ServiceNative.State()==4)return;
            Must("sc.exe","start",InstallPaths.ServiceName);
            WaitState(4);
        }
        private static void ConfigureService(bool exists) {
            Must("sc.exe",exists?"config":"create",InstallPaths.ServiceName,
                "binPath=","\""+InstallPaths.ProgramFile+"\" --service",
                "start=","auto","obj=","NT AUTHORITY\\LocalService","DisplayName=",InstallPaths.DisplayName);
            Command("sc.exe","description",InstallPaths.ServiceName,"Read-only TLS server performance monitoring for G-Tech Server Monitor.");
            Command("sc.exe","failure",InstallPaths.ServiceName,"reset=","86400","actions=","restart/5000/restart/15000/none/0");
        }
        private static void Firewall(AgentConfig cfg) {
            // The rule is restricted to the exact installed executable, TCP port and allowed sources.
            Command("netsh.exe","advfirewall","firewall","delete","rule","name="+InstallPaths.FirewallName);
            if(cfg.CreateFirewallRule)Must("netsh.exe","advfirewall","firewall","add","rule",
                "name="+InstallPaths.FirewallName,"dir=in","action=allow","protocol=TCP","localport="+cfg.Port,
                "program="+InstallPaths.ProgramFile,"remoteip="+cfg.AllowedSources,"profile=any","enable=yes");
        }
        private static void RegisterUninstall() {
            using(var k=Registry.LocalMachine.CreateSubKey(UninstallKey,true)) {
                if(k==null)throw new IOException("Could not register installed program.");
                k.SetValue("DisplayName",InstallPaths.DisplayName);k.SetValue("DisplayVersion",InstallPaths.Version);
                k.SetValue("Publisher","G-Tech");k.SetValue("InstallLocation",InstallPaths.ProgramDir);
                k.SetValue("DisplayIcon",InstallPaths.ProgramFile);k.SetValue("UninstallString","\""+InstallPaths.ProgramFile+"\" --uninstall");
                k.SetValue("NoModify",1,RegistryValueKind.DWord);k.SetValue("NoRepair",1,RegistryValueKind.DWord);
            }
        }
        private static string ShortcutPath()=>Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.CommonPrograms),"G-Tech Server Monitor.lnk");
        private static void Shortcut() {
            // Shortcut is optional; service and uninstall registration remain independent.
            try {
                Type type=Type.GetTypeFromProgID("WScript.Shell");
                if(type==null)return;
                dynamic shell=Activator.CreateInstance(type);
                dynamic shortcut=shell.CreateShortcut(ShortcutPath());
                shortcut.TargetPath=InstallPaths.ProgramFile;shortcut.WorkingDirectory=InstallPaths.ProgramDir;
                shortcut.Description=InstallPaths.DisplayName;shortcut.Save();
            }catch{}
        }
        public static (AgentConfig,string,string) Install(string listen,int port,string sources,bool firewall,bool rotate) {
            if(!IsAdmin())throw new UnauthorizedAccessException("Administrator access is required.");
            SourceFilter.Validate(sources);
            // Verify all user-entered configuration before touching the existing service.
            if(!IPAddress.TryParse(listen,out IPAddress ip))throw new InvalidDataException("Invalid listen address.");
            var candidate=new AgentConfig{ListenAddress=ip.ToString(),Port=port,AllowedSources=sources,CreateFirewallRule=firewall,
                Token=Pairing.NewSecret(),CertificatePassword=Pairing.NewSecret()};
            candidate.Validate();
            string source=Environment.ProcessPath ?? throw new IOException("Executable path unavailable.");
            if(!source.EndsWith(".exe",StringComparison.OrdinalIgnoreCase))throw new IOException("Run the published Windows EXE, not dotnet.");
            EnsureProtectedData();
            RejectReparse(InstallPaths.ProgramDir);Directory.CreateDirectory(InstallPaths.ProgramDir);RejectReparse(InstallPaths.ProgramFile);
            int oldState=ServiceNative.State();bool existed=oldState!=-1;
            if(existed&&(!File.Exists(InstallPaths.ProgramFile)||!File.Exists(InstallPaths.ConfigFile)||!File.Exists(InstallPaths.CertificateFile)))
                throw new IOException("An existing service with the same name has an incomplete or unknown installation. No changes made.");
            AgentConfig previous=null;
            byte[] prevConfig=File.Exists(InstallPaths.ConfigFile)?File.ReadAllBytes(InstallPaths.ConfigFile):null;
            byte[] prevCert=File.Exists(InstallPaths.CertificateFile)?File.ReadAllBytes(InstallPaths.CertificateFile):null;
            byte[] newCert=null;bool newIdentity=true;
            if(prevConfig!=null&&prevCert!=null) {
                try {
                    previous=InstallPaths.LoadConfig();
                    using(var check=InstallPaths.LoadCertificate(previous)) {
                        if(check.HasPrivateKey&&check.NotAfter.ToUniversalTime()>DateTime.UtcNow.AddDays(30)) {
                            candidate.Token=rotate?Pairing.NewSecret():previous.Token;
                            candidate.CertificatePassword=previous.CertificatePassword;
                            newCert=prevCert;newIdentity=rotate;
                        }
                    }
                }catch {
                    if(existed)throw new InvalidDataException("Existing pairing configuration is invalid. Back it up and repair before upgrading.");
                }
            }
            if(newCert==null)newCert=CreateCertificate(candidate.CertificatePassword);
            bool replace=!String.Equals(Path.GetFullPath(source),Path.GetFullPath(InstallPaths.ProgramFile),StringComparison.OrdinalIgnoreCase);
            string backup=InstallPaths.ProgramFile+".rollback-"+Guid.NewGuid().ToString("N");
            string staged=InstallPaths.ProgramFile+".new-"+Guid.NewGuid().ToString("N");
            bool madeService=false,changedProgram=false,hadProgram=File.Exists(InstallPaths.ProgramFile),serviceConfigured=false;
            try {
                // Prepare next executable while original still runs.
                if(replace)File.Copy(source,staged,false);
                StopIfRunning();
                if(replace) {
                    if(hadProgram)File.Move(InstallPaths.ProgramFile,backup);
                    try{File.Move(staged,InstallPaths.ProgramFile);changedProgram=true;}
                    catch{if(File.Exists(backup))File.Move(backup,InstallPaths.ProgramFile,true);throw;}
                }
                AtomicWrite(InstallPaths.CertificateFile,newCert);
                AtomicWrite(InstallPaths.ConfigFile,JsonSerializer.SerializeToUtf8Bytes(candidate,Wire.Json));
                // Mark the attempted creation before invoking sc.exe so partial creation can be rolled back.
                madeService=!existed;
                ConfigureService(existed);serviceConfigured=true;
                Start();
                // Confirm that the service's actual TLS credential and read-only protocol work from this host.
                string pin;
                using(var cert=InstallPaths.LoadCertificate(candidate))pin=Pairing.Fingerprint(cert);
                IPAddress bind=IPAddress.Parse(candidate.ListenAddress);
                string localHost=bind.Equals(IPAddress.Any)?"127.0.0.1":bind.Equals(IPAddress.IPv6Any)?"::1":bind.ToString();
                try {
                    RemoteSource.FetchAsync(new ConnectionSettings{Host=localHost,Port=candidate.Port,Fingerprint=pin,Token=candidate.Token},CancellationToken.None).GetAwaiter().GetResult();
                }catch(Exception ex) {
                    throw new InvalidOperationException("Service started but its local TLS test failed ("+ex.GetType().Name+"). Check the listen address, certificate and port.",ex);
                }
                string firewallWarning="";
                try{Firewall(candidate);}catch(Exception e){firewallWarning="Service is running, but the firewall rule failed: "+e.Message;}
                try{RegisterUninstall();}catch(Exception e){firewallWarning+=(firewallWarning==""?"":"\n")+"Uninstall registration failed: "+e.Message;}
                Shortcut();
                string code=Pairing.Encode(pin,candidate.Token);
                TryDelete(backup);
                return (candidate,code,(newIdentity?"New pairing identity. ":"")+firewallWarning);
            }catch {
                // Preserve any previous installation and restart it if it was running.
                try{
                    if(ServiceNative.State()!=-1)StopIfRunning();
                    if(madeService&&ServiceNative.State()!=-1)Command("sc.exe","delete",InstallPaths.ServiceName);
                    if(changedProgram){TryDelete(InstallPaths.ProgramFile);if(File.Exists(backup))File.Move(backup,InstallPaths.ProgramFile,true);}
                    if(prevConfig!=null)AtomicWrite(InstallPaths.ConfigFile,prevConfig);else TryDelete(InstallPaths.ConfigFile);
                    if(prevCert!=null)AtomicWrite(InstallPaths.CertificateFile,prevCert);else TryDelete(InstallPaths.CertificateFile);
                    if(existed&&previous!=null){if(serviceConfigured)ConfigureService(true);try{Firewall(previous);}catch{}if(oldState==4)Start();}
                }catch{}
                throw;
            }finally{TryDelete(staged);}
        }
        private static void TryDelete(string path) {try{if(File.Exists(path))File.Delete(path);}catch{}}
        public static string PairingCode(AgentConfig cfg) {
            using(var cert=InstallPaths.LoadCertificate(cfg))return Pairing.Encode(Pairing.Fingerprint(cert),cfg.Token);
        }
        public static string Remove() {
            if(!IsAdmin())throw new UnauthorizedAccessException("Administrator access is required.");
            StopIfRunning();
            if(ServiceNative.State()!=-1)Must("sc.exe","delete",InstallPaths.ServiceName);
            Command("netsh.exe","advfirewall","firewall","delete","rule","name="+InstallPaths.FirewallName);
            Registry.LocalMachine.DeleteSubKeyTree(UninstallKey,false);
            TryDelete(ShortcutPath());
            // Running EXEs generally cannot delete themselves. Schedule only our installed EXE.
            bool pending=false;
            if(File.Exists(InstallPaths.ProgramFile)) {
                try{File.Delete(InstallPaths.ProgramFile);}
                catch(IOException){pending=MoveFileEx(InstallPaths.ProgramFile,null,4);if(!pending)throw new Win32Exception(Marshal.GetLastWin32Error());}
                catch(UnauthorizedAccessException){pending=MoveFileEx(InstallPaths.ProgramFile,null,4);if(!pending)throw new Win32Exception(Marshal.GetLastWin32Error());}
            }
            return pending?"Service removed. Installed EXE will be removed on the next reboot. Reboot before reinstalling. Protected pairing data was retained.":"Service and installed EXE removed. Protected pairing data was retained for reinstall.";
        }
    }
}
