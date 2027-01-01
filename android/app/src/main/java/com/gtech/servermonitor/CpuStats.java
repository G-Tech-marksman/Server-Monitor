package com.gtech.servermonitor;

import java.io.*;
import java.util.regex.*;

/** CPU counter calculations, with no dependencies on Android services. */
final class CpuStats {
    static final class Counters {
        final long total,idle;
        Counters(long total,long idle){this.total=total;this.idle=idle;}
    }
    static Counters parseProc(String line){
        if(line==null||!line.startsWith("cpu "))return null;
        try{
            String[] fields=line.trim().split("\\s+");
            if(fields.length<5)return null;
            long total=0;
            for(int i=1;i<Math.min(fields.length,9);i++){long v=Long.parseLong(fields[i]);if(v<0)return null;total=Math.addExact(total,v);}
            long idle=Math.addExact(Long.parseLong(fields[4]),fields.length>5?Long.parseLong(fields[5]):0);
            return idle>=0&&idle<=total?new Counters(total,idle):null;
        }catch(Exception e){return null;}
    }
    static Counters readProc(){
        try(BufferedReader r=new BufferedReader(new FileReader("/proc/stat"))){return parseProc(r.readLine());}
        catch(Exception e){return null;}
    }
    static double delta(Counters before,Counters after){
        if(before==null||after==null||after.total<=before.total||after.idle<before.idle)return -1;
        long total=after.total-before.total,idle=after.idle-before.idle;
        return idle<=total?100.0*(total-idle)/total:-1;
    }
    private static final Pattern TOTAL=Pattern.compile("^\\s*([0-9]+(?:\\.[0-9]+)?)%\\s+TOTAL\\s*:.*$");
    static double parseTotal(String line){
        if(line==null)return -1;Matcher m=TOTAL.matcher(line);
        if(!m.matches())return -1;
        try{double d=Double.parseDouble(m.group(1));return Double.isFinite(d)&&d>=0&&d<=100?d:-1;}catch(Exception e){return -1;}
    }
}
