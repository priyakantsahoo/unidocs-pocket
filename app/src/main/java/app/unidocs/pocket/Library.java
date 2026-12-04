package app.unidocs.pocket;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import org.json.*;
import java.io.File;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Library extends SQLiteOpenHelper {
    private static Library instance;
    final Context context;
    static synchronized Library get(Context context){
        if(instance==null)instance=new Library(context.getApplicationContext());
        return instance;
    }
    private Library(Context context){super(context,"pocket.db",null,12);this.context=context;setWriteAheadLoggingEnabled(true);}
    public void onConfigure(SQLiteDatabase db){db.setForeignKeyConstraintsEnabled(true);}
    public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE sources(uri TEXT PRIMARY KEY,name TEXT NOT NULL,status TEXT NOT NULL)");
        db.execSQL("CREATE TABLE docs(id INTEGER PRIMARY KEY AUTOINCREMENT,item TEXT NOT NULL UNIQUE,tree TEXT REFERENCES sources(uri) ON DELETE CASCADE,name TEXT NOT NULL,format TEXT NOT NULL,size INTEGER NOT NULL,modified INTEGER NOT NULL,added INTEGER NOT NULL,hash TEXT,coverage TEXT NOT NULL DEFAULT 'Queued',label TEXT NOT NULL DEFAULT '',reason TEXT NOT NULL DEFAULT '',suggestion TEXT NOT NULL DEFAULT '',override TEXT,rules INTEGER NOT NULL DEFAULT 0,available INTEGER NOT NULL DEFAULT 1,favorite INTEGER NOT NULL DEFAULT 0,last_opened INTEGER NOT NULL DEFAULT 0,saved INTEGER DEFAULT 0,created INTEGER NOT NULL DEFAULT 0,scan INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX inbox_hash ON docs(hash)");
        db.execSQL("CREATE VIRTUAL TABLE idx USING fts4(name,body,label,tokenize=unicode61)");
        db.execSQL("CREATE TRIGGER clear_index AFTER DELETE ON docs BEGIN DELETE FROM idx WHERE docid=old.id; END");
        db.execSQL("CREATE TABLE folders(name TEXT PRIMARY KEY COLLATE NOCASE)");
        db.execSQL("CREATE TABLE members(id INTEGER REFERENCES docs ON DELETE CASCADE,folder TEXT COLLATE NOCASE REFERENCES folders(name) ON DELETE CASCADE ON UPDATE CASCADE,PRIMARY KEY(id,folder))");
        createBulkIndexes(db);
        createTextArchive(db);
        createInboxReview(db);
        createFingerprints(db);
        createPdfOcr(db);
        addListIndexes(db);
        addVerification(db);
    }
    private void createPdfOcr(SQLiteDatabase db){
        db.execSQL("ALTER TABLE docs ADD COLUMN ocr_hash TEXT");
        db.execSQL("ALTER TABLE docs ADD COLUMN ocr_coverage TEXT");
        db.execSQL("CREATE TABLE pdf_ocr(id INTEGER PRIMARY KEY REFERENCES docs ON DELETE CASCADE,digest TEXT)");
        db.execSQL("CREATE TABLE pdf_ocr_pages(id INTEGER REFERENCES pdf_ocr ON DELETE CASCADE,page INTEGER,body TEXT NOT NULL,failed INTEGER NOT NULL,PRIMARY KEY(id,page))");
    }
    private void createFingerprints(SQLiteDatabase db){
        db.execSQL("CREATE TABLE fingerprints(id INTEGER PRIMARY KEY REFERENCES docs ON DELETE CASCADE,digest TEXT NOT NULL,location TEXT NOT NULL,inode TEXT)");
        db.execSQL("CREATE INDEX fingerprint_digest ON fingerprints(digest)");
        db.execSQL("CREATE TRIGGER invalidate_fingerprint AFTER UPDATE OF item,tree,available,size,modified,coverage ON docs "+
            "WHEN NEW.item<>OLD.item OR NEW.tree IS NOT OLD.tree OR NEW.available<>OLD.available OR NEW.size<>OLD.size "+
            "OR NEW.modified<>OLD.modified OR NEW.coverage='Queued' BEGIN DELETE FROM fingerprints WHERE id=NEW.id; END");
    }
    private void createInboxReview(SQLiteDatabase db){
        db.execSQL("ALTER TABLE docs ADD COLUMN reviewed INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE docs ADD COLUMN directory TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE docs ADD COLUMN directory_label TEXT NOT NULL DEFAULT ''");
        db.execSQL("CREATE TABLE excluded(directory TEXT PRIMARY KEY,label TEXT NOT NULL)");
    }
    // Folder keys end in a slash, so siblings with a shared name prefix stay independent.
    static final String INCLUDED="NOT EXISTS (SELECT 1 FROM excluded e WHERE instr(d.directory,e.directory)=1)";
    Set<String> exclusions(){
        Set<String> keys=new HashSet<>();
        try(Cursor c=query("SELECT directory FROM excluded")){while(c.moveToNext())keys.add(c.getString(0));}
        return keys;
    }
    static boolean excluded(String directory,Set<String> exclusions){
        for(String key:exclusions)if(directory.startsWith(key))return true;
        return false;
    }
    void ignoreFolder(long document){
        db().execSQL("INSERT OR IGNORE INTO excluded SELECT directory,directory_label FROM docs WHERE id=? AND directory<>''",new Object[]{document});
    }
    void reviewed(JSONArray ids)throws JSONException{
        SQLiteDatabase db=db();db.beginTransaction();
        try{
            for(int i=0;i<ids.length();i++)db.execSQL("UPDATE docs SET reviewed=1 WHERE id=?",new Object[]{ids.getLong(i)});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    private void createTextArchive(SQLiteDatabase db){
        db.execSQL("CREATE TABLE archived_text(id INTEGER PRIMARY KEY,item TEXT NOT NULL,name TEXT NOT NULL,size INTEGER NOT NULL,modified INTEGER NOT NULL)");
    }
    private void createBulkIndexes(SQLiteDatabase db){
        db.execSQL("CREATE INDEX unclassified_revision ON docs(id) WHERE rules=0 AND coverage<>'Queued'");
        db.execSQL("CREATE TABLE pending_delete(id INTEGER PRIMARY KEY REFERENCES docs ON DELETE CASCADE)");
    }
    public void onUpgrade(SQLiteDatabase db,int from,int to){
        if(from<2 && to>=2){
            db.execSQL("ALTER TABLE docs ADD COLUMN rules INTEGER NOT NULL DEFAULT 0");
            createBulkIndexes(db);
        }
        if(from<3 && to>=3){
            createTextArchive(db);
            // Keep imported copies accessible under their existing Android document IDs.
            db.execSQL("INSERT INTO archived_text SELECT id,item,name,size,modified FROM docs WHERE tree IS NULL AND format='TXT'");
            db.execSQL("DELETE FROM docs WHERE format='TXT'");
        }
        if(from<4 && to>=4){
            db.execSQL("ALTER TABLE docs ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE docs ADD COLUMN last_opened INTEGER NOT NULL DEFAULT 0");
        }
        if(from<5 && to>=5){
            db.execSQL("ALTER TABLE docs ADD COLUMN saved INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE docs ADD COLUMN created INTEGER NOT NULL DEFAULT 0");
            // Older immutable inbox imports stored the time of copying in modified.
            db.execSQL("UPDATE docs SET modified=0 WHERE tree IS NULL AND hash IS NOT NULL");
            db.execSQL("UPDATE docs SET saved=NULL WHERE format IN ('PDF','DOCX','XLSX','PPTX')");
        }
        if(from<6 && to>=6){
            createInboxReview(db);
            db.execSQL("UPDATE docs SET reviewed=1");
        }
        if(from<7 && to>=7){
            db.execSQL("ALTER TABLE docs ADD COLUMN suggestion TEXT NOT NULL DEFAULT ''");
            db.execSQL("UPDATE docs SET rules=0,reason=''");
        }
        if(from<8 && to>=8)createFingerprints(db);
        if(from<9 && to>=9)db.execSQL("ALTER TABLE docs ADD COLUMN scan INTEGER NOT NULL DEFAULT 0");
        if(from<10 && to>=10)createPdfOcr(db);
        if(from<11 && to>=11)addListIndexes(db);
        if(from<12 && to>=12)addVerification(db);
    }
    private static final ThreadLocal<android.icu.text.RuleBasedCollator> NAMES=ThreadLocal.withInitial(()->{
        android.icu.text.RuleBasedCollator collator=(android.icu.text.RuleBasedCollator)android.icu.text.Collator.getInstance();
        collator.setNumericCollation(true);
        collator.setStrength(android.icu.text.Collator.PRIMARY);
        return collator;
    });
    private void addVerification(SQLiteDatabase db){
        db.execSQL("ALTER TABLE docs ADD COLUMN verified_at INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE docs ADD COLUMN measured_size INTEGER NOT NULL DEFAULT -1");
    }
    static byte[] nameKey(String name){return NAMES.get().getCollationKey(name).toByteArray();}
    private void addListIndexes(SQLiteDatabase db){
        db.execSQL("ALTER TABLE docs ADD COLUMN name_key BLOB");
        try(Cursor c=db.rawQuery("SELECT id,name FROM docs",null)){
            while(c.moveToNext())db.execSQL("UPDATE docs SET name_key=? WHERE id=?",new Object[]{nameKey(c.getString(1)),c.getLong(0)});
        }
        db.execSQL("CREATE INDEX document_activity ON docs((last_opened>0),last_opened DESC,created DESC,name_key,id)");
        db.execSQL("CREATE INDEX document_name ON docs(name_key,id)");
        db.execSQL("CREATE INDEX folder_documents ON members(folder,id)");
    }
    boolean setFavorite(long id,boolean favorite){
        ContentValues values=new ContentValues();
        values.put("favorite",favorite?1:0);
        return db().update("docs",values,"id=?",new String[]{Long.toString(id)})==1;
    }
    void recordOpened(long id){
        db().execSQL("UPDATE docs SET last_opened=? WHERE id=?",new Object[]{System.currentTimeMillis(),id});
    }
    SQLiteDatabase db(){return getWritableDatabase();}
    Cursor query(String sql,String...args){return db().rawQuery(sql,args);}
    Cursor document(long id){return query("SELECT d.*,COALESCE(s.name,'Pocket inbox') AS source FROM docs d LEFT JOIN sources s ON s.uri=d.tree WHERE id=?",Long.toString(id));}
    static String str(Cursor c,String field){return c.getString(c.getColumnIndexOrThrow(field));}
    static long num(Cursor c,String field){return c.getLong(c.getColumnIndexOrThrow(field));}
    static JSONArray strings(Cursor cursor){
        JSONArray result=new JSONArray();
        try(Cursor c=cursor){while(c.moveToNext())result.put(c.getString(0));}
        return result;
    }
    long idFor(String column,String value){
        if(!"item".equals(column)&&!"hash".equals(column))throw new IllegalArgumentException();
        try(Cursor c=query("SELECT id FROM docs WHERE "+column+"=?",value)){return c.moveToFirst()?c.getLong(0):-1;}
    }
    long insert(String item,String tree,String name,Formats format,long size,long modified,String hash){
        return insert(item,tree,name,format,size,modified,hash,"","");
    }
    long insert(String item,String tree,String name,Formats format,long size,long modified,String hash,String directory,String directoryLabel){
        ContentValues v=new ContentValues();
        v.put("name_key",nameKey(name));v.put("item",item);v.put("tree",tree);v.put("name",name);v.put("format",format.name());v.put("size",size);
        v.put("directory",directory);v.put("directory_label",directoryLabel);
        v.put("modified",modified);v.put("added",System.currentTimeMillis());v.put("hash",hash);
        SQLiteDatabase db=db();db.beginTransaction();
        try{
            long id=db.insertOrThrow("docs",null,v);
            db.execSQL("INSERT INTO idx(docid,name,body,label) VALUES(?,?,'','')",new Object[]{id,name});
            db.setTransactionSuccessful();return id;
        }finally{db.endTransaction();}
    }
    void queueCameraOcr(long id){
        db().execSQL("INSERT OR IGNORE INTO pdf_ocr(id) SELECT id FROM docs WHERE id=? AND scan=1 AND coverage='Queued'",new Object[]{id});
    }
    boolean retryScan(long id){
        ContentValues values=new ContentValues();
        values.put("coverage","Queued");
        return db().update("docs",values,"id=? AND scan=1 AND coverage LIKE '%retry OCR%'",new String[]{Long.toString(id)})==1;
    }
    void saveDates(long id,Extractor.Result result){
        db().execSQL("UPDATE docs SET saved=?,created=? WHERE id=?",new Object[]{result.saved,result.created,id});
    }
    private void applyClassification(long id,Classifier.Result match){
        db().execSQL("UPDATE docs SET rules=2,label=?,reason=?,"+
            "reviewed=CASE WHEN override IS NULL AND ?<>'' AND suggestion<>? THEN 0 ELSE reviewed END,suggestion=? WHERE id=?",
            new Object[]{match.label,match.reason,match.suggestion,match.suggestion,match.suggestion,id});
    }
    void indexed(long id,String name,Extractor.Result result,Classifier.Result match){
        SQLiteDatabase db=db();db.beginTransaction();
        try{
            saveDates(id,result);
            db.execSQL("UPDATE docs SET coverage=? WHERE id=?",new Object[]{result.coverage,id});
            applyClassification(id,match);
            db.execSQL("UPDATE idx SET name=?,body=?,label=? WHERE docid=?",new Object[]{name,result.text,effectiveLabels(id),id});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    private String effectiveLabels(long id){
        try(Cursor c=query("SELECT COALESCE(override,label) FROM docs WHERE id=?",Long.toString(id))){
            return c.moveToFirst()?Classifier.searchLabels(c.getString(0)):"";
        }
    }
    void updateClassification(){
        int processed=0;
        while(true){
            Indexer.checkpoint();
            long id;Classifier.Result result;
            try(Cursor c=query("SELECT d.id,d.name,CASE WHEN length(i.body)>16384 THEN substr(i.body,1,12288)||char(10)||substr(i.body,-4096) ELSE i.body END FROM docs d JOIN idx i ON i.docid=d.id WHERE d.rules=0 AND d.coverage<>'Queued' LIMIT 1")){
                if(!c.moveToFirst())break;
                id=c.getLong(0);result=Classifier.classify(c.getString(1),c.getString(2));
            }
            SQLiteDatabase db=db();db.beginTransaction();
            try{
                applyClassification(id,result);
                db.execSQL("UPDATE idx SET label=? WHERE docid=?",new Object[]{effectiveLabels(id),id});
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
            if(++processed%50==0)Indexer.notifyUi("");
        }
        if(processed>0)Indexer.notifyUi("");
    }
    File inbox(){File dir=new File(context.getFilesDir(),"inbox");dir.mkdirs();return dir;}
    File file(String item){return new File(inbox(),UUID.fromString(item).toString());}
    Uri uri(Cursor c){return (str(c,"tree")==null||DeviceScan.SOURCE.equals(str(c,"tree")))?DocumentsContract.buildDocumentUri(InboxProvider.AUTH,Long.toString(num(c,"id"))):Uri.parse(str(c,"item"));}
    JSONObject settings()throws JSONException{
        JSONObject state=new JSONObject();
        state.put("labels",Classifier.labels());
        state.put("sort",context.getSharedPreferences("ui",0).getString("documentSort","activity-desc"));
        state.put("deviceSupported",DeviceScan.supported()).put("deviceActive",DeviceScan.active(context)).put("deviceGranted",DeviceScan.granted());
        state.put("folders",strings(query("SELECT name FROM folders ORDER BY name COLLATE NOCASE")));
        JSONArray ignored=new JSONArray();
        try(Cursor c=query("SELECT directory,label FROM excluded ORDER BY label")){
            while(c.moveToNext())ignored.put(new JSONObject().put("key",c.getString(0)).put("label",c.getString(1)));
        }
        state.put("excluded",ignored);
        JSONArray sources=new JSONArray();
        try(Cursor c=query("SELECT uri,name,status FROM sources ORDER BY name")){while(c.moveToNext())sources.put(new JSONObject().put("uri",c.getString(0)).put("name",c.getString(1)).put("status",c.getString(2)));}
        File database=context.getDatabasePath(getDatabaseName());
        long dbSize=database.length()+new File(database+"-wal").length()+new File(database+"-shm").length()+new File(database+"-journal").length();
        state.put("databaseSize",android.text.format.Formatter.formatShortFileSize(context,dbSize));
        return state.put("sources",sources);
    }
    String visible(){return INCLUDED+(DeviceScan.active(context)?"":" AND (d.tree IS NULL OR d.tree<>'"+DeviceScan.SOURCE+"')");}
    JSONArray records(String ids)throws JSONException{return records(ids,true,false);}
    JSONArray records(String ids,boolean details,boolean inboxReview)throws JSONException{
        Map<Long,JSONArray> memberships=new HashMap<>();
        if(details)try(Cursor c=query("SELECT id,folder FROM members WHERE id IN ("+ids+") ORDER BY folder")){while(c.moveToNext())memberships.computeIfAbsent(c.getLong(0),k->new JSONArray()).put(c.getString(1));}
        Map<Long,Integer> ocrProgress=new HashMap<>();
        if(details)try(Cursor c=query("SELECT q.id,count(p.page) FROM pdf_ocr q LEFT JOIN pdf_ocr_pages p ON q.id=p.id WHERE q.id IN ("+ids+") GROUP BY q.id")){
            while(c.moveToNext())ocrProgress.put(c.getLong(0),c.getInt(1));
        }
        JSONArray docs=new JSONArray();
        try(Cursor c=query("SELECT d.*,COALESCE(s.name,'Pocket inbox') AS source FROM docs d LEFT JOIN sources s ON s.uri=d.tree WHERE d.id IN ("+ids+") AND "+visible()+" ORDER BY added DESC,id DESC")){
            while(c.moveToNext()){
                long id=num(c,"id");JSONObject d=new JSONObject();
                String label=str(c,"override")==null?str(c,"label"):str(c,"override");
                long saved=num(c,"saved"),created=num(c,"created"),modified=num(c,"modified");
                d.put("creationDate",Math.max(0,created))
                    .put("documentDate",saved>0?saved:created>0?created:Math.max(0,modified))
                    .put("dateKind",saved>0?"Last saved":created>0?"Created":"File modified");
                d.put("id",id).put("name",str(c,"name")).put("type",Formats.valueOf(str(c,"format")).family)
                    .put("size",android.text.format.Formatter.formatShortFileSize(context,num(c,"size")))
                    .put("source",DeviceScan.SOURCE.equals(str(c,"tree"))?str(c,"item"):str(c,"source"))
                    .put("label",label).put("favorite",num(c,"favorite")==1).put("lastOpened",num(c,"last_opened"))
                    .put("available",num(c,"available")==1).put("reviewed",num(c,"reviewed")==1);
                if(details||inboxReview)d.put("suggestion",str(c,"override")==null?str(c,"suggestion"):"")
                    .put("classificationReason",str(c,"override")==null?str(c,"reason"):"")
                    .put("directory",str(c,"directory")).put("directoryLabel",str(c,"directory_label"));
                if(details)d.put("added",num(c,"added")).put("folders",memberships.getOrDefault(id,new JSONArray()))
                    .put("group",Classifier.group(label)).put("coverage",str(c,"coverage"))
                    .put("canRecognize",num(c,"available")==1&&num(c,"scan")==0&&"PDF".equals(str(c,"format"))
                        &&(Extractor.IMAGE_ONLY.equals(str(c,"coverage"))||str(c,"coverage").contains("retry OCR")))
                    .put("ocrPages",ocrProgress.getOrDefault(id,-1))
                    .put("deleteLocation",str(c,"tree")==null?"Pocket inbox":DeviceScan.SOURCE.equals(str(c,"tree"))?str(c,"item"):
                        str(c,"source")+" · "+DocumentsContract.getDocumentId(Uri.parse(str(c,"item"))))
                    .put("inbox",str(c,"tree")==null).put("stamp",modified).put("bytes",num(c,"size"));
                docs.put(d);
            }
        }
        return docs;
    }
    JSONObject folderCounts()throws JSONException{
        String visible=visible();
        JSONObject folders=new JSONObject(),labels=new JSONObject();
        try(Cursor c=query("SELECT m.folder,count(*) FROM members m JOIN docs d ON d.id=m.id WHERE "+visible+" GROUP BY m.folder")){
            while(c.moveToNext())folders.put(c.getString(0),c.getInt(1));
        }
        try(Cursor c=query("SELECT coalesce(override,label),count(*) FROM docs d WHERE "+visible+" GROUP BY coalesce(override,label)")){
            while(c.moveToNext()){
                String label=c.getString(0),group=Classifier.group(label);int n=c.getInt(1);
                labels.put(label,labels.optInt(label)+n);
                if(!label.equals(group))labels.put(group,labels.optInt(group)+n);
            }
        }
        try(Cursor c=query("SELECT count(*) FROM docs d WHERE "+visible+" AND NOT EXISTS(SELECT 1 FROM members m WHERE m.id=d.id)")){
            c.moveToFirst();return new JSONObject().put("unfiled",c.getInt(0)).put("folders",folders).put("labels",labels);
        }
    }
    JSONObject snapshot()throws JSONException{
        return settings().put("copyGroups",new DuplicateReview(this).groups()).put("docs",records("SELECT id FROM docs"));
    }
    void fileScan(long id,String folder,boolean create){
        if(folder.trim().isEmpty()||folder.length()>60)throw new IllegalArgumentException("Use a folder name of 1 to 60 characters.");
        if(create)db().execSQL("INSERT OR IGNORE INTO folders(name) VALUES(?)",new Object[]{folder});
        try(Cursor c=query("SELECT name FROM folders WHERE name=?",folder)){
            if(!c.moveToFirst())throw new IllegalArgumentException("That folder is no longer available. Choose another folder.");
            db().execSQL("INSERT OR IGNORE INTO members(id,folder) VALUES(?,?)",new Object[]{id,c.getString(0)});
        }
        db().execSQL("UPDATE docs SET reviewed=1 WHERE id=?",new Object[]{id});
    }
    void memberships(long id,JSONArray folders)throws JSONException{
        SQLiteDatabase db=db();db.beginTransaction();
        try{
            db.delete("members","id=?",new String[]{Long.toString(id)});
            if(folders.length()>0)db.execSQL("UPDATE docs SET reviewed=1 WHERE id=?",new Object[]{id});
            for(int i=0;i<folders.length();i++)db.execSQL("INSERT INTO members(id,folder) VALUES(?,?)",new Object[]{id,folders.getString(i)});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    void move(JSONArray ids,String source,String destination,boolean create)throws JSONException{
        if(ids.length()==0||destination.trim().isEmpty()||destination.length()>60)throw new IllegalArgumentException("Choose a folder.");
        SQLiteDatabase db=db();
        db.beginTransaction();
        try{
            if(create)db.execSQL("INSERT INTO folders(name) VALUES(?)",new Object[]{destination});
            for(int i=0;i<ids.length();i++){
                String id=Long.toString(ids.getLong(i));
                db.execSQL("UPDATE docs SET reviewed=1 WHERE id=?",new Object[]{id});
                if(source.isEmpty())db.delete("members","id=?",new String[]{id});
                else db.delete("members","id=? AND folder=?",new String[]{id,source});
                db.execSQL("INSERT OR IGNORE INTO members(id,folder) VALUES(?,?)",new Object[]{id,destination});
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    void override(long id,String label){
        chooseLabel(id,label,null);
    }
    boolean chooseLabel(long id,String label,String expectedSuggestion){
        if(!Classifier.valid(label))throw new IllegalArgumentException();
        ContentValues values=new ContentValues();values.put("override",label);
        String where="id=?";
        String[] args={Long.toString(id)};
        if(expectedSuggestion!=null){
            if(expectedSuggestion.isEmpty())return false;
            where+=" AND override IS NULL AND suggestion=?";
            args=new String[]{Long.toString(id),expectedSuggestion};
            values.put("reviewed",1);
        }
        SQLiteDatabase db=db();db.beginTransaction();
        try{
            if(db.update("docs",values,where,args)!=1)return false;
            db.execSQL("UPDATE idx SET label=? WHERE docid=?",new Object[]{Classifier.searchLabels(label),id});
            db.setTransactionSuccessful();return true;
        }finally{db.endTransaction();}
    }
    static String matchExpression(String input){
        Matcher tokens=Pattern.compile("[\\p{L}\\p{N}\\p{M}]+").matcher(input);
        List<String> terms=new ArrayList<>();
        while(tokens.find()&&terms.size()<24)terms.add("\""+tokens.group()+"*\"");
        return String.join(" ",terms);
    }
    JSONArray search(String input)throws JSONException{
        JSONArray result=new JSONArray();String match=matchExpression(input);if(match.isEmpty())return result;
        try(Cursor c=query("SELECT docid,snippet(idx,'','',' … ',1,16) FROM idx JOIN docs d ON d.id=idx.docid WHERE idx MATCH ? AND "+INCLUDED,match)){
            while(c.moveToNext())result.put(new JSONObject().put("id",c.getLong(0)).put("snippet",c.getString(1)));
        }
        return result;
    }
}
