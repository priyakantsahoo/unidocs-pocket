package app.unidocs.pocket;

import static org.junit.Assert.*;
import android.database.Cursor;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.io.*;
import java.nio.charset.StandardCharsets;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class BulkActionsTest {
    private final Library lib=Library.get(RuntimeEnvironment.getApplication());
    private final Indexer indexer=new Indexer(lib.context);
    @Before public void empty(){
        lib.db().execSQL("DELETE FROM docs");lib.db().execSQL("DELETE FROM folders");lib.db().execSQL("DELETE FROM sources");
    }
    private JSONObject imported(String name,String body)throws Exception{
        indexer.importStream(name,Formats.TXT,new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        return lib.snapshot().getJSONArray("docs").getJSONObject(0);
    }
    private JSONArray memberships(long id){
        return Library.strings(lib.query("SELECT folder FROM members WHERE id=? ORDER BY folder",Long.toString(id)));
    }
    @Test public void bulkMoveKeepsOtherMembershipsInsideFolderAndRollsBackOnError()throws Exception{
        long a=imported("a.txt","amethyst").getLong("id"),b=imported("b.txt","bronze").getLong("id");
        JSONArray ids=new JSONArray().put(a).put(b);
        lib.move(ids,"","Source",true);
        lib.db().execSQL("INSERT INTO folders VALUES('Other')");
        lib.memberships(a,new JSONArray().put("Source").put("Other"));
        lib.move(ids,"Source","Travel",true);
        assertEquals("[\"Other\",\"Travel\"]",memberships(a).toString());
        assertEquals("[\"Travel\"]",memberships(b).toString());
        assertThrows(RuntimeException.class,()->lib.move(new JSONArray().put(a).put(-1),"","New",true));
        assertEquals("[\"Other\",\"Travel\"]",memberships(a).toString());
        lib.move(ids,"","Other",false);
        assertEquals("[\"Other\"]",memberships(a).toString());assertEquals("[\"Other\"]",memberships(b).toString());
    }
    @Test public void deleteRemovesSelectedBytesAndSearchButRetainsChangedFiles()throws Exception{
        JSONObject a=imported("a.txt","amethyst"),b=imported("b.txt","bronze");
        File file;
        try(Cursor c=lib.document(a.getLong("id"))){c.moveToFirst();file=lib.file(Library.str(c,"item"));}
        lib.move(new JSONArray().put(a.getLong("id")),"","Mine",true);
        b.put("stamp",-1);
        JSONObject result=new FileDeletion(lib).delete(new JSONArray().put(a).put(a).put(b));
        assertEquals(1,result.getInt("deleted"));assertEquals(1,result.getJSONArray("failures").length());
        assertFalse(file.exists());assertEquals(0,lib.search("amethyst").length());
        assertEquals(1,lib.search("bronze").length());assertEquals(0,memberships(a.getLong("id")).length());
        // Simulate interruption after storage deletion, before committing the catalog removal.
        try(Cursor c=lib.document(b.getLong("id"))){
            c.moveToFirst();lib.db().execSQL("INSERT INTO pending_delete VALUES(?)",new Object[]{b.getLong("id")});
            assertTrue(lib.file(Library.str(c,"item")).delete());
        }
        new FileDeletion(lib).recover();assertEquals(0,lib.search("bronze").length());
    }
    @Test public void upgradePreservesExistingRowsAndQueuesCachedText(){
        try(android.database.sqlite.SQLiteDatabase old=android.database.sqlite.SQLiteDatabase.create(null)){
            old.execSQL("CREATE TABLE docs(id INTEGER PRIMARY KEY,coverage TEXT NOT NULL)");
            old.execSQL("INSERT INTO docs VALUES(42,'Filename and text')");
            lib.onUpgrade(old,1,2);
            try(Cursor row=old.rawQuery("SELECT id,rules FROM docs",null)){
                assertTrue(row.moveToFirst());assertEquals(42,row.getLong(0));assertEquals(0,row.getInt(1));
            }
            old.execSQL("INSERT INTO pending_delete VALUES(42)");
        }
    }
    @Test public void categoriesAndCachedReclassificationPreserveManualLabels()throws Exception{
        String[][] cases={
            {"Bank statement with closing balance","Finance"},{"Passport nationality and date of birth","Identity"},
            {"Dear Meera, Here is your update. Yours sincerely","Letters"},{"Research paper abstract and references","Articles"},
            {"Course outline with learning outcomes","Education"},{"Lease agreement between the parties","Legal"},
            {"Trip itinerary with scheduled departure","Travel"},{"A note about my day",""}
        };
        for(String[] example:cases)assertEquals(example[1],Classifier.classify("attachment.txt",example[0])[0]);
        JSONObject a=imported("a.txt","Bank statement with opening balance"),b=imported("b.txt","Passport nationality");
        lib.override(a.getLong("id"),"Legal");
        lib.db().execSQL("UPDATE docs SET rules=0,label=''");
        lib.updateClassification();
        assertEquals(1,lib.search("Legal").length());assertEquals(1,lib.search("Identity").length());
        assertEquals("Finance",Classifier.group("Invoice"));assertEquals("Travel",Classifier.group("Ticket"));
        imported("c.txt","Tax invoice and amount due");
        assertEquals(1,lib.search("Finance").length());
    }
}
