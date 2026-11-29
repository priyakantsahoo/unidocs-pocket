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
        indexer.importStream(name,Formats.MD,new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        return lib.snapshot().getJSONArray("docs").getJSONObject(0);
    }
    private JSONArray memberships(long id){
        return Library.strings(lib.query("SELECT folder FROM members WHERE id=? ORDER BY folder",Long.toString(id)));
    }
    @Test public void bulkMoveKeepsOtherMembershipsInsideFolderAndRollsBackOnError()throws Exception{
        long a=imported("a.md","amethyst").getLong("id"),b=imported("b.md","bronze").getLong("id");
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
        JSONObject a=imported("a.md","amethyst"),b=imported("b.md","bronze");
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
    @Test public void previousVersionQueuesExistingDocumentsWithoutResettingManualChoices(){
        try(android.database.sqlite.SQLiteDatabase old=android.database.sqlite.SQLiteDatabase.create(null)){
            old.execSQL("CREATE TABLE docs(rules INTEGER, reason TEXT,override TEXT,reviewed INTEGER)");
            old.execSQL("INSERT INTO docs VALUES(1,'old explanation','Letters',1)");
            lib.onUpgrade(old,6,7);
            try(Cursor c=old.rawQuery("SELECT rules,suggestion,reason,override,reviewed FROM docs",null)){
                assertTrue(c.moveToFirst());
                assertEquals(0,c.getInt(0));assertEquals("",c.getString(1));assertEquals("",c.getString(2));
                assertEquals("Letters",c.getString(3));assertEquals(1,c.getInt(4));
            }
        }
    }
    @Test public void upgradeQueuesSuggestionsAndReviewUpdatesTheSearchIndex()throws Exception{
        JSONObject before=imported("April_payslip.md","Private attachment");
        long id=before.getLong("id");
        assertEquals("",before.getString("label"));
        assertEquals("Payslip",before.getString("suggestion"));
        assertEquals(0,lib.search("Finance").length());
        // Model a previously reviewed row and rebuild from its cached text, as during an upgrade.
        lib.db().execSQL("UPDATE docs SET reviewed=1,rules=0,label='Finance',suggestion='' WHERE id=?",new Object[]{id});
        lib.updateClassification();
        JSONObject pending=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertFalse(pending.getBoolean("reviewed"));assertEquals("Payslip",pending.getString("suggestion"));
        lib.reviewed(new JSONArray().put(id));indexer.index(id);
        assertTrue(lib.snapshot().getJSONArray("docs").getJSONObject(0).getBoolean("reviewed"));
        assertFalse(lib.chooseLabel(id,"Receipt","Invoice"));
        assertTrue(lib.chooseLabel(id,"Payslip","Payslip"));
        assertFalse(lib.chooseLabel(id,"Bank statement","Payslip"));
        indexer.index(id);lib.close();
        JSONObject accepted=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals("Payslip",accepted.getString("label"));assertEquals("Finance",accepted.getString("group"));
        assertEquals("",accepted.getString("suggestion"));assertTrue(accepted.getBoolean("reviewed"));
        assertEquals(1,lib.search("Finance").length());

        long changed=imported("insurance-policy.md","Different attachment").getLong("id");
        assertTrue(lib.chooseLabel(changed,"Legal","Insurance policy"));
        indexer.index(changed);assertEquals(1,lib.search("Legal").length());
        long declined=imported("tax_return.md","One more attachment").getLong("id");
        assertTrue(lib.chooseLabel(declined,"","Tax return"));indexer.index(declined);
        JSONObject uncategorized=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals("",uncategorized.getString("label"));assertEquals("",uncategorized.getString("suggestion"));
    }
    @Test public void categoriesAndCachedReclassificationPreserveManualLabels()throws Exception{
        String[][] cases={
            {"Bank statement with closing balance","Bank statement"},{"Passport nationality and date of birth","Identity"},
            {"Dear Meera, Here is your update. Yours sincerely","Letters"},{"Research paper abstract and references","Articles"},
            {"Course outline with learning outcomes","Education"},{"Lease agreement between the parties","Legal"},
            {"Trip itinerary with scheduled departure","Travel"},{"A note about my day",""}
        };
        for(String[] example:cases)assertEquals(example[1],Classifier.classify("attachment.md",example[0]).label);
        JSONObject a=imported("a.md","Bank statement with opening balance"),b=imported("b.md","Passport nationality");
        lib.override(a.getLong("id"),"Legal");
        lib.db().execSQL("UPDATE docs SET rules=0,label=''");
        lib.updateClassification();
        assertEquals(1,lib.search("Legal").length());assertEquals(1,lib.search("Identity").length());
        assertEquals("Finance",Classifier.group("Invoice"));assertEquals("Travel",Classifier.group("Ticket"));
        imported("c.md","Tax invoice and amount due");
        assertEquals(1,lib.search("Finance").length());
    }
}
