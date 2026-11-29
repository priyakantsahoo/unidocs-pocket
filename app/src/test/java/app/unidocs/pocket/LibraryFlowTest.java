package app.unidocs.pocket;

import static org.junit.Assert.*;
import android.content.Context;
import org.json.*;
import org.junit.Test;
import org.junit.Before;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class LibraryFlowTest {
    private final Context context=RuntimeEnvironment.getApplication();
    private final Indexer indexer=new Indexer(context);
    private final Library lib=Library.get(context);

    @Before public void emptyTestCatalog(){
        lib.db().execSQL("DELETE FROM docs");
        lib.db().execSQL("DELETE FROM folders");
        lib.db().execSQL("DELETE FROM sources");
    }

    @Test public void pdfIsSearchableAndClassifiedAndUserChoicesSurviveReindex()throws Exception{
        try(InputStream in=getClass().getResourceAsStream("/attachment.pdf")){
            assertEquals("Saved to Pocket",indexer.importStream("attachment.pdf",Formats.PDF,in));
        }
        JSONObject doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        long id=doc.getLong("id");
        assertEquals("Invoice",doc.getString("label"));
        assertEquals("Filename and text",doc.getString("coverage"));
        assertTrue(lib.search("cobalt lantern").getJSONObject(0).getString("snippet").contains("lantern"));
        assertEquals(1,lib.search("lant").length());
        assertEquals(0,lib.search("wisteria").length());
        try(InputStream in=getClass().getResourceAsStream("/attachment.pdf")){
            assertEquals("Already in Pocket",indexer.importStream("other.pdf",Formats.PDF,in));
        }
        lib.override(id,"Receipt");
        lib.db().execSQL("INSERT INTO folders VALUES('Travel')");
        lib.memberships(id,new JSONArray().put("Travel"));
        indexer.index(id);
        doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals("Receipt",doc.getString("label"));assertEquals("Travel",doc.getJSONArray("folders").getString(0));
        lib.db().execSQL("UPDATE folders SET name='Trips' WHERE name='Travel'");
        assertEquals("Trips",lib.snapshot().getJSONArray("docs").getJSONObject(0).getJSONArray("folders").getString(0));
        lib.db().execSQL("DELETE FROM folders");
        assertEquals(1,lib.snapshot().getJSONArray("docs").length());
    }
    @Test public void upgradingRemovesTextFromCatalogButKeepsImportedCopyReadable()throws Exception{
        assertNull(Formats.detect("system.TXT","application/pdf"));
        assertNull(Formats.detect("log","text/plain"));
        assertEquals(Formats.MD,Formats.detect("notes.md","text/plain"));
        byte[] body="obsidian diagnostics".getBytes(StandardCharsets.UTF_8);
        String item=java.util.UUID.randomUUID().toString();
        java.nio.file.Files.write(lib.file(item).toPath(),body);
        long id=lib.insert(item,null,"system.txt",Formats.MD,body.length,1,null);
        indexer.index(id);
        lib.move(new JSONArray().put(id),"","Logs",true);
        lib.db().execSQL("UPDATE docs SET format='TXT' WHERE id=?",new Object[]{id});
        indexer.importStream("keep.md",Formats.MD,new ByteArrayInputStream("cherrywood".getBytes(StandardCharsets.UTF_8)));
        assertEquals(1,lib.search("obsidian").length());
        lib.db().execSQL("DROP TABLE archived_text");
        lib.onUpgrade(lib.db(),2,3);
        lib.close();
        assertEquals(1,lib.snapshot().getJSONArray("docs").length());
        assertEquals(0,lib.search("obsidian").length());
        assertEquals(1,lib.search("cherrywood").length());
        assertEquals(0,Library.strings(lib.query("SELECT id FROM members WHERE folder='Logs'")).length());
        InboxProvider provider=Robolectric.setupContentProvider(InboxProvider.class);
        try(android.database.Cursor children=provider.queryChildDocuments("inbox",null,(String)null)){
            assertEquals(2,children.getCount());
        }
        try(InputStream in=new android.os.ParcelFileDescriptor.AutoCloseInputStream(provider.openDocument(Long.toString(id),"r",null))){
            assertArrayEquals(body,in.readAllBytes());
        }
        assertThrows(FileNotFoundException.class,()->provider.createDocument("inbox","application/pdf","system.TXT"));
    }

    @Test public void upgradingAddsEmptyFavoritesAndHistoryToExistingDocuments(){
        try(android.database.sqlite.SQLiteDatabase old=android.database.sqlite.SQLiteDatabase.create(null)){
            old.execSQL("CREATE TABLE docs(id INTEGER PRIMARY KEY, name TEXT)");
            old.execSQL("INSERT INTO docs VALUES(42,'Existing.pdf')");
            lib.onUpgrade(old,3,4);
            try(android.database.Cursor c=old.rawQuery("SELECT name,favorite,last_opened FROM docs WHERE id=42",null)){
                assertTrue(c.moveToFirst());
                assertEquals("Existing.pdf",c.getString(0));
                assertEquals(0,c.getInt(1));
                assertEquals(0,c.getLong(2));
            }
        }
    }

    @Test public void favoritesAndOpenHistoryPersistAcrossRescansAndRelaunch()throws Exception{
        indexer.importStream("notes.md",Formats.MD,new ByteArrayInputStream("library".getBytes(StandardCharsets.UTF_8)));
        JSONObject before=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        long id=before.getLong("id");
        assertFalse(before.getBoolean("favorite"));
        assertEquals(0,before.getLong("lastOpened"));
        assertTrue(lib.setFavorite(id,true));
        android.app.PendingIntent choice=OpenHistoryReceiver.callback(context,id);
        assertEquals(0,lib.snapshot().getJSONArray("docs").getJSONObject(0).getLong("lastOpened"));
        android.content.Intent delivered=Shadows.shadowOf(choice).getSavedIntent();
        assertEquals(OpenHistoryReceiver.class.getName(),delivered.getComponent().getClassName());
        assertFalse(context.getPackageManager().getReceiverInfo(delivered.getComponent(),0).exported);
        new OpenHistoryReceiver().onReceive(context,delivered);
        indexer.index(id);
        lib.close();
        JSONObject after=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertTrue(after.getBoolean("favorite"));
        assertTrue(after.getLong("lastOpened")>0);
        assertTrue(lib.setFavorite(id,false));
        assertFalse(lib.snapshot().getJSONArray("docs").getJSONObject(0).getBoolean("favorite"));
        lib.db().delete("docs","id=?",new String[]{Long.toString(id)});
        assertFalse(lib.setFavorite(id,true));
        lib.recordOpened(id);
        assertEquals(0,lib.snapshot().getJSONArray("docs").length());
    }

    private byte[] archive(String entry,String xml)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(bytes)){
            zip.putNextEntry(new ZipEntry(entry));zip.write(xml.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
        }
        return bytes.toByteArray();
    }
    @Test public void searchableContentAcrossOfficeAndTextFormats()throws Exception{
        Object[][] files={
            {Formats.DOCX,archive("word/document.xml","<w:document xmlns:w='urn:w'><w:p><w:t>amber binder</w:t></w:p></w:document>"),"amber"},
            {Formats.XLSX,archive("xl/sharedStrings.xml","<sst><si><t>silver compass</t></si></sst>"),"compass"},
            {Formats.PPTX,archive("ppt/slides/slide1.xml","<sld><p><t>indigo ribbon</t></p></sld>"),"indigo"},
            {Formats.HTML,"<p>violet notebook</p>".getBytes(StandardCharsets.UTF_8),"violet"},
            {Formats.MD,"Ticket PNR 904, coach B, sapphire".getBytes(StandardCharsets.UTF_16),"sapphire"},
            {Formats.MD,"# Booking confirmation\nGuest name: clover".getBytes(StandardCharsets.UTF_8),"clover"}
        };
        for(Object[] f:files){
            Formats format=(Formats)f[0];indexer.importStream("file."+format.extension,format,new ByteArrayInputStream((byte[])f[1]));
            assertEquals(format.name(),1,lib.search((String)f[2]).length());
        }
        assertEquals(1,lib.search("Ticket").length());assertEquals(1,lib.search("Booking").length());
        indexer.importStream("legacy.doc",Formats.DOC,new ByteArrayInputStream(new byte[]{1,2,3}));
        assertEquals(1,lib.search("legacy").length());
        indexer.importStream("damaged.pdf",Formats.PDF,new ByteArrayInputStream(new byte[]{0,1}));
        assertEquals(1,lib.search("damaged").length());
    }
}
