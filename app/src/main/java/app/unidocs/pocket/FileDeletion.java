package app.unidocs.pocket;

import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Process;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import org.json.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

final class FileDeletion {
    private final Library lib;
    private final ContentResolver resolver;

    FileDeletion(Library lib){
        this.lib=lib;
        resolver=lib.context.getContentResolver();
    }

    // A confirmation records the catalog version the user actually saw.
    JSONObject delete(JSONArray selection)throws JSONException{
        int deleted=0;
        JSONArray failures=new JSONArray();
        Set<Long> handled=new HashSet<>();
        for(int i=0;i<selection.length();i++){
            JSONObject selected=selection.getJSONObject(i);
            long id=selected.getLong("id");
            if(!handled.add(id))continue;
            String name="Document";
            try(Cursor doc=lib.document(id)){
                if(!doc.moveToFirst())continue;
                name=Library.str(doc,"name");
                if(selected.getLong("stamp")!=Library.num(doc,"modified")||selected.getLong("bytes")!=Library.num(doc,"size"))
                    throw new IOException("File changed. Review it and try again.");
                lib.db().execSQL("INSERT OR IGNORE INTO pending_delete VALUES(?)",new Object[]{id});
                try{removeFile(doc);}
                catch(IOException|RuntimeException error){
                    lib.db().delete("pending_delete","id=?",new String[]{Long.toString(id)});
                    throw error;
                }
                lib.db().delete("docs","id=?",new String[]{Long.toString(id)});
                deleted++;
            }catch(Exception e){
                String reason=e instanceof IOException?e.getMessage():"Storage access or catalog update failed.";
                failures.put(new JSONObject().put("id",id).put("name",name).put("reason",reason));
            }
        }
        InboxProvider.notifyInbox(lib);
        return new JSONObject().put("deleted",deleted).put("failures",failures);
    }

    private void removeFile(Cursor doc)throws IOException{
        String tree=Library.str(doc,"tree"),item=Library.str(doc,"item");
        if(tree==null){
            Files.deleteIfExists(lib.file(item).toPath());
        }else if(DeviceScan.SOURCE.equals(tree)){
            File file=DeviceScan.readable(lib,item);
            if(!file.getPath().equals(item)||file.length()!=Library.num(doc,"size")||file.lastModified()!=Library.num(doc,"modified"))
                throw new IOException("File changed. Refresh and review it again.");
            Files.delete(file.toPath());
        }else{
            Uri uri=Uri.parse(item);
            if(lib.context.checkUriPermission(uri,Process.myPid(),Process.myUid(),Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=PackageManager.PERMISSION_GRANTED)
                throw new IOException("Reconnect the source folder and allow changes.");
            String[] fields={Document.COLUMN_FLAGS,Document.COLUMN_MIME_TYPE,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED};
            try(Cursor current=resolver.query(uri,fields,null,null,null)){
                if(current==null||!current.moveToFirst())throw new IOException("File unavailable.");
                if((current.getInt(0)&Document.FLAG_SUPPORTS_DELETE)==0||Document.MIME_TYPE_DIR.equals(current.getString(1)))
                    throw new IOException("This provider does not allow deletion.");
                if(!Objects.equals(current.getString(2),Library.str(doc,"name"))
                    ||(!current.isNull(3)&&current.getLong(3)!=Library.num(doc,"size"))
                    ||(!current.isNull(4)&&current.getLong(4)!=Library.num(doc,"modified")))
                    throw new IOException("File changed. Refresh and review it again.");
            }
            if(!DocumentsContract.deleteDocument(resolver,uri))throw new IOException("The provider could not delete this file.");
        }
    }

    // If Android interrupted a confirmed delete, reconcile the catalog only.
    // Recovery never retries a destructive filesystem operation.
    void recover(){
        List<Long> pending=new ArrayList<>();
        try(Cursor c=lib.query("SELECT id FROM pending_delete")){while(c.moveToNext())pending.add(c.getLong(0));}
        for(long id:pending){
            try(Cursor c=lib.document(id)){
                if(!c.moveToFirst())continue;
                String tree=Library.str(c,"tree"),item=Library.str(c,"item");
                boolean missing;
                if(tree==null)missing=Files.notExists(lib.file(item).toPath());
                else if(DeviceScan.SOURCE.equals(tree)){
                    File file=new File(item);
                    if(!DeviceScan.active(lib.context)||!file.getParentFile().canRead())continue;
                    missing=Files.notExists(file.toPath());
                }else{
                    try(Cursor file=resolver.query(Uri.parse(item),new String[]{Document.COLUMN_DOCUMENT_ID},null,null,null)){
                        if(file==null)continue;
                        missing=!file.moveToFirst();
                    }
                }
                String[] args={Long.toString(id)};
                lib.db().delete(missing?"docs":"pending_delete","id=?",args);
            }catch(RuntimeException unavailable){/* Recheck when access returns. */}
        }
    }
}
