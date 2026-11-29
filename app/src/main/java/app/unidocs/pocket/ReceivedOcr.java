package app.unidocs.pocket;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.util.Base64;
import java.io.*;
import java.security.MessageDigest;
import java.util.concurrent.CancellationException;

/** User-requested OCR for image-only PDFs. Only the indexing worker processes queue entries. */
final class ReceivedOcr {
    static final String CACHE_FILE="received-ocr.tmp";
    private final Library lib;
    ReceivedOcr(Library lib){this.lib=lib;}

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

    static boolean reuse(Library lib,long id,File file,String name,String expected)throws Exception{
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new FileInputStream(file)){
            byte[] buffer=new byte[32768];
            int n;
            while((n=in.read(buffer))!=-1){Indexer.checkpoint();digest.update(buffer,0,n);}
        }
        if(!expected.equals(Base64.encodeToString(digest.digest(),Base64.NO_WRAP)))return false;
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
        try(Cursor c=lib.document(id)){
            if(!c.moveToFirst())return;
            String tree=Library.str(c,"tree"),item=Library.str(c,"item"),name=Library.str(c,"name");
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream in=tree==null?new FileInputStream(lib.file(item)):
                    DeviceScan.SOURCE.equals(tree)?new FileInputStream(DeviceScan.readable(lib,item)):
                    lib.context.getContentResolver().openInputStream(Uri.parse(item));
                OutputStream out=new FileOutputStream(snapshot)){
                Indexer.copy(in,out,Extractor.MAX_FILE,digest);
            }
            String hash=Base64.encodeToString(digest.digest(),Base64.NO_WRAP);
            // Recheck extraction permission and the text layer against the exact bytes being rendered.
            Extractor.Result metadata=Extractor.read(lib.context,Formats.PDF,snapshot,false);
            Extractor.Result result=metadata;
            boolean eligible=Extractor.IMAGE_ONLY.equals(metadata.coverage);
            if(eligible){
                prepare(id,hash);
                result=ScanOcr.withPages(lib.context,snapshot,(count,reader)->recognize(id,count,reader));
                result.saved=metadata.saved;result.created=metadata.created;
            }
            Indexer.checkpoint();
            SQLiteDatabase db=lib.db();
            db.beginTransaction();
            try{
                lib.indexed(id,name,result,Classifier.classify(name,result.text));
                db.execSQL("UPDATE docs SET ocr_hash=?,ocr_coverage=? WHERE id=?",new Object[]{eligible?hash:null,eligible?result.coverage:null,id});
                db.delete("pdf_ocr","id=?",new String[]{key});
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }catch(CancellationException e){throw e;}
        catch(Exception e){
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

    private void prepare(long id,String hash){
        SQLiteDatabase db=lib.db();
        db.beginTransaction();
        try{
            db.execSQL("DELETE FROM pdf_ocr_pages WHERE id=? AND EXISTS(SELECT 1 FROM pdf_ocr WHERE id=? AND digest IS NOT ?)",new Object[]{id,id,hash});
            db.execSQL("UPDATE pdf_ocr SET digest=? WHERE id=?",new Object[]{hash,id});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }

    private Extractor.Result recognize(long id,int count,ScanOcr.PageText reader){
        StringBuilder text=new StringBuilder();
        int done=0,failed=0;
        try(Cursor c=lib.query("SELECT body,failed FROM pdf_ocr_pages WHERE id=? ORDER BY page",Long.toString(id))){
            while(c.moveToNext()){text.append(c.getString(0));failed+=c.getInt(1);done++;}
        }
        int pages=Math.min(count,300);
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
            part=part.substring(0,Math.min(part.length(),Extractor.MAX_TEXT-text.length()));
            lib.db().execSQL("INSERT INTO pdf_ocr_pages(id,page,body,failed) VALUES(?,?,?,?)",new Object[]{id,page,part,error});
            text.append(part);failed+=error;
            if((page+1)%5==0)Indexer.notifyUi("");
        }
        String coverage;
        if(failed>0)coverage=text.length()==0?ScanOcr.FAILED:"Partial scan text · retry OCR";
        else if(text.length()==Extractor.MAX_TEXT)coverage="Partial scan text · index limit";
        else if(count>pages)coverage="Partial scan text · first 300 pages";
        else coverage=text.length()==0?"Filename only · no text recognized":"Filename and scan text";
        return new Extractor.Result(text.toString(),coverage);
    }
}
