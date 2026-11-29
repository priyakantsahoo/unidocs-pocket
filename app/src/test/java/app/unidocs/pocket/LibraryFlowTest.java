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

    @Test public void smartInboxUpgradeReviewsPastFilesAndQueuesNewOnes(){
        try(android.database.sqlite.SQLiteDatabase old=android.database.sqlite.SQLiteDatabase.create(null)){
            old.execSQL("CREATE TABLE docs(id INTEGER PRIMARY KEY)");
            old.execSQL("INSERT INTO docs VALUES(1)");
            lib.onUpgrade(old,5,6);old.execSQL("INSERT INTO docs(id) VALUES(2)");
            try(android.database.Cursor c=old.rawQuery("SELECT reviewed FROM docs ORDER BY id",null)){
                assertTrue(c.moveToNext());assertEquals(1,c.getInt(0));
                assertTrue(c.moveToNext());assertEquals(0,c.getInt(0));
            }
        }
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
    @Test public void datesUseOriginalMetadataAndRecoverOldInboxDates()throws Exception{
        long created=java.time.Instant.parse("2014-04-05T12:00:00Z").toEpochMilli();
        long saved=java.time.Instant.parse("2018-04-05T12:00:00Z").toEpochMilli();
        String props="<core xmlns:t='http://purl.org/dc/terms/'><t:created>2014-04-05T12:00:00Z</t:created>";
        byte[] office=archive("docProps/core.xml",props+"<t:modified>2018-04-05T17:30:00+05:30</t:modified></core>");
        indexer.importStream("memo.docx",Formats.DOCX,new ByteArrayInputStream(office),saved+100000);
        JSONObject doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals(saved,doc.getLong("documentDate"));
        assertEquals("Last saved",doc.getString("dateKind"));
        assertEquals(created,doc.getLong("creationDate"));
        long id=doc.getLong("id");
        lib.setFavorite(id,true);
        lib.db().execSQL("UPDATE docs SET saved=NULL,created=0,modified=0 WHERE id=?",new Object[]{id});
        indexer.resume();
        doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals(saved,doc.getLong("documentDate"));
        assertTrue(doc.getBoolean("favorite"));
        indexer.importStream("slides.pptx",Formats.PPTX,new ByteArrayInputStream(archive("docProps/core.xml",props+"<t:modified>broken</t:modified></core>")));
        doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals("Created",doc.getString("dateKind"));
        assertEquals(created,doc.getLong("documentDate"));

        byte[] note="field notes".getBytes(StandardCharsets.UTF_8);
        indexer.importStream("note.md",Formats.MD,new ByteArrayInputStream(note));
        assertEquals(0,lib.snapshot().getJSONArray("docs").getJSONObject(0).getLong("documentDate"));
        assertEquals("Already in Pocket",indexer.importStream("note.md",Formats.MD,new ByteArrayInputStream(note),saved));
        doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals(saved,doc.getLong("documentDate"));
        assertEquals("File modified",doc.getString("dateKind"));
    }

    @Test public void importReadsDateFromAndroidDocumentProvider()throws Exception{
        Robolectric.setupContentProvider(InboxProvider.class);
        long modified=1456789012000L;
        String item=java.util.UUID.randomUUID().toString();
        byte[] note="dated provider note".getBytes(StandardCharsets.UTF_8);
        java.nio.file.Files.write(lib.file(item).toPath(),note);
        long source=lib.insert(item,null,"original.md",Formats.MD,note.length,modified,null);
        android.net.Uri uri=android.provider.DocumentsContract.buildDocumentUri(InboxProvider.AUTH,Long.toString(source));
        assertEquals("Saved to Pocket",indexer.importFile(uri));
        JSONObject copied=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertNotEquals(source,copied.getLong("id"));
        assertEquals(modified,copied.getLong("documentDate"));
        assertEquals("File modified",copied.getString("dateKind"));
    }

    @Test public void pdfSaveDateSurvivesCopying()throws Exception{
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context);
        java.util.Calendar saved=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        saved.setTimeInMillis(1500000000000L);
        try(InputStream in=getClass().getResourceAsStream("/attachment.pdf");
            com.tom_roush.pdfbox.pdmodel.PDDocument pdf=com.tom_roush.pdfbox.pdmodel.PDDocument.load(in)){
            pdf.getDocumentInformation().setModificationDate(saved);
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            pdf.save(bytes);
            indexer.importStream("old.pdf",Formats.PDF,new ByteArrayInputStream(bytes.toByteArray()),System.currentTimeMillis());
        }
        JSONObject doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals(saved.getTimeInMillis(),doc.getLong("documentDate"));
        assertEquals(1,lib.search("lantern").length());
    }

    @Test public void recentlyEditedOldPdfKeepsItsEarlierCreationDate()throws Exception{
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(context);
        long[] created={946684800000L,1577836800000L};
        long[] saved={1735689600000L,1609459200000L};
        for(int i=0;i<created.length;i++){
            try(InputStream in=getClass().getResourceAsStream("/attachment.pdf");
                com.tom_roush.pdfbox.pdmodel.PDDocument pdf=com.tom_roush.pdfbox.pdmodel.PDDocument.load(in)){
                java.util.Calendar stamp=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
                stamp.setTimeInMillis(created[i]);pdf.getDocumentInformation().setCreationDate(stamp);
                stamp.setTimeInMillis(saved[i]);pdf.getDocumentInformation().setModificationDate(stamp);
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                pdf.save(bytes);
                indexer.importStream("scan"+i+".pdf",Formats.PDF,new ByteArrayInputStream(bytes.toByteArray()),System.currentTimeMillis());
            }
        }
        JSONArray docs=lib.snapshot().getJSONArray("docs");
        assertEquals(2,docs.length());
        for(int i=0;i<docs.length();i++){
            JSONObject doc=docs.getJSONObject(i);
            int n=doc.getString("name").equals("scan0.pdf")?0:1;
            assertEquals(created[n],doc.getLong("creationDate"));
            assertEquals(saved[n],doc.getLong("documentDate"));
        }
    }

    @Test public void upgradeClearsOnlySyntheticCopyTimes(){
        try(android.database.sqlite.SQLiteDatabase old=android.database.sqlite.SQLiteDatabase.create(null)){
            old.execSQL("CREATE TABLE docs(id INTEGER PRIMARY KEY,format TEXT,modified INTEGER,tree TEXT,hash TEXT)");
            old.execSQL("INSERT INTO docs VALUES(1,'PDF',101,NULL,'digest'),(2,'MD',102,'folder',NULL),(3,'DOCX',103,NULL,NULL)");
            lib.onUpgrade(old,4,5);
            try(android.database.Cursor c=old.rawQuery("SELECT modified,saved FROM docs ORDER BY id",null)){
                assertTrue(c.moveToNext());assertEquals(0,c.getLong(0));assertTrue(c.isNull(1));
                assertTrue(c.moveToNext());assertEquals(102,c.getLong(0));assertFalse(c.isNull(1));
                assertTrue(c.moveToNext());assertEquals(103,c.getLong(0));assertTrue(c.isNull(1));
            }
        }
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
