package app.unidocs.pocket;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.database.Cursor;
import android.net.Uri;
import android.os.Looper;
import android.widget.EditText;
import android.widget.Spinner;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
        @Implementation protected static Extractor.Result read(android.content.Context context,File file){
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
        indexer.index(indexer.saveScan("Scan",new ByteArrayInputStream(pdf),captured,"",false));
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
        indexer.saveScan("Scan.PDF",new ByteArrayInputStream(pdf),captured,"",false);
        assertEquals(1,lib.snapshot().getJSONArray("docs").length());
    }

    @Test public void saveDialogCreatesFolderOnlyOnConfirmationAndIndexesChosenName()throws Exception{
        Activity host=Robolectric.buildActivity(Activity.class).setup().get();
        Library lib=Library.get(host);
        lib.db().execSQL("DELETE FROM docs");
        lib.db().execSQL("DELETE FROM folders");
        File pdf=File.createTempFile("camera",".pdf",host.getCacheDir());
        try(java.io.InputStream in=getClass().getResourceAsStream("/attachment.pdf")){
            Files.copy(in,pdf.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        LocalRecognizer.failSecondPage=false;
        for(boolean confirm:new boolean[]{false,true}){
            ScanSaveDialog sheet=ScanSaveDialog.forPdf(Uri.fromFile(pdf),1736812800000L);
            sheet.show(host.getFragmentManager(),"scan");
            host.getFragmentManager().executePendingTransactions();
            AlertDialog dialog=(AlertDialog)sheet.getDialog();
            EditText name=dialog.findViewById(R.id.scan_name);
            assertTrue(name.getText().toString().startsWith("Scan "));
            name.setText(" .pdf ");
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertNotNull(name.getError());
            name.setText("Printer receipt.PDF");
            Spinner dest=dialog.findViewById(R.id.scan_folder);
            dest.setSelection(dest.getCount()-1);
            ((EditText)dialog.findViewById(R.id.scan_new_folder)).setText("Purchases");
            dialog.getButton(confirm?AlertDialog.BUTTON_POSITIVE:AlertDialog.BUTTON_NEGATIVE).performClick();
            Indexer.scanWrites.submit(()->{}).get(15,TimeUnit.SECONDS);
            Indexer.worker.submit(()->{}).get(15,TimeUnit.SECONDS);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(confirm?1:0,lib.snapshot().getJSONArray("docs").length());
            assertEquals(confirm?1:0,lib.snapshot().getJSONArray("folders").length());
        }
        JSONObject saved=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals("Printer receipt.pdf",saved.getString("name"));
        assertEquals("Purchases",saved.getJSONArray("folders").getString(0));
        assertEquals(saved.getLong("id"),lib.search("printer").getJSONObject(0).getLong("id"));
        assertEquals(saved.getLong("id"),lib.search("copper lantern").getJSONObject(0).getLong("id"));
    }

    @Test public void canOpenFiledScanWhileLibraryWorkerIsBusy()throws Exception{
        Activity host=Robolectric.buildActivity(Activity.class).setup().get();
        Library lib=Library.get(host);
        lib.db().execSQL("DELETE FROM docs");
        lib.db().execSQL("DELETE FROM folders");
        File source=File.createTempFile("capture",".pdf",host.getCacheDir());
        try(java.io.InputStream in=getClass().getResourceAsStream("/attachment.pdf")){
            Files.copy(in,source.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        CountDownLatch releaseWorker=new CountDownLatch(1),saved=new CountDownLatch(1);
        Indexer.worker.submit(()->{releaseWorker.await();return null;});
        Indexer.Listener previous=Indexer.listener;
        Indexer.listener=message->{if(message.startsWith("Travel receipt.pdf saved"))saved.countDown();};
        LocalRecognizer.failSecondPage=false;
        try{
            ScanSaveDialog sheet=ScanSaveDialog.forPdf(Uri.fromFile(source),1736812800000L);
            sheet.show(host.getFragmentManager(),"scan");
            host.getFragmentManager().executePendingTransactions();
            AlertDialog dialog=(AlertDialog)sheet.getDialog();
            ((EditText)dialog.findViewById(R.id.scan_name)).setText("Travel receipt");
            Spinner folders=dialog.findViewById(R.id.scan_folder);
            folders.setSelection(folders.getCount()-1);
            ((EditText)dialog.findViewById(R.id.scan_new_folder)).setText("Trips");
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertTrue("Save waited for the blocked indexing worker",saved.await(5,TimeUnit.SECONDS));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertFalse(dialog.isShowing());
            JSONObject doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
            assertEquals("Queued",doc.getString("coverage"));
            assertEquals("Trips",doc.getJSONArray("folders").getString(0));
            assertEquals(1,lib.search("Travel receipt").length());
            InboxProvider provider=Robolectric.setupContentProvider(InboxProvider.class);
            try(java.io.InputStream in=new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    provider.openDocument(Long.toString(doc.getLong("id")),"r",null))){
                assertArrayEquals(Files.readAllBytes(source.toPath()),in.readAllBytes());
            }
        }finally{
            releaseWorker.countDown();
            Indexer.worker.submit(()->{}).get(15,TimeUnit.SECONDS);
            Indexer.listener=previous;
        }
        assertEquals(1,lib.search("copper lantern").length());
    }

    @Test public void filingIsAtomicAndResavingAddsMembershipWithoutOverwritingOtherNames()throws Exception{
        Indexer indexer=new Indexer(RuntimeEnvironment.getApplication());
        Library lib=indexer.lib;
        lib.db().execSQL("DELETE FROM docs");lib.db().execSQL("DELETE FROM folders");
        byte[] data={1,2,3};
        lib.db().execSQL("INSERT INTO folders(name) VALUES('Travel')");
        assertThrows(IllegalArgumentException.class,()->indexer.saveScan("Tickets",new ByteArrayInputStream(data),1,"Removed",false));
        assertEquals(0,lib.snapshot().getJSONArray("docs").length());
        long id=indexer.saveScan("Tickets",new ByteArrayInputStream(data),1,"Travel",false);
        assertEquals(id,indexer.saveScan("Tickets.pdf",new ByteArrayInputStream(data),1,"Claims",true));
        assertEquals(2,lib.snapshot().getJSONArray("docs").getJSONObject(0).getJSONArray("folders").length());
        assertNotEquals(id,indexer.saveScan("Tickets for claim",new ByteArrayInputStream(data),1,"Claims",false));
        assertEquals(2,lib.snapshot().getJSONArray("docs").length());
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
