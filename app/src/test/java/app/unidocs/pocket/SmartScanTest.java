package app.unidocs.pocket;

import static org.junit.Assert.*;

import android.database.Cursor;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.annotation.SQLiteMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,shadows=SmartScanTest.LocalRecognizer.class,instrumentedPackages="app.unidocs.pocket")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class SmartScanTest {
    @Implements(value=ScanOcr.class,isInAndroidSdk=false)
    public static class LocalRecognizer {
        static boolean failSecondPage;
        @Implementation protected static Extractor.Result read(File file){
            assertTrue(file.length()>0);
            return ScanOcr.collect(2,page->{
                if(page==0)return "Tax invoice. Amount due 75.";
                if(failSecondPage)throw new IOException("Unavailable page");
                return "Copper lantern";
            });
        }
    }

    @Test public void savedPdfSurvivesPartialOcrAndQueuedWorkResumesAfterRestart()throws Exception{
        Indexer indexer=new Indexer(RuntimeEnvironment.getApplication());
        Library lib=indexer.lib;
        lib.db().execSQL("DELETE FROM docs");
        long captured=1736812800000L;
        byte[] pdf;
        try(java.io.InputStream in=getClass().getResourceAsStream("/attachment.pdf")){pdf=in.readAllBytes();}
        LocalRecognizer.failSecondPage=true;
        indexer.importScan("Scan.pdf",new ByteArrayInputStream(pdf),captured);
        JSONObject doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        long id=doc.getLong("id");
        assertEquals(captured,doc.getLong("documentDate"));
        assertEquals("Partial scan text · retry OCR",doc.getString("coverage"));
        assertEquals(1,lib.search("invoice").length());
        assertEquals(0,lib.search("copper").length());
        try(Cursor c=lib.document(id)){
            assertTrue(c.moveToFirst());
            assertArrayEquals(pdf,Files.readAllBytes(lib.file(Library.str(c,"item")).toPath()));
        }

        assertTrue(lib.retryScan(id));
        LocalRecognizer.failSecondPage=false;
        lib.close();
        new Indexer(lib.context).resume();
        doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals("Filename and scan text",doc.getString("coverage"));
        assertEquals("Invoice",doc.getString("label"));
        assertEquals(id,lib.search("copper lantern").getJSONObject(0).getLong("id"));
        assertFalse(lib.retryScan(id));
        indexer.importScan("Copy.pdf",new ByteArrayInputStream(pdf),captured);
        assertEquals(1,lib.snapshot().getJSONArray("docs").length());
    }

    @Test public void noTextFailuresAndLargePagesHaveDistinctCoverage(){
        assertEquals("Filename only · no text recognized",ScanOcr.collect(2,i->" ").coverage);
        assertEquals(ScanOcr.FAILED,ScanOcr.collect(1,i->{throw new IOException();}).coverage);
        String large="x".repeat(Extractor.MAX_TEXT-1);
        Extractor.Result limited=ScanOcr.collect(3,i->i==0?large:"other");
        assertEquals(Extractor.MAX_TEXT,limited.text.length());
        assertEquals("Partial scan text · index limit",limited.coverage);
    }
}
