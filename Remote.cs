using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace GTech.ServerMonitor {
    internal interface IMonitorSource : IDisposable {
        Snapshot Read();
        bool IsRemote { get; }
        bool IsFresh { get; }
        string Status { get; }
    }

    internal sealed class AgentConfig {
        public AgentConfig() {}
        public string ListenAddress {get;set;} = "0.0.0.0";
        public int Port {get;set;} = 9443;
        public string AllowedSources {get;set;} = "LocalSubnet";
        public bool CreateFirewallRule {get;set;} = true;
        public string Token {get;set;} = "";
        public string CertificatePassword {get;set;} = "";
        public void Validate() {
            if(!IPAddress.TryParse(ListenAddress,out IPAddress ip) ||
                (ip.AddressFamily!=AddressFamily.InterNetwork && ip.AddressFamily!=AddressFamily.InterNetworkV6))
                throw new InvalidDataException("Enter a valid local IPv4 or IPv6 listen address.");
            if(Port<1024||Port>65535)throw new InvalidDataException("Port must be between 1024 and 65535.");
            SourceFilter.Validate(AllowedSources);
            if(!Pairing.IsHex(Token,64)||!Pairing.IsHex(CertificatePassword,64))
                throw new InvalidDataException("The server pairing configuration is missing or invalid.");
        }
    }

    internal static class Pairing {
        public static string NewSecret() { return Convert.ToHexString(RandomNumberGenerator.GetBytes(32)); }
        public static bool IsHex(string s,int n) {
            if(s==null||s.Length!=n)return false;
            foreach(char c in s)if(!Uri.IsHexDigit(c))return false;
            return true;
        }
        public static string Encode(string fingerprint,string token) {
            if(!IsHex(fingerprint,64)||!IsHex(token,64))throw new InvalidDataException("Invalid pairing values.");
            return "GTM1."+fingerprint.ToUpperInvariant()+"."+token.ToUpperInvariant();
        }
        public static bool TryDecode(string text,out string fingerprint,out string token) {
            fingerprint=token="";
            string[] p=(text??"").Trim().Split('.');
            if(p.Length!=3||p[0]!="GTM1"||!IsHex(p[1],64)||!IsHex(p[2],64))return false;
            fingerprint=p[1].ToUpperInvariant();token=p[2].ToUpperInvariant();return true;
        }
        public static string Fingerprint(X509Certificate cert) {
            return Convert.ToHexString(SHA256.HashData(cert.GetRawCertData()));
        }
    }

    internal static class SourceFilter {
        // LocalSubnet or an explicit comma-separated list of IPv4/IPv6 addresses or CIDRs.
        private static string[] Parts(string list) {
            return (list??"").Split(',').Select(x=>x.Trim()).ToArray();
        }
        private static (IPAddress,int) ParseNetwork(string value) {
            string[] p=value.Split('/');
            if(p.Length>2||!IPAddress.TryParse(p[0],out IPAddress ip))
                throw new InvalidDataException("Allowed sources must be LocalSubnet or IP addresses/CIDRs.");
            if(ip.IsIPv4MappedToIPv6)throw new InvalidDataException("Use a normal IPv4 address instead of an IPv4-mapped IPv6 address.");
            int bits=ip.AddressFamily==AddressFamily.InterNetwork?32:128, prefix=bits;
            if(p.Length==2&&(!Int32.TryParse(p[1],out prefix)||prefix>bits||prefix<(bits==32?8:32)))
                throw new InvalidDataException("Allowed network is too broad or invalid. Use a narrower LAN/VPN CIDR.");
            if(ip.Equals(IPAddress.Any)||ip.Equals(IPAddress.IPv6Any))
                throw new InvalidDataException("Specify an actual source address or network, not Any.");
            return (ip,prefix);
        }
        public static void Validate(string list) {
            var parts=Parts(list);
            if(parts.Length==0||parts.Length>16||parts.Any(x=>String.IsNullOrWhiteSpace(x)))
                throw new InvalidDataException("Enter one to sixteen allowed source ranges, or LocalSubnet.");
            foreach(string p in parts)if(!p.Equals("LocalSubnet",StringComparison.OrdinalIgnoreCase))ParseNetwork(p);
        }
        private static IPAddress Normalize(IPAddress ip) {return ip.IsIPv4MappedToIPv6?ip.MapToIPv4():ip;}
        private static bool Inside(IPAddress ip,IPAddress network,int prefix) {
            ip=Normalize(ip);network=Normalize(network);
            if(ip.AddressFamily!=network.AddressFamily)return false;
            byte[] a=ip.GetAddressBytes(),b=network.GetAddressBytes();
            for(int i=0;prefix>0;i++) {
                int bits=Math.Min(8,prefix),mask=255<<(8-bits)&255;
                if((a[i]&mask)!=(b[i]&mask))return false;
                prefix-=bits;
            }
            return true;
        }
        public static bool Allows(IPAddress peer,string list) {
            if(peer==null)return false;
            peer=Normalize(peer);if(IPAddress.IsLoopback(peer))return true;
            // Self-connections are needed for the administrator's post-install TLS test.
            // They still require the same private pairing code.
            try {
                foreach(var ni in NetworkInterface.GetAllNetworkInterfaces())
                    foreach(var u in ni.GetIPProperties().UnicastAddresses)
                        if(peer.Equals(Normalize(u.Address)))return true;
            }catch{}
            foreach(string p in Parts(list)) {
                if(p.Equals("LocalSubnet",StringComparison.OrdinalIgnoreCase)) {
                    try {
                        foreach(NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces()) {
                            if(ni.OperationalStatus!=OperationalStatus.Up||ni.NetworkInterfaceType==NetworkInterfaceType.Loopback)continue;
                            foreach(UnicastIPAddressInformation u in ni.GetIPProperties().UnicastAddresses) {
                                if(u.PrefixLength>0 && Inside(peer,u.Address,u.PrefixLength))return true;
                            }
                        }
                    }catch{}
                } else {
                    var n=ParseNetwork(p);if(Inside(peer,n.Item1,n.Item2))return true;
                }
            }
            return false;
        }
    }

    internal static class Wire {
        public const int MaxPayload=4*1024*1024, RequestSize=69;
        public static readonly JsonSerializerOptions Json=new JsonSerializerOptions {
            IncludeFields=true, PropertyNameCaseInsensitive=false, MaxDepth=16,
            IgnoreReadOnlyProperties=true
        };
        private static readonly byte[] Magic=Encoding.ASCII.GetBytes("GTM01");
        public static byte[] Request(string token) {
            if(!Pairing.IsHex(token,64))throw new InvalidDataException("Invalid secret.");
            byte[] msg=new byte[RequestSize];
            Magic.CopyTo(msg,0);Encoding.ASCII.GetBytes(token.ToUpperInvariant()).CopyTo(msg,5);
            return msg;
        }
        public static bool Authenticated(byte[] incoming,string token) {
            if(incoming==null||incoming.Length!=RequestSize)return false;
            return CryptographicOperations.FixedTimeEquals(incoming,Request(token));
        }
        public static async Task SendAsync(Stream stream,byte[] data,CancellationToken ct) {
            if(data.Length>MaxPayload)throw new InvalidDataException("Snapshot exceeds the wire limit.");
            byte[] header=new byte[4];BinaryPrimitives.WriteInt32BigEndian(header,data.Length);
            await stream.WriteAsync(header,ct).ConfigureAwait(false);
            if(data.Length>0)await stream.WriteAsync(data,ct).ConfigureAwait(false);
            await stream.FlushAsync(ct).ConfigureAwait(false);
        }
        public static async Task<byte[]> ReceiveAsync(Stream stream,CancellationToken ct) {
            byte[] header=new byte[4];await stream.ReadExactlyAsync(header,ct).ConfigureAwait(false);
            int size=BinaryPrimitives.ReadInt32BigEndian(header);
            if(size==0)throw new UnauthorizedAccessException("Pairing code rejected by the server.");
            if(size<0||size>MaxPayload)throw new InvalidDataException("Invalid server response size.");
            byte[] bytes=new byte[size];await stream.ReadExactlyAsync(bytes,ct).ConfigureAwait(false);
            return bytes;
        }
        public static void Validate(Snapshot snapshot) {
            if(snapshot==null||snapshot.Now==null||snapshot.History==null||snapshot.Volumes==null||
                snapshot.Processes==null||snapshot.Services==null||snapshot.History.Length>120||
                snapshot.Volumes.Length>32||snapshot.Processes.Length>10000||snapshot.Services.Length>32||
                snapshot.History.Any(x=>x==null)||snapshot.Volumes.Any(x=>x==null)||
                snapshot.Processes.Any(x=>x==null)||snapshot.Services.Any(x=>x==null))
                throw new InvalidDataException("Invalid or incompatible telemetry response.");
        }
        public static byte[] SnapshotBytes(Snapshot snapshot) {
            // Only the visible highest CPU and memory consumers are sent across the network.
            ProcRow[] cpu=snapshot.Processes.OrderByDescending(p=>p.Cpu).ThenByDescending(p=>p.Ram).Take(20).ToArray();
            ProcRow[] memory=snapshot.Processes.OrderByDescending(p=>p.Ram).ThenByDescending(p=>p.Cpu).Take(20).ToArray();
            var safe=new Snapshot {
                Now=snapshot.Now, Host=snapshot.Host, OS=snapshot.OS, CPUName=snapshot.CPUName, GPU=snapshot.GPU,
                Logical=snapshot.Logical, ProcessCount=snapshot.ProcessCount, Adapters=snapshot.Adapters, TotalMemory=snapshot.TotalMemory,
                UsedMemory=snapshot.UsedMemory,Uptime=snapshot.Uptime,VolumesOK=snapshot.VolumesOK,Volumes=snapshot.Volumes,
                Processes=cpu.Concat(memory).GroupBy(p=>p.Pid).Select(g=>g.First()).ToArray(),
                Services=snapshot.Services, History=snapshot.History
            };
            return JsonSerializer.SerializeToUtf8Bytes(safe,Json);
        }
    }

    internal sealed class TelemetryServer : IDisposable {
        private readonly AgentConfig config;
        private readonly X509Certificate2 cert;
        private readonly Collector collector;
        private readonly TcpListener listener;
        private readonly SemaphoreSlim slots=new SemaphoreSlim(12);
        private readonly List<Task> clients=new List<Task>();
        public TelemetryServer(AgentConfig config,X509Certificate2 cert) {
            this.config=config;this.cert=cert;
            config.Validate();
            IPAddress ip=IPAddress.Parse(config.ListenAddress);
            listener=new TcpListener(ip,config.Port);
            if(ip.Equals(IPAddress.IPv6Any))listener.Server.DualMode=true;
            listener.Server.ExclusiveAddressUse=true;
            collector=new Collector();
        }
        public void Start(){listener.Start(24);}
        public async Task RunAsync(CancellationToken stop) {
            try {
                while(!stop.IsCancellationRequested) {
                    TcpClient client=await listener.AcceptTcpClientAsync(stop).ConfigureAwait(false);
                    clients.RemoveAll(t=>t.IsCompleted);
                    if(!slots.Wait(0)){client.Dispose();continue;}
                    clients.Add(HandleAsync(client,stop));
                }
            } catch(OperationCanceledException) when(stop.IsCancellationRequested) {}
            finally {
                listener.Stop();
                try{await Task.WhenAll(clients).WaitAsync(TimeSpan.FromSeconds(12)).ConfigureAwait(false);}catch{}
            }
        }
        private async Task HandleAsync(TcpClient client,CancellationToken stop) {
            try {
                using(client) using(var timeout=CancellationTokenSource.CreateLinkedTokenSource(stop)) {
                    timeout.CancelAfter(TimeSpan.FromSeconds(8));
                    CancellationToken ct=timeout.Token;
                    client.NoDelay=true;
                    if(!(client.Client.RemoteEndPoint is IPEndPoint peer)||!SourceFilter.Allows(peer.Address,config.AllowedSources))return;
                    using(var tls=new SslStream(client.GetStream(),false)) {
                        await tls.AuthenticateAsServerAsync(new SslServerAuthenticationOptions {
                            ServerCertificate=cert,ClientCertificateRequired=false,EnabledSslProtocols=SslProtocols.Tls12,
                            CertificateRevocationCheckMode=X509RevocationMode.NoCheck
                        },ct).ConfigureAwait(false);
                        byte[] request=new byte[Wire.RequestSize];
                        await tls.ReadExactlyAsync(request,ct).ConfigureAwait(false);
                        if(!Wire.Authenticated(request,config.Token)) {
                            await Wire.SendAsync(tls,Array.Empty<byte>(),ct).ConfigureAwait(false);return;
                        }
                        await Wire.SendAsync(tls,Wire.SnapshotBytes(collector.Read()),ct).ConfigureAwait(false);
                    }
                }
            } catch(Exception) { /* Disconnect a malformed or failed handshake; never log credentials. */ }
            finally { slots.Release(); }
        }
        public void Dispose(){listener.Stop();collector.Dispose();}
    }

    internal sealed class ConnectionSettings {
        public string Host {get;set;}
        public int Port {get;set;}
        public string Fingerprint {get;set;}
        public string Token {get;set;}
    }

    internal sealed class RemoteSource : IMonitorSource {
        private readonly ConnectionSettings config;
        private readonly CancellationTokenSource cancel=new CancellationTokenSource();
        private readonly object gate=new object();
        private readonly Task worker;
        private Snapshot current;
        private DateTime lastReceivedUtc=DateTime.MinValue,lastSampleChangeUtc=DateTime.MinValue;
        private string status="Connecting to server...";
        private bool connected;
        public RemoteSource(ConnectionSettings config) {
            this.config=config;
            current=new Snapshot{Host=config.Host,OS="Remote server",CPUName="Waiting for server",GPU="Waiting for server",Logical=0};
            worker=Task.Run(Loop);
        }
        public bool IsRemote=>true;
        public bool IsFresh {get{lock(gate)return connected&&current.Now.Time!=DateTime.MinValue&&DateTime.UtcNow-lastReceivedUtc<TimeSpan.FromSeconds(6)&&DateTime.UtcNow-lastSampleChangeUtc<TimeSpan.FromSeconds(8);}}
        public string Status {get{lock(gate)return status;}}
        public Snapshot Read(){lock(gate)return current;}
        private async Task Loop() {
            CancellationToken stop=cancel.Token;
            while(!stop.IsCancellationRequested) {
                try {
                    Snapshot data=await FetchAsync(config,stop).ConfigureAwait(false);
                    lock(gate){if(data.Now.Time!=current.Now.Time)lastSampleChangeUtc=DateTime.UtcNow;current=data;lastReceivedUtc=DateTime.UtcNow;connected=true;status=DateTime.UtcNow-lastSampleChangeUtc>TimeSpan.FromSeconds(8)?"Connected; server readings are stale":"Connected to "+config.Host+":"+config.Port;}
                    await Task.Delay(1500,stop).ConfigureAwait(false);
                } catch(OperationCanceledException) when(stop.IsCancellationRequested){break;}
                catch(Exception ex) {
                    string msg=ex is AuthenticationException?"Certificate mismatch or TLS failure":ex is UnauthorizedAccessException?"Pairing code rejected":ex is OperationCanceledException?"Connection timed out":ex is SocketException?"Server is unreachable":ex is InvalidDataException?"Incompatible server response":"Connection interrupted";
                    lock(gate){connected=false;status=msg+" — retrying";}
                    try{await Task.Delay(3000,stop).ConfigureAwait(false);}catch(OperationCanceledException){break;}
                }
            }
        }
        public static async Task<Snapshot> FetchAsync(ConnectionSettings cfg,CancellationToken stop) {
            using(var timeout=CancellationTokenSource.CreateLinkedTokenSource(stop)) {
                timeout.CancelAfter(TimeSpan.FromSeconds(8));CancellationToken ct=timeout.Token;
                using(var tcp=new TcpClient()) {
                    await tcp.ConnectAsync(cfg.Host,cfg.Port,ct).ConfigureAwait(false);
                    tcp.NoDelay=true;
                    // A certificate pin obtained on the server itself is mandatory.
                    using(var tls=new SslStream(tcp.GetStream(),false,(s,c,chain,errors)=>{
                        if(c==null)return false;
                        string got=Pairing.Fingerprint(c);
                        using(var x=new X509Certificate2(c)) {
                            DateTime now=DateTime.UtcNow;
                            if(now<x.NotBefore.ToUniversalTime()||now>x.NotAfter.ToUniversalTime())return false;
                        }
                        return CryptographicOperations.FixedTimeEquals(Encoding.ASCII.GetBytes(got),Encoding.ASCII.GetBytes(cfg.Fingerprint));
                    })) {
                        await tls.AuthenticateAsClientAsync(new SslClientAuthenticationOptions{
                            TargetHost=cfg.Host,EnabledSslProtocols=SslProtocols.Tls12,CertificateRevocationCheckMode=X509RevocationMode.NoCheck
                        },ct).ConfigureAwait(false);
                        await tls.WriteAsync(Wire.Request(cfg.Token),ct).ConfigureAwait(false);
                        await tls.FlushAsync(ct).ConfigureAwait(false);
                        byte[] bytes=await Wire.ReceiveAsync(tls,ct).ConfigureAwait(false);
                        Snapshot data=JsonSerializer.Deserialize<Snapshot>(bytes,Wire.Json);
                        Wire.Validate(data);return data;
                    }
                }
            }
        }
        public void Dispose(){cancel.Cancel();try{worker.Wait(300);}catch{}}
    }
}
