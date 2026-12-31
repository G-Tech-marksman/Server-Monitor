using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Forms;

[assembly: AssemblyTitle("G-Tech Server Monitor")]
[assembly: AssemblyProduct("G-Tech Server Monitor")]
[assembly: AssemblyCompany("G-Tech")]
[assembly: AssemblyVersion("2.0.0.0")]
[assembly: AssemblyFileVersion("2.0.0.0")]
[assembly: AssemblyDescription("Local and remote Windows Server performance dashboard")]

namespace GTech.ServerMonitor {
    internal static class Program {
        [DllImport("user32.dll")] private static extern bool SetProcessDPIAware();
        [STAThread] private static void Main(string[] args) {
            if(args.Length>0 && args[0]=="--service") {Environment.ExitCode=ServiceNative.Run();return;}
            if(args.Length>0 && args[0]=="--self-test") {
                try{
                    if(Format.Size(1024)!="1.0 KiB" || Format.Pct(35.5)!="35.5%" || Format.Uptime(90061000)!="1d 01h 01m")throw new Exception("format");
                    var s=new Snapshot();s.Host="test";s.History=new[]{new Sample{Time=new DateTime(2026,1,1),Cpu=23.5}};
                    var w=new StringWriter();Format.Export(w,s);if(!w.ToString().Contains(",\"test\",23.50,"))throw new Exception("CSV");
                    if(!Pairing.TryDecode(Pairing.Encode(new string('A',64),new string('B',64)),out string pin,out string token)||!Wire.Authenticated(Wire.Request(token),token)||Wire.Authenticated(Wire.Request(token),new string('C',64)))throw new Exception("pairing");
                    if(!SourceFilter.Allows(System.Net.IPAddress.Parse("192.0.2.14"),"192.0.2.0/24")||SourceFilter.Allows(System.Net.IPAddress.Parse("198.51.100.14"),"192.0.2.0/24"))throw new Exception("source filter");
                    var decoded=System.Text.Json.JsonSerializer.Deserialize<Snapshot>(Wire.SnapshotBytes(s),Wire.Json);Wire.Validate(decoded);if(decoded.History.Length!=1)throw new Exception("wire");
                    Environment.ExitCode=0;
                }catch{Environment.ExitCode=1;}return;
            }
            try{SetProcessDPIAware();}catch{}
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            string mode=args.Length>0?args[0].ToLowerInvariant():"";
            if(mode=="" && System.IO.Path.GetFileNameWithoutExtension(Environment.ProcessPath).EndsWith("-Client",StringComparison.OrdinalIgnoreCase))mode="--client";
            if(mode=="" && System.IO.Path.GetFileNameWithoutExtension(Environment.ProcessPath).EndsWith("-Setup",StringComparison.OrdinalIgnoreCase))mode="--setup";
            if(mode=="--setup"||mode=="--uninstall") {
                if(!ServerInstaller.IsAdmin()) {if(!ServerInstaller.RequestElevation(mode))MessageBox.Show("Administrator access is required.");return;}
                Application.Run(new SetupForm(mode=="--uninstall"));
            } else if(mode=="--client") {
                using(var dialog=new ConnectForm())if(dialog.ShowDialog()==DialogResult.OK)Application.Run(new Dashboard(new RemoteSource(dialog.Settings)));
            } else if(mode=="--local")Application.Run(new Dashboard(new Collector()));
            else Application.Run(new LauncherForm());
        }
    }

