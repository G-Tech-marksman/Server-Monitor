package com.gtech.servermonitor;
public class CpuStatsTest {
    static void require(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        CpuStats.Counters a=CpuStats.parseProc("cpu  100 20 30 400 10 5 5 0 9 0");
        CpuStats.Counters b=CpuStats.parseProc("cpu  130 20 50 440 20 5 5 0 10 0");
        require(a!=null && b!=null);
        require(Math.abs(CpuStats.delta(a,b)-50)<0.001);
        require(CpuStats.delta(a,a)==-1);
        require(CpuStats.parseProc("cpu0 10 10 10 10")==null);
        require(CpuStats.parseProc("cpu  -1 10 10 10")==null);
        require(CpuStats.parseTotal("  17.5% TOTAL: 10% user + 7.5% kernel")==17.5);
        require(CpuStats.parseTotal("110% TOTAL: 100% user")==-1);
        require(CpuStats.parseTotal("  5% com.example: 4% user")==-1);
        System.out.println("PASS: CPU counter deltas, invalid counter handling, Android CPU report parser");
    }
}
