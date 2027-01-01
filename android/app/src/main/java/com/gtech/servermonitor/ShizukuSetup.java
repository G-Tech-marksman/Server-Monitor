package com.gtech.servermonitor;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.*;
import rikka.shizuku.Shizuku;

/** User-confirmed installation of the unmodified official Shizuku companion. */
final class ShizukuSetup {
    static final String PACKAGE="moe.shizuku.privileged.api";
    static final String APK_FILE="official-shizuku.apk";
    static final String VERSION="13.6.0";
    static final String URL="https://github.com/RikkaApps/Shizuku/releases/download/v13.6.0/shizuku-v13.6.0.r1086.2650830c-release.apk";
    static final long SIZE=2571773L;
    static final String SHA256="6e273ab0e991c4e79bc8b1bbb9b9dd739ccac1a8712a541a214078886b7b790f";
    static final String CERT_SHA256="268b5590e868fb08bae7e0ac413564cd1ff88f5ccff74af9dbd0dc918e30db30";
    static final long VERSION_CODE=1086;
    private final Activity activity;
    private final Runnable changed;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private ProgressDialog progress;
    private boolean busy,closed,waitingPermission;
    private File staged;
    ShizukuSetup(Activity activity,Runnable changed){this.activity=activity;this.changed=changed;}
    private PackageInfo installed(){
        try{return activity.getPackageManager().getPackageInfo(PACKAGE,0);}
        catch(Exception e){return null;}
    }
    boolean isInstalled(){return installed()!=null;}
    boolean busy(){return busy;}
    String actionLabel(){return busy?"Downloading…":isInstalled()?"Open Shizuku":"Install Shizuku";}
    String status(){
        PackageInfo p=installed();
        if(p==null)return "Shizuku not installed · official "+VERSION+" available";
        try{if(Shizuku.pingBinder()&&!Shizuku.isPreV11())return "Shizuku "+p.versionName+" · running";}
        catch(Exception ignored){}
        return "Shizuku "+p.versionName+" · installed, not running";
    }
    void action(){
        if(closed||busy)return;
        if(isInstalled()){
            new AlertDialog.Builder(activity).setTitle("Start Shizuku")
                .setMessage(Build.VERSION.SDK_INT>=30?
                    "In Shizuku, select starting via wireless debugging. Follow its pairing instructions and confirm Android's pairing code. Start the service, then return to G-Tech and select Enable advanced CPU.":"This Android version requires Shizuku's computer-assisted ADB setup. Follow the official instructions in Shizuku, then return and enable advanced CPU.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Open Shizuku",(d,w)->openCompanion()).show();
            return;
        }
        new AlertDialog.Builder(activity).setTitle("Install official Shizuku "+VERSION)
            .setMessage("G-Tech will download the original 2.6 MB APK from the official RikkaApps GitHub release and verify its checksum and signing certificate. Android will ask you to approve installation of the Shizuku companion. You still need to start it and approve CPU access.")
            .setNegativeButton("Cancel",null).setPositiveButton("Download and install",(d,w)->download()).show();
    }
    private void openCompanion(){
        try{
            Intent intent=activity.getPackageManager().getLaunchIntentForPackage(PACKAGE);
            if(intent==null)throw new IllegalStateException();
            activity.startActivity(intent);
        }catch(Exception e){alert("Unable to open Shizuku","Open Shizuku from your Android app launcher.");}
    }
    void developerSettings(){
        try{activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));}
        catch(Exception e){alert("Developer settings","Open Android Settings, enable Developer options if needed, then open Wireless debugging. G-Tech does not change settings automatically.");}
    }
    private void alert(String title,String text){
        if(!closed&&!activity.isFinishing())new AlertDialog.Builder(activity).setTitle(title).setMessage(text).setPositiveButton("OK",null).show();
    }
    private void post(Runnable r){activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())r.run();});}
    private void startProgress(){
        busy=true;changed.run();progress=new ProgressDialog(activity);progress.setTitle("Installing Shizuku");
        progress.setMessage("Downloading and verifying official APK…");progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);progress.setIndeterminate(false);progress.setCancelable(false);progress.show();
    }
    private void closeProgress(){
        if(progress!=null){try{progress.dismiss();}catch(Exception ignored){}progress=null;}busy=false;
        if(!closed)changed.run();
    }
    private static boolean trusted(URL u){
        String h=u.getHost().toLowerCase(Locale.ROOT);
        return "https".equals(u.getProtocol())&&(u.getPort()==-1||u.getPort()==443)&&u.getUserInfo()==null
            &&(h.equals("github.com")||h.equals("release-assets.githubusercontent.com")||h.equals("objects.githubusercontent.com"));
    }
    private static HttpURLConnection openRelease()throws Exception{
        URL u=new URL(URL);
        for(int i=0;i<6;i++){
            if(!trusted(u))throw new IOException("Untrusted download redirect");
            HttpURLConnection c=(HttpURLConnection)u.openConnection();
            c.setConnectTimeout(15000);c.setReadTimeout(20000);c.setInstanceFollowRedirects(false);c.setUseCaches(false);
            c.setRequestProperty("Accept-Encoding","identity");c.setRequestProperty("User-Agent","G-Tech-Server-Monitor");
            int result=c.getResponseCode();
            if(result==200)return c;
            String redirect=c.getHeaderField("Location");c.disconnect();
            if((result==301||result==302||result==303||result==307||result==308)&&redirect!=null){u=new URL(u,redirect);continue;}
            throw new IOException("Official release download unavailable");
        }
        throw new IOException("Too many redirects");
    }
    private static String hex(byte[] bytes){
        StringBuilder b=new StringBuilder();for(byte a:bytes)b.append(String.format(Locale.ROOT,"%02x",a&255));return b.toString();
    }
    private void verifyArchive(File file)throws Exception{
        PackageManager pm=activity.getPackageManager();
        int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        PackageInfo p=pm.getPackageArchiveInfo(file.getAbsolutePath(),flags);
        if(p==null||!PACKAGE.equals(p.packageName))throw new IOException("Wrong package");
        long code=Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode;
        if(code!=VERSION_CODE)throw new IOException("Wrong release version");
        Signature[] sig=Build.VERSION.SDK_INT>=28?(p.signingInfo==null?null:p.signingInfo.getApkContentsSigners()):p.signatures;
        if(sig==null||sig.length!=1||!CERT_SHA256.equals(hex(MessageDigest.getInstance("SHA-256").digest(sig[0].toByteArray()))))
            throw new IOException("Unexpected release signer");
    }
    private void download(){
        if(closed||busy||isInstalled())return;
        startProgress();
        worker.execute(()->{
            File tmp=new File(activity.getCacheDir(),"official-shizuku.part.apk"),dest=new File(activity.getCacheDir(),APK_FILE);
            try{
                if(tmp.exists()&&!tmp.delete())throw new IOException("Cannot reset temporary download");
                MessageDigest sha=MessageDigest.getInstance("SHA-256");
                long total=0;int last=-1;HttpURLConnection c=openRelease();
                try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
                    byte[] buf=new byte[32768];int n;
                    while((n=in.read(buf))!=-1){
                        if(Thread.currentThread().isInterrupted())throw new IOException("Cancelled");
                        total+=n;if(total>SIZE)throw new IOException("APK exceeds expected size");
                        sha.update(buf,0,n);out.write(buf,0,n);
                        int pct=(int)(100*total/SIZE);
                        if(last!=pct){last=pct;post(()->{if(progress!=null)progress.setProgress(pct);});}
                    }
                    out.getFD().sync();
                }finally{c.disconnect();}
                if(total!=SIZE||!SHA256.equals(hex(sha.digest())))throw new IOException("Official APK checksum mismatch");
                verifyArchive(tmp);
                if(dest.exists()&&!dest.delete())throw new IOException("Cannot replace staged file");
                if(!tmp.renameTo(dest))throw new IOException("Cannot stage APK");
                post(()->{
                    closeProgress();staged=dest;
                    if(isInstalled()){staged.delete();staged=null;changed.run();alert("Already installed","Shizuku is already installed. Use Open Shizuku.");return;}
                    new AlertDialog.Builder(activity).setTitle("Official Shizuku verified")
                        .setMessage("Install the verified Shizuku companion now? Android will show the installation confirmation.")
                        .setNegativeButton("Later",null).setPositiveButton("Install",(d,w)->requestInstall()).show();
                });
            }catch(Exception e){tmp.delete();post(()->{closeProgress();alert("Shizuku installation unavailable","The official APK could not be downloaded or verified. Nothing was installed. Check your internet connection and try again.");});}
        });
    }
    private void requestInstall(){
        if(isInstalled()){changed.run();return;}
        if(staged==null||!staged.isFile()){alert("APK unavailable","Download Shizuku again.");return;}
        if(Build.VERSION.SDK_INT>=26&&!activity.getPackageManager().canRequestPackageInstalls()){
            waitingPermission=true;
            try{activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+activity.getPackageName())));}
            catch(Exception e){waitingPermission=false;alert("Installation permission required","Allow installs from G-Tech in Android settings, then retry.");}
            return;
        }
        install();
    }
    private void install(){
        if(staged==null||!staged.isFile()||isInstalled())return;
        try{
            Uri uri=Uri.parse("content://"+activity.getPackageName()+".updates/"+APK_FILE);
            Intent intent=new Intent(Intent.ACTION_VIEW);intent.setDataAndType(uri,"application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);intent.setClipData(ClipData.newRawUri("Official Shizuku APK",uri));
            activity.startActivity(intent);
        }catch(Exception e){alert("Installer unavailable","Android could not open the Shizuku package installer.");}
    }
    void onResume(){
        if(isInstalled()){
            if(staged!=null){staged.delete();staged=null;}
            waitingPermission=false;
        }else if(waitingPermission){
            waitingPermission=false;
            if(activity.getPackageManager().canRequestPackageInstalls())install();
            else alert("Installation not authorized","Shizuku was not installed. You can allow installation and retry.");
        }
        changed.run();
    }
    void destroy(){closed=true;worker.shutdownNow();closeProgress();}
}