    internal sealed class Dashboard : Form {
        private static readonly Color BG=C(13,19,28), PANEL=C(22,30,42), PANEL2=C(19,26,37), BORDER=C(43,55,72);
        private static readonly Color TEXT=C(237,242,248), MUTED=C(155,171,190), DIM=C(106,125,147), GRID=C(39,50,64);
        private static readonly Color TEAL=C(53,218,182), BLUE=C(94,175,255), PURPLE=C(177,151,255), AMBER=C(255,188,95), RED=C(255,113,125);
        private const float W=1280,H=820;
        private readonly IMonitorSource collector;
        private readonly Timer timer=new Timer();
        private Snapshot view=new Snapshot();
        private bool paused, sortMemory;
        private int diskPage;
        private float scale=1,offsetX,offsetY;
        private PointF mouse=new PointF(-100,-100);
        private string note="";
        private DateTime noteUntil=DateTime.MinValue;
        private readonly Dictionary<string,Font> fonts=new Dictionary<string,Font>();
        private readonly RectangleF pauseButton=new RectangleF(1008,24,102,39), exportButton=new RectangleF(1121,24,137,39);
        private readonly RectangleF cpuSort=new RectangleF(1081,551,75,28), ramSort=new RectangleF(1161,551,75,28);
        private readonly RectangleF diskBack=new RectangleF(525,551,33,28), diskNext=new RectangleF(563,551,33,28);
        public Dashboard(IMonitorSource source) {
            collector=source;view=source.Read();
            Text=source.IsRemote?"G-Tech Server Monitor — Remote":"G-Tech Server Monitor";StartPosition=FormStartPosition.CenterScreen;
            ClientSize=new Size(1280,820);MinimumSize=new Size(800,560);
            AutoScaleMode=AutoScaleMode.None;BackColor=BG;KeyPreview=true;
            SetStyle(ControlStyles.UserPaint|ControlStyles.AllPaintingInWmPaint|ControlStyles.OptimizedDoubleBuffer|ControlStyles.ResizeRedraw,true);
            timer.Interval=300;timer.Tick+=(s,e)=>{if(!paused)view=collector.Read();Invalidate();};timer.Start();
        }
        private static Color C(int r,int g,int b){return Color.FromArgb(r,g,b);}
        private Font F(float size,bool bold) {
            string key=size.ToString(CultureInfo.InvariantCulture)+(bold?"b":"r");
            Font f;if(!fonts.TryGetValue(key,out f)){f=new Font("Segoe UI",size,bold?FontStyle.Bold:FontStyle.Regular,GraphicsUnit.Pixel);fonts[key]=f;}return f;
        }
        private static RectangleF R(float x,float y,float w,float h){return new RectangleF(x,y,w,h);}
        private static GraphicsPath Round(RectangleF r,float radius) {
            var p=new GraphicsPath();float d=radius*2;
            p.AddArc(r.X,r.Y,d,d,180,90);p.AddArc(r.Right-d,r.Y,d,d,270,90);
            p.AddArc(r.Right-d,r.Bottom-d,d,d,0,90);p.AddArc(r.X,r.Bottom-d,d,d,90,90);p.CloseFigure();return p;
        }
        private void Fill(Graphics g,RectangleF r,Color c){using(var b=new SolidBrush(c))g.FillRectangle(b,r);}
        private void Rounded(Graphics g,RectangleF r,Color c,float radius,Color? stroke=null){
            using(var path=Round(r,radius)){using(var b=new SolidBrush(c))g.FillPath(b,path);if(stroke.HasValue)using(var p=new Pen(stroke.Value,1))g.DrawPath(p,path);}
        }
        private void Panel(Graphics g,float x,float y,float w,float h){Rounded(g,R(x,y,w,h),PANEL,12,BORDER);}
        private void T(Graphics g,string s,float x,float y,float w,float h,float size,Color c,bool bold=false,StringAlignment align=StringAlignment.Near){
            using(var b=new SolidBrush(c))using(var f=new StringFormat()){
                f.Alignment=align;f.LineAlignment=StringAlignment.Center;
                f.FormatFlags=StringFormatFlags.NoWrap;f.Trimming=StringTrimming.EllipsisCharacter;
                g.DrawString(s??"",F(size,bold),b,R(x,y,w,h),f);
            }
        }
        private void L(Graphics g,float x1,float y1,float x2,float y2,Color c,float width=1){
            using(var p=new Pen(c,width))g.DrawLine(p,x1,y1,x2,y2);
        }
        private void Dot(Graphics g,float x,float y,float d,Color c){using(var b=new SolidBrush(c))g.FillEllipse(b,x,y,d,d);}
        private void Button(Graphics g,RectangleF r,string name,bool active=false){
            bool hover=r.Contains(mouse);
            Color fill=active?C(29,73,76):hover?C(39,54,72):PANEL2;
            Rounded(g,r,fill,7,active?C(51,144,137):BORDER);
            T(g,name,r.X+3,r.Y,r.Width-6,r.Height,13,active?TEAL:TEXT,true,StringAlignment.Center);
        }
        private void Badge(Graphics g,RectangleF r,string text,Color c){
            Rounded(g,r,Color.FromArgb(35,c),6);
            Dot(g,r.X+9,r.Y+(r.Height-7)/2,7,c);
            T(g,text,r.X+22,r.Y,r.Width-28,r.Height,11,c,true);
        }
        private void Bar(Graphics g,float x,float y,float w,float h,double value,Color color){
            Rounded(g,R(x,y,w,h),GRID,h/2);
            if(value>0){float bw=Math.Max(h,Math.Min(w,w*(float)value/100));Rounded(g,R(x,y,bw,h),color,h/2);}
        }
        private void Series(Graphics g,RectangleF plot,Sample[] h,Func<Sample,double> pick,double max,Color c,bool area) {
            if(h.Length==0||max<=0)return;
            int start=Math.Max(0,h.Length-120);
            float dx=plot.Width/119f;
            var pts=new List<PointF>();
            Action flush=()=>{
                if(pts.Count==0)return;
                if(pts.Count>1){
                    if(area) {
                        var poly=new List<PointF>(pts);
                        poly.Add(new PointF(pts[pts.Count-1].X,plot.Bottom));
                        poly.Add(new PointF(pts[0].X,plot.Bottom));
                        using(var b=new SolidBrush(Color.FromArgb(25,c)))g.FillPolygon(b,poly.ToArray());
                    }
                    using(var p=new Pen(c,1.8f)){p.LineJoin=LineJoin.Round;g.DrawLines(p,pts.ToArray());}
                } else Dot(g,pts[0].X-2,pts[0].Y-2,4,c);
                pts.Clear();
            };
            for(int i=start;i<h.Length;i++){
                double v=pick(h[i]);if(v<0 || Double.IsNaN(v)){flush();continue;}
                float px=plot.Right-(h.Length-1-i)*dx;
                float py=plot.Bottom-(float)Math.Max(0,Math.Min(1,v/max))*plot.Height;
                pts.Add(new PointF(px,py));
            }
            flush();
        }
        private double Peak(Sample[] h,Func<Sample,double> a,Func<Sample,double> b) {
            double m=1024;foreach(var s in h){m=Math.Max(m,a(s));m=Math.Max(m,b(s));}return m*1.12;
        }
        private void Spark(Graphics g,RectangleF r,Sample[] h,Func<Sample,double>a,Func<Sample,double>b,double max,Color c,Color c2){
            L(g,r.X,r.Bottom,r.Right,r.Bottom,GRID);
            if(b!=null)Series(g,r,h,b,max,c2,false);
            Series(g,r,h,a,max,c,true);
        }
        private void Metric(Graphics g,float x,string title,string value,string sub,string corner,Color c,Func<Sample,double> series) {
            Panel(g,x,101,298,152);
            Dot(g,x+18,121,7,c);T(g,title,x+32,112,175,25,14,MUTED,true);
            T(g,corner,x+208,112,73,25,11,c,false,StringAlignment.Far);
            T(g,value,x+17,137,264,44,36,TEXT,true);
            T(g,sub,x+18,183,262,20,12,MUTED);
            Spark(g,R(x+18,215,262,23),view.History,series,null,100,c,c);
        }
        private void RateMetric(Graphics g,float x,string title,string aLabel,string aValue,string bLabel,string bValue,Color a,Color b,Func<Sample,double> sa,Func<Sample,double> sb){
            Panel(g,x,101,298,152);
            Dot(g,x+18,121,7,a);T(g,title,x+32,112,246,25,14,MUTED,true);
            T(g,aLabel,x+18,144,118,20,11,a,true);
            T(g,bLabel,x+157,144,125,20,11,b,true);
            T(g,aValue,x+17,165,133,32,20,TEXT,true);
            T(g,bValue,x+156,165,130,32,20,TEXT,true);
            L(g,x+146,147,x+146,194,GRID);
            Spark(g,R(x+18,215,262,23),view.History,sa,sb,Peak(view.History,sa,sb),a,b);
        }
        private void Header(Graphics g) {
            Rounded(g,R(22,23,46,46),C(21,63,67),10,C(39,105,103));
            L(g,33,52,41,43,TEAL,3);L(g,41,43,49,50,TEAL,3);L(g,49,50,57,35,TEAL,3);
            T(g,"G-TECH",81,18,130,25,12,TEAL,true);
            T(g,"Server Monitor",80,38,370,35,29,TEXT,true);
            T(g,view.Host+"  /  "+view.OS,405,39,446,25,14,MUTED);
            bool fresh=collector.IsFresh;
            string label=paused?"PAUSED":fresh?"LIVE":view.Now.Time==DateTime.MinValue?"STARTING":"STALE";
            Color c=paused||!fresh?AMBER:TEAL;
            Badge(g,R(891,29,99,28),label,c);
            Button(g,pauseButton,paused?"Resume":"Pause",paused);
            Button(g,exportButton,"Export CSV");
            L(g,22,87,1258,87,BORDER);
        }
        private void Performance(Graphics g) {
            Panel(g,22,269,769,251);
            T(g,"Resource history",42,281,360,29,18,TEXT,true);
            T(g,"Last 120 readings",42,307,360,23,12,MUTED);
            Dot(g,574,294,8,TEAL);T(g,"CPU",586,284,61,27,12,MUTED);
            Dot(g,655,294,8,BLUE);T(g,"Memory",667,284,100,27,12,MUTED);
            RectangleF p=R(84,342,680,136);
            for(int i=0;i<=4;i++){
                float y=p.Y+i*p.Height/4;
                L(g,p.X,y,p.Right,y,GRID);
                T(g,(100-i*25).ToString()+"%",43,y-9,34,18,11,DIM,false,StringAlignment.Far);
            }
            for(int i=0;i<=4;i++){float x=p.X+i*p.Width/4;L(g,x,p.Y,x,p.Bottom,GRID);}
            Series(g,p,view.History,s=>s.Ram,100,BLUE,true);
            Series(g,p,view.History,s=>s.Cpu,100,TEAL,false);
            T(g,"Older",83,482,100,21,11,DIM);
            T(g,"Latest",663,482,102,21,11,DIM,false,StringAlignment.Far);
        }
        private string Health(out Color color,out string detail){
            if(view.Now.Time==DateTime.MinValue||(!paused&&!collector.IsFresh)){
                color=AMBER;detail=collector.IsRemote?collector.Status:"Waiting for current telemetry";return "CHECK DATA";
            }
            Volume full=view.Volumes.FirstOrDefault(d=>d.Used>=90);
            if(full!=null){color=AMBER;detail=full.Name+" is at least 90% full";return "ATTENTION";}
            if(view.Now.Cpu>=90||view.Now.Ram>=90){color=AMBER;detail=view.Now.Cpu>=90?"CPU usage is at least 90%":"Memory usage is at least 90%";return "ATTENTION";}
            if(view.Now.Cpu<0||view.Now.Ram<0||!view.VolumesOK){color=AMBER;detail="One or more counters are unavailable";return "CHECK DATA";}
            color=TEAL;detail="CPU, RAM and visible volumes below 90%";return "NORMAL";
        }
        private void Server(Graphics g){
            Panel(g,807,269,451,251);
            T(g,"Server status",826,281,278,29,18,TEXT,true);
            Color c;string detail;string health=Health(out c,out detail);
            Badge(g,R(1129,283,110,25),health,c);
            T(g,detail,826,309,412,22,12,MUTED);
            L(g,826,337,1239,337,GRID);
            T(g,"UPTIME",826,345,175,20,10,DIM,true);
            T(g,view.Now.Time==DateTime.MinValue?"\u2014":Format.Uptime(view.Uptime),826,365,198,28,21,TEXT,true);
            T(g,"PROCESSES",1059,345,179,20,10,DIM,true);
            T(g,view.ProcessCount<0?"\u2014":view.ProcessCount.ToString(),1059,365,179,28,21,TEXT,true);
            L(g,826,400,1239,400,GRID);
            T(g,"CPU",826,405,54,20,11,DIM,true);T(g,view.CPUName,881,405,357,20,12,TEXT);
            T(g,"GPU",826,426,54,20,11,DIM,true);T(g,view.GPU,881,426,357,20,12,TEXT);
            L(g,826,451,1239,451,GRID);
            T(g,"SERVICES",826,456,412,17,10,DIM,true);
            for(int i=0;i<view.Services.Length && i<4;i++) {
                ServiceRow s=view.Services[i];float x=826+(i%2)*207,y=476+(i/2)*19;
                Color state=s.State=="Running"?TEAL:s.State=="Unavailable"?DIM:AMBER;
                Dot(g,x,y+7,6,state);T(g,s.Name,x+10,y,115,19,11,MUTED);
                T(g,s.State,x+124,y,76,19,10,state,false,StringAlignment.Far);
            }
        }
        private void Drives(Graphics g) {
            Panel(g,22,536,596,249);
            T(g,"Storage volumes",42,548,320,31,18,TEXT,true);
            T(g,view.Volumes.Length==0?"No accessible fixed volumes":view.Volumes.Length+" fixed volume"+(view.Volumes.Length==1?"":"s"),42,578,395,21,12,MUTED);
            int pages=Math.Max(1,(view.Volumes.Length+3)/4);diskPage=Math.Max(0,Math.Min(diskPage,pages-1));
            if(pages>1){T(g,(diskPage+1)+"/"+pages,467,551,48,28,12,MUTED,false,StringAlignment.Far);Button(g,diskBack,"<");Button(g,diskNext,">");}
            T(g,"DRIVE",42,608,103,19,10,DIM,true);
            T(g,"CAPACITY / USED",196,608,214,19,10,DIM,true);
            T(g,"FREE",471,608,125,19,10,DIM,true,StringAlignment.Far);
            L(g,42,630,598,630,GRID);
            Volume[] rows=view.Volumes.Skip(diskPage*4).Take(4).ToArray();
            if(rows.Length==0)T(g,"Waiting for volume information",42,642,530,31,13,MUTED);
            for(int i=0;i<rows.Length;i++){
                Volume v=rows[i];float y=635+i*35;Color c=v.Used>=90?RED:v.Used>=75?AMBER:TEAL;
                T(g,v.Name.TrimEnd('\\'),42,y,65,30,15,TEXT,true);
                T(g,String.IsNullOrEmpty(v.Label)?"Fixed disk":v.Label,108,y,82,30,11,MUTED);
                T(g,Format.Size(v.Total)+"  |  "+v.Used.ToString("0",CultureInfo.InvariantCulture)+"%",196,y,265,17,12,TEXT);
                Bar(g,196,y+21,252,6,v.Used,c);
                T(g,Format.Size(v.Free),463,y,132,30,13,TEXT,true,StringAlignment.Far);
                if(i<rows.Length-1)L(g,42,y+33,598,y+33,GRID);
            }
        }
        private void Processes(Graphics g){
            Panel(g,634,536,624,249);
            T(g,"Top processes",654,548,340,31,18,TEXT,true);
            Button(g,cpuSort,"CPU",!sortMemory);Button(g,ramSort,"RAM",sortMemory);
            T(g,"Local processes  |  CPU as share of all logical CPUs",654,578,582,21,12,MUTED);
            T(g,"PROCESS",654,608,284,19,10,DIM,true);
            T(g,"PID",943,608,76,19,10,DIM,true,StringAlignment.Far);
            T(g,"CPU",1025,608,75,19,10,DIM,true,StringAlignment.Far);
            T(g,"MEMORY",1113,608,125,19,10,DIM,true,StringAlignment.Far);
            L(g,654,630,1238,630,GRID);
            IEnumerable<ProcRow> ranked=sortMemory?view.Processes.OrderByDescending(p=>p.Ram).ThenByDescending(p=>p.Cpu):view.Processes.OrderByDescending(p=>p.Cpu).ThenByDescending(p=>p.Ram);
            ProcRow[] rows=ranked.Take(5).ToArray();
            if(rows.Length==0)T(g,"Waiting for process readings",654,644,569,30,13,MUTED);
            for(int i=0;i<rows.Length;i++){
                ProcRow p=rows[i];float y=634+i*28;
                T(g,p.Name,654,y,280,26,13,TEXT);
                T(g,p.Pid.ToString(),943,y,76,26,12,MUTED,false,StringAlignment.Far);
                T(g,Format.Pct(p.Cpu),1025,y,75,26,13,p.Cpu>=20?AMBER:TEAL,false,StringAlignment.Far);
                T(g,Format.Size(p.Ram),1113,y,125,26,13,TEXT,false,StringAlignment.Far);
                if(i<rows.Length-1)L(g,654,y+27,1238,y+27,GRID);
            }
        }
        protected override void OnPaint(PaintEventArgs e) {
            base.OnPaint(e);Graphics g=e.Graphics;g.Clear(BG);
            if(ClientSize.Width<=0||ClientSize.Height<=0)return;
            scale=Math.Min(ClientSize.Width/W,ClientSize.Height/H);
            offsetX=(ClientSize.Width-W*scale)/2;offsetY=(ClientSize.Height-H*scale)/2;
            g.SmoothingMode=SmoothingMode.AntiAlias;g.TextRenderingHint=TextRenderingHint.ClearTypeGridFit;
            g.TranslateTransform(offsetX,offsetY);g.ScaleTransform(scale,scale);
            Header(g);
            Metric(g,22,"CPU utilization",Format.Pct(view.Now.Cpu),view.Logical+" logical processors","CPU",TEAL,s=>s.Cpu);
            Metric(g,334,"Physical memory",Format.Pct(view.Now.Ram),view.TotalMemory>0?Format.Size(view.UsedMemory)+" / "+Format.Size(view.TotalMemory):"Waiting for memory","RAM",BLUE,s=>s.Ram);
            RateMetric(g,646,"Disk activity","READ",Format.Rate(view.Now.Read),"WRITE",Format.Rate(view.Now.Write),PURPLE,AMBER,s=>s.Read,s=>s.Write);
            RateMetric(g,960,"Network traffic","RECEIVE",Format.Rate(view.Now.Rx),"SEND",Format.Rate(view.Now.Tx),TEAL,BLUE,s=>s.Rx,s=>s.Tx);
            Performance(g);Server(g);Drives(g);Processes(g);
            string stamp=view.Now.Time==DateTime.MinValue?"Starting telemetry":("Sampled "+view.Now.Time.ToString("HH:mm:ss")+"  |  "+(view.Adapters<0?"Network unavailable":view.Adapters+" active adapter(s)")+"  |  "+view.History.Length+" readings");
            T(g,collector.IsRemote?collector.Status+"  |  "+stamp:stamp,22,793,750,21,11,MUTED);
            T(g,DateTime.Now<noteUntil?note:(collector.IsRemote?"REMOTE / TLS":"LOCAL")+"  /  Space = pause  /  Ctrl+S = export  /  v2.0.0",660,793,598,21,11,DIM,false,StringAlignment.Far);
        }
        private PointF ToLogical(Point p){return new PointF((p.X-offsetX)/Math.Max(0.01f,scale),(p.Y-offsetY)/Math.Max(0.01f,scale));}
        private bool Hit(RectangleF r){return r.Contains(mouse);}
        protected override void OnMouseMove(MouseEventArgs e){
            base.OnMouseMove(e);mouse=ToLogical(e.Location);
            Cursor=(Hit(pauseButton)||Hit(exportButton)||Hit(cpuSort)||Hit(ramSort)||((view.Volumes.Length>4)&&(Hit(diskBack)||Hit(diskNext))))?Cursors.Hand:Cursors.Default;
            Invalidate();
        }
        protected override void OnMouseLeave(EventArgs e){base.OnMouseLeave(e);mouse=new PointF(-100,-100);Cursor=Cursors.Default;Invalidate();}
        protected override void OnMouseClick(MouseEventArgs e){
            base.OnMouseClick(e);if(e.Button!=MouseButtons.Left)return;
            mouse=ToLogical(e.Location);
            if(Hit(pauseButton))TogglePause();
            else if(Hit(exportButton))Export();
            else if(Hit(cpuSort))sortMemory=false;
            else if(Hit(ramSort))sortMemory=true;
            else if(Hit(diskBack)&&view.Volumes.Length>4)diskPage=Math.Max(0,diskPage-1);
            else if(Hit(diskNext)&&view.Volumes.Length>4)diskPage=Math.Min((view.Volumes.Length-1)/4,diskPage+1);
            Invalidate();
        }
        protected override bool ProcessCmdKey(ref Message msg,Keys keyData) {
            if(keyData==Keys.Space){TogglePause();return true;}
            if(keyData==(Keys.Control|Keys.S)){Export();return true;}
            return base.ProcessCmdKey(ref msg,keyData);
        }
        private void TogglePause(){paused=!paused;if(!paused)view=collector.Read();Invalidate();}
        private void Export(){
            Snapshot s=view;
            if(s.History.Length==0){MessageBox.Show(this,"Wait for the first reading before exporting.","G-Tech Server Monitor",MessageBoxButtons.OK,MessageBoxIcon.Information);return;}
            using(var dlg=new SaveFileDialog()){
                dlg.Title="Export performance history";dlg.Filter="CSV file (*.csv)|*.csv";dlg.DefaultExt="csv";dlg.AddExtension=true;dlg.OverwritePrompt=true;
                dlg.FileName="GTech-"+s.Host+"-"+DateTime.Now.ToString("yyyyMMdd-HHmmss")+".csv";
                if(dlg.ShowDialog(this)!=DialogResult.OK)return;
                try {using(var writer=new StreamWriter(dlg.FileName,false,new UTF8Encoding(true)))Format.Export(writer,s);note="CSV exported";noteUntil=DateTime.Now.AddSeconds(8);}
                catch(Exception ex){MessageBox.Show(this,ex.Message,"Export failed",MessageBoxButtons.OK,MessageBoxIcon.Error);}
            }
        }
        protected override void OnFormClosed(FormClosedEventArgs e){
            timer.Stop();timer.Dispose();collector.Dispose();foreach(var f in fonts.Values)f.Dispose();base.OnFormClosed(e);
        }
    }
}
