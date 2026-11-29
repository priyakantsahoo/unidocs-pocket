package app.unidocs.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.util.Base64;
import java.io.*;
import java.security.MessageDigest;
import java.util.concurrent.CancellationException;

/** Checkpointed OCR for camera scans and received PDFs. Only the indexing worker processes queue entries. */
final class PdfOcr {
    static final String CACHE_FILE="received-ocr.tmp";
    private final Library lib;
    PdfOcr(Library lib){this.lib=lib;}

    boolean request(long id){
        SQLiteDatabase db=lib.db();
        db.beginTransaction();
        try(Cursor c=lib.query("SELECT tree FROM docs d WHERE id=? AND format='PDF' AND scan=0 AND available=1 "+
                "AND (coverage=? OR coverage LIKE '%retry OCR%') AND "+Library.INCLUDED,
                Long.toString(id),Extractor.IMAGE_ONLY)){
            if(!c.moveToFirst()||(DeviceScan.SOURCE.equals(c.getString(0))&&!DeviceScan.active(lib.context)))return false;
            db.execSQL("INSERT OR IGNORE INTO pdf_ocr(id) VALUES(?)",new Object[]{id});
            db.setTransactionSuccessful();
            return true;
        }finally{db.endTransaction();}
    }

    long next(){
        try(Cursor c=lib.query("SELECT q.id FROM pdf_ocr q JOIN docs d ON q.id=d.id WHERE d.available=1 AND "+
                Library.INCLUDED+" AND (d.tree IS NOT ? OR ?='1') ORDER BY q.id LIMIT 1",
                DeviceScan.SOURCE,DeviceScan.active(lib.context)?"1":"0")){
            return c.moveToFirst()?c.getLong(0):-1;
        }
    }

