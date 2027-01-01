package com.gtech.servermonitor;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.*;

/**
 * Public Android 16+ CPU headroom API. This measures estimated CPU capacity
 * available to the calling app, not system-wide CPU busy time. Reflection is
 * only for this documented API so SDK 35 builds remain compatible.
 */
final class NativeCpuCapacity {
    private final Context context;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private boolean active,closed,inFlight,unsupported;
    private long generation,nextAt,measuredAt,interval=2000;
    private double latest=-1;
    private String state="";
    NativeCpuCapacity(Context context){
        this.context=context.getApplicationContext();
        unsupported=Build.VERSION.SDK_INT<36;
        state=unsupported?"Native headroom requires Android 16 or newer":"Waiting for native CPU headroom";
    }
    static double validated(double value){return Double.isFinite(value)&&value>=0&&value<=100?value:-1;}
    double value(){
        return active&&measuredAt>0&&SystemClock.elapsedRealtime()-measuredAt<=Math.max(10000,interval*2)?latest:-1;
    }
    String status(){return state;}
    void start(){if(closed)return;active=true;nextAt=0;if(!unsupported)poll();}
    void stop(){active=false;generation++;latest=-1;measuredAt=0;inFlight=false;nextAt=0;}
    void poll(){
        if(!active||closed||unsupported||inFlight||SystemClock.elapsedRealtime()<nextAt)return;
        inFlight=true;long token=generation;
        worker.execute(()->{
            double value=-1;long minInterval=2000;boolean notSupported=false;
            try{
                Object service=context.getSystemService(Context.SYSTEM_HEALTH_SERVICE);
                if(service==null)throw new UnsupportedOperationException();
                Class<?> type=Class.forName("android.os.health.SystemHealthManager");
                Class<?> params=Class.forName("android.os.CpuHeadroomParams");
                Method reading=type.getMethod("getCpuHeadroom",params);
                Object min=type.getMethod("getCpuHeadroomMinIntervalMillis").invoke(service);
                if(min instanceof Number){long n=((Number)min).longValue();if(n>0&&n<86400000L)minInterval=Math.max(2000,n);}
                Object result=reading.invoke(service,(Object)null);
                if(result instanceof Number)value=validated(((Number)result).doubleValue());
            }catch(InvocationTargetException e){
                Throwable cause=e.getCause();notSupported=cause instanceof UnsupportedOperationException||cause instanceof SecurityException;
            }catch(ClassNotFoundException|NoSuchMethodException|UnsupportedOperationException|SecurityException e){notSupported=true;}
            catch(Exception|LinkageError ignored){}
            final double result=value;final long delay=minInterval;final boolean missing=notSupported;
            main.post(()->{
                if(closed||!active||token!=generation)return;
                inFlight=false;unsupported=missing;interval=delay;measuredAt=SystemClock.elapsedRealtime();nextAt=measuredAt+interval;latest=result;
                state=missing?"Native CPU headroom not supported by this device":result>=0?
                    "Android native CPU headroom available":"Native headroom temporarily unavailable";
            });
        });
    }
    void destroy(){closed=true;stop();worker.shutdownNow();main.removeCallbacksAndMessages(null);}
}
