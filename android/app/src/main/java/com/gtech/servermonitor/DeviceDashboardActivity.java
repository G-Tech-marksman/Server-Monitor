package com.gtech.servermonitor;

import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.content.res.Configuration;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.text.SimpleDateFormat;

public final class DeviceDashboardActivity extends Activity {
    private static final int BG=0xff0d131c,PANEL=0xff161e2a,BORDER=0xff2b3748,TEXT=0xffedf2f8,MUTED=0xffa4b3c6,DIM=0xff7d8ea3,TEAL=0xff35dab6,BLUE=0xff5eafff,PURPLE=0xffb197ff,AMBER=0xffffbc5f;
    private static final int EXPORT=72;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ArrayList<Sample> history=new ArrayList<>();
    private boolean active,paused;
    private int chartMode;
    private long prevTick=-1,prevRx=-1,prevTx=-1,prevAppCpu=-1,prevCpuTotal=-1,prevCpuIdle=-1;
    private long nextDetails=0;
    private CpuStats.Counters directPrevious;
    private long[] hardwareTotal,hardwareActive;
    private AdvancedCpu advanced;
    private NativeCpuCapacity nativeCpu;
    private TextView nativeStatus;
    private ShizukuSetup shizukuSetup;
    private TextView shizukuStatus;
    private Button setupButton;
    private TextView advancedStatus;
    private Button advancedButton;
    private Sample latest;
    private String pendingCsv;
    private TextView status,stamp,health,memoryDetails,storageDetails,batteryDetails,networkDetails,deviceDetails,appDetails,legend,usageText;
    private Metric cpu,ram,storage,battery,networkRx,networkTx;
    private LinearLayout usageRows;
    private Button pause,export,usageButton;
    private Button[] tabs;
    private ScrollView scroll;
    private Plot chart;
    private GitHubUpdater updater;