    private static String fileDigest(File file)throws Exception{
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){
            byte[] buffer=new byte[32768];
            int n;
            while((n=in.read(buffer))!=-1){Indexer.checkpoint();digest.update(buffer,0,n);}
        }
        return Base64.encodeToString(digest.digest(),Base64.NO_WRAP);
    }

    static boolean reuse(Library lib,long id,File file,String name,String expected)throws Exception{
        if(!expected.equals(fileDigest(file)))return false;
        lib.db().execSQL("UPDATE docs SET coverage=ocr_coverage WHERE id=? AND coverage<>ocr_coverage",new Object[]{id});
        try(Cursor c=lib.query("SELECT name FROM idx WHERE docid=?",Long.toString(id))){
            if(c.moveToFirst()&&!name.equals(c.getString(0))){
                lib.db().execSQL("UPDATE idx SET name=? WHERE docid=?",new Object[]{name,id});
                lib.db().execSQL("UPDATE docs SET rules=0 WHERE id=?",new Object[]{id});
            }
        }
        return true;
    }

    void run(long id){
        // One bounded snapshot also makes non-seekable Android document providers usable with PdfRenderer.
        File snapshot=new File(lib.context.getCacheDir(),CACHE_FILE);
        String key=Long.toString(id);
        try(Cursor c=lib.query("SELECT d.* FROM docs d JOIN pdf_ocr q ON q.id=d.id WHERE d.id=?",key)){
            if(!c.moveToFirst())return;
            String tree=Library.str(c,"tree"),item=Library.str(c,"item"),name=Library.str(c,"name");
            boolean camera=Library.num(c,"scan")==1;
            Extractor.Result result;
            String hash;
            if(camera){
                File pdf=lib.file(item);
                hash=fileDigest(pdf);
                result=recognizeFile(id,hash,pdf,Integer.MAX_VALUE);
                long captured=Library.num(c,"created");
                result.created=captured>0?captured:Library.num(c,"modified");
            }else{
                MessageDigest digest=MessageDigest.getInstance("SHA-256");
                try(InputStream in=tree==null?new FileInputStream(lib.file(item)):
                        DeviceScan.SOURCE.equals(tree)?new FileInputStream(DeviceScan.readable(lib,item)):
                        lib.context.getContentResolver().openInputStream(Uri.parse(item));
                    OutputStream out=new FileOutputStream(snapshot)){
                    Indexer.copy(in,out,Extractor.MAX_FILE,digest);
                }
                hash=Base64.encodeToString(digest.digest(),Base64.NO_WRAP);
                Extractor.Result metadata=Extractor.read(lib.context,Formats.PDF,snapshot,false);
                if(Extractor.IMAGE_ONLY.equals(metadata.coverage)){
                    result=recognizeFile(id,hash,snapshot,300);
                    result.saved=metadata.saved;result.created=metadata.created;
                }else{
                    hash=null;
                    result=metadata;
                }
            }
            Indexer.checkpoint();
            SQLiteDatabase db=lib.db();
            db.beginTransaction();
            try{
                lib.indexed(id,name,result,Classifier.classify(name,result.text));
                db.execSQL("UPDATE docs SET ocr_hash=?,ocr_coverage=? WHERE id=?",new Object[]{hash,hash==null?null:result.coverage,id});
                db.delete("pdf_ocr","id=?",new String[]{key});
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }catch(CancellationException|android.database.sqlite.SQLiteFullException|android.database.sqlite.SQLiteDiskIOException e){
            // Leave the queue and its last committed page available for a later run.
            throw e;
        }catch(Exception e){
            Indexer.checkpoint();
            SQLiteDatabase db=lib.db();
            db.beginTransaction();
            try{
                db.execSQL("UPDATE docs SET coverage=CASE WHEN coverage LIKE 'Partial%' THEN 'Partial scan text · retry OCR' ELSE ? END WHERE id=?",new Object[]{ScanOcr.FAILED,id});
                db.delete("pdf_ocr","id=?",new String[]{key});
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }finally{snapshot.delete();Indexer.notifyUi("");}
    }

    private Extractor.Result recognizeFile(long id,String hash,File file,int pageLimit)throws Exception{
        prepare(id,hash);
        return ScanOcr.withPages(lib.context,file,(count,reader)->recognize(id,count,pageLimit,reader));
    }

    private void prepare(long id,String hash){
        SQLiteDatabase db=lib.db();
        db.beginTransaction();
        try{
            db.execSQL("DELETE FROM pdf_ocr_pages WHERE id=? AND EXISTS(SELECT 1 FROM pdf_ocr WHERE id=? AND digest IS NOT ?)",new Object[]{id,id,hash});
            db.execSQL("UPDATE pdf_ocr SET digest=? WHERE id=?",new Object[]{hash,id});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }

    private Extractor.Result recognize(long id,int count,int pageLimit,ScanOcr.PageText reader){
        StringBuilder text=new StringBuilder();
        int done=0,failed=0;
        try(Cursor c=lib.query("SELECT body,failed FROM pdf_ocr_pages WHERE id=? ORDER BY page",Long.toString(id))){
            while(c.moveToNext()){text.append(c.getString(0));failed+=c.getInt(1);done++;}
        }
        int pages=Math.min(count,pageLimit);
        for(int page=done;page<pages&&text.length()<Extractor.MAX_TEXT;page++){
            Indexer.checkpoint();
            String part="";
            int error=0;
            try{part=reader.read(page).replace('\0',' ').trim();}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new CancellationException();}
            catch(CancellationException e){throw e;}
            catch(Exception e){error=1;}
            Indexer.checkpoint();
            if(!part.isEmpty()&&text.length()>0)part="\n"+part;
            part=part.substring(0,Math.min(part.length(),Extractor.MAX_TEXT+1-text.length()));
            lib.db().execSQL("INSERT INTO pdf_ocr_pages(id,page,body,failed) VALUES(?,?,?,?)",new Object[]{id,page,part,error});
            text.append(part);failed+=error;done++;
            if((page+1)%5==0)Indexer.notifyUi("");
        }
        String coverage;
        if(failed>0)coverage=text.length()==0?ScanOcr.FAILED:"Partial scan text · retry OCR";
        else if(text.length()>Extractor.MAX_TEXT||(text.length()==Extractor.MAX_TEXT&&done<pages))coverage="Partial scan text · index limit";
        else if(count>pages)coverage="Partial scan text · first 300 pages";
        else coverage=text.length()==0?"Filename only · no text recognized":"Filename and scan text";
        if(text.length()>Extractor.MAX_TEXT)text.setLength(Extractor.MAX_TEXT);
        return new Extractor.Result(text.toString(),coverage);
    }
}
