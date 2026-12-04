package app.unidocs.pocket;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.DocumentsContract;

import java.io.*;
import java.util.*;

final class DeviceScan {
    static final String SOURCE="pocket:shared-storage";
    static boolean supported(){return Build.VERSION.SDK_INT>=30;}
    static boolean granted(){
        if(!supported())return false;
        try{return Environment.isExternalStorageManager();}
        catch(SecurityException|IndexOutOfBoundsException unavailable){return false;}
    }
    static boolean selected(Context c){return c.getSharedPreferences("ui",0).getBoolean("deviceScan",false);}
    static boolean active(Context c){return selected(c)&&granted();}
    static void select(Context c,boolean value){c.getSharedPreferences("ui",0).edit().putBoolean("deviceScan",value).apply();}
    static void forget(Library lib){lib.db().delete("sources","uri=?",new String[]{SOURCE});}
    static Map<String,File> volumes(Context context){
        Map<String,File> volumes=new LinkedHashMap<>();
        if(!supported())return volumes;
        for(StorageVolume v:context.getSystemService(StorageManager.class).getStorageVolumes()){
            File dir=v.getDirectory();String id=v.isPrimary()?"primary":v.getUuid();
            if(id!=null&&dir!=null&&(Environment.MEDIA_MOUNTED.equals(v.getState())||Environment.MEDIA_MOUNTED_READ_ONLY.equals(v.getState())))volumes.put(id,dir);
        }
        return volumes;
    }
    static File externalDocument(Uri uri,Map<String,File> volumes){
        if(!"com.android.externalstorage.documents".equals(uri.getAuthority()))return null;
        try{
            String[] parts=DocumentsContract.getDocumentId(uri).split(":",2);
            File volume=volumes.get(parts[0]);
            if(volume==null||parts.length!=2)return null;
            return new File(volume,parts[1]).getCanonicalFile();
        }catch(Exception e){return null;}
    }
    static boolean allowed(File file,File volume)throws IOException{
        String root=volume.getCanonicalPath()+File.separator;
        String path=file.getCanonicalPath();
        if(!path.startsWith(root))return false;
        String relative=path.substring(root.length()).toLowerCase(Locale.ROOT);
        return !relative.equals("android")&&!relative.startsWith("android/")||relative.equals("android/media")||relative.startsWith("android/media/");
    }
    static File readable(Library lib,String item)throws IOException{
        if(!active(lib.context))throw new FileNotFoundException("Device scanning is disabled");
        File file=new File(item).getCanonicalFile();
        if(file.isFile()&&Formats.detect(file.getName(),null)!=null)
            for(File volume:volumes(lib.context).values())if(allowed(file,volume))return file;
        throw new FileNotFoundException("Source file unavailable");
    }
    private final Indexer indexer;
    private final Library lib;
    DeviceScan(Indexer indexer){this.indexer=indexer;lib=indexer.lib;}
    boolean refreshMediaItem(Uri uri,Set<Uri> affectedTrees){
        if(!"media".equals(uri.getAuthority()))return false;
        try{
            android.content.ContentUris.parseId(uri);
            String path;
            try(Cursor c=lib.context.getContentResolver().query(uri,new String[]{android.provider.MediaStore.MediaColumns.DATA},null,null,null)){
                if(c==null||!c.moveToFirst()||c.isNull(0))return false;
                path=c.getString(0);
            }
            File file=new File(path).getCanonicalFile();
            Map<String,File> volumes=volumes(lib.context);
            boolean accessible=false;
            for(File volume:volumes.values())if(allowed(file,volume)){accessible=true;break;}
            if(!accessible||!file.isFile())return false;
            Formats format=Formats.detect(file.getName(),null);
            if(format==null)return true;
            String directory=file.getParent()+"/";
            if(Library.excluded(directory,lib.exclusions()))return true;
            // A connected tree owns its entries even when MediaStore also reports them.
            try(Cursor c=lib.query("SELECT uri FROM sources WHERE uri<>?",SOURCE)){
                while(c.moveToNext()){
                    Uri tree=Uri.parse(c.getString(0));
                    File root=externalDocument(DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree)),volumes);
                    if(root==null)return false;
                    if(file.getPath().startsWith(root.getPath()+"/")){affectedTrees.add(tree);return true;}
                }
            }
            lib.db().execSQL("INSERT OR IGNORE INTO sources(uri,name,status) VALUES(?,?,'Connected')",new Object[]{SOURCE,"Device documents"});
            indexer.link(file.getPath(),SOURCE,file.getName(),format,file.length(),file.lastModified(),directory,file.getParent());
            return true;
        }catch(IOException|IllegalArgumentException|SecurityException unavailable){return false;}
    }
    void scan(){
        if(!active(lib.context)){forget(lib);return;}
        lib.db().execSQL("INSERT OR IGNORE INTO sources(uri,name,status) VALUES(?,?,'Scanning…')",new Object[]{SOURCE,"Device documents"});
        Map<String,File> volumes=volumes(lib.context);
        Set<String> ignored=lib.exclusions();
        Set<String> linkedPaths=new HashSet<>();
        try(Cursor c=lib.query("SELECT item FROM docs WHERE tree IS NOT NULL AND tree<>? AND available=1",SOURCE)){
            while(c.moveToNext()){
                File file=externalDocument(Uri.parse(c.getString(0)),volumes);if(file!=null)linkedPaths.add(file.getPath());
            }
        }
        Set<Long> found=new HashSet<>();int unreadable=0;long lastUpdate=0;
        status("Scanning shared storage…");
        for(File volume:volumes.values()){
            ArrayDeque<File> dirs=new ArrayDeque<>();dirs.add(volume);
            while(!dirs.isEmpty()){
                if(!active(lib.context)){forget(lib);return;}
                File parent=dirs.removeLast();
                String directory=parent.getAbsolutePath()+"/";
                if(Library.excluded(directory,ignored))continue;
                File[] files=parent.listFiles();
                if(files==null){unreadable++;continue;}
                for(File f:files){
                    Indexer.checkpoint();
                    if(!active(lib.context)){forget(lib);return;}
                    try{
                        if(java.nio.file.Files.isSymbolicLink(f.toPath()))continue;
                        if(parent.equals(volume)&&f.getName().equalsIgnoreCase("Android")){
                            File media=new File(f,"media");if(media.isDirectory()&&allowed(media,volume))dirs.add(media);continue;
                        }
                        if(!allowed(f,volume))continue;
                        if(f.isDirectory()){dirs.add(f);continue;}
                        Formats format=Formats.detect(f.getName(),null);if(format==null||!f.isFile())continue;
                        String path=f.getCanonicalPath();if(linkedPaths.contains(path))continue;
                        long id=indexer.link(path,SOURCE,f.getName(),format,f.length(),f.lastModified(),directory,parent.getPath());found.add(id);
                        if(android.os.SystemClock.elapsedRealtime()-lastUpdate>1500){
                            status("Scanning · "+found.size()+" documents");lastUpdate=android.os.SystemClock.elapsedRealtime();
                        }
                    }catch(IOException|SecurityException e){unreadable++;}
                }
            }
        }
        if(!active(lib.context)){forget(lib);return;}
        indexer.markMissing(SOURCE,found);
        status("Scanned "+found.size()+" documents"+(unreadable==0?"":" · some paths unavailable"));
    }
    private void status(String status){
        lib.db().execSQL("UPDATE sources SET status=? WHERE uri=?",new Object[]{status,SOURCE});indexer.publishChanges();Indexer.notifyStatus();
    }
}
