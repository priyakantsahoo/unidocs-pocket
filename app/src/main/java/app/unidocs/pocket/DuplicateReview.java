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
    private final Library lib;
    DuplicateReview(Library lib){this.lib=lib;}

    private static final class Copy {
        String digest,location,inode;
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
                while((n=in.read(buffer))!=-1){Indexer.checkpoint();digest.update(buffer,0,n);}
                copy.digest=android.util.Base64.encodeToString(digest.digest(),android.util.Base64.NO_WRAP);
            }
            return copy;
        }
    }

    JSONObject scan()throws JSONException{
        List<Long> ids=new ArrayList<>();
        Map<Long,Integer> sizes=new HashMap<>();
        List<Long> lengths=new ArrayList<>();
        try(Cursor c=lib.query("SELECT id,size,tree FROM docs d WHERE available=1 AND "+Library.INCLUDED+" ORDER BY id")){
            while(c.moveToNext()){
                if(DeviceScan.SOURCE.equals(c.getString(2))&&!DeviceScan.active(lib.context))continue;
                long length=c.getLong(1);sizes.put(length,sizes.getOrDefault(length,0)+1);
                lengths.add(length);ids.add(c.getLong(0));
            }
        }
        Map<String,JSONArray> groups=new LinkedHashMap<>();
        Set<String> locations=new HashSet<>(),inodes=new HashSet<>();
        int skipped=0;
        for(int i=0;i<ids.size();i++){
            Indexer.checkpoint();
            if(!sizes.containsKey(-1L)&&sizes.get(lengths.get(i))<2)continue;
            try{
                Copy copy=inspect(ids.get(i));
                if(!locations.add(copy.location)||(copy.inode!=null&&!inodes.add(copy.inode)))continue;
                groups.computeIfAbsent(copy.digest,k->new JSONArray()).put(ids.get(i).longValue());
            }catch(java.util.concurrent.CancellationException stopped){throw stopped;}
            catch(Exception unreadable){skipped++;}
        }
        JSONArray matches=new JSONArray();
        for(Map.Entry<String,JSONArray> group:groups.entrySet()){
            if(group.getValue().length()>1)matches.put(new JSONObject().put("digest",group.getKey()).put("ids",group.getValue()));
        }
        return new JSONObject().put("groups",matches).put("skipped",skipped);
    }

    JSONObject clean(long keep,String digest,JSONArray selected)throws JSONException{
        int deleted=0;JSONArray failures=new JSONArray();FileDeletion deletion=new FileDeletion(lib);
        for(int i=0;i<selected.length();i++){
            JSONObject target=selected.getJSONObject(i);
            try{
                long id=target.getLong("id");
                if(id==keep)throw new IOException("This is the copy you chose to keep.");
                Copy keeper=inspect(keep),candidate=inspect(id);
                if(!digest.equals(keeper.digest)||!digest.equals(candidate.digest))throw new IOException("Contents changed. Scan for duplicates again.");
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
