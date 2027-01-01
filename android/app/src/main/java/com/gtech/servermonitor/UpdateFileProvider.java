package com.gtech.servermonitor;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

public final class UpdateFileProvider extends ContentProvider {
    @Override public boolean onCreate(){return true;}
    private File file(Uri uri)throws FileNotFoundException{
        if(uri==null||getContext()==null)throw new FileNotFoundException("Invalid APK");
        final String name;
        if(("/"+GitHubUpdater.APK_FILE).equals(uri.getPath()))name=GitHubUpdater.APK_FILE;
        else if(("/"+ShizukuSetup.APK_FILE).equals(uri.getPath()))name=ShizukuSetup.APK_FILE;
        else throw new FileNotFoundException("Invalid APK");
        File f=new File(getContext().getCacheDir(),name);
        if(!f.isFile())throw new FileNotFoundException("Update unavailable");return f;
    }
    @Override public String getType(Uri uri){return "application/vnd.android.package-archive";}
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(!"r".equals(mode))throw new FileNotFoundException("Read only");return ParcelFileDescriptor.open(file(uri),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort){
        try{File f=file(uri);String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;MatrixCursor c=new MatrixCursor(cols);Object[] vals=new Object[cols.length];for(int i=0;i<cols.length;i++)vals[i]=OpenableColumns.DISPLAY_NAME.equals(cols[i])?(f.getName().equals(ShizukuSetup.APK_FILE)?"Shizuku-official.apk":"G-Tech-Server-Monitor-update.apk"):OpenableColumns.SIZE.equals(cols[i])?f.length():null;c.addRow(vals);return c;}catch(Exception e){return null;}
    }
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String selection,String[] args){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new UnsupportedOperationException();}
}
