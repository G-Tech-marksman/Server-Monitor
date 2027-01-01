package com.gtech.servermonitor;
import java.lang.reflect.Method;
import java.net.URL;
public final class ShizukuRedirectTest{
  static void verify(boolean x){if(!x)throw new AssertionError();}
  public static void main(String[] args)throws Exception{
    Method m=ShizukuSetup.class.getDeclaredMethod("trusted",URL.class);m.setAccessible(true);
    String[] yes={"https://github.com/RikkaApps/Shizuku/releases/download/v13.6.0/test.apk","https://release-assets.githubusercontent.com/a","https://objects.githubusercontent.com/a"};
    String[] no={"http://github.com/a","https://github.com.example.net/a","https://github.com:444/a","https://user@github.com/a","https://example.com/a"};
    for(String x:yes)verify((Boolean)m.invoke(null,new URL(x)));
    for(String x:no)verify(!(Boolean)m.invoke(null,new URL(x)));
    System.out.println("PASS: approved HTTPS domains only; reject insecure and deceptive redirects");
  }
}
