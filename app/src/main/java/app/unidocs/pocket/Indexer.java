package app.unidocs.pocket;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

final class Indexer {
    static final IndexWorker worker=new IndexWorker();
    // Only copy the scan and commit its catalog entry here. OCR and source walks share worker.
    static final ExecutorService scanWrites=Executors.newSingleThreadExecutor();
    interface Listener {void changed(String message);default void sourceStatus(){}}
    static volatile Listener listener;
    static void notifyUi(String message){Listener current=listener;if(current!=null)current.changed(message);}
    final Library lib; final ContentResolver resolver;
    Indexer(Context c){lib=Library.get(c);resolver=c.getContentResolver();}
    static long copy(InputStream in,OutputStream out,long limit,MessageDigest digest)throws IOException{
        if(in==null||out==null)throw new IOException("Cannot open file");
        byte[] buf=new byte[32768];long size=0;int n;
        while((n=in.read(buf))!=-1){
            checkpoint();size+=n;if(size>limit)throw new IOException("File exceeds text indexing limit");
            out.write(buf,0,n);if(digest!=null)digest.update(buf,0,n);
        }
        return size;
    }
    String importFile(Uri uri)throws Exception{
        if(!"content".equals(uri.getScheme()))throw new IOException("Choose a document from the system picker");
        String name=null;
        try(Cursor c=resolver.query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null)){if(c!=null&&c.moveToFirst())name=c.getString(0);}
        if(name==null)name="Document";
        Formats format=Formats.detect(name,resolver.getType(uri));
        if(format==null)throw new IOException("Unsupported file type");
        try(InputStream in=resolver.openInputStream(uri)){return importStream(name,format,in,sourceModified(uri));}
    }
    String importStream(String name,Formats format,InputStream in)throws Exception{
        return importStream(name,format,in,0);
    }
    private long sourceModified(Uri uri){
        try(Cursor c=resolver.query(uri,null,null,null)){
            if(c!=null&&c.moveToFirst()){
                int ms=c.getColumnIndex(Document.COLUMN_LAST_MODIFIED);
                if(ms>=0&&!c.isNull(ms)&&c.getLong(ms)>0)return c.getLong(ms);
                int seconds=c.getColumnIndex(android.provider.MediaStore.MediaColumns.DATE_MODIFIED);
                if(seconds>=0&&!c.isNull(seconds)&&c.getLong(seconds)>0)return Math.multiplyExact(c.getLong(seconds),1000L);
            }
        }catch(RuntimeException ignored){/* Some share providers expose only a filename. */}
        return 0;
    }
    String importStream(String name,Formats format,InputStream in,long modified)throws Exception{
        StoredImport stored=storeImport(name,format,in,modified,null,false);
        if(stored.existing)return "Already in Pocket";
        notifyUi("");
        index(stored.id);
        return "Saved to Pocket";
    }

    // An empty folder means Unfiled. A null folder is an ordinary import.
    long saveScan(String name,InputStream in,long captured,String folder,boolean createFolder)throws Exception{
        return storeImport(pdfName(name),Formats.PDF,in,captured,Objects.requireNonNull(folder),createFolder).id;
    }

    void finishScanInBackground(long id){
        AutoIndexJob.onOcrRequested(lib);
        worker.execute(()->{
            try{
                worker.maintenance(()->{
                    try(Cursor c=lib.query("SELECT 1 FROM docs WHERE id=? AND coverage='Queued'",Long.toString(id))){
                        if(c.moveToFirst())index(id);
                    }
                    new DuplicateReview(lib).updateFingerprints();
                });
            }catch(IndexWorker.YieldToUser busy){
                // OCR checkpoints and its persisted job survive the foreground handoff.
                AutoIndexJob.onOcrRequested(lib);
            }catch(RuntimeException error){notifyUi("PDF saved. Refresh the library to finish indexing.");}
            finally{notifyUi("");}
        });
    }

    static String pdfName(String input){
        String base=input.trim().replaceFirst("(?i)(?:\\.pdf)+$","").trim();
        if(base.isEmpty()||base.matches("\\.+")||base.contains("/")||base.contains("\\")||
                base.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Enter a file name without path separators.");
        return base+".pdf";
    }

    private record StoredImport(long id,boolean existing){}

    private StoredImport storeImport(String name,Formats format,InputStream in,long modified,String folder,boolean createFolder)throws Exception{
        String key=UUID.randomUUID().toString();
        File file=lib.file(key);
        boolean keepFile=false;
        try{
            MessageDigest sha=MessageDigest.getInstance("SHA-256");long size;
            try(OutputStream out=new FileOutputStream(file)){size=copy(in,out,Long.MAX_VALUE,sha);}
            StringBuilder hex=new StringBuilder();
            for(byte b:sha.digest())hex.append(String.format(Locale.ROOT,"%02x",b));
            String hash=hex.toString();
            boolean scan=folder!=null;
            lib.db().beginTransaction();
            StoredImport stored;
            try{
                long id;
                if(scan){
                    try(Cursor c=lib.query("SELECT id FROM docs WHERE hash=? AND name=? AND tree IS NULL AND id NOT IN (SELECT id FROM pending_delete) LIMIT 1",hash,name)){
                        id=c.moveToFirst()?c.getLong(0):-1;
                    }
                }else id=lib.idFor("hash",hash);
                boolean existing=id!=-1;
                if(!existing)id=lib.insert(key,null,name,format,size,modified,hash);
                else if(modified>0)lib.db().execSQL("UPDATE docs SET modified=? WHERE id=? AND modified=0",new Object[]{modified,id});
                if(scan){
                    lib.db().execSQL("UPDATE docs SET scan=1,created=CASE WHEN created>0 THEN created ELSE ? END,coverage='Queued' WHERE id=? AND scan=0",new Object[]{modified,id});
                    lib.queueCameraOcr(id);
                    if(!folder.isEmpty())lib.fileScan(id,folder,createFolder);
                }
                stored=new StoredImport(id,existing);
                lib.db().setTransactionSuccessful();
            }finally{lib.db().endTransaction();}
            keepFile=!stored.existing;
            return stored;
        }finally{if(!keepFile)file.delete();}
    }
    void index(long id){index(id,false);}
    private void index(long id,boolean datesOnly){
        File temporary=null;
        try(Cursor c=lib.document(id)){
            if(!c.moveToFirst())return;
            String name=Library.str(c,"name"), item=Library.str(c,"item");
            Formats format=Formats.valueOf(Library.str(c,"format"));
            Extractor.Result result;
            if(Library.num(c,"scan")==1&&!datesOnly){
                // Also handles scans left queued by versions that predate page checkpoints.
                lib.queueCameraOcr(id);
                new PdfOcr(lib).run(id);
                return;
            }else if(Library.num(c,"size")>Extractor.MAX_FILE)result=new Extractor.Result("","Filename only · over 64 MB");
            else{
                File file;
                if(Library.str(c,"tree")==null)file=lib.file(item);
                else if(DeviceScan.SOURCE.equals(Library.str(c,"tree")))file=DeviceScan.readable(lib,item);
                else{
                    temporary=File.createTempFile("index-",".tmp",lib.context.getCacheDir());file=temporary;
                    try(InputStream in=resolver.openInputStream(Uri.parse(item));OutputStream out=new FileOutputStream(file)){
                        long length=copy(in,out,Extractor.MAX_FILE,null);
                        if(Library.num(c,"size")<0)lib.db().execSQL("UPDATE docs SET measured_size=? WHERE id=?",new Object[]{length,id});
                    }
                }
                if(!datesOnly&&Library.str(c,"ocr_hash")!=null&&PdfOcr.reuse(lib,id,file,name,Library.str(c,"ocr_hash")))return;
                result=Extractor.read(lib.context,format,file,datesOnly);
            }
            if(datesOnly){lib.saveDates(id,result);return;}
            lib.db().execSQL("UPDATE docs SET ocr_hash=NULL,ocr_coverage=NULL WHERE id=? AND ocr_hash IS NOT NULL",new Object[]{id});
            lib.indexed(id,name,result,Classifier.classify(name,result.text));
        }catch(java.util.concurrent.CancellationException|android.database.sqlite.SQLiteFullException|android.database.sqlite.SQLiteDiskIOException interrupted){throw interrupted;}
        catch(Exception e){
            if(datesOnly)return;
            lib.db().execSQL("UPDATE docs SET ocr_hash=NULL,ocr_coverage=NULL WHERE id=? AND ocr_hash IS NOT NULL",new Object[]{id});
            try(Cursor c=lib.document(id)){if(c.moveToFirst())lib.indexed(id,Library.str(c,"name"),new Extractor.Result("","Filename only · could not read file"),Classifier.classify(Library.str(c,"name"),""));}
        }finally{if(temporary!=null)temporary.delete();}
    }
    static void checkpoint(){
        worker.yieldIfNeeded();
        if(Thread.currentThread().isInterrupted())throw new java.util.concurrent.CancellationException();
    }
    void resume(){
        new File(lib.context.getCacheDir(),PdfOcr.CACHE_FILE).delete();
        new FileDeletion(lib).recover();
        lib.updateClassification();
        List<Long> ids=new ArrayList<>();
        try(Cursor c=lib.query("SELECT id FROM docs d WHERE coverage='Queued' AND available=1 AND "+Library.INCLUDED)){while(c.moveToNext())ids.add(c.getLong(0));}
        for(long id:ids){checkpoint();index(id);}
        if(!ids.isEmpty())notifyUi("");
        ids.clear();
        try(Cursor c=lib.query("SELECT id FROM docs d WHERE saved IS NULL AND available=1 AND "+Library.INCLUDED)){while(c.moveToNext())ids.add(c.getLong(0));}
        int count=0;
        for(long id:ids){
            checkpoint();index(id,true);
            if(++count%25==0)notifyUi("");
        }
        if(!ids.isEmpty())notifyUi("");
    }
    void connect(Uri tree){
        if(InboxProvider.AUTH.equals(tree.getAuthority()))throw new IllegalArgumentException("The Pocket inbox is already in your library");
        String root=DocumentsContract.getTreeDocumentId(tree);
        String name=root;
        Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,root);
        try(Cursor c=resolver.query(uri,new String[]{Document.COLUMN_DISPLAY_NAME},null,null)){if(c!=null&&c.moveToFirst())name=c.getString(0);}
        lib.db().execSQL("INSERT OR IGNORE INTO sources(uri,name,status) VALUES(?,?,'Connected')",new Object[]{tree.toString(),name});
        AutoIndexJob.configure(lib);
        scan(tree);
        new DuplicateReview(lib).updateFingerprints();
    }
    void publishChanges(){if(changed){changed=false;notifyUi("");}}
    static void notifyStatus(){Listener current=listener;if(current!=null)current.sourceStatus();}
    void refresh(){
        List<Uri> trees=new ArrayList<>();
        try(Cursor c=lib.query("SELECT uri FROM sources WHERE uri<>?",DeviceScan.SOURCE)){while(c.moveToNext())trees.add(Uri.parse(c.getString(0)));}
        for(Uri tree:trees)scan(tree);
        new DeviceScan(this).scan();
        new DuplicateReview(lib).updateFingerprints();
    }
    void markMissing(String source,Set<Long> found){
        try(Cursor c=lib.query("SELECT id FROM docs WHERE available=1 AND tree=?",source)){
            while(c.moveToNext())if(!found.contains(c.getLong(0))){lib.db().execSQL("UPDATE docs SET available=0 WHERE id=?",new Object[]{c.getLong(0)});changed=true;}
        }
    }
    private void promoteToFolder(File physical,Uri item,String source){
        long id=lib.idFor("item",physical.getPath());
        if(id>=0&&lib.idFor("item",item.toString())<0)
            lib.db().execSQL("UPDATE docs SET item=?,tree=? WHERE id=? AND tree=?",new Object[]{item.toString(),source,id,DeviceScan.SOURCE});
    }
    boolean changed,verifyUnknown;
    long link(String item,String source,String name,Formats format,long size,long modified,String directory,String label){
        long id=lib.idFor("item",item);
        if(id<0)id=lib.insert(item,source,name,format,size,modified,null,directory,label);
        else{
            try(Cursor old=lib.document(id)){
                old.moveToFirst();
                if(!directory.equals(Library.str(old,"directory"))||!label.equals(Library.str(old,"directory_label"))){setDirectory(id,directory,label);changed=true;}
                long age=System.currentTimeMillis()-Library.num(old,"verified_at");
                boolean recentProbe=!verifyUnknown&&age>=0&&age<java.util.concurrent.TimeUnit.HOURS.toMillis(1);
                if((modified!=0||recentProbe)&&modified==Library.num(old,"modified")&&size==Library.num(old,"size")&&name.equals(Library.str(old,"name"))
                    &&Library.num(old,"available")==1&&!"Queued".equals(Library.str(old,"coverage")))return id;
            }
            lib.db().execSQL("UPDATE docs SET available=1,name=?,name_key=?,format=?,size=?,modified=?,measured_size=-1,coverage='Queued' WHERE id=?",new Object[]{name,Library.nameKey(name),format.name(),size,modified,id});
        }
        index(id);
        if(modified==0)lib.db().execSQL("UPDATE docs SET verified_at=? WHERE id=?",new Object[]{System.currentTimeMillis(),id});
        changed=true;
        return id;
    }
    private void setDirectory(long id,String key,String label){
        lib.db().execSQL("UPDATE docs SET directory=?,directory_label=? WHERE id=?",new Object[]{key,label,id});
    }
    private static final class Folder {
        final String id,key,label;
        Folder(String id,String key,String label){this.id=id;this.key=key;this.label=label;}
    }
    void scan(Uri tree){
        String source=tree.toString();
        Map<String,File> volumes=DeviceScan.volumes(lib.context);
        Set<Long> found=new HashSet<>();
        ArrayDeque<Folder> queue=new ArrayDeque<>();Set<String> visited=new HashSet<>();
        Set<String> ignored=lib.exclusions();
        String root=DocumentsContract.getTreeDocumentId(tree),rootLabel=root;
        try(Cursor c=lib.query("SELECT name FROM sources WHERE uri=?",source)){if(c.moveToFirst())rootLabel=c.getString(0);}
        queue.add(new Folder(root,source+"/",rootLabel));
        String status;
        try{
            lib.db().execSQL("UPDATE sources SET status='Scanning…' WHERE uri=?",new Object[]{source});notifyStatus();
            String[] fields={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED};
            while(!queue.isEmpty()){
                checkpoint();
                Folder folder=queue.remove();
                String dir=folder.id;if(!visited.add(dir))continue;
                File physicalDir=DeviceScan.externalDocument(DocumentsContract.buildDocumentUriUsingTree(tree,dir),volumes);
                String directory=physicalDir==null?folder.key:physicalDir.getPath()+"/";
                String label=physicalDir==null?folder.label:physicalDir.getPath();
                if(Library.excluded(directory,ignored))continue;
                Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,dir);
                try(Cursor c=resolver.query(children,fields,null,null)){
                    if(c==null)throw new IOException();
                    while(c.moveToNext()){
                        checkpoint();
                        String child=c.getString(0), name=c.getString(1),mime=c.getString(2);
                        if(Document.MIME_TYPE_DIR.equals(mime)){queue.add(new Folder(child,folder.key+Uri.encode(child)+"/",folder.label+"/"+(name==null?child:name)));continue;}
                        if(name==null)continue;
                        Formats format=Formats.detect(name,mime);if(format==null)continue;
                        Uri item=DocumentsContract.buildDocumentUriUsingTree(tree,child);
                        long size=c.isNull(3)?-1:c.getLong(3),modified=c.getLong(4);
                        File physical=DeviceScan.externalDocument(item,volumes);
                        if(physical!=null)promoteToFolder(physical,item,source);
                        long id=link(item.toString(),source,name,format,size,modified,directory,label);
                        found.add(id);
                        if(found.size()%20==0)publishChanges();
                    }
                    if(c.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING))throw new IOException();
                }
            }
            markMissing(source,found);
            status="Scanned "+found.size()+" files · "+java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new Date());
        }catch(java.util.concurrent.CancellationException stopped){throw stopped;}catch(SecurityException e){
            status="Access lost · connect this folder again";
            lib.db().execSQL("UPDATE docs SET available=0 WHERE tree=?",new Object[]{source});
        }catch(Exception e){status="Incomplete scan · tap Refresh to retry";}
        lib.db().execSQL("UPDATE sources SET status=? WHERE uri=?",new Object[]{status,source});publishChanges();notifyStatus();
    }
}
