package com.gtech.servermonitor;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public final class MainActivity extends Activity {
    private static final int BG=0xff0d131c, PANEL=0xff161e2a, BORDER=0xff2b3748, TEXT=0xffedf2f8,
        MUTED=0xffa4b3c6, DIM=0xff7d8ea3, TEAL=0xff35dab6, BLUE=0xff5eafff, PURPLE=0xffb197ff, AMBER=0xffffbc5f, RED=0xffff7180;
    private static final int MAX_BYTES=4*1024*1024;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private final AtomicReference<SSLSocket> activeSocket=new AtomicReference<>();
    private static final class Config {
        final String host, fingerprint, token;final int port;
        Config(String host,int port,String fingerprint,String token){this.host=host;this.port=port;this.fingerprint=fingerprint;this.token=token;}
    }
    private Config config;
    private boolean foreground, ramSort, paused, connectionOk, connectionFailed;
    private int chartMode, processLimit=5;
    private String connectionMessage="Connecting securely…", pendingExport;
    private static final int SAVE_CSV=91;
    private volatile int generation;
    private String lastHost="",lastPort="9443",lastStamp="";
    private long lastChanged=0;
    private EditText hostInput,portInput,pairInput;
    private TextView status,serverTitle,serverOs,lastReading,trendLegend,health,uptime,gpu,processCount;
    private LinearLayout volumeRows, processRows, serviceRows;
    private Button sort,expandProcesses,pauseButton,exportButton;
    private Button[] trendButtons;
    private MetricCard cpuCard,ramCard,diskCard,netCard;
    private TrendPlot chart;
    private ScrollView activeScroll;
    private JSONObject newest;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        showConnect();
    }
    @Override protected void onResume(){super.onResume();foreground=true;if(config!=null&&!paused){connectionOk=false;connectionFailed=false;connectionMessage="Reconnecting securely…";refreshStatus();restartPolling();}}
    @Override protected void onPause(){foreground=false;stopPolling();super.onPause();}
    @Override protected void onDestroy(){stopPolling();executor.shutdownNow();super.onDestroy();}
    @Override public void onConfigurationChanged(Configuration configuration){
        super.onConfigurationChanged(configuration);
        if(config!=null){
            int y=activeScroll==null?0:activeScroll.getScrollY();
            showDashboard();if(newest!=null)render(newest);refreshStatus();
            if(activeScroll!=null)activeScroll.post(()->activeScroll.scrollTo(0,y));
        }
    }
    @Override public void onBackPressed(){if(config!=null){disconnect();}else super.onBackPressed();}

    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color,int radius,boolean border) {
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));
        if(border)d.setStroke(dp(1),BORDER);return d;
    }
    private TextView text(String value,float size,int color,boolean bold) {
        TextView t=new TextView(this);t.setText(value);t.setTextColor(color);t.setTextSize(size);
        t.setTypeface(Typeface.create("sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));return t;
    }
    private LinearLayout column() {LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row() {LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private void gap(LinearLayout parent,int n){View v=new View(this);parent.addView(v,new LinearLayout.LayoutParams(1,dp(n)));}
    private void add(LinearLayout parent,View child,int height) {
        parent.addView(child,new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,height<0?height:dp(height)));
    }
    private LinearLayout page() {
        ScrollView scroll=new ScrollView(this);activeScroll=scroll;scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        LinearLayout content=column();content.setPadding(dp(16),dp(12),dp(16),dp(20));content.setBackgroundColor(BG);
        scroll.addView(content,new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT,ScrollView.LayoutParams.WRAP_CONTENT));
        scroll.setOnApplyWindowInsetsListener((view,insets)->{
            if(android.os.Build.VERSION.SDK_INT>=35) {
                scroll.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        setContentView(scroll);return content;
    }
    private Button button(String caption,boolean primary) {
        Button b=new Button(this);b.setAllCaps(false);b.setText(caption);b.setTextColor(TEXT);b.setTextSize(14);
        b.setBackground(shape(primary?0xff17695f:PANEL,9,true));b.setPadding(dp(12),dp(8),dp(12),dp(8));
        return b;
    }
    private EditText field(String value,String hint,int type) {
        EditText e=new EditText(this);e.setSingleLine(true);e.setInputType(type);e.setText(value);e.setHint(hint);
        e.setHintTextColor(DIM);e.setTextColor(TEXT);e.setTextSize(16);e.setPadding(dp(12),dp(10),dp(12),dp(10));
        e.setBackground(shape(PANEL,9,true));return e;
    }
    private void showConnect() {
        LinearLayout page=page();
        add(page,text("G-TECH  ·  v"+GitHubUpdater.versionName(this),12,TEAL,true),-2);gap(page,7);
        add(page,text("Server Monitor",29,TEXT,true),-2);gap(page,8);
        add(page,text("Connect to your Windows server over the local network or private VPN.",14,MUTED,false),-2);gap(page,24);
        add(page,text("Server address",13,MUTED,true),-2);gap(page,6);
        hostInput=field(lastHost,"192.168.1.10",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);add(page,hostInput,50);gap(page,16);
        add(page,text("TCP port",13,MUTED,true),-2);gap(page,6);
        portInput=field(lastPort,"9443",InputType.TYPE_CLASS_NUMBER);add(page,portInput,50);gap(page,16);
        add(page,text("Private pairing code",13,MUTED,true),-2);gap(page,6);
        pairInput=field("","GTM1.…",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);pairInput.setSaveEnabled(false);pairInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);add(page,pairInput,50);
        CheckBox show=new CheckBox(this);show.setText("Show pairing code");show.setTextColor(MUTED);
        show.setOnCheckedChangeListener((b,on)->{pairInput.setInputType(InputType.TYPE_CLASS_TEXT|(on?InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD:InputType.TYPE_TEXT_VARIATION_PASSWORD));});
        add(page,show,45);gap(page,12);
        Button connect=button("Connect securely",true);add(page,connect,52);
        connect.setOnClickListener(v->connect());
        gap(page,10);Button local=button("Android device dashboard",false);add(page,local,48);local.setOnClickListener(v->finish());
        gap(page,14);add(page,text("Copy the GTM1 code from the server setup. It verifies the server certificate and authenticates telemetry access. The code is not saved on your phone.",13,MUTED,false),-2);
    }
    private void connect() {
        try{
            String host=hostInput.getText().toString().trim();
            if(host.startsWith("[")&&host.endsWith("]"))host=host.substring(1,host.length()-1);
            int port=Integer.parseInt(portInput.getText().toString().trim());
            String[] p=pairInput.getText().toString().trim().split("\\.",-1);
            if(host.isEmpty()||host.contains("/")||host.contains(" ")||port<1024||port>65535||p.length!=3||!p[0].equals("GTM1")||!p[1].matches("[0-9a-fA-F]{64}")||!p[2].matches("[0-9a-fA-F]{64}"))
                throw new IllegalArgumentException();
            lastHost=host;lastPort=Integer.toString(port);
            config=new Config(host,port,p[1].toUpperCase(Locale.ROOT),p[2].toUpperCase(Locale.ROOT));
            pairInput.setText("");newest=null;lastStamp="";lastChanged=0;paused=false;connectionOk=false;connectionFailed=false;connectionMessage="Connecting securely…";
            showDashboard();restartPolling();
        }catch(Exception e){Toast.makeText(this,"Enter a valid address, port and complete GTM1 pairing code.",Toast.LENGTH_LONG).show();}
    }
    private void disconnect(){stopPolling();config=null;newest=null;paused=false;connectionOk=false;pendingExport=null;showConnect();}
    private LinearLayout card(LinearLayout parent) {
        LinearLayout box=column();box.setBackground(shape(PANEL,12,true));box.setPadding(dp(13),dp(13),dp(13),dp(13));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin=dp(10);parent.addView(box,params);return box;
    }
    private TextView fit(String value,int size,int minimum,int color,boolean bold) {
        TextView t=text(value,size,color,bold);t.setMaxLines(1);
        t.setAutoSizeTextTypeUniformWithConfiguration(minimum,size,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);return t;
    }
    private final class MetricCard {
        final TextView value,detail;final TrendPlot spark;
        MetricCard(LinearLayout parent,String title,String key,int color,String second,int secondColor,boolean percentage,int position,int columns){
            LinearLayout box=column();box.setBackground(shape(PANEL,13,true));box.setPadding(dp(12),dp(12),dp(12),dp(10));box.setMinimumHeight(dp(152));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1);
            params.leftMargin=position==0?0:dp(5);params.rightMargin=position==columns-1?0:dp(5);parent.addView(box,params);
            add(box,text(title,12,color,true),-2);gap(box,6);
            value=fit("—",key.equals("Cpu")||key.equals("Ram")?30:23,14,TEXT,true);
            add(box,value,39);detail=text("Waiting for readings",11,MUTED,false);detail.setMinLines(2);
            add(box,detail,-2);gap(box,6);
            spark=new TrendPlot(key,color,second,secondColor,percentage,false);add(box,spark,30);
        }
        void set(String number,String description,JSONArray history){value.setText(number);detail.setText(description);spark.setHistory(history);}
    }
    private void labeled(LinearLayout box,String name,String value) {
        LinearLayout r=row();
        TextView l=text(name,12,MUTED,false);r.addView(l,new LinearLayout.LayoutParams(0,-2,1));
        TextView v=text(value,13,TEXT,true);r.addView(v,new LinearLayout.LayoutParams(-2,-2));
        add(box,r,-2);
    }
    private void showDashboard() {
        LinearLayout root=page();
        LinearLayout top=row();
        top.addView(text("G-TECH  /  SERVER MONITOR",12,TEAL,true),new LinearLayout.LayoutParams(0,-2,1));
        status=text("CONNECTING",11,AMBER,true);status.setPadding(dp(10),dp(6),dp(10),dp(6));status.setBackground(shape(0xff332c26,7,false));
        top.addView(status,new LinearLayout.LayoutParams(-2,-2));add(root,top,-2);gap(root,9);
        serverTitle=text(config.host,28,TEXT,true);add(root,serverTitle,-2);
        serverOs=text("Remote Windows server",12,MUTED,false);add(root,serverOs,-2);gap(root,5);
        lastReading=text("Waiting for first reading…",12,MUTED,false);add(root,lastReading,-2);gap(root,12);

        LinearLayout actions=row();
        pauseButton=button(paused?"Resume":"Pause",false);exportButton=button("Export CSV",false);Button disconnect=button("Disconnect",false);
        Button[] buttons={pauseButton,exportButton,disconnect};
        for(int i=0;i<buttons.length;i++){
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(43),1);if(i>0)lp.leftMargin=dp(7);
            buttons[i].setTextSize(12);buttons[i].setPadding(dp(6),0,dp(6),0);actions.addView(buttons[i],lp);
        }
        pauseButton.setOnClickListener(v->togglePause());exportButton.setOnClickListener(v->exportCsv());disconnect.setOnClickListener(v->disconnect());
        add(root,actions,-2);gap(root,16);
        add(root,text("Overview",17,TEXT,true),-2);gap(root,9);
        boolean wide=getResources().getConfiguration().screenWidthDp>=720;
        LinearLayout metricRow=row();metricRow.setGravity(Gravity.TOP);
        cpuCard=new MetricCard(metricRow,"CPU LOAD","Cpu",TEAL,null,TEAL,true,0,wide?4:2);
        ramCard=new MetricCard(metricRow,"MEMORY","Ram",BLUE,null,BLUE,true,1,wide?4:2);
        if(!wide){add(root,metricRow,-2);gap(root,10);metricRow=row();metricRow.setGravity(Gravity.TOP);}
        diskCard=new MetricCard(metricRow,"DISK READ","Read",PURPLE,"Write",AMBER,false,wide?2:0,wide?4:2);
        netCard=new MetricCard(metricRow,"NETWORK RX","Rx",TEAL,"Tx",BLUE,false,wide?3:1,wide?4:2);
        add(root,metricRow,-2);gap(root,12);

        LinearLayout history=card(root);
        LinearLayout title=row();title.addView(text("Resource history",17,TEXT,true),new LinearLayout.LayoutParams(0,-2,1));
        title.addView(text("120 SAMPLES",10,DIM,true),new LinearLayout.LayoutParams(-2,-2));add(history,title,-2);gap(history,11);
        LinearLayout tabs=row();trendButtons=new Button[]{button("CPU / RAM",false),button("Disk I/O",false),button("Network",false)};
        for(int i=0;i<trendButtons.length;i++){
            final int mode=i;Button b=trendButtons[i];b.setTextSize(12);b.setPadding(dp(3),0,dp(3),0);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(37),1);if(i>0)lp.leftMargin=dp(6);tabs.addView(b,lp);
            b.setOnClickListener(v->{chartMode=mode;applyChartMode();});
        }
        add(history,tabs,-2);gap(history,10);trendLegend=text("",11,MUTED,false);add(history,trendLegend,-2);gap(history,5);
        chart=new TrendPlot("Cpu",TEAL,"Ram",BLUE,true,true);add(history,chart,wide?210:174);
        LinearLayout time=row();time.addView(text("Older",10,DIM,false),new LinearLayout.LayoutParams(0,-2,1));time.addView(text("Latest",10,DIM,false),new LinearLayout.LayoutParams(-2,-2));add(history,time,-2);
        applyChartMode();

        LinearLayout sys=card(root);add(sys,text("Server health",17,TEXT,true),-2);gap(sys,9);
        health=text("Waiting for telemetry",13,AMBER,true);add(sys,health,-2);gap(sys,9);
        uptime=text("Uptime: —",15,TEXT,true);add(sys,uptime,-2);gap(sys,5);
        processCount=text("Processes: —",12,MUTED,false);add(sys,processCount,-2);gap(sys,6);
        gpu=text("GPU: —",12,MUTED,false);add(sys,gpu,-2);gap(sys,12);
        add(sys,text("WINDOWS SERVICES",11,DIM,true),-2);gap(sys,6);serviceRows=column();add(sys,serviceRows,-2);add(serviceRows,text("Waiting for service readings",13,MUTED,false),-2);

        LinearLayout disks=card(root);add(disks,text("Storage volumes",17,TEXT,true),-2);gap(disks,10);volumeRows=column();add(disks,volumeRows,-2);add(volumeRows,text("Waiting for storage readings",13,MUTED,false),-2);
        LinearLayout procs=card(root);LinearLayout procHeader=row();
        procHeader.addView(text("Top processes",17,TEXT,true),new LinearLayout.LayoutParams(0,-2,1));
        sort=button(ramSort?"Sort: RAM":"Sort: CPU",false);sort.setTextSize(12);sort.setPadding(dp(5),0,dp(5),0);procHeader.addView(sort,new LinearLayout.LayoutParams(dp(100),dp(38)));
        sort.setOnClickListener(v->{ramSort=!ramSort;sort.setText(ramSort?"Sort: RAM":"Sort: CPU");updateProcessList(newest);});
        add(procs,procHeader,-2);gap(procs,8);processRows=column();add(procs,processRows,-2);
        expandProcesses=button(processLimit==5?"Show more processes":"Show top 5",false);add(procs,expandProcesses,42);expandProcesses.setVisibility(View.GONE);updateProcessList(newest);
        expandProcesses.setOnClickListener(v->{processLimit=processLimit==5?20:5;expandProcesses.setText(processLimit==5?"Show more processes":"Show top 5");updateProcessList(newest);});
        add(root,text("Read-only  ·  Verified TLS  ·  v"+GitHubUpdater.versionName(this),11,DIM,false),-2);
        refreshStatus();
    }
    private void applyChartMode(){
        if(chart==null)return;
        for(int i=0;i<trendButtons.length;i++){trendButtons[i].setBackground(shape(i==chartMode?0xff17695f:PANEL,7,true));trendButtons[i].setTextColor(i==chartMode?TEAL:MUTED);}
        if(chartMode==1){chart.configure("Read",PURPLE,"Write",AMBER,false);trendLegend.setText("Purple: read  •  Gold: write  •  bytes/sec");}
        else if(chartMode==2){chart.configure("Rx",TEAL,"Tx",BLUE,false);trendLegend.setText("Green: receive  •  Blue: send  •  bytes/sec");}
        else {chart.configure("Cpu",TEAL,"Ram",BLUE,true);trendLegend.setText("Green: CPU  •  Blue: physical RAM");}
        if(newest!=null)chart.setHistory(newest.optJSONArray("History"));
    }
    private void togglePause(){
        paused=!paused;
        if(paused){stopPolling();}else{connectionOk=false;connectionFailed=false;connectionMessage="Reconnecting securely…";restartPolling();}
        refreshStatus();
    }
    private void refreshStatus(){
        if(status==null||config==null)return;
        long now=android.os.SystemClock.elapsedRealtime();
        boolean fresh=connectionOk&&!lastStamp.isEmpty()&&!lastStamp.startsWith("0001-")&&now-lastChanged<8000;
        int color=paused?AMBER:fresh?TEAL:connectionFailed?RED:AMBER;
        status.setText(paused?"PAUSED":fresh?"LIVE":connectionOk?"STALE":connectionFailed?"OFFLINE":"CONNECTING");
        status.setTextColor(color);status.setBackground(shape(fresh&&!paused?0xff193f3b:0xff372e27,7,false));
        pauseButton.setText(paused?"Resume":"Pause");exportButton.setEnabled(newest!=null);
        String endpoint=config.host+":"+config.port;
        String stamp=lastStamp;
        if(stamp.length()>=19)stamp=stamp.substring(11,19);
        if(paused)lastReading.setText("Paused snapshot  •  "+endpoint+(stamp.isEmpty()?"":"  •  "+stamp));
        else if(fresh)lastReading.setText(endpoint+"  •  Last sample "+stamp);
        else if(connectionOk)lastReading.setText("Connected; awaiting fresh readings  •  "+endpoint);
        else lastReading.setText(connectionMessage+(newest!=null?"  •  Last snapshot":""));
        if(newest!=null){updateHealth(newest,fresh||paused);}else{health.setText("Waiting for telemetry");health.setTextColor(AMBER);}
    }

    private void stopPolling() {
        generation++;ui.removeCallbacksAndMessages(null);
        SSLSocket socket=activeSocket.getAndSet(null);
        if(socket!=null)try{socket.close();}catch(Exception ignored){}
    }
    private void restartPolling(){stopPolling();if(foreground&&config!=null&&!paused)poll(config,generation);}
    private void poll(Config cfg,int epoch) {
        if(!foreground||paused||config!=cfg||epoch!=generation)return;
        executor.execute(()->{
            try {
                JSONObject snapshot=fetch(cfg,epoch);
                ui.post(()->{
                    if(config!=cfg||epoch!=generation||!foreground||paused)return;
                    connectionOk=true;connectionFailed=false;newest=snapshot;render(snapshot);
                    ui.postDelayed(()->poll(cfg,epoch),1800);
                });
            }catch(Exception ex){
                String why=ex instanceof SSLHandshakeException?"Certificate mismatch or TLS failure":ex instanceof SecurityException?"Pairing code rejected":
                    ex instanceof java.net.SocketTimeoutException?"Connection timed out":"Server unavailable";
                ui.post(()->{
                    if(config!=cfg||epoch!=generation||!foreground||paused)return;
                    connectionOk=false;connectionFailed=true;connectionMessage=why+" · retrying";refreshStatus();
                    ui.postDelayed(()->poll(cfg,epoch),3500);
                });
            }
        });
    }
    private static byte[] unhex(String input) throws IOException {
        if(input.length()!=64)throw new IOException("Invalid pin");
        byte[] bytes=new byte[32];for(int i=0;i<bytes.length;i++)bytes[i]=(byte)Integer.parseInt(input.substring(2*i,2*i+2),16);return bytes;
    }
    private JSONObject fetch(Config cfg,int epoch) throws Exception {
        if(epoch!=generation)throw new IOException("Cancelled");
        final byte[] pin=unhex(cfg.fingerprint);
        X509TrustManager trust=new X509TrustManager(){
            public void checkClientTrusted(X509Certificate[] certificates,String type) throws CertificateException {throw new CertificateException("Client certificates not supported");}
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            public void checkServerTrusted(X509Certificate[] chain,String type) throws CertificateException {
                if(chain==null||chain.length==0)throw new CertificateException("Missing certificate");
                chain[0].checkValidity();
                try {
                    byte[] actual=MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                    if(!MessageDigest.isEqual(actual,pin))throw new CertificateException("Certificate pin mismatch");
                }catch(CertificateException e){throw e;}catch(Exception e){throw new CertificateException("Certificate validation failed",e);}
            }
        };
        SSLContext context=SSLContext.getInstance("TLSv1.2");context.init(null,new TrustManager[]{trust},null);
        try(SSLSocket socket=(SSLSocket)context.getSocketFactory().createSocket()){
            activeSocket.set(socket);
            try {
                if(epoch!=generation)throw new IOException("Cancelled");
                socket.setEnabledProtocols(new String[]{"TLSv1.2"});
                socket.connect(new InetSocketAddress(cfg.host,cfg.port),8000);socket.setSoTimeout(8000);socket.startHandshake();
                // Credentials are sent only after the pinned server certificate is verified.
                DataOutputStream out=new DataOutputStream(socket.getOutputStream());
                out.write(("GTM01"+cfg.token).getBytes(StandardCharsets.US_ASCII));out.flush();
                DataInputStream in=new DataInputStream(socket.getInputStream());int length=in.readInt();
                if(length==0)throw new SecurityException("Pairing code rejected");
                if(length<0||length>MAX_BYTES)throw new IOException("Invalid response size");
                byte[] payload=new byte[length];in.readFully(payload);
                JSONObject json=new JSONObject(new String(payload,StandardCharsets.UTF_8));
                JSONArray hist=json.getJSONArray("History");
                if(hist.length()>120||json.getJSONArray("Volumes").length()>32||json.getJSONArray("Processes").length()>10000||json.getJSONArray("Services").length()>32)
                    throw new IOException("Invalid response");
                json.getJSONObject("Now");return json;
            }finally{activeSocket.compareAndSet(socket,null);}
        }
    }

    private static String pct(double value){return value<0||!Double.isFinite(value)?"—":String.format(Locale.US,"%.1f%%",value);}
    private static String size(double value){
        if(value<0||!Double.isFinite(value))return "—";
        String[] units={"B","KiB","MiB","GiB","TiB","PiB"};int n=0;while(value>=1024&&n<units.length-1){value/=1024;n++;}
        return String.format(Locale.US,n==0?"%.0f %s":"%.1f %s",value,units[n]);
    }
    private static String rate(double v){return v<0||!Double.isFinite(v)?"—":size(v)+"/s";}
    private static String duration(long ms){long s=ms/1000;return String.format(Locale.US,"%dd %02dh %02dm",s/86400,s/3600%24,s/60%60);}
    private void render(JSONObject data) {
        JSONObject now=data.optJSONObject("Now");if(now==null)return;
        String stamp=now.optString("Time","");
        long tick=android.os.SystemClock.elapsedRealtime();
        if(!stamp.equals(lastStamp)){lastStamp=stamp;lastChanged=tick;}
        serverTitle.setText(data.optString("Host",config.host));serverOs.setText(data.optString("OS","Windows")+" · "+data.optString("CPUName","CPU"));
        JSONArray hist=data.optJSONArray("History");
        cpuCard.set(pct(now.optDouble("Cpu",-1)),data.optInt("Logical",0)+" logical processors",hist);
        ramCard.set(pct(now.optDouble("Ram",-1)),size(data.optDouble("UsedMemory",-1))+" / "+size(data.optDouble("TotalMemory",-1)),hist);
        diskCard.set(rate(now.optDouble("Read",-1)),"WRITE  "+rate(now.optDouble("Write",-1)),hist);
        netCard.set(rate(now.optDouble("Rx",-1)),"SEND  "+rate(now.optDouble("Tx",-1)),hist);
        uptime.setText("Uptime  "+duration(data.optLong("Uptime",0)));
        int pc=data.optInt("ProcessCount",-1),nc=data.optInt("Adapters",-1);
        processCount.setText("Processes: "+(pc<0?"—":pc)+"  |  Active adapters: "+(nc<0?"—":nc));
        gpu.setText("GPU  "+data.optString("GPU","Unavailable"));
        chart.setHistory(hist);updateVolumes(data);updateProcessList(data);updateServices(data);refreshStatus();
    }
    private void updateHealth(JSONObject data,boolean fresh){
        if(!fresh){
            health.setText("Connection stale — showing last snapshot");health.setTextColor(AMBER);return;
        }
        JSONObject now=data.optJSONObject("Now");
        double cpu=now==null?-1:now.optDouble("Cpu",-1),ram=now==null?-1:now.optDouble("Ram",-1);
        String warning=cpu>=90?"CPU usage is at least 90%":ram>=90?"Memory usage is at least 90%":"";
        JSONArray disks=data.optJSONArray("Volumes");
        if(warning.isEmpty()&&disks!=null){
            for(int i=0;i<disks.length();i++){
                JSONObject v=disks.optJSONObject(i);if(v==null)continue;double total=v.optDouble("Total",0),free=v.optDouble("Free",0);
                if(total>0&&100*(total-free)/total>=90){warning=v.optString("Name","A volume")+" is at least 90% full";break;}
            }
        }
        if(!warning.isEmpty()){health.setText("ATTENTION  ·  "+warning);health.setTextColor(AMBER);}
        else if(cpu<0||ram<0||!Double.isFinite(cpu)||!Double.isFinite(ram)||!data.optBoolean("VolumesOK",false)){health.setText("CHECK DATA  ·  Some counters are unavailable");health.setTextColor(AMBER);}
        else {health.setText("NORMAL  ·  CPU, RAM and visible volumes below 90%");health.setTextColor(TEAL);}
    }
    private void updateServices(JSONObject data){
        serviceRows.removeAllViews();JSONArray arr=data.optJSONArray("Services");
        if(arr==null||arr.length()==0){add(serviceRows,text("Service status unavailable",13,MUTED,false),-2);return;}
        for(int i=0;i<arr.length();i++){
            JSONObject item=arr.optJSONObject(i);if(item==null)continue;
            String state=item.optString("State","Unavailable");int color=state.equalsIgnoreCase("Running")?TEAL:state.equalsIgnoreCase("Unavailable")?DIM:AMBER;
            LinearLayout r=row();r.addView(text(item.optString("Name","Service"),13,TEXT,false),new LinearLayout.LayoutParams(0,-2,1));
            TextView v=text(state,12,color,true);v.setPadding(dp(8),dp(4),dp(8),dp(4));v.setBackground(shape(color==TEAL?0xff1b3d3b:0xff30303a,6,false));r.addView(v,new LinearLayout.LayoutParams(-2,-2));add(serviceRows,r,34);
        }
    }
    private static String csvText(String s){return "\""+(s==null?"":s).replace("\"","\"\"")+"\"";}
    private static String csvNumber(JSONObject sample,String key){double v=sample.optDouble(key,-1);return v<0||!Double.isFinite(v)?"":String.format(Locale.US,"%.2f",v);}
    private void exportCsv(){
        if(newest==null||newest.optJSONArray("History")==null||newest.optJSONArray("History").length()==0){Toast.makeText(this,"Wait for server readings before exporting.",Toast.LENGTH_SHORT).show();return;}
        String host=newest.optString("Host","server");
        StringBuilder csv=new StringBuilder("timestamp,hostname,cpu_percent,ram_percent,disk_read_bytes_per_sec,disk_write_bytes_per_sec,network_receive_bytes_per_sec,network_send_bytes_per_sec\n");
        JSONArray hist=newest.optJSONArray("History");
        for(int i=0;i<hist.length();i++){
            JSONObject v=hist.optJSONObject(i);if(v==null)continue;
            csv.append(csvText(v.optString("Time",""))).append(',').append(csvText(host));
            for(String key:new String[]{"Cpu","Ram","Read","Write","Rx","Tx"})csv.append(',').append(csvNumber(v,key));
            csv.append('\n');
        }
        pendingExport=csv.toString();
        String filename="GTech-"+host.replaceAll("[^A-Za-z0-9_.-]","_")+"-"+LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))+".csv";
        Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);intent.addCategory(Intent.CATEGORY_OPENABLE);intent.setType("text/csv");intent.putExtra(Intent.EXTRA_TITLE,filename);
        try{startActivityForResult(intent,SAVE_CSV);}catch(Exception e){pendingExport=null;Toast.makeText(this,"No file picker is available.",Toast.LENGTH_LONG).show();}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=SAVE_CSV)return;
        String csv=pendingExport;pendingExport=null;
        if(result!=RESULT_OK||data==null||data.getData()==null||csv==null)return;
        try(OutputStream out=getContentResolver().openOutputStream(data.getData(),"w")){
            if(out==null)throw new IOException("Could not open file");
            out.write(new byte[]{(byte)0xef,(byte)0xbb,(byte)0xbf});out.write(csv.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this,"CSV exported",Toast.LENGTH_SHORT).show();
        }catch(Exception e){Toast.makeText(this,"Could not save CSV",Toast.LENGTH_LONG).show();}
    }
    private void updateVolumes(JSONObject data) {
        volumeRows.removeAllViews();JSONArray list=data.optJSONArray("Volumes");
        if(list==null||list.length()==0){add(volumeRows,text("No accessible fixed volumes",13,MUTED,false),-2);return;}
        for(int i=0;i<list.length();i++){
            JSONObject v=list.optJSONObject(i);if(v==null)continue;
            double total=v.optDouble("Total",0),free=v.optDouble("Free",0);double used=total>0?Math.max(0,Math.min(100,100*(total-free)/total)):0;
            add(volumeRows,text(v.optString("Name")+"  "+v.optString("Label"),14,TEXT,true),-2);
            add(volumeRows,text(size(free)+" free / "+size(total)+"  •  "+pct(used)+" used",12,MUTED,false),-2);gap(volumeRows,6);
            View meter=new View(this);meter.setBackground(shape(0xff273240,3,false));add(volumeRows,meter,6);
            final double fraction=used/100;final int color=used>=90?AMBER:TEAL;
            meter.setForeground(new android.graphics.drawable.Drawable(){
                private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override public void draw(Canvas canvas){p.setColor(color);android.graphics.Rect r=getBounds();canvas.drawRoundRect(r.left,r.top,r.left+(float)(r.width()*fraction),r.bottom,dp(3),dp(3),p);}
                @Override public void setAlpha(int alpha){} @Override public void setColorFilter(android.graphics.ColorFilter filter){}
                @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
            });gap(volumeRows,12);
        }
    }
    private void updateProcessList(JSONObject data) {
        processRows.removeAllViews();if(data==null){add(processRows,text("Waiting for process readings",13,MUTED,false),-2);return;}
        JSONArray list=data.optJSONArray("Processes");ArrayList<JSONObject> rows=new ArrayList<>();
        if(list!=null)for(int i=0;i<list.length();i++){JSONObject p=list.optJSONObject(i);if(p!=null)rows.add(p);}
        rows.sort((a,b)->Double.compare(b.optDouble(ramSort?"Ram":"Cpu",-1),a.optDouble(ramSort?"Ram":"Cpu",-1)));
        if(rows.isEmpty()){expandProcesses.setVisibility(View.GONE);add(processRows,text("No accessible process data",13,MUTED,false),-2);return;}
        LinearLayout header=row();header.addView(text("PROCESS",10,DIM,true),new LinearLayout.LayoutParams(0,-2,1));
        TextView ch=text("CPU",10,DIM,true);ch.setGravity(Gravity.END);header.addView(ch,new LinearLayout.LayoutParams(dp(61),-2));
        TextView mh=text("RAM",10,DIM,true);mh.setGravity(Gravity.END);header.addView(mh,new LinearLayout.LayoutParams(dp(83),-2));add(processRows,header,26);
        for(int i=0;i<Math.min(processLimit,rows.size());i++){
            JSONObject p=rows.get(i);LinearLayout r=row();
            TextView name=text(p.optString("Name")+"  #"+p.optInt("Pid"),13,TEXT,false);name.setMaxLines(1);name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            r.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            double load=p.optDouble("Cpu",-1);TextView cv=text(pct(load),12,load>=20?AMBER:TEAL,false);cv.setGravity(Gravity.END);r.addView(cv,new LinearLayout.LayoutParams(dp(61),-2));
            TextView mv=text(size(p.optDouble("Ram",-1)),12,TEXT,false);mv.setGravity(Gravity.END);r.addView(mv,new LinearLayout.LayoutParams(dp(83),-2));
            add(processRows,r,34);
            if(i+1<Math.min(processLimit,rows.size())){View line=new View(this);line.setBackgroundColor(BORDER);add(processRows,line,1);}
        }
        expandProcesses.setVisibility(rows.size()>5?View.VISIBLE:View.GONE);
    }
    private final class TrendPlot extends View {
        private JSONArray history;
        private String first,second;
        private int firstColor,secondColor;
        private boolean percentage,axes;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        TrendPlot(String a,int ac,String b,int bc,boolean percent,boolean axes){super(MainActivity.this);this.axes=axes;configure(a,ac,b,bc,percent);}
        void configure(String a,int ac,String b,int bc,boolean percent){
            first=a;firstColor=ac;second=b;secondColor=bc;percentage=percent;invalidate();
        }
        void setHistory(JSONArray data){history=data;invalidate();}
        private double maximum(){
            if(percentage)return 100;
            double max=1024;
            if(history!=null)for(int i=0;i<history.length();i++){
                JSONObject s=history.optJSONObject(i);if(s==null)continue;
                double a=s.optDouble(first,-1),b=second==null?-1:s.optDouble(second,-1);
                if(Double.isFinite(a))max=Math.max(max,a);if(Double.isFinite(b))max=Math.max(max,b);
            }
            double rounded=Math.pow(2,Math.ceil(Math.log(max)/Math.log(2)));
            return Double.isFinite(rounded)&&rounded>0?rounded:max;
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);float left=axes?dp(55):dp(2),right=getWidth()-dp(3),top=axes?dp(10):dp(2),bottom=getHeight()-dp(3);
            if(right<=left||bottom<=top)return;
            double max=maximum();
            paint.setStrokeWidth(dp(1));paint.setTextSize(dp(9));paint.setStyle(Paint.Style.FILL);
            int lines=axes?4:1;
            for(int i=0;i<=lines;i++){
                float y=top+(bottom-top)*i/lines;
                paint.setColor(BORDER);c.drawLine(left,y,right,y,paint);
                if(axes){
                    paint.setColor(DIM);String label=percentage?(100-i*100/lines)+"%":size(max*(lines-i)/lines);
                    c.drawText(label,0,y+dp(3),paint);
                }
            }
            if(history==null||history.length()==0)return;
            if(second!=null)drawSeries(c,second,secondColor,left,right,top,bottom,max);
            drawSeries(c,first,firstColor,left,right,top,bottom,max);
        }
        private void drawSeries(Canvas c,String key,int color,float left,float right,float top,float bottom,double maximum){
            Path path=new Path();boolean started=false;int n=history.length();float lastX=0,lastY=0;int count=0;
            for(int i=0;i<n;i++){
                JSONObject s=history.optJSONObject(i);double v=s==null?-1:s.optDouble(key,-1);
                if(v<0||!Double.isFinite(v)){started=false;continue;}
                float x=right-(n-1-i)*(right-left)/119f,y=bottom-(bottom-top)*(float)Math.max(0,Math.min(1,v/maximum));
                if(!started){path.moveTo(x,y);started=true;}else path.lineTo(x,y);
                lastX=x;lastY=y;count++;
            }
            paint.setStyle(Paint.Style.STROKE);paint.setColor(color);paint.setStrokeWidth(dp(axes?2:1.5f));paint.setStrokeJoin(Paint.Join.ROUND);c.drawPath(path,paint);
            paint.setStyle(Paint.Style.FILL);if(count>0)c.drawCircle(lastX,lastY,dp(axes?2:1.5f),paint);
        }
    }
}
