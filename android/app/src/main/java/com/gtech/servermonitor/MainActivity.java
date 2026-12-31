package com.gtech.servermonitor;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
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
        MUTED=0xff9babb9, DIM=0xff6a7d93, TEAL=0xff35dab6, BLUE=0xff5eafff, PURPLE=0xffb197ff, AMBER=0xffffbc5f;
    private static final int MAX_BYTES=4*1024*1024;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private final AtomicReference<SSLSocket> activeSocket=new AtomicReference<>();
    private static final class Config {
        final String host, fingerprint, token;final int port;
        Config(String host,int port,String fingerprint,String token){this.host=host;this.port=port;this.fingerprint=fingerprint;this.token=token;}
    }
    private Config config;
    private boolean foreground, ramSort;
    private volatile int generation;
    private String lastHost="",lastPort="9443",lastStamp="";
    private long lastChanged=0;
    private EditText hostInput,portInput,pairInput;
    private TextView status,serverTitle,serverOs,cpuValue,cpuSub,ramValue,ramSub,diskValue,diskSub,netValue,netSub,uptime,services,processCount;
    private LinearLayout volumeRows, processRows;
    private Button sort;
    private HistoryChart chart;
    private JSONObject newest;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        showConnect();
    }
    @Override protected void onResume(){super.onResume();foreground=true;if(config!=null)restartPolling();}
    @Override protected void onPause(){foreground=false;stopPolling();super.onPause();}
    @Override protected void onDestroy(){stopPolling();executor.shutdownNow();super.onDestroy();}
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
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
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
        add(page,text("G-TECH",12,TEAL,true),-2);gap(page,7);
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
            pairInput.setText("");newest=null;lastStamp="";lastChanged=0;
            showDashboard();restartPolling();
        }catch(Exception e){Toast.makeText(this,"Enter a valid address, port and complete GTM1 pairing code.",Toast.LENGTH_LONG).show();}
    }
    private void disconnect(){stopPolling();config=null;newest=null;showConnect();}
    private LinearLayout card(LinearLayout parent) {
        LinearLayout box=column();box.setBackground(shape(PANEL,12,true));box.setPadding(dp(13),dp(13),dp(13),dp(13));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin=dp(10);parent.addView(box,params);return box;
    }
    private LinearLayout half(LinearLayout parent,boolean first) {
        LinearLayout box=column();box.setBackground(shape(PANEL,12,true));box.setPadding(dp(12),dp(12),dp(12),dp(12));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(122),1);params.leftMargin=first?0:dp(5);params.rightMargin=first?dp(5):0;
        parent.addView(box,params);return box;
    }
    private TextView[] metric(LinearLayout parent,String title,int color) {
        add(parent,text(title,12,color,true),-2);gap(parent,6);
        TextView val=text("—",24,TEXT,true),sub=text("Waiting for readings",11,MUTED,false);
        add(parent,val,-2);gap(parent,5);add(parent,sub,-2);return new TextView[]{val,sub};
    }
    private void showDashboard() {
        LinearLayout root=page();
        LinearLayout bar=row();
        TextView label=text("G-TECH / REMOTE",12,TEAL,true);bar.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        Button disconnect=button("Disconnect",false);bar.addView(disconnect,new LinearLayout.LayoutParams(dp(115),dp(40)));disconnect.setOnClickListener(v->disconnect());
        add(root,bar,-2);gap(root,7);
        serverTitle=text(config.host,25,TEXT,true);add(root,serverTitle,-2);
        serverOs=text("Remote Windows server",12,MUTED,false);add(root,serverOs,-2);gap(root,6);
        status=text("Connecting securely…",13,AMBER,true);add(root,status,-2);gap(root,16);
        LinearLayout row1=row();TextView[] c=metric(half(row1,true),"CPU UTILIZATION",TEAL);cpuValue=c[0];cpuSub=c[1];
        TextView[] m=metric(half(row1,false),"PHYSICAL RAM",BLUE);ramValue=m[0];ramSub=m[1];
        add(root,row1,-2);gap(root,10);
        LinearLayout row2=row();TextView[] d=metric(half(row2,true),"DISK ACTIVITY",PURPLE);diskValue=d[0];diskValue.setTextSize(19);diskSub=d[1];
        TextView[] n=metric(half(row2,false),"NETWORK",TEAL);netValue=n[0];netValue.setTextSize(19);netSub=n[1];
        add(root,row2,-2);gap(root,10);
        LinearLayout history=card(root);add(history,text("CPU & RAM history",17,TEXT,true),-2);
        add(history,text("CPU — green     RAM — blue  |  Last 120 readings",11,MUTED,false),-2);gap(history,8);
        chart=new HistoryChart();add(history,chart,175);
        LinearLayout sys=card(root);add(sys,text("Server status",17,TEXT,true),-2);gap(sys,8);
        uptime=text("Uptime: —",15,TEXT,false);add(sys,uptime,-2);
        processCount=text("Processes: —",13,MUTED,false);add(sys,processCount,-2);gap(sys,7);
        services=text("Services: —",13,MUTED,false);add(sys,services,-2);
        LinearLayout disks=card(root);add(disks,text("Storage volumes",17,TEXT,true),-2);gap(disks,8);volumeRows=column();add(disks,volumeRows,-2);
        LinearLayout procs=card(root);LinearLayout title=row();title.addView(text("Top processes",17,TEXT,true),new LinearLayout.LayoutParams(0,-2,1));
        sort=button("Sort: CPU",false);title.addView(sort,new LinearLayout.LayoutParams(dp(100),dp(38)));sort.setOnClickListener(v->{ramSort=!ramSort;sort.setText(ramSort?"Sort: RAM":"Sort: CPU");updateProcessList(newest);});
        add(procs,title,-2);gap(procs,8);processRows=column();add(procs,processRows,-2);
        add(root,text("Read-only monitoring • encrypted TLS connection",11,DIM,false),-2);
    }

    private void stopPolling() {
        generation++;ui.removeCallbacksAndMessages(null);
        SSLSocket socket=activeSocket.getAndSet(null);
        if(socket!=null)try{socket.close();}catch(Exception ignored){}
    }
    private void restartPolling(){stopPolling();if(foreground&&config!=null)poll(config,generation);}
    private void poll(Config cfg,int epoch) {
        if(!foreground||config!=cfg||epoch!=generation)return;
        executor.execute(()->{
            try {
                JSONObject snapshot=fetch(cfg,epoch);
                ui.post(()->{
                    if(config!=cfg||epoch!=generation||!foreground)return;
                    newest=snapshot;render(snapshot);
                    ui.postDelayed(()->poll(cfg,epoch),1800);
                });
            }catch(Exception ex){
                String why=ex instanceof SSLHandshakeException?"Certificate mismatch or TLS failure":ex instanceof SecurityException?"Pairing code rejected":
                    ex instanceof java.net.SocketTimeoutException?"Connection timed out":"Server unavailable";
                ui.post(()->{
                    if(config!=cfg||epoch!=generation||!foreground)return;
                    status.setText(why+" · retrying");status.setTextColor(AMBER);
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
    private static String rate(double v){return v<0?"—":size(v)+"/s";}
    private static String duration(long ms){long s=ms/1000;return String.format(Locale.US,"%dd %02dh %02dm",s/86400,s/3600%24,s/60%60);}
    private void render(JSONObject data) {
        JSONObject now=data.optJSONObject("Now");if(now==null)return;
        String stamp=now.optString("Time","");
        long tick=android.os.SystemClock.elapsedRealtime();
        if(!stamp.equals(lastStamp)){lastStamp=stamp;lastChanged=tick;}
        boolean fresh=!stamp.isEmpty()&&!stamp.startsWith("0001-")&&tick-lastChanged<8000;
        status.setText(fresh?"LIVE • "+config.host+":"+config.port:"Connected • waiting for fresh server readings");status.setTextColor(fresh?TEAL:AMBER);
        serverTitle.setText(data.optString("Host",config.host));serverOs.setText(data.optString("OS","Windows")+" · "+data.optString("CPUName","CPU"));
        cpuValue.setText(pct(now.optDouble("Cpu",-1)));cpuSub.setText(data.optInt("Logical",0)+" logical processors");
        ramValue.setText(pct(now.optDouble("Ram",-1)));ramSub.setText(size(data.optDouble("UsedMemory",-1))+" / "+size(data.optDouble("TotalMemory",-1)));
        diskValue.setText(rate(now.optDouble("Read",-1)));diskSub.setText("READ  •  WRITE "+rate(now.optDouble("Write",-1)));
        netValue.setText(rate(now.optDouble("Rx",-1)));netSub.setText("RECEIVE  •  SEND "+rate(now.optDouble("Tx",-1)));
        uptime.setText("Uptime: "+duration(data.optLong("Uptime",0)));
        processCount.setText("Processes: "+data.optInt("ProcessCount",-1)+"  |  Network adapters: "+data.optInt("Adapters",-1)+"\nGPU: "+data.optString("GPU","Unavailable"));
        JSONArray sv=data.optJSONArray("Services");StringBuilder b=new StringBuilder();
        if(sv!=null)for(int i=0;i<sv.length();i++){JSONObject s=sv.optJSONObject(i);if(s!=null){if(b.length()>0)b.append('\n');b.append(s.optString("Name")).append(" — ").append(s.optString("State"));}}
        services.setText(b.length()==0?"Service status unavailable":b.toString());
        chart.setHistory(data.optJSONArray("History"));updateVolumes(data);updateProcessList(data);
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
        if(rows.isEmpty()){add(processRows,text("No accessible process data",13,MUTED,false),-2);return;}
        for(int i=0;i<Math.min(5,rows.size());i++){
            JSONObject p=rows.get(i);LinearLayout r=row();
            TextView name=text(p.optString("Name")+"  #"+p.optInt("Pid"),13,TEXT,false);name.setMaxLines(1);name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            r.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            TextView values=text(pct(p.optDouble("Cpu",-1))+"  ·  "+size(p.optDouble("Ram",-1)),12,MUTED,false);r.addView(values,new LinearLayout.LayoutParams(-2,-2));
            add(processRows,r,34);
        }
    }
    private final class HistoryChart extends View {
        private JSONArray history;
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        HistoryChart(){super(MainActivity.this);}
        void setHistory(JSONArray data){history=data;invalidate();}
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);float left=dp(32),right=getWidth()-dp(8),top=dp(7),bottom=getHeight()-dp(11);
            if(right<=left||bottom<=top)return;
            paint.setStrokeWidth(dp(1));paint.setTextSize(dp(10));paint.setStyle(Paint.Style.FILL);
            for(int i=0;i<=4;i++){
                float y=top+(bottom-top)*i/4f;paint.setColor(BORDER);c.drawLine(left,y,right,y,paint);
                paint.setColor(DIM);c.drawText((100-i*25)+"%",0,y+dp(3),paint);
            }
            if(history==null||history.length()==0)return;
            drawSeries(c,"Ram",BLUE,left,right,top,bottom);drawSeries(c,"Cpu",TEAL,left,right,top,bottom);
        }
        private void drawSeries(Canvas c,String key,int color,float left,float right,float top,float bottom){
            Path path=new Path();boolean started=false;int n=history.length();
            for(int i=0;i<n;i++){JSONObject s=history.optJSONObject(i);double v=s==null?-1:s.optDouble(key,-1);
                if(v<0||!Double.isFinite(v)){started=false;continue;}
                float x=right-(n-1-i)*(right-left)/119f,y=bottom-(bottom-top)*(float)(Math.min(100,v)/100);
                if(!started){path.moveTo(x,y);started=true;}else path.lineTo(x,y);
            }
            paint.setStyle(Paint.Style.STROKE);paint.setColor(color);paint.setStrokeWidth(dp(2));c.drawPath(path,paint);paint.setStyle(Paint.Style.FILL);
        }
    }
}
