package com.gtech.servermonitor;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import java.util.concurrent.*;
import rikka.shizuku.Shizuku;

/** User-authorized, foreground-only connection to the narrow CPU UserService. */
final class AdvancedCpu {
    static final int REQUEST=5201;
    private final Activity activity;
    private final Runnable changed;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Shizuku.UserServiceArgs args;
    private final SharedPreferences preferences;
    private boolean enabled,foreground,bound,closed,reading,asking;
    private IBinder service;
    private int generation;
    private long measuredAt;
    private double latest=-1;
    private CpuStats.Counters previous;
    private String source="",message="Advanced CPU off";
    private final Shizuku.OnBinderReceivedListener received=()->{if(foreground&&enabled)connect();};
    private final Shizuku.OnBinderDeadListener died=()->{detachState();message="Shizuku stopped. Restart it and return here.";notifyChanged();};
    private final Shizuku.OnRequestPermissionResultListener permission=(code,result)->{
        if(code!=REQUEST||closed||!asking)return;asking=false;
        if(result==PackageManager.PERMISSION_GRANTED){setEnabled(true);if(foreground)connect();}
        else{setEnabled(false);message="Permission denied. CPU access unchanged.";notifyChanged();}
    };
    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            if(!foreground||!enabled||closed){return;}service=binder;bound=true;previous=null;latest=-1;message="Shizuku connected; awaiting CPU readings";notifyChanged();sample();
        }
        @Override public void onServiceDisconnected(ComponentName name){detachState();message="CPU service disconnected";notifyChanged();}
    };
    AdvancedCpu(Activity a,Runnable changed){
        activity=a;this.changed=changed;preferences=a.getSharedPreferences("advanced_cpu",Context.MODE_PRIVATE);
        enabled=preferences.getBoolean("enabled",false);
        args=new Shizuku.UserServiceArgs(new ComponentName(a,CpuReadService.class)).processNameSuffix("cpu_monitor").tag("cpu_monitor").daemon(false).version(4);
        try{Shizuku.addBinderReceivedListenerSticky(received,ui);Shizuku.addBinderDeadListener(died,ui);Shizuku.addRequestPermissionResultListener(permission,ui);}catch(Exception ignored){}
    }
    boolean enabled(){return enabled;}
    private void notifyChanged(){changed.run();}
    String status(){return message;}
    double value(){return enabled&&foreground&&measuredAt>0&&SystemClock.elapsedRealtime()-measuredAt<=6500?latest:-1;}
    String source(){return source;}
    private void setEnabled(boolean e){enabled=e;preferences.edit().putBoolean("enabled",e).apply();}
    void start(){if(closed)return;foreground=true;if(enabled)connect();else{message="Advanced CPU off";notifyChanged();}}
    void stop(){foreground=false;disconnect();}
    void toggle(){
        if(enabled){setEnabled(false);disconnect();message="Advanced CPU off";notifyChanged();return;}
        new AlertDialog.Builder(activity).setTitle("Enable real CPU diagnostics")
            .setMessage("Optional Shizuku access uses Android's user-authorized wireless debugging service to read whole-device CPU counters. It is read-only, works only while this dashboard is visible, and may still be restricted by the device. Install and start Shizuku separately. No root is required.")
            .setNegativeButton("Cancel",null).setPositiveButton("Continue",(d,w)->request()).show();
    }
    private void request(){
        try{
            if(!Shizuku.pingBinder()||Shizuku.isPreV11()){
                new AlertDialog.Builder(activity).setTitle("Start Shizuku first").setMessage("Install Shizuku, start it using its Wireless debugging instructions, then return and enable advanced CPU.")
                    .setNegativeButton("Close",null).setPositiveButton("Shizuku website",(d,w)->{try{activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://shizuku.rikka.app/")));}catch(Exception ignored){}}).show();return;
            }
            if(Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED){setEnabled(true);connect();}
            else{asking=true;Shizuku.requestPermission(REQUEST);}
        }catch(Exception e){asking=false;message="Shizuku is not available";notifyChanged();}
    }
    private void connect(){
        if(closed||!foreground||!enabled||bound)return;
        try{
            if(!Shizuku.pingBinder()||Shizuku.isPreV11()){message="Shizuku not running — restart it in its app";notifyChanged();return;}
            if(Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED){setEnabled(false);message="Shizuku access not granted";notifyChanged();return;}
            message="Connecting to read-only CPU service…";bound=true;Shizuku.bindUserService(args,connection);
        }catch(Exception e){bound=false;message="Unable to start CPU service";}
        notifyChanged();
    }
    private void detachState(){generation++;bound=false;service=null;previous=null;latest=-1;measuredAt=0;source="";reading=false;}
    private void disconnect(){
        boolean wasBound=bound;detachState();
        if(wasBound)try{Shizuku.unbindUserService(args,connection,true);}catch(Exception ignored){}
    }
    void sample(){
        if(closed||!foreground||!enabled)return;
        if(service==null){connect();return;}
        if(reading)return;
        final IBinder b=service;final int token=generation;reading=true;
        worker.execute(()->{
            int kind=0;CpuStats.Counters counters=null;double load=-1;
            Parcel data=Parcel.obtain(),reply=Parcel.obtain();
            try{data.writeInterfaceToken(CpuReadService.DESCRIPTOR);
                if(b.transact(CpuReadService.READ,data,reply,0)){
                    reply.readException();kind=reply.readInt();
                    if(kind==1)counters=new CpuStats.Counters(reply.readLong(),reply.readLong());
                    else if(kind==2)load=reply.readDouble();
                }
            }catch(Exception ignored){kind=0;}finally{reply.recycle();data.recycle();}
            final int k=kind;final CpuStats.Counters c=counters;final double v=load;
            ui.post(()->{
                if(closed||token!=generation||b!=service)return;reading=false;
                if(k==1&&c!=null){latest=CpuStats.delta(previous,c);previous=c;source="Shizuku · kernel counters";}
                else if(k==2&&Double.isFinite(v)&&v>=0&&v<=100){latest=v;previous=null;source="Shizuku · Android CPU report";}
                else{latest=-1;previous=null;source="";}
                measuredAt=SystemClock.elapsedRealtime();
                message=latest>=0?"System CPU available via "+source:(k==1?"Waiting for second CPU reading":"Device did not expose CPU statistics");
                notifyChanged();
            });
        });
    }
    void destroy(){
        closed=true;disconnect();worker.shutdownNow();ui.removeCallbacksAndMessages(null);
        try{Shizuku.removeBinderReceivedListener(received);Shizuku.removeBinderDeadListener(died);Shizuku.removeRequestPermissionResultListener(permission);}catch(Exception ignored){}
    }
}
