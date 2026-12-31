using System;
using System.Drawing;
using System.IO;
using System.Net;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace GTech.ServerMonitor {
    internal static class AppTheme {
        public static readonly Color Background=Color.FromArgb(13,19,28),Panel=Color.FromArgb(22,30,42),
            Text=Color.FromArgb(237,242,248),Muted=Color.FromArgb(155,171,190),Accent=Color.FromArgb(53,218,182);
        public static void Apply(Form f,string title,int width,int height) {
            f.Text=title;f.ClientSize=new Size(width,height);f.StartPosition=FormStartPosition.CenterScreen;
            f.Font=new Font("Segoe UI",10);f.BackColor=Background;f.ForeColor=Text;
            f.MinimizeBox=true;f.AutoScaleMode=AutoScaleMode.Dpi;f.FormBorderStyle=FormBorderStyle.FixedDialog;f.MaximizeBox=false;
        }
        public static Label Label(string value,bool headline=false) {
            return new Label {Text=value,AutoSize=true,ForeColor=headline?Text:Muted,MaximumSize=new Size(610,0),
                Font=new Font("Segoe UI",headline?18:10,headline?FontStyle.Bold:FontStyle.Regular),Margin=new Padding(0,5,0,5)};
        }
        public static TextBox TextField(string value,bool secret=false) {
            return new TextBox{Text=value,UseSystemPasswordChar=secret,BackColor=Panel,ForeColor=Text,BorderStyle=BorderStyle.FixedSingle,
                Width=610,Margin=new Padding(0,4,0,10),Font=new Font("Segoe UI",11),MaxLength=1024};
        }
        public static Button Button(string value,bool primary=false) {
            var b=new Button {Text=value,AutoSize=true,Height=42,MinimumSize=new Size(100,40),AutoSizeMode=AutoSizeMode.GrowAndShrink,
                Margin=new Padding(0,5,10,5),Padding=new Padding(12,4,12,4),FlatStyle=FlatStyle.Flat,
                BackColor=primary?Color.FromArgb(19,106,98):Panel,ForeColor=Text,Font=new Font("Segoe UI",10,FontStyle.Bold)};
            b.FlatAppearance.BorderColor=primary?Accent:Color.FromArgb(55,68,87);return b;
        }
        public static FlowLayoutPanel Stack(Form f) {
            var stack=new FlowLayoutPanel{Dock=DockStyle.Fill,FlowDirection=FlowDirection.TopDown,WrapContents=false,
                AutoScroll=true,Padding=new Padding(24),BackColor=Background};
            f.Controls.Add(stack);return stack;
        }
        public static FlowLayoutPanel Row(params Control[] controls) {
            var r=new FlowLayoutPanel{AutoSize=true,FlowDirection=FlowDirection.LeftToRight,WrapContents=true,MaximumSize=new Size(610,0),
                Margin=new Padding(0),BackColor=Background};
            r.Controls.AddRange(controls);return r;
        }
        public static CheckBox Check(string text,bool enabled=false) {
            return new CheckBox{Text=text,Checked=enabled,AutoSize=true,ForeColor=Text,Margin=new Padding(0,7,0,7)};
        }
    }

    internal sealed class LauncherForm : Form {
        public LauncherForm() {
            AppTheme.Apply(this,"G-Tech Server Monitor 2.0",680,400);
            var flow=AppTheme.Stack(this);
            var brand=AppTheme.Label("G-TECH");brand.ForeColor=AppTheme.Accent;
            flow.Controls.Add(brand);flow.Controls.Add(AppTheme.Label("Server Monitor",true));
            flow.Controls.Add(AppTheme.Label("Choose how to use this computer."));
            var local=AppTheme.Button("Open local dashboard");var remote=AppTheme.Button("Connect to a remote server",true);var setup=AppTheme.Button("Install / manage server service");
            local.MinimumSize=remote.MinimumSize=setup.MinimumSize=new Size(390,48);
            flow.Controls.Add(remote);flow.Controls.Add(local);flow.Controls.Add(setup);
            flow.Controls.Add(AppTheme.Label("Remote clients use an encrypted connection and a pairing code. Server setup requires administrator rights."));
            local.Click+=(s,e)=>OpenDashboard(new Collector());
            remote.Click+=(s,e)=>{
                using(var dialog=new ConnectForm())if(dialog.ShowDialog(this)==DialogResult.OK)OpenDashboard(new RemoteSource(dialog.Settings));
            };
            setup.Click+=(s,e)=>{
                if(!ServerInstaller.IsAdmin()){
                    if(!ServerInstaller.RequestElevation("--setup"))MessageBox.Show(this,"Setup was cancelled or elevation failed.","Server setup");
                    return;
                }
                using(var form=new SetupForm())form.ShowDialog(this);
            };
        }
        private void OpenDashboard(IMonitorSource source) {
            Hide();try{using(var d=new Dashboard(source))d.ShowDialog();}finally{Show();}
        }
    }

    internal sealed class ConnectForm : Form {
        private readonly TextBox host,port,pair;
        public ConnectionSettings Settings{get;private set;}
        public ConnectForm() {
            AppTheme.Apply(this,"Connect to server",680,426);
            var flow=AppTheme.Stack(this);
            flow.Controls.Add(AppTheme.Label("Connect to server",true));
            flow.Controls.Add(AppTheme.Label("Use the server's LAN/VPN address and the pairing code shown in its setup window."));
            flow.Controls.Add(AppTheme.Label("Server IP address or hostname"));host=AppTheme.TextField("");flow.Controls.Add(host);
            flow.Controls.Add(AppTheme.Label("TCP port"));port=AppTheme.TextField("9443");port.Width=160;flow.Controls.Add(port);
            flow.Controls.Add(AppTheme.Label("Pairing code"));pair=AppTheme.TextField("",true);flow.Controls.Add(pair);
            var show=AppTheme.Check("Show pairing code");show.CheckedChanged+=(s,e)=>pair.UseSystemPasswordChar=!show.Checked;flow.Controls.Add(show);
            var connect=AppTheme.Button("Connect",true);var cancel=AppTheme.Button("Cancel");
            flow.Controls.Add(AppTheme.Row(connect,cancel));
            connect.Click+=(s,e)=>Connect();cancel.Click+=(s,e)=>{DialogResult=DialogResult.Cancel;Close();};
            AcceptButton=connect;CancelButton=cancel;
        }
        private void Connect() {
            string address=host.Text.Trim();
            if(String.IsNullOrWhiteSpace(address)||address.Contains("/")||address.Contains(" ")||
                !Int32.TryParse(port.Text,out int p)||p<1024||p>65535||
                !Pairing.TryDecode(pair.Text,out string fingerprint,out string token)) {
                MessageBox.Show(this,"Enter the hostname or IP address, TCP port and full GTM1 pairing code.","Invalid connection",MessageBoxButtons.OK,MessageBoxIcon.Warning);return;
            }
            if(address.StartsWith("[")&&address.EndsWith("]"))address=address.Substring(1,address.Length-2);
            Settings=new ConnectionSettings{Host=address,Port=p,Fingerprint=fingerprint,Token=token};
            DialogResult=DialogResult.OK;Close();
        }
    }

    internal sealed class SetupForm : Form {
        private readonly TextBox address,port,sources,pair;
        private readonly CheckBox firewall,rotate;
        private readonly Label status;
        private readonly Button install,remove,copy,show;
        private bool busy;
        public SetupForm(bool uninstallOnly=false) {
            AppTheme.Apply(this,"G-Tech Server Monitor — Service setup",680,680);
            var flow=AppTheme.Stack(this);
            flow.Controls.Add(AppTheme.Label("Windows service setup",true));
            flow.Controls.Add(AppTheme.Label("Installs under Program Files and starts automatically at boot. The service runs as Windows LocalService."));
            flow.Controls.Add(AppTheme.Label("Listen address (0.0.0.0 = all IPv4 interfaces)"));
            address=AppTheme.TextField("0.0.0.0");flow.Controls.Add(address);
            flow.Controls.Add(AppTheme.Label("Detected server addresses: "+LocalAddresses()));
            flow.Controls.Add(AppTheme.Label("TCP port"));port=AppTheme.TextField("9443");port.Width=160;flow.Controls.Add(port);
            flow.Controls.Add(AppTheme.Label("Allowed LAN/VPN source IP(s) or CIDR(s)"));
            sources=AppTheme.TextField("LocalSubnet");flow.Controls.Add(sources);
            firewall=AppTheme.Check("Create a restricted inbound Windows Firewall rule",true);flow.Controls.Add(firewall);
            flow.Controls.Add(AppTheme.Label("LocalSubnet allows directly connected subnets. For routed VPNs, enter the client IP or VPN subnet, e.g. 192.168.50.0/24."));
            rotate=AppTheme.Check("Rotate pairing key (existing clients must re-pair)");flow.Controls.Add(rotate);
            install=AppTheme.Button("Install / update and start",true);remove=AppTheme.Button("Uninstall service");
            flow.Controls.Add(AppTheme.Row(install,remove));
            status=AppTheme.Label("Checking service...");flow.Controls.Add(status);
            flow.Controls.Add(AppTheme.Label("Pairing code — keep private"));
            pair=AppTheme.TextField("",true);pair.ReadOnly=true;flow.Controls.Add(pair);
            copy=AppTheme.Button("Copy pairing code");show=AppTheme.Button("Show");
            flow.Controls.Add(AppTheme.Row(copy,show));
            copy.Click+=(s,e)=>{if(pair.Text.Length>0){Clipboard.SetText(pair.Text);status.Text="Pairing code copied. Share it privately with your clients.";}};show.Click+=(s,e)=>{pair.UseSystemPasswordChar=!pair.UseSystemPasswordChar;show.Text=pair.UseSystemPasswordChar?"Show":"Hide";};
            install.Click+=async(s,e)=>await Install();
            remove.Click+=async(s,e)=>await Remove();
            FormClosing+=(s,e)=>{if(busy)e.Cancel=true;};
            Load+=(s,e)=>{
                RefreshExisting();
                if(uninstallOnly)BeginInvoke(new Action(async()=>await Remove()));
            };
        }
        private static string LocalAddresses() {
            try {
                var values=new System.Collections.Generic.List<string>();
                foreach(var nic in System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces()) {
                    if(nic.OperationalStatus!=System.Net.NetworkInformation.OperationalStatus.Up)continue;
                    foreach(var u in nic.GetIPProperties().UnicastAddresses) {
                        if(u.Address.AddressFamily==System.Net.Sockets.AddressFamily.InterNetwork&&!IPAddress.IsLoopback(u.Address))values.Add(u.Address.ToString());
                    }
                }
                return values.Count>0?String.Join(", ",values.ToArray()):"No active IPv4 address";
            }catch{return "Unavailable";}
        }
        private void SetBusy(bool value){busy=value;install.Enabled=remove.Enabled=copy.Enabled=show.Enabled=!value;address.Enabled=port.Enabled=sources.Enabled=firewall.Enabled=rotate.Enabled=!value;}
        private void RefreshExisting() {
            try{
                int state=ServiceNative.State();
                status.Text=state==4?"Service is running":state<0?"Service is not installed":"Service is installed (state "+state+")";
                if(File.Exists(InstallPaths.ConfigFile)&&File.Exists(InstallPaths.CertificateFile)){
                    AgentConfig cfg=InstallPaths.LoadConfig();address.Text=cfg.ListenAddress;port.Text=cfg.Port.ToString();sources.Text=cfg.AllowedSources;firewall.Checked=cfg.CreateFirewallRule;
                    pair.Text=ServerInstaller.PairingCode(cfg);
                }
            }catch(Exception e){status.Text="Could not read existing installation: "+e.Message;}
        }
        private async Task Install() {
            string a=address.Text.Trim(),allow=sources.Text.Trim();
            if(!Int32.TryParse(port.Text,out int p)||p<1024||p>65535){MessageBox.Show(this,"Enter a valid TCP port (1024–65535).");return;}
            bool add=firewall.Checked,change=rotate.Checked;
            try{SourceFilter.Validate(allow);if(!IPAddress.TryParse(a,out _))throw new InvalidDataException("Invalid listen address.");}
            catch(Exception ex){MessageBox.Show(this,ex.Message,"Invalid configuration");return;}
            if(change&&MessageBox.Show(this,"Rotate the pairing key? Existing clients will need a new code.","Rotate key",MessageBoxButtons.YesNo,MessageBoxIcon.Warning)!=DialogResult.Yes)return;
            SetBusy(true);status.Text="Installing and starting service. Please wait...";
            try{
                var result=await Task.Run(()=>ServerInstaller.Install(a,p,allow,add,change));
                pair.Text=result.Item2;rotate.Checked=false;
                status.Text="Service running. Connect using this computer's LAN/VPN IP and port "+p+". "+result.Item3;
                MessageBox.Show(this,"Server Monitor service is running. Copy the pairing code and use it on your Windows or Android client. "+result.Item3,"Server installed",MessageBoxButtons.OK,MessageBoxIcon.Information);
            }catch(Exception ex){status.Text="Installation failed: "+ex.Message;MessageBox.Show(this,ex.Message,"Installation failed",MessageBoxButtons.OK,MessageBoxIcon.Error);}
            finally{SetBusy(false);}
        }
        private async Task Remove(){
            if(MessageBox.Show(this,"Stop and uninstall the Windows service, remove its firewall rule and installed program? Protected pairing data will remain for future reinstall.","Uninstall",MessageBoxButtons.YesNo,MessageBoxIcon.Warning)!=DialogResult.Yes)return;
            SetBusy(true);status.Text="Removing service...";
            try{status.Text=await Task.Run(ServerInstaller.Remove);MessageBox.Show(this,status.Text,"Uninstall complete");}
            catch(Exception ex){status.Text="Uninstall failed: "+ex.Message;MessageBox.Show(this,ex.Message,"Uninstall failed");}
            finally{SetBusy(false);}
        }
    }
}