    static final class Sample {
        long time,uptime,totalRam=-1,freeRam=-1,totalStorage=-1,freeStorage=-1,rxBytes=-1,txBytes=-1;
        double cpu=-1,cpuHeadroom=-1,appCpu=-1,ram=-1,storage=-1,battery=-1,rx=-1,tx=-1,temp=Double.NaN,volts=Double.NaN,current=Double.NaN;
        long ownPss=-1;
        int cores,thermal=-1,health=-1,frequency=-1,plugged,charging=-1;
        boolean lowMemory;
        String network="Unavailable",ips="—",cpuSource="";
        double value(int index) {
            switch(index){case 0:return cpu;case 1:return ram;case 2:return rx;case 3:return tx;case 4:return battery;case 5:return storage;case 6:return appCpu;case 7:return cpuHeadroom;default:return -1;}
        }
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        nativeCpu=new NativeCpuCapacity(this);updater=new GitHubUpdater(this);shizukuSetup=new ShizukuSetup(this,()->refreshAdvanced());advanced=new AdvancedCpu(this,()->refreshAdvanced(),()->shizukuSetup.action());
        buildPage();
    }
    @Override protected void onResume(){super.onResume();active=true;resetRates();if(!paused){advanced.start();nativeCpu.start();tick.run();}else render();if(updater!=null)updater.onResume();if(shizukuSetup!=null)shizukuSetup.onResume();}
    @Override protected void onPause(){active=false;ui.removeCallbacks(tick);if(advanced!=null)advanced.stop();if(nativeCpu!=null)nativeCpu.stop();super.onPause();}
    @Override protected void onDestroy(){ui.removeCallbacksAndMessages(null);if(updater!=null)updater.destroy();if(advanced!=null)advanced.destroy();if(shizukuSetup!=null)shizukuSetup.destroy();if(nativeCpu!=null)nativeCpu.destroy();super.onDestroy();}
    @Override public void onConfigurationChanged(Configuration c){
        super.onConfigurationChanged(c);int y=scroll==null?0:scroll.getScrollY();buildPage();scroll.post(()->scroll.scrollTo(0,y));
    }
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private GradientDrawable bg(int color,int radius,boolean border){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));if(border)d.setStroke(dp(1),BORDER);return d;
    }
    private TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));return t;
    }
    private LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private void add(LinearLayout l,View v,int h){l.addView(v,new LinearLayout.LayoutParams(-1,h<0?h:dp(h)));}
    private void gap(LinearLayout l,int h){add(l,new View(this),h);}
    private Button btn(String name,boolean primary){
        Button b=new Button(this);b.setAllCaps(false);b.setText(name);b.setTextSize(13);b.setTextColor(TEXT);b.setPadding(dp(5),0,dp(5),0);b.setBackground(bg(primary?0xff17695f:PANEL,9,true));return b;
    }
    private void actions(LinearLayout parent,Button... buttons){
        LinearLayout r=row();for(int i=0;i<buttons.length;i++){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(46),1);if(i>0)p.leftMargin=dp(8);r.addView(buttons[i],p);}add(parent,r,-2);
    }
    private LinearLayout panel(LinearLayout parent,String title){
        LinearLayout l=col();l.setBackground(bg(PANEL,12,true));l.setPadding(dp(13),dp(13),dp(13),dp(13));add(parent,l,-2);add(l,text(title,17,TEXT,true),-2);gap(l,8);gap(parent,10);return l;
    }
    private TextView info(LinearLayout l,String s){TextView t=text(s,13,MUTED,false);t.setLineSpacing(dp(4),1);add(l,t,-2);return t;}
    private final class Metric {
        TextView title,value,detail; Plot spark;
        Metric(LinearLayout r,String name,int color,int series,int second,boolean percent,int index){
            LinearLayout l=col();l.setPadding(dp(12),dp(12),dp(12),dp(10));l.setBackground(bg(PANEL,12,true));
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);if(index>0)p.leftMargin=dp(8);r.addView(l,p);
            title=text(name,12,color,true);add(l,title,-2);gap(l,5);
            value=text("—",26,TEXT,true);value.setMaxLines(1);value.setAutoSizeTextTypeUniformWithConfiguration(12,26,1,android.util.TypedValue.COMPLEX_UNIT_SP);add(l,value,35);
            detail=text("Waiting for data",11,MUTED,false);detail.setMinLines(2);add(l,detail,-2);gap(l,6);
            spark=new Plot(series,second,color,BLUE,percent,false);add(l,spark,30);
        }
        void update(String v,String d){value.setText(v);detail.setText(d);spark.invalidate();}
    }
    private void buildPage(){
        scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        LinearLayout root=col();root.setPadding(dp(16),dp(12),dp(16),dp(20));scroll.addView(root,new ScrollView.LayoutParams(-1,-2));
        scroll.setOnApplyWindowInsetsListener((view,insets)->{if(Build.VERSION.SDK_INT>=35)scroll.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        setContentView(scroll);
        LinearLayout top=row();top.addView(text("G-TECH / DEVICE MONITOR",12,TEAL,true),new LinearLayout.LayoutParams(0,-2,1));
        status=text("LIVE",11,TEAL,true);status.setPadding(dp(8),dp(6),dp(8),dp(6));status.setBackground(bg(0xff193f3b,8,false));top.addView(status);add(root,top,-2);gap(root,8);
        add(root,text(Build.MANUFACTURER+" "+Build.MODEL,27,TEXT,true),-2);
        add(root,text("Android "+Build.VERSION.RELEASE+"  ·  G-Tech v"+GitHubUpdater.versionName(this),12,MUTED,false),-2);gap(root,5);
        stamp=text("Reading device…",12,MUTED,false);add(root,stamp,-2);gap(root,10);
        Button windows=btn("Windows server",false),update=btn("Check update",true);
        windows.setOnClickListener(v->startActivity(new Intent(this,MainActivity.class)));
        update.setOnClickListener(v->updater.check());actions(root,windows,update);gap(root,8);
        pause=btn(paused?"Resume":"Pause",false);export=btn("Export CSV",false);
        pause.setOnClickListener(v->{paused=!paused;ui.removeCallbacks(tick);resetRates();if(!paused&&active){advanced.start();nativeCpu.start();tick.run();}else{advanced.stop();nativeCpu.stop();render();}});
        export.setOnClickListener(v->export());actions(root,pause,export);gap(root,14);

        add(root,text("Device overview",17,TEXT,true),-2);gap(root,8);
        boolean wide=getResources().getConfiguration().screenWidthDp>=720;
        LinearLayout r=row();r.setGravity(Gravity.TOP);cpu=new Metric(r,"CPU LOAD",TEAL,0,-1,true,0);ram=new Metric(r,"MEMORY",BLUE,1,-1,true,1);
        if(wide){storage=new Metric(r,"STORAGE",PURPLE,5,-1,true,2);battery=new Metric(r,"BATTERY",AMBER,4,-1,true,3);add(root,r,-2);}
        else{add(root,r,-2);gap(root,8);r=row();r.setGravity(Gravity.TOP);storage=new Metric(r,"STORAGE",PURPLE,5,-1,true,0);battery=new Metric(r,"BATTERY",AMBER,4,-1,true,1);add(root,r,-2);}
        gap(root,8);r=row();r.setGravity(Gravity.TOP);networkRx=new Metric(r,"NETWORK RX",TEAL,2,-1,false,0);networkTx=new Metric(r,"NETWORK TX",BLUE,3,-1,false,1);add(root,r,-2);gap(root,12);
        LinearLayout cpuPanel=panel(root,"CPU diagnostics");
        advancedStatus=info(cpuPanel,"System CPU readings depend on device access.");
        gap(cpuPanel,6);nativeStatus=info(cpuPanel,"Native CPU headroom");
        gap(cpuPanel,8);
        shizukuStatus=info(cpuPanel,"Checking Shizuku…");
        setupButton=btn("Install Shizuku",true);
        Button settings=btn("Developer settings",false);
        setupButton.setOnClickListener(v->shizukuSetup.action());
        settings.setOnClickListener(v->shizukuSetup.developerSettings());
        actions(cpuPanel,setupButton,settings);gap(cpuPanel,8);
        advancedButton=btn("Enable advanced CPU",false);add(cpuPanel,advancedButton,46);
        advancedButton.setOnClickListener(v->advanced.toggle());refreshAdvanced();
        LinearLayout h=panel(root,"Live history");tabs=new Button[]{btn("CPU / RAM",false),btn("Network",false),btn("Battery",false)};
        for(int i=0;i<tabs.length;i++){final int n=i;tabs[i].setOnClickListener(v->{chartMode=n;configurePlot();});}actions(h,tabs);gap(h,9);
        legend=info(h,"");chart=new Plot(0,1,TEAL,BLUE,true,true);add(h,chart,wide?210:175);info(h,"Up to 120 foreground samples · oldest to latest");configurePlot();
        LinearLayout stats=panel(root,"Device health");health=text("Waiting for data",13,AMBER,true);add(stats,health,-2);gap(stats,6);
        memoryDetails=info(stats,"");storageDetails=info(panel(root,"Storage"),"");
        batteryDetails=info(panel(root,"Battery and temperature"),"");networkDetails=info(panel(root,"Network"),"");
        deviceDetails=info(panel(root,"System and hardware"),"");appDetails=info(panel(root,"Monitor process"),"");
        LinearLayout apps=panel(root,"Recent app activity");usageText=info(apps,"Optional access shows approximate foreground usage, not CPU or RAM.");
        usageButton=btn("Enable usage access",false);add(apps,usageButton,46);
        usageButton.setOnClickListener(v->{if(hasUsage()){updateUsage();}else try{startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));}catch(Exception e){Toast.makeText(this,"Open Usage access in Android settings.",Toast.LENGTH_LONG).show();}});
        usageRows=col();add(apps,usageRows,-2);
        info(root,"Local-only telemetry · optional Shizuku · v"+GitHubUpdater.versionName(this)+" · GitHub updates");
        updateUsage();render();
    }
    private void configurePlot(){
        if(chart==null)return;
        for(int i=0;i<tabs.length;i++){tabs[i].setBackground(bg(i==chartMode?0xff17695f:PANEL,9,true));tabs[i].setTextColor(i==chartMode?TEAL:MUTED);}
        if(chartMode==1){chart.configure(2,3,TEAL,BLUE,false);legend.setText("Green: receive  ·  Blue: send  ·  bytes/sec");}
        else if(chartMode==2){chart.configure(4,-1,AMBER,BLUE,true);legend.setText("Battery charge  ·  percent");}
        else if(latest!=null&&latest.cpu<0&&latest.cpuHeadroom>=0){chart.configure(7,1,TEAL,BLUE,true);legend.setText("Green: available CPU capacity estimate  ·  Blue: RAM");}
        else {chart.configure(0,1,TEAL,BLUE,true);legend.setText("Green: measured system CPU, if accessible  ·  Blue: RAM");}
    }
    private void resetRates(){prevTick=prevRx=prevTx=prevAppCpu=prevCpuTotal=prevCpuIdle=-1;directPrevious=null;hardwareTotal=hardwareActive=null;}
    private void refreshAdvanced(){
        if(advancedStatus==null||advancedButton==null||advanced==null)return;
        advancedStatus.setText((latest!=null&&latest.cpu>=0?"CPU source: "+latest.cpuSource+"\n":"")+advanced.status());
        advancedButton.setText(advanced.enabled()?"Disable advanced CPU":"Enable advanced CPU");
        if(nativeStatus!=null&&nativeCpu!=null){
            String estimate=latest!=null&&latest.cpuHeadroom>=0?pct(latest.cpuHeadroom)+" available · estimate, not utilization":nativeCpu.status();
            nativeStatus.setText("Native CPU headroom: "+estimate);
        }
        if(shizukuSetup!=null&&shizukuStatus!=null&&setupButton!=null){
            shizukuStatus.setText(shizukuSetup.status());setupButton.setText(shizukuSetup.actionLabel());
            setupButton.setEnabled(!shizukuSetup.busy());
        }
    }
    private double hardwareCpu(){
        try{
            HardwarePropertiesManager manager=(HardwarePropertiesManager)getSystemService(HARDWARE_PROPERTIES_SERVICE);
            CpuUsageInfo[] counters=manager.getCpuUsages();
            if(counters==null||counters.length==0){hardwareTotal=hardwareActive=null;return -1;}
            long[] total=new long[counters.length],busy=new long[counters.length];Arrays.fill(total,-1);Arrays.fill(busy,-1);
            long dt=0,da=0;
            for(int i=0;i<counters.length;i++){
                CpuUsageInfo c=counters[i];if(c==null)continue;total[i]=c.getTotal();busy[i]=c.getActive();
                if(hardwareTotal!=null&&i<hardwareTotal.length&&hardwareTotal[i]>=0&&hardwareActive[i]>=0&&total[i]>hardwareTotal[i]&&busy[i]>=hardwareActive[i]){
                    long d=total[i]-hardwareTotal[i],a=busy[i]-hardwareActive[i];if(a<=d){dt+=d;da+=a;}
                }
            }
            hardwareTotal=total;hardwareActive=busy;return dt>0?100.0*da/dt:-1;
        }catch(Exception ignored){hardwareTotal=hardwareActive=null;return -1;}
    }
    private final Runnable tick=new Runnable(){public void run(){if(!active||paused)return;latest=collect();history.add(latest);if(history.size()>120)history.remove(0);render();long now=SystemClock.elapsedRealtime();if(now>=nextDetails){nextDetails=now+15000;updateUsage();}ui.postDelayed(this,2000);}};
    private Sample collect(){
        Sample s=new Sample();s.time=System.currentTimeMillis();s.uptime=SystemClock.elapsedRealtime();s.cores=Math.max(1,Runtime.getRuntime().availableProcessors());
        long dt=prevTick<0?0:s.uptime-prevTick;
        try{ActivityManager am=(ActivityManager)getSystemService(ACTIVITY_SERVICE);ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();am.getMemoryInfo(m);s.totalRam=m.totalMem;s.freeRam=m.availMem;s.ram=used(s.totalRam,s.freeRam);s.lowMemory=m.lowMemory;}catch(Exception ignored){}
        try{StatFs fs=new StatFs(Environment.getDataDirectory().getAbsolutePath());s.totalStorage=fs.getTotalBytes();s.freeStorage=fs.getAvailableBytes();s.storage=used(s.totalStorage,s.freeStorage);}catch(Exception ignored){}
        try{s.rxBytes=TrafficStats.getTotalRxBytes();s.txBytes=TrafficStats.getTotalTxBytes();if(dt>0){if(prevRx>=0&&s.rxBytes>=prevRx)s.rx=(s.rxBytes-prevRx)*1000.0/dt;if(prevTx>=0&&s.txBytes>=prevTx)s.tx=(s.txBytes-prevTx)*1000.0/dt;}}catch(Exception ignored){}
        // First use unprivileged counters and the official Android hardware API.
        CpuStats.Counters direct=CpuStats.readProc();s.cpu=CpuStats.delta(directPrevious,direct);directPrevious=direct;
        if(s.cpu>=0)s.cpuSource="Android kernel";
        else{double h=hardwareCpu();if(h>=0){s.cpu=h;s.cpuSource="Android hardware service";}}
        if(advanced!=null){
            double a=advanced.value();
            if(s.cpu<0&&a>=0){s.cpu=a;s.cpuSource=advanced.source();}
            advanced.sample();
        }
        if(nativeCpu!=null){s.cpuHeadroom=nativeCpu.value();nativeCpu.poll();}
        try{long app=android.os.Process.getElapsedCpuTime();if(dt>0&&prevAppCpu>=0&&app>=prevAppCpu)s.appCpu=Math.max(0,Math.min(100,(app-prevAppCpu)*100.0/dt/s.cores));prevAppCpu=app;Debug.MemoryInfo m=new Debug.MemoryInfo();Debug.getMemoryInfo(m);s.ownPss=m.getTotalPss()*1024L;}catch(Exception ignored){}
        for(int i=0;i<Math.min(s.cores,32);i++)try(BufferedReader in=new BufferedReader(new FileReader("/sys/devices/system/cpu/cpu"+i+"/cpufreq/scaling_cur_freq"))){int k=Integer.parseInt(in.readLine().trim());if(k>0)s.frequency=Math.max(s.frequency,k);}catch(Exception ignored){}
        try{Intent b=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));if(b!=null){int level=b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1),scale=b.getIntExtra(BatteryManager.EXTRA_SCALE,-1);if(level>=0&&scale>0)s.battery=Math.min(100,100.0*level/scale);int temp=b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);if(temp!=Integer.MIN_VALUE)s.temp=temp/10.0;int mv=b.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1);if(mv>0)s.volts=mv/1000.0;s.charging=b.getIntExtra(BatteryManager.EXTRA_STATUS,-1);s.plugged=b.getIntExtra(BatteryManager.EXTRA_PLUGGED,0);s.health=b.getIntExtra(BatteryManager.EXTRA_HEALTH,-1);}
            BatteryManager bm=(BatteryManager)getSystemService(BATTERY_SERVICE);int current=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);if(current!=Integer.MIN_VALUE)s.current=current/1000.0;
        }catch(Exception ignored){}
        if(Build.VERSION.SDK_INT>=29)try{s.thermal=((PowerManager)getSystemService(POWER_SERVICE)).getCurrentThermalStatus();}catch(Exception ignored){}
        try{ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);Network n=cm.getActiveNetwork();if(n==null)s.network="Offline";else{
            NetworkCapabilities cap=cm.getNetworkCapabilities(n);ArrayList<String> names=new ArrayList<>();if(cap!=null){if(cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))names.add("Wi-Fi");if(cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))names.add("Cellular");if(cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))names.add("Ethernet");if(cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN))names.add("VPN");}s.network=names.isEmpty()?"Connected":String.join(" / ",names);LinkProperties link=cm.getLinkProperties(n);if(link!=null){ArrayList<String> a=new ArrayList<>();for(LinkAddress addr:link.getLinkAddresses())if(!addr.getAddress().isLoopbackAddress()&&!addr.getAddress().isLinkLocalAddress())a.add(addr.getAddress().getHostAddress());if(!a.isEmpty())s.ips=String.join("\n",a);}
        }}catch(Exception ignored){}
        prevTick=s.uptime;prevRx=s.rxBytes;prevTx=s.txBytes;
        return s;
    }
    private void render(){
        status.setText(paused?"PAUSED":"LIVE");status.setTextColor(paused?AMBER:TEAL);status.setBackground(bg(paused?0xff372e27:0xff193f3b,8,false));pause.setText(paused?"Resume":"Pause");export.setEnabled(latest!=null);
        if(latest==null)return;
        Sample s=latest;stamp.setText((paused?"Paused snapshot":"Last reading")+"  ·  "+new SimpleDateFormat("HH:mm:ss",Locale.US).format(new Date(s.time)));
        if(s.cpu>=0){
            cpu.title.setText("CPU LOAD");cpu.spark.configure(0,-1,TEAL,BLUE,true);cpu.update(pct(s.cpu),s.cpuSource+" · "+s.cores+" cores");
        }else if(s.cpuHeadroom>=0){
            cpu.title.setText("CPU HEADROOM");cpu.spark.configure(7,-1,TEAL,BLUE,true);cpu.update(pct(s.cpuHeadroom),"Available capacity (est.) · not CPU usage");
        }else{
            cpu.title.setText("CPU LOAD");cpu.spark.configure(0,-1,TEAL,BLUE,true);cpu.update("—","System load unavailable · "+s.cores+" cores");
        }
        if(chartMode==0)configurePlot();
        ram.update(pct(s.ram),bytes(s.totalRam<0||s.freeRam<0?-1:s.totalRam-s.freeRam)+" / "+bytes(s.totalRam));
        storage.update(pct(s.storage),bytes(s.freeStorage)+" free");
        battery.update(pct(s.battery),charge(s.charging)+" · "+temperature(s.temp));
        networkRx.update(rate(s.rx),bytes(s.rxBytes)+" since boot");networkTx.update(rate(s.tx),bytes(s.txBytes)+" since boot");
        chart.invalidate();refreshAdvanced();
        ArrayList<String> warnings=new ArrayList<>();if(s.cpu>=90)warnings.add("CPU at least 90%");if(s.ram>=90||s.lowMemory)warnings.add("Memory pressure");if(s.storage>=90)warnings.add("Storage at least 90% full");if(s.thermal>=3)warnings.add("OS thermal warning");if(s.health==BatteryManager.BATTERY_HEALTH_OVERHEAT)warnings.add("Battery reports overheating");
        health.setText(warnings.isEmpty()?"No threshold warnings in available readings":String.join(" · ",warnings));health.setTextColor(warnings.isEmpty()?TEAL:AMBER);
        memoryDetails.setText("Physical RAM: "+bytes(s.totalRam)+"\nAvailable: "+bytes(s.freeRam)+"\nUsed estimate: "+bytes(s.totalRam<0||s.freeRam<0?-1:s.totalRam-s.freeRam)+"\nUptime: "+duration(s.uptime));
        storageDetails.setText("Internal data partition\nTotal: "+bytes(s.totalStorage)+"   Available: "+bytes(s.freeStorage)+"\nUsed: "+pct(s.storage));
        batteryDetails.setText("Charge: "+pct(s.battery)+"   "+charge(s.charging)+"\nBattery temperature: "+temperature(s.temp)+"\nVoltage: "+number(s.volts," V")+"   Current: "+number(s.current," mA")+"\nBattery health flag: "+batteryHealth(s.health)+"\nOS thermal status: "+thermal(s.thermal));
        networkDetails.setText("Connection: "+s.network+"\nActive network IP:\n"+s.ips+"\nReceive: "+rate(s.rx)+"   Send: "+rate(s.tx)+"\nTotal since boot: "+bytes(s.rxBytes)+" received / "+bytes(s.txBytes)+" sent");
        String soc=Build.VERSION.SDK_INT>=31?Build.SOC_MANUFACTURER+" "+Build.SOC_MODEL:Build.HARDWARE;
        deviceDetails.setText("Android "+Build.VERSION.RELEASE+"  ·  API "+Build.VERSION.SDK_INT+"\nSecurity patch: "+Build.VERSION.SECURITY_PATCH+"\nSoC: "+soc+"\nCPU cores: "+s.cores+"   ABI: "+String.join(", ",Build.SUPPORTED_ABIS)+"\nCurrent sampled CPU frequency: "+(s.frequency>0?String.format(Locale.US,"%.2f GHz",s.frequency/1000000.0):"Unavailable"));
        appDetails.setText("G-Tech monitor only\nCPU share: "+pct(s.appCpu)+"   PSS memory: "+bytes(s.ownPss)+"\nSystem CPU uses available Android counters or optional read-only Shizuku. Native CPU headroom estimates available capacity for this app; it is not actual whole-device load. Other apps' CPU/RAM and GPU/disk I/O may remain restricted.");
    }
    private boolean hasUsage(){try{AppOpsManager a=(AppOpsManager)getSystemService(APP_OPS_SERVICE);return a.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,android.os.Process.myUid(),getPackageName())==AppOpsManager.MODE_ALLOWED;}catch(Exception e){return false;}}
    private void updateUsage(){
        if(usageRows==null)return;usageRows.removeAllViews();
        if(!hasUsage()){usageText.setText("Optional usage access shows app names and foreground activity. No background or remote collection.");usageButton.setText("Enable usage access");return;}
        usageText.setText("Approximate foreground time · recent 24-hour records");usageButton.setText("Refresh app activity");
        try{long now=System.currentTimeMillis();UsageStatsManager m=(UsageStatsManager)getSystemService(USAGE_STATS_SERVICE);Map<String,UsageStats> result=m.queryAndAggregateUsageStats(now-86400000L,now);ArrayList<UsageStats> list=new ArrayList<>(result.values());list.removeIf(x->x.getTotalTimeInForeground()<=0);list.sort((a,b)->Long.compare(b.getTotalTimeInForeground(),a.getTotalTimeInForeground()));
            for(int i=0;i<Math.min(10,list.size());i++){
                UsageStats a=list.get(i);String pkg=a.getPackageName(),label=pkg;Drawable icon=null;
                try{PackageManager pm=getPackageManager();ApplicationInfo ai=pm.getApplicationInfo(pkg,0);CharSequence name=pm.getApplicationLabel(ai);if(name!=null&&name.length()>0)label=name.toString();icon=pm.getApplicationIcon(ai);}catch(Exception ignored){}
                LinearLayout r=row();ImageView image=new ImageView(this);image.setImageDrawable(icon==null?getPackageManager().getDefaultActivityIcon():icon);
                LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(dp(32),dp(32));ip.rightMargin=dp(10);r.addView(image,ip);
                LinearLayout names=col();TextView name=text(label,14,TEXT,true);name.setMaxLines(2);add(names,name,-2);
                if(!label.equals(pkg)){TextView subtitle=text(pkg,10,DIM,false);subtitle.setMaxLines(1);subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);add(names,subtitle,-2);}
                r.addView(names,new LinearLayout.LayoutParams(0,-2,1));r.addView(text(duration(a.getTotalTimeInForeground()),12,TEAL,true));add(usageRows,r,48);
            }
            if(list.isEmpty())info(usageRows,"No recent records returned.");
        }catch(Exception e){info(usageRows,"App activity unavailable.");}
    }
    private void export(){
        if(history.isEmpty())return;StringBuilder b=new StringBuilder("timestamp,system_cpu_percent,cpu_headroom_percent,ram_percent,storage_percent,battery_percent,battery_temp_c,network_rx_bytes_sec,network_tx_bytes_sec,monitor_cpu_share_percent\n");
        SimpleDateFormat fmt=new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX",Locale.US);
        for(Sample s:history)b.append(fmt.format(new Date(s.time))).append(',').append(csv(s.cpu)).append(',').append(csv(s.cpuHeadroom)).append(',').append(csv(s.ram)).append(',').append(csv(s.storage)).append(',').append(csv(s.battery)).append(',').append(Double.isFinite(s.temp)?String.format(Locale.US,"%.1f",s.temp):"").append(',').append(csv(s.rx)).append(',').append(csv(s.tx)).append(',').append(csv(s.appCpu)).append('\n');
        pendingCsv=b.toString();Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.setType("text/csv");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_TITLE,"GTech-Android-"+new SimpleDateFormat("yyyyMMdd-HHmmss",Locale.US).format(new Date())+".csv");try{startActivityForResult(i,EXPORT);}catch(Exception e){pendingCsv=null;Toast.makeText(this,"File picker unavailable.",Toast.LENGTH_SHORT).show();}
    }
    @Override protected void onActivityResult(int req,int result,Intent data){super.onActivityResult(req,result,data);if(req!=EXPORT)return;String s=pendingCsv;pendingCsv=null;if(result!=RESULT_OK||data==null||data.getData()==null||s==null)return;try(OutputStream out=getContentResolver().openOutputStream(data.getData(),"w")){if(out==null)throw new IOException();out.write(s.getBytes(StandardCharsets.UTF_8));Toast.makeText(this,"CSV saved",Toast.LENGTH_SHORT).show();}catch(Exception e){Toast.makeText(this,"CSV save failed",Toast.LENGTH_LONG).show();}}
    private static double used(long total,long free){return total<=0||free<0?-1:Math.max(0,Math.min(100,100.0*(total-free)/total));}
    private static String pct(double d){return d<0||!Double.isFinite(d)?"—":String.format(Locale.US,"%.1f%%",d);}
    private static String csv(double d){return d<0||!Double.isFinite(d)?"":String.format(Locale.US,"%.2f",d);}
    private static String bytes(double d){if(d<0||!Double.isFinite(d))return "—";String[] u={"B","KiB","MiB","GiB","TiB"};int i=0;while(d>=1024&&i<u.length-1){d/=1024;i++;}return String.format(Locale.US,i==0?"%.0f %s":"%.1f %s",d,u[i]);}
    private static String rate(double d){return d<0||!Double.isFinite(d)?"—":bytes(d)+"/s";}
    private static String temperature(double d){return number(d," °C");}
    private static String number(double d,String unit){return Double.isFinite(d)?String.format(Locale.US,"%.1f%s",d,unit):"—";}
    private static String duration(long ms){long n=ms/1000;return n>=86400?String.format(Locale.US,"%dd %02dh %02dm",n/86400,n/3600%24,n/60%60):String.format(Locale.US,"%dh %02dm",n/3600,n/60%60);}
    private static String charge(int x){switch(x){case BatteryManager.BATTERY_STATUS_CHARGING:return "Charging";case BatteryManager.BATTERY_STATUS_FULL:return "Full";case BatteryManager.BATTERY_STATUS_DISCHARGING:return "Discharging";case BatteryManager.BATTERY_STATUS_NOT_CHARGING:return "Not charging";default:return "Unknown";}}
    private static String batteryHealth(int x){switch(x){case BatteryManager.BATTERY_HEALTH_GOOD:return "Good (OS flag)";case BatteryManager.BATTERY_HEALTH_OVERHEAT:return "Overheat";case BatteryManager.BATTERY_HEALTH_DEAD:return "Dead";case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE:return "Over-voltage";case BatteryManager.BATTERY_HEALTH_COLD:return "Cold";case BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE:return "Failure";default:return "Unknown";}}
    private static String thermal(int x){String[] states={"None","Light","Moderate","Severe","Critical","Emergency","Shutdown"};return x>=0&&x<states.length?states[x]:"Unavailable";}
    private final class Plot extends View{
        int first,second,c1,c2;boolean percent,axes;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        Plot(int a,int b,int ca,int cb,boolean p,boolean ax){super(DeviceDashboardActivity.this);axes=ax;configure(a,b,ca,cb,p);}
        void configure(int a,int b,int ca,int cb,boolean p){first=a;second=b;c1=ca;c2=cb;percent=p;invalidate();}
        @Override protected void onDraw(Canvas canvas){super.onDraw(canvas);float l=axes?dp(48):dp(1),r=getWidth()-dp(2),t=axes?dp(10):dp(2),b=getHeight()-dp(4);if(r<=l||b<=t)return;double max=percent?100:1024;
            if(!percent){for(Sample s:history){max=Math.max(max,s.value(first));if(second>=0)max=Math.max(max,s.value(second));}max=Math.pow(2,Math.ceil(Math.log(max)/Math.log(2)));}
            int lines=axes?4:1;paint.setStyle(Paint.Style.FILL);paint.setStrokeWidth(dp(1));paint.setTextSize(dp(9));
            for(int i=0;i<=lines;i++){float y=t+(b-t)*i/lines;paint.setColor(BORDER);canvas.drawLine(l,y,r,y,paint);if(axes){paint.setColor(DIM);canvas.drawText(percent?(100-i*100/lines)+"%":bytes(max*(lines-i)/lines),0,y+dp(3),paint);}}
            if(second>=0)series(canvas,second,c2,l,r,t,b,max);series(canvas,first,c1,l,r,t,b,max);
        }
        void series(Canvas c,int key,int color,float l,float r,float t,float b,double max){Path p=new Path();boolean started=false;float x=0,y=0;int n=0;for(int i=0;i<history.size();i++){double v=history.get(i).value(key);if(v<0||!Double.isFinite(v)){started=false;continue;}x=r-(history.size()-1-i)*(r-l)/119f;y=b-(b-t)*(float)Math.max(0,Math.min(1,v/max));if(started)p.lineTo(x,y);else p.moveTo(x,y);started=true;n++;}paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(axes?2:1.5f));c.drawPath(p,paint);paint.setStyle(Paint.Style.FILL);if(n>0)c.drawCircle(x,y,dp(2),paint);}
    }
}
