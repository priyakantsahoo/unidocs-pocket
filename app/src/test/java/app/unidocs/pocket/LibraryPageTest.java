package app.unidocs.pocket;

import static org.junit.Assert.*;
import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.util.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=34) @SQLiteMode(SQLiteMode.Mode.NATIVE)
public class LibraryPageTest {
    @Test public void upgradesExistingNamesAndMembershipsFromVersionTen(){
        Library lib=Library.get(RuntimeEnvironment.getApplication());
        try(SQLiteDatabase old=SQLiteDatabase.create(null)){
            old.execSQL("CREATE TABLE docs(id INTEGER PRIMARY KEY,name TEXT,last_opened INTEGER,created INTEGER,favorite INTEGER)");
            old.execSQL("CREATE TABLE members(id INTEGER,folder TEXT)");
            old.execSQL("INSERT INTO docs VALUES(1,'Invoice 10',0,0,1),(2,'Invoice 2',0,0,0)");
            old.execSQL("INSERT INTO members VALUES(1,'Bills')");
            lib.onUpgrade(old,10,12);
            try(android.database.Cursor c=old.rawQuery("SELECT id FROM docs ORDER BY name_key",null)){
                assertTrue(c.moveToFirst());assertEquals(2,c.getInt(0));
            }
            try(android.database.Cursor c=old.rawQuery("SELECT favorite,folder,measured_size FROM docs JOIN members USING(id)",null)){
                assertTrue(c.moveToFirst());assertEquals(1,c.getInt(0));assertEquals("Bills",c.getString(1));assertEquals(-1,c.getInt(2));
            }
        }
    }

    @Test public void pagesAndSearchAt500And2000()throws Exception{
        Library lib=Library.get(RuntimeEnvironment.getApplication());
        lib.db().execSQL("DELETE FROM docs");
        lib.db().execSQL("INSERT OR IGNORE INTO folders VALUES('Travel')");
        LibraryPage pages=new LibraryPage(lib);
        int seeded=0;
        for(int n:new int[]{500,2000}){
            SQLiteDatabase db=lib.db();db.beginTransaction();
            try{
                for(int i=seeded+1;i<=n;i++){
                    Formats f=Formats.values()[i%Formats.values().length];
                    long id=lib.insert("record"+i,null,"Receipt "+i+"."+f.extension,f,i,0,null);
                    db.execSQL("UPDATE docs SET created=?,last_opened=? WHERE id=?",new Object[]{i,i%4==0?i:0,id});
                    db.execSQL("UPDATE idx SET body='quartz common searchable body' WHERE docid=?",new Object[]{id});
                    if(i%10==0)db.execSQL("INSERT INTO members VALUES(?,'Travel')",new Object[]{id});
                }
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
            seeded=n;
            JSONObject req=new JSONObject().put("page","Library");
            JSONArray home=pages.get(req,false).getJSONArray("docs");
            assertEquals(6,home.length());assertEquals(0,home.getJSONObject(2).getLong("lastOpened"));
            assertTrue(home.getJSONObject(3).getLong("lastOpened")>0);
            req.put("page","All documents");
            JSONArray all=pages.get(req,true).getJSONArray("ids");assertEquals(n,all.length());
            for(int offset:new int[]{0,32,n-1}){
                JSONObject page=pages.get(req.put("offset",offset),false);
                int start=page.getInt("offset");
                assertEquals(all.getLong(start),page.getJSONArray("docs").getJSONObject(0).getLong("id"));
            }
            req.put("offset",0).put("page","Search").put("query","quartz");
            JSONObject hits=pages.get(req,false);
            assertEquals(n,hits.getInt("total"));assertEquals(32,hits.getJSONArray("docs").length());
            assertTrue(hits.getJSONArray("docs").getJSONObject(0).getString("snippet").contains("quartz"));
            assertEquals(n/10,pages.get(req.put("query","Travel"),false).getInt("total"));
            assertEquals(0,pages.get(req.put("query","nomatch"),false).getInt("total"));
            assertEquals(n/10,lib.folderCounts().getJSONObject("folders").getInt("Travel"));
            for(String view:new String[]{"Library","All documents","Search"}){
                req.put("page",view).put("query","quartz");
                long[] times=new long[7];
                for(int j=0;j<times.length;j++){
                    long start=System.nanoTime();pages.get(req,false).toString();times[j]=(System.nanoTime()-start)/1000000;
                }
                Arrays.sort(times);
                System.out.println("POCKET_PERF documents="+n+" view="+view+" medianMs="+times[3]);
            }
            if(n==2000){
                lib.move(all,"","Archive",true);
                assertEquals(n,lib.folderCounts().getJSONObject("folders").getInt("Archive"));
                JSONObject archive=pages.get(new JSONObject().put("page","Folder").put("value","Archive").put("offset",1984),false);
                assertEquals(16,archive.getJSONArray("docs").length());
            }
        }
    }
}
