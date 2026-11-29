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
    private Library(Context context){super(context,"pocket.db",null,1);this.context=context;setWriteAheadLoggingEnabled(true);}
    public void onConfigure(SQLiteDatabase db){db.setForeignKeyConstraintsEnabled(true);}
    public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE sources(uri TEXT PRIMARY KEY,name TEXT NOT NULL,status TEXT NOT NULL)");
        db.execSQL("CREATE TABLE docs(id INTEGER PRIMARY KEY AUTOINCREMENT,item TEXT NOT NULL UNIQUE,tree TEXT REFERENCES sources(uri) ON DELETE CASCADE,name TEXT NOT NULL,format TEXT NOT NULL,size INTEGER NOT NULL,modified INTEGER NOT NULL,added INTEGER NOT NULL,hash TEXT,coverage TEXT NOT NULL DEFAULT 'Queued',label TEXT NOT NULL DEFAULT '',reason TEXT NOT NULL DEFAULT '',override TEXT,available INTEGER NOT NULL DEFAULT 1)");
        db.execSQL("CREATE INDEX inbox_hash ON docs(hash)");
        db.execSQL("CREATE VIRTUAL TABLE idx USING fts4(name,body,label,tokenize=unicode61)");
        db.execSQL("CREATE TRIGGER clear_index AFTER DELETE ON docs BEGIN DELETE FROM idx WHERE docid=old.id; END");
        db.execSQL("CREATE TABLE folders(name TEXT PRIMARY KEY COLLATE NOCASE)");
        db.execSQL("CREATE TABLE members(id INTEGER REFERENCES docs ON DELETE CASCADE,folder TEXT COLLATE NOCASE REFERENCES folders(name) ON DELETE CASCADE ON UPDATE CASCADE,PRIMARY KEY(id,folder))");
    }
    public void onUpgrade(SQLiteDatabase db,int from,int to){throw new IllegalStateException("Unknown database version");}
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
        ContentValues v=new ContentValues();
        v.put("item",item);v.put("tree",tree);v.put("name",name);v.put("format",format.name());v.put("size",size);
        v.put("modified",modified);v.put("added",System.currentTimeMillis());v.put("hash",hash);
        SQLiteDatabase db=db();db.beginTransaction();
        try{
            long id=db.insertOrThrow("docs",null,v);
            db.execSQL("INSERT INTO idx(docid,name,body,label) VALUES(?,?,'','')",new Object[]{id,name});
            db.setTransactionSuccessful();return id;
        }finally{db.endTransaction();}
    }
    void indexed(long id,String name,Extractor.Result result,String[] label){
        SQLiteDatabase db=db();db.beginTransaction();
        try{
            db.execSQL("UPDATE docs SET coverage=?,label=?,reason=? WHERE id=?",new Object[]{result.coverage,label[0],label[1],id});
            db.execSQL("UPDATE idx SET name=?,body=?,label=(SELECT COALESCE(override,label) FROM docs WHERE id=?) WHERE docid=?",new Object[]{name,result.text,id,id});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    File inbox(){File dir=new File(context.getFilesDir(),"inbox");dir.mkdirs();return dir;}
    File file(String item){return new File(inbox(),UUID.fromString(item).toString());}
    Uri uri(Cursor c){return (str(c,"tree")==null||DeviceScan.SOURCE.equals(str(c,"tree")))?DocumentsContract.buildDocumentUri(InboxProvider.AUTH,Long.toString(num(c,"id"))):Uri.parse(str(c,"item"));}
    JSONObject snapshot()throws JSONException{
        JSONObject state=new JSONObject();
        state.put("deviceSupported",DeviceScan.supported()).put("deviceActive",DeviceScan.active(context)).put("deviceGranted",DeviceScan.granted());
        state.put("started",context.getSharedPreferences("ui",0).getBoolean("started",false));
        state.put("folders",strings(query("SELECT name FROM folders ORDER BY name COLLATE NOCASE")));
        Map<Long,JSONArray> memberships=new HashMap<>();
        try(Cursor c=query("SELECT id,folder FROM members ORDER BY folder")){while(c.moveToNext())memberships.computeIfAbsent(c.getLong(0),k->new JSONArray()).put(c.getString(1));}
        JSONArray docs=new JSONArray();
        try(Cursor c=query("SELECT d.*,COALESCE(s.name,'Pocket inbox') AS source FROM docs d LEFT JOIN sources s ON s.uri=d.tree ORDER BY added DESC,id DESC")){
            while(c.moveToNext()){
                if(DeviceScan.SOURCE.equals(str(c,"tree"))&&!DeviceScan.active(context))continue;
                long id=num(c,"id");JSONObject d=new JSONObject();
                d.put("id",id).put("name",str(c,"name")).put("type",Formats.valueOf(str(c,"format")).family)
                    .put("size",android.text.format.Formatter.formatShortFileSize(context,num(c,"size"))).put("added",num(c,"added"))
                    .put("source",DeviceScan.SOURCE.equals(str(c,"tree"))?str(c,"item"):str(c,"source")).put("folders",memberships.getOrDefault(id,new JSONArray()))
                    .put("label",str(c,"override")==null?str(c,"label"):str(c,"override"))
                    .put("reason",str(c,"override")==null?str(c,"reason"):"Set by you.").put("coverage",str(c,"coverage"))
                    .put("available",num(c,"available")==1);
                docs.put(d);
            }
        }
        JSONArray sources=new JSONArray();
        try(Cursor c=query("SELECT uri,name,status FROM sources ORDER BY name")){while(c.moveToNext())sources.put(new JSONObject().put("uri",c.getString(0)).put("name",c.getString(1)).put("status",c.getString(2)));}
        return state.put("docs",docs).put("sources",sources);
    }
    void memberships(long id,JSONArray folders)throws JSONException{
        SQLiteDatabase db=db();db.beginTransaction();
        try{
            db.delete("members","id=?",new String[]{Long.toString(id)});
            for(int i=0;i<folders.length();i++)db.execSQL("INSERT INTO members(id,folder) VALUES(?,?)",new Object[]{id,folders.getString(i)});
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    void override(long id,String label){
        if(!Arrays.asList("","Invoice","Receipt","Ticket","Booking").contains(label))throw new IllegalArgumentException();
        SQLiteDatabase db=db();db.beginTransaction();
        try{
            db.execSQL("UPDATE docs SET override=? WHERE id=?",new Object[]{label,id});
            db.execSQL("UPDATE idx SET label=? WHERE docid=?",new Object[]{label,id});db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    JSONArray search(String input)throws JSONException{
        Matcher tokens=Pattern.compile("[\\p{L}\\p{N}\\p{M}]+").matcher(input);
        List<String> terms=new ArrayList<>();
        while(tokens.find()&&terms.size()<24)terms.add("\""+tokens.group()+"*\"");
        JSONArray result=new JSONArray();if(terms.isEmpty())return result;
        String match=String.join(" ",terms);
        try(Cursor c=query("SELECT docid,snippet(idx,'','',' … ',1,16) FROM idx WHERE idx MATCH ?",match)){
            while(c.moveToNext())result.put(new JSONObject().put("id",c.getLong(0)).put("snippet",c.getString(1)));
        }
        return result;
    }
    String excerpt(long id){
        try(Cursor c=query("SELECT substr(body,1,900) FROM idx WHERE docid=?",Long.toString(id))){return c.moveToFirst()?c.getString(0):"";}
    }
}
