package app.unidocs.pocket;

import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

final class DuplicateReview {
    private static boolean queued;
    static synchronized void schedule(Library lib){
        if(queued)return;
        queued=true;
        Indexer.worker.execute(()->{
            boolean yielded=false;
            try{Indexer.worker.maintenance(()->new DuplicateReview(lib).updateFingerprints());}
            catch(IndexWorker.YieldToUser busy){yielded=true;}
            finally{synchronized(DuplicateReview.class){queued=false;}}
            if(yielded)schedule(lib);
        });
    }
    private final Library lib;
    DuplicateReview(Library lib){this.lib=lib;}

    private static final class Copy {
        String digest,location,inode,item;
        long bytes,modified,observedBytes;
        boolean local;
        boolean sameFile(Copy other){
            return location.equals(other.location)||(inode!=null&&inode.equals(other.inode));
        }
    }

    private Copy inspect(long id)throws Exception{
        try(Cursor c=lib.query("SELECT * FROM docs d WHERE id=? AND available=1 AND "+Library.INCLUDED,Long.toString(id))){
            if(!c.moveToFirst())throw new IOException("File is unavailable.");
            String source=Library.str(c,"tree"),item=Library.str(c,"item");
            File local=null;
            Uri uri=null;
            Copy copy=new Copy();
            copy.bytes=Library.num(c,"size");copy.modified=Library.num(c,"modified");copy.item=item;
            if(source==null)local=lib.file(item);
            else if(DeviceScan.SOURCE.equals(source))local=DeviceScan.readable(lib,item);
            else{
                uri=Uri.parse(item);
                copy.location=DocumentsContract.buildDocumentUri(uri.getAuthority(),DocumentsContract.getDocumentId(uri)).toString();
                File mapped=DeviceScan.externalDocument(uri,DeviceScan.volumes(lib.context));
                if(mapped!=null){copy.location=mapped.getCanonicalPath();copy.local=true;}
            }
            if(local!=null){copy.location=local.getCanonicalPath();copy.local=true;}
            ParcelFileDescriptor descriptor=local==null?lib.context.getContentResolver().openFileDescriptor(uri,"r"):
                    ParcelFileDescriptor.open(local,ParcelFileDescriptor.MODE_READ_ONLY);
            if(descriptor==null)throw new IOException("Could not read file.");
            try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(descriptor)){
                try{
                    StructStat stat=Os.fstat(descriptor.getFileDescriptor());
                    if(OsConstants.S_ISREG(stat.st_mode)&&stat.st_ino!=0)copy.inode=stat.st_dev+":"+stat.st_ino;
                }catch(android.system.ErrnoException ignored){/* Some providers expose streams. */}
                MessageDigest digest=MessageDigest.getInstance("SHA-256");
                byte[] buffer=new byte[65536];int n;
                while((n=in.read(buffer))!=-1){Indexer.checkpoint();digest.update(buffer,0,n);copy.observedBytes+=n;}
                copy.digest=android.util.Base64.encodeToString(digest.digest(),android.util.Base64.NO_WRAP);
            }
            return copy;
        }
    }

    // Size is only a prefilter. Read bytes on the indexer worker and cache verified identities.
    void updateFingerprints(){
        // Resolve only the unknown-length entries first. Their measured length is
        // reusable even when the provider never supplies a size or a seekable handle.
        List<Long> unknown=new ArrayList<>();
        try(Cursor c=lib.query("SELECT d.id FROM docs d WHERE size<0 AND measured_size<0 AND available=1 AND coverage<>'Queued' AND "+lib.visible())){
            while(c.moveToNext())unknown.add(c.getLong(0));
        }
        boolean updated=false;
        for(long id:unknown){Indexer.checkpoint();updated|=fingerprint(id);}
        String length="CASE WHEN size<0 THEN measured_size ELSE size END";
        Map<Long,Integer> sizes=new HashMap<>();Map<Long,Long> missing=new LinkedHashMap<>();
        try(Cursor c=lib.query("SELECT d.id,"+length+",f.id FROM docs d LEFT JOIN fingerprints f ON f.id=d.id "+
                "WHERE d.available=1 AND d.coverage<>'Queued' AND "+lib.visible())){
            while(c.moveToNext()){
                long size=c.getLong(1);if(size<0)continue;
                sizes.put(size,sizes.getOrDefault(size,0)+1);
                if(c.isNull(2))missing.put(c.getLong(0),size);
            }
        }
        for(Map.Entry<Long,Long> candidate:missing.entrySet()){
            Indexer.checkpoint();
            if(sizes.get(candidate.getValue())>1)updated|=fingerprint(candidate.getKey());
        }
        if(updated)Indexer.notifyUi("");
    }
    private boolean fingerprint(long id){
        Copy copy;
        try{copy=inspect(id);}
        catch(java.util.concurrent.CancellationException stopped){throw stopped;}
        catch(Exception inaccessible){return false;}
        if(copy.bytes<0)lib.db().execSQL("UPDATE docs SET measured_size=? WHERE id=? AND item=? AND size<0 AND modified=?",
            new Object[]{copy.observedBytes,id,copy.item,copy.modified});
        lib.db().execSQL("INSERT OR REPLACE INTO fingerprints(id,digest,location,inode) "+
            "SELECT id,?,?,? FROM docs WHERE id=? AND available=1 AND coverage<>'Queued' AND size=? AND modified=? AND item=?",
            new Object[]{copy.digest,copy.location,copy.inode,id,copy.bytes,copy.modified,copy.item});
        return true;
    }

    JSONArray groups()throws JSONException{return groups(-1);}
    JSONArray groups(long id)throws JSONException{
        Map<String,JSONArray> groups=new LinkedHashMap<>();
        Set<String> locations=new HashSet<>(),inodes=new HashSet<>();
        try(Cursor c=lib.query("SELECT f.digest,d.id,f.location,f.inode,d.tree FROM fingerprints f JOIN docs d ON d.id=f.id "+
                "WHERE d.available=1 AND f.digest IN (SELECT digest FROM fingerprints GROUP BY digest HAVING count(*)>1) AND "+
                Library.INCLUDED+(id<0?"":" AND f.digest=(SELECT digest FROM fingerprints WHERE id="+id+")")+" ORDER BY d.id")){
            while(c.moveToNext()){
                if(DeviceScan.SOURCE.equals(c.getString(4))&&!DeviceScan.active(lib.context))continue;
                if(!locations.add(c.getString(2))||(!c.isNull(3)&&!inodes.add(c.getString(3))))continue;
                groups.computeIfAbsent(c.getString(0),k->new JSONArray()).put(c.getLong(1));
            }
        }
        JSONArray matches=new JSONArray();
        for(Map.Entry<String,JSONArray> group:groups.entrySet()){
            if(group.getValue().length()>1)matches.put(new JSONObject().put("digest",group.getKey()).put("ids",group.getValue()));
        }
        return matches;
    }

    JSONObject clean(long keep,String digest,JSONArray selected)throws JSONException{
        int deleted=0;JSONArray failures=new JSONArray();FileDeletion deletion=new FileDeletion(lib);
        for(int i=0;i<selected.length();i++){
            JSONObject target=selected.getJSONObject(i);
            try{
                long id=target.getLong("id");
                if(id==keep)throw new IOException("This is the copy you chose to keep.");
                Copy keeper=inspect(keep),candidate=inspect(id);
                if(!digest.equals(keeper.digest)||!digest.equals(candidate.digest)){
                    lib.db().execSQL("DELETE FROM fingerprints WHERE id IN (?,?)",new Object[]{id,keep});
                    throw new IOException("Contents changed. The linked copies will be checked again.");
                }
                if(keeper.sameFile(candidate))throw new IOException("Both entries point to the same file.");
                if(!(keeper.local&&candidate.local)&&(keeper.inode==null||candidate.inode==null))
                    throw new IOException("The storage provider could not confirm two distinct files.");
                JSONObject result=deletion.delete(new JSONArray().put(target));
                deleted+=result.getInt("deleted");
                JSONArray errors=result.getJSONArray("failures");
                for(int j=0;j<errors.length();j++)failures.put(errors.get(j));
            }catch(Exception e){
                failures.put(new JSONObject().put("name",target.optString("name","Document")).put("reason",e instanceof IOException?e.getMessage():"Could not verify both copies."));
            }
        }
        return new JSONObject().put("deleted",deleted).put("failures",failures);
    }
}
