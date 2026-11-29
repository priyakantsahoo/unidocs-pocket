package app.unidocs.pocket;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.*;
import java.util.*;

public final class InboxProvider extends DocumentsProvider {
    static final String AUTH="app.unidocs.pocket.inbox";
    private static final String ROOT="inbox";
    private static final String[] ROOT_COLS={Root.COLUMN_ROOT_ID,Root.COLUMN_DOCUMENT_ID,Root.COLUMN_TITLE,Root.COLUMN_FLAGS,Root.COLUMN_ICON,Root.COLUMN_MIME_TYPES};
    private static final String[] DOC_COLS={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE,Document.COLUMN_LAST_MODIFIED,Document.COLUMN_FLAGS};
    private Library lib;
    public boolean onCreate(){lib=Library.get(getContext());return true;}
    private static void add(MatrixCursor cursor,Map<String,Object> values){
        MatrixCursor.RowBuilder row=cursor.newRow();for(String key:cursor.getColumnNames())row.add(values.get(key));
    }
    public Cursor queryRoots(String[] projection){
        MatrixCursor cursor=new MatrixCursor(projection==null?ROOT_COLS:projection);
        Map<String,Object> row=new HashMap<>();
        row.put(Root.COLUMN_ROOT_ID,ROOT);row.put(Root.COLUMN_DOCUMENT_ID,ROOT);row.put(Root.COLUMN_TITLE,"Unidocs Pocket");
        row.put(Root.COLUMN_FLAGS,Root.FLAG_SUPPORTS_CREATE|Root.FLAG_LOCAL_ONLY);row.put(Root.COLUMN_ICON,R.drawable.ic_pocket);
        ArrayList<String> mimes=new ArrayList<>();for(Formats f:Formats.values())mimes.add(f.mime);
        row.put(Root.COLUMN_MIME_TYPES,String.join("\n",mimes));add(cursor,row);return cursor;
    }
    private void append(MatrixCursor cursor,String id,Cursor doc){
        Map<String,Object> row=new HashMap<>();row.put(Document.COLUMN_DOCUMENT_ID,id);
        if(ROOT.equals(id)){
            row.put(Document.COLUMN_DISPLAY_NAME,"Pocket inbox");row.put(Document.COLUMN_MIME_TYPE,Document.MIME_TYPE_DIR);
            row.put(Document.COLUMN_FLAGS,Document.FLAG_DIR_SUPPORTS_CREATE);
        }else{
            row.put(Document.COLUMN_DISPLAY_NAME,Library.str(doc,"name"));
            boolean archived="TXT".equals(Library.str(doc,"format"));
            row.put(Document.COLUMN_MIME_TYPE,archived?"text/plain":Formats.valueOf(Library.str(doc,"format")).mime);
            row.put(Document.COLUMN_SIZE,Library.num(doc,"size"));long modified=Library.num(doc,"modified");row.put(Document.COLUMN_LAST_MODIFIED,modified>0?modified:null);
            row.put(Document.COLUMN_FLAGS,!archived&&Library.str(doc,"tree")==null?Document.FLAG_SUPPORTS_WRITE:0);
        }
        add(cursor,row);
    }
    private Cursor accessible(String id)throws FileNotFoundException{
        long number;try{number=Long.parseLong(id);}catch(NumberFormatException e){throw new FileNotFoundException();}
        Cursor doc=lib.document(number);
        if(!doc.moveToFirst()){
            doc.close();
            doc=lib.query("SELECT *,NULL AS tree,'TXT' AS format FROM archived_text WHERE id=?",id);
        }
        if(!doc.moveToFirst()||(Library.str(doc,"tree")!=null&&!(DeviceScan.SOURCE.equals(Library.str(doc,"tree"))&&DeviceScan.active(lib.context)))){doc.close();throw new FileNotFoundException();}
        return doc;
    }
    public Cursor queryDocument(String id,String[] projection)throws FileNotFoundException{
        MatrixCursor cursor=new MatrixCursor(projection==null?DOC_COLS:projection);
        if(ROOT.equals(id))append(cursor,id,null);else try(Cursor c=accessible(id)){append(cursor,id,c);}
        return cursor;
    }
    public Cursor queryChildDocuments(String parent,String[] projection,String sortOrder)throws FileNotFoundException{
        if(!ROOT.equals(parent))throw new FileNotFoundException();
        MatrixCursor cursor=new MatrixCursor(projection==null?DOC_COLS:projection);
        try(Cursor c=lib.query("SELECT id,name,size,modified,tree,format FROM docs WHERE tree IS NULL UNION ALL SELECT id,name,size,modified,NULL,'TXT' FROM archived_text ORDER BY name COLLATE NOCASE")){
            while(c.moveToNext())append(cursor,Library.str(c,"id"),c);
        }
        cursor.setNotificationUri(getContext().getContentResolver(),DocumentsContract.buildChildDocumentsUri(AUTH,ROOT));return cursor;
    }
    public boolean isChildDocument(String parent,String child){
        if(!ROOT.equals(parent)||ROOT.equals(child))return false;
        try(Cursor c=accessible(child)){return Library.str(c,"tree")==null;}catch(FileNotFoundException e){return false;}
    }
    static void notifyInbox(Library lib){
        lib.context.getContentResolver().notifyChange(DocumentsContract.buildChildDocumentsUri(AUTH,ROOT),null);
    }
    public String createDocument(String parent,String mime,String name)throws FileNotFoundException{
        Formats format=Formats.detect(name,mime);
        if(!ROOT.equals(parent)||format==null||Document.MIME_TYPE_DIR.equals(mime))throw new FileNotFoundException("Unsupported document type");
        String key=UUID.randomUUID().toString();File f=lib.file(key);
        try{if(!f.createNewFile())throw new IOException();}catch(IOException e){throw new FileNotFoundException("Cannot create file");}
        try{
            long id=lib.insert(key,null,name,format,0,System.currentTimeMillis(),null);notifyInbox(lib);return Long.toString(id);
        }catch(RuntimeException e){f.delete();throw e;}
    }
    public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal)throws FileNotFoundException{
        try(Cursor c=accessible(id)){
            if(DeviceScan.SOURCE.equals(Library.str(c,"tree"))){
                if(!"r".equals(mode))throw new FileNotFoundException("Device documents are read-only");
                try{return ParcelFileDescriptor.open(DeviceScan.readable(lib,Library.str(c,"item")),ParcelFileDescriptor.MODE_READ_ONLY);}
                catch(IOException e){throw new FileNotFoundException("Device document unavailable");}
            }
            File file=lib.file(Library.str(c,"item"));int flags=ParcelFileDescriptor.parseMode(mode);
            if("r".equals(mode))return ParcelFileDescriptor.open(file,flags);
            if("TXT".equals(Library.str(c,"format")))throw new FileNotFoundException("Archived text copies are read-only");
            lib.db().execSQL("UPDATE docs SET coverage='Queued',hash=NULL WHERE id=?",new Object[]{id});
            try{return ParcelFileDescriptor.open(file,flags,new Handler(Looper.getMainLooper()),err->Indexer.worker.execute(()->{
                lib.db().execSQL("UPDATE docs SET coverage='Queued',size=?,modified=? WHERE id=?",new Object[]{file.length(),file.lastModified(),id});
                new Indexer(getContext()).index(Long.parseLong(id));new DuplicateReview(lib).updateFingerprints();notifyInbox(lib);Indexer.notifyUi("");
            }));}catch(IOException e){throw new FileNotFoundException("Cannot open document for writing");}
        }
    }
}
