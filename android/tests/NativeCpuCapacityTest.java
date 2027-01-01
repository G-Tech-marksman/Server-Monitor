package com.gtech.servermonitor;
public final class NativeCpuCapacityTest{
 static void require(boolean result){if(!result)throw new AssertionError();}
 public static void main(String[] args){
  require(NativeCpuCapacity.validated(0)==0);
  require(NativeCpuCapacity.validated(100)==100);
  require(NativeCpuCapacity.validated(42.5)==42.5);
  require(NativeCpuCapacity.validated(Double.NaN)==-1);
  require(NativeCpuCapacity.validated(Double.POSITIVE_INFINITY)==-1);
  require(NativeCpuCapacity.validated(-1)==-1);
  require(NativeCpuCapacity.validated(100.01)==-1);
  System.out.println("PASS: CPU headroom validation and unavailable values");
 }
}
