package com.gtech.servermonitor;

import android.os.*;
import java.io.*;

/**
 * Optional Shizuku UserService. Exposes one read-only CPU query, not a command
 * executor. No files other than /proc/stat are opened; the only fallback is the
 * fixed Android CPU diagnostic. No process list or diagnostic output is returned.
 */
public final class CpuReadService extends Binder {
    static final String DESCRIPTOR="com.gtech.servermonitor.CpuReadService";
    static final int READ=IBinder.FIRST_CALL_TRANSACTION;
    static final int STOP=16777115;
    public CpuReadService(){attachInterface(null,DESCRIPTOR);}
    @Override public boolean onTransact(int code,Parcel data,Parcel reply,int flags)throws RemoteException{
        if(code==INTERFACE_TRANSACTION){if(reply!=null)reply.writeString(DESCRIPTOR);return true;}
        if(code==STOP){System.exit(0);return true;}
        if(code!=READ)return super.onTransact(code,data,reply,flags);
        data.enforceInterface(DESCRIPTOR);
        CpuStats.Counters c=CpuStats.readProc();
        if(reply==null)return true;
        reply.writeNoException();
        if(c!=null){reply.writeInt(1);reply.writeLong(c.total);reply.writeLong(c.idle);return true;}
        double load=readAndroidReport();
        reply.writeInt(load>=0?2:0);
        if(load>=0)reply.writeDouble(load);
        return true;
    }
    private static double readAndroidReport(){
        java.lang.Process p=null;
        try{
            p=new ProcessBuilder("/system/bin/dumpsys","-t","2","cpuinfo").redirectErrorStream(true).start();
            try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream()))){
                for(int i=0;i<1000;i++){String line=r.readLine();if(line==null)break;double v=CpuStats.parseTotal(line);if(v>=0)return v;}
            }
        }catch(Exception ignored){}finally{if(p!=null)p.destroy();}
        return -1;
    }
}
