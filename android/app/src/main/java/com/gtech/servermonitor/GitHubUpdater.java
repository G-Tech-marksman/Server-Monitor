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
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

final class GitHubUpdater {
    static final String BASE="https://raw.githubusercontent.com/G-Tech-marksman/Server-Monitor/main/updates/";
    static final String MANIFEST=BASE+"android.json";
    static final String APK_FILE="github-update.apk";
    private static final long MAX_APK=64L*1024*1024;
    private final Activity activity;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private ProgressDialog progress;
    private boolean busy,dead,waitingPermission;
    private File verified;
    GitHubUpdater(Activity a){activity=a;}
    static String versionName(Context c){try{return c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName;}catch(Exception e){return "unknown";}}
    private static long versionCode(Context c)throws Exception{return code(c.getPackageManager().getPackageInfo(c.getPackageName(),0));}
    private static long code(PackageInfo p){return Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode;}
    private void alert(String title,String msg){if(!dead&&!activity.isFinishing())new AlertDialog.Builder(activity).setTitle(title).setMessage(msg).setPositiveButton("OK",null).show();}
    private void showProgress(String message,boolean determinate){
        progress=new ProgressDialog(activity);progress.setTitle("GitHub update");progress.setMessage(message);
        progress.setProgressStyle(determinate?ProgressDialog.STYLE_HORIZONTAL:ProgressDialog.STYLE_SPINNER);
        progress.setIndeterminate(!determinate);if(determinate)progress.setMax(100);progress.setCancelable(false);progress.show();
    }
    private void closeProgress(){if(progress!=null){try{progress.dismiss();}catch(Exception ignored){}progress=null;}busy=false;}
    private void post(Runnable r){activity.runOnUiThread(()->{if(!dead&&!activity.isFinishing())r.run();});}
    private static final class Release{
        long code,size;String name,filename,hash,notes;
        Release(JSONObject j)throws Exception{
            code=j.getLong("versionCode");size=j.getLong("sizeBytes");name=j.getString("versionName");filename=j.getString("apk");hash=j.getString("sha256").toLowerCase(Locale.ROOT);notes=j.optString("notes","");
            if(code<=0||!name.matches("[0-9]+(?:\\.[0-9]+){1,3}")||!filename.equals("G-Tech-Server-Monitor-Android-"+name+".apk")||!hash.matches("[a-f0-9]{64}")||size<=0||size>MAX_APK||notes.length()>2000)throw new IOException("Invalid release manifest");
        }
    }
    private static HttpURLConnection connection(String url)throws Exception{
        URL u=new URL(url);if(!"https".equals(u.getProtocol())||!"raw.githubusercontent.com".equals(u.getHost())||!url.startsWith(BASE))throw new IOException("Invalid update origin");
        HttpURLConnection c=(HttpURLConnection)u.openConnection();c.setConnectTimeout(15000);c.setReadTimeout(20000);c.setUseCaches(false);c.setInstanceFollowRedirects(false);c.setRequestProperty("Accept-Encoding","identity");c.setRequestProperty("Cache-Control","no-cache");
        if(c.getResponseCode()!=200){c.disconnect();throw new IOException("GitHub update response unavailable");}return c;
    }
    private static byte[] readJson(HttpURLConnection c)throws Exception{
        try(InputStream in=c.getInputStream();ByteArrayOutputStream b=new ByteArrayOutputStream()){
            byte[] buf=new byte[4096];int n;while((n=in.read(buf))!=-1){if(b.size()+n>65536)throw new IOException("Manifest too large");b.write(buf,0,n);}
            return b.toByteArray();
        }finally{c.disconnect();}
    }
    private static Release fetchRelease()throws Exception{
        // Contents API first to avoid a stale raw-file CDN response after publication.
        try{
            URL u=new URL("https://api.github.com/repos/G-Tech-marksman/Server-Monitor/contents/updates/android.json?ref=main");
            HttpURLConnection c=(HttpURLConnection)u.openConnection();c.setConnectTimeout(12000);c.setReadTimeout(15000);c.setUseCaches(false);c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Accept","application/vnd.github+json");c.setRequestProperty("User-Agent","G-Tech-Server-Monitor");c.setRequestProperty("Cache-Control","no-cache");
            if(c.getResponseCode()!=200){c.disconnect();throw new IOException("GitHub API unavailable");}
            JSONObject item=new JSONObject(new String(readJson(c),java.nio.charset.StandardCharsets.UTF_8));
            if(!"updates/android.json".equals(item.getString("path"))||!"base64".equals(item.getString("encoding")))throw new IOException("Unexpected GitHub response");
            byte[] data=android.util.Base64.decode(item.getString("content"),android.util.Base64.DEFAULT);
            return new Release(new JSONObject(new String(data,java.nio.charset.StandardCharsets.UTF_8)));
        }catch(Exception ignored){
            HttpURLConnection c=connection(MANIFEST+"?t="+System.currentTimeMillis());
            return new Release(new JSONObject(new String(readJson(c),java.nio.charset.StandardCharsets.UTF_8)));
        }
    }
    void check(){
        if(dead||busy)return;busy=true;showProgress("Checking GitHub…",false);
        worker.execute(()->{try{Release release=fetchRelease();long installed=versionCode(activity);post(()->{closeProgress();if(release.code<=installed){alert("Up to date","Installed version "+versionName(activity)+" is current.");return;}
            new AlertDialog.Builder(activity).setTitle("Version "+release.name+" available").setMessage("Installed: "+versionName(activity)+"\nDownload: "+String.format(Locale.US,"%.1f MB",release.size/1048576.0)+(release.notes.isEmpty()?"":"\n\n"+release.notes)).setNegativeButton("Later",null).setPositiveButton("Download",(d,w)->download(release)).show();});
        }catch(Exception e){post(()->{closeProgress();alert("Update check failed","Could not read the update from GitHub. Check your internet connection and try again.");});}});
    }
    private static byte[][] signatures(PackageInfo p)throws Exception{
        Signature[] s=Build.VERSION.SDK_INT>=28?(p.signingInfo==null?null:p.signingInfo.getApkContentsSigners()):p.signatures;
        if(s==null||s.length==0)throw new IOException("Missing signer");byte[][] b=new byte[s.length][];for(int i=0;i<s.length;i++)b[i]=s[i].toByteArray();Arrays.sort(b,(a,c)->hex(a).compareTo(hex(c)));return b;
    }
    private void verifyPackage(File file,Release r)throws Exception{
        PackageManager pm=activity.getPackageManager();int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        PackageInfo installed=pm.getPackageInfo(activity.getPackageName(),flags),candidate=pm.getPackageArchiveInfo(file.getAbsolutePath(),flags);
        if(candidate==null||!activity.getPackageName().equals(candidate.packageName)||code(candidate)!=r.code||code(candidate)<=code(installed)||!r.name.equals(candidate.versionName)||!Arrays.deepEquals(signatures(installed),signatures(candidate)))throw new IOException("Package identity, version or signing certificate mismatch");
    }
    private static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte a:b)s.append(String.format(Locale.ROOT,"%02x",a&255));return s.toString();}
    private void download(Release release){
        if(dead||busy)return;busy=true;showProgress("Downloading and verifying APK…",true);
        worker.execute(()->{
            File tmp=new File(activity.getCacheDir(),"github-update.part.apk"),dest=new File(activity.getCacheDir(),APK_FILE);
            try{
                if(tmp.exists()&&!tmp.delete())throw new IOException("Cannot reset download");MessageDigest md=MessageDigest.getInstance("SHA-256");
                HttpURLConnection c=connection(BASE+release.filename);long total=0;int last=-1;
                try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(tmp)){
                    byte[] buf=new byte[32768];int n;
                    while((n=in.read(buf))!=-1){if(Thread.currentThread().isInterrupted())throw new IOException("Cancelled");total+=n;if(total>release.size||total>MAX_APK)throw new IOException("Unexpected size");out.write(buf,0,n);md.update(buf,0,n);int percentage=(int)(100*total/release.size);if(percentage!=last){last=percentage;post(()->{if(progress!=null)progress.setProgress(percentage);});}}
                    out.getFD().sync();
                }finally{c.disconnect();}
                if(total!=release.size||!MessageDigest.isEqual(hex(md.digest()).getBytes(java.nio.charset.StandardCharsets.US_ASCII),release.hash.getBytes(java.nio.charset.StandardCharsets.US_ASCII)))throw new IOException("Checksum mismatch");
                verifyPackage(tmp,release);
                if(dest.exists()&&!dest.delete())throw new IOException("Cannot replace update");if(!tmp.renameTo(dest))throw new IOException("Cannot stage update");
                post(()->{closeProgress();verified=dest;new AlertDialog.Builder(activity).setTitle("Update verified").setMessage("Version "+release.name+" is ready to install. Android will ask for confirmation.").setNegativeButton("Later",null).setPositiveButton("Install",(d,w)->requestInstall()).show();});
            }catch(Exception e){tmp.delete();post(()->{closeProgress();alert("Update could not be installed","The download or package verification failed. No update was installed.");});}
        });
    }
    private void requestInstall(){
        if(verified==null||!verified.isFile()){alert("Update unavailable","Check for the update again.");return;}
        if(Build.VERSION.SDK_INT>=26&&!activity.getPackageManager().canRequestPackageInstalls()){
            waitingPermission=true;
            try{activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+activity.getPackageName())));}
            catch(Exception e){waitingPermission=false;alert("Permission required","Allow installs from this app in Android settings, then check for the update again.");}
            return;
        }
        install();
    }
    void onResume(){if(waitingPermission){waitingPermission=false;if(activity.getPackageManager().canRequestPackageInstalls())install();else alert("Installation not authorized","No update was installed. You can enable installation permission and try again.");}}
    private void install(){
        if(verified==null||!verified.isFile())return;
        try{
            Uri uri=Uri.parse("content://"+activity.getPackageName()+".updates/"+APK_FILE);
            Intent i=new Intent(Intent.ACTION_VIEW);i.setDataAndType(uri,"application/vnd.android.package-archive");i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);i.setClipData(ClipData.newRawUri("G-Tech update",uri));activity.startActivity(i);
        }catch(Exception e){alert("Installer unavailable","Android could not open the package installer.");}
    }
    void destroy(){dead=true;worker.shutdownNow();closeProgress();}
}
