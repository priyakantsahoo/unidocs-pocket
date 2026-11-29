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
        static int pages=2,stop=-1;
        static ScanOcr.PageText override;
        static final java.util.List<Integer> visits=new java.util.ArrayList<>();
        @Implementation protected static Object withPages(android.content.Context context,File file,ScanOcr.Pages<?> operation)throws Exception{
            assertTrue(file.length()>0);
            return operation.process(pages,page->{
                if(page==stop)throw new java.util.concurrent.CancellationException();
                visits.add(page);
                if(override!=null)return override.read(page);
                if(page==0)return "Tax invoice. Amount due 75.";
                if(failSecondPage)throw new IOException("Unavailable page");
                return "Copper lantern";
            });
        }
    }

    @org.junit.Before public void resetRecognizer(){
        Library lib=Library.get(RuntimeEnvironment.getApplication());
        lib.db().execSQL("DELETE FROM docs");lib.db().execSQL("DELETE FROM folders");
        LocalRecognizer.pages=2;LocalRecognizer.stop=-1;LocalRecognizer.override=null;
        LocalRecognizer.visits.clear();LocalRecognizer.failSecondPage=false;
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

    @Test public void longCameraScanResumesThroughLegacyQueuePastPage300()throws Exception{
        Indexer indexer=new Indexer(RuntimeEnvironment.getApplication());
        Library lib=indexer.lib;
        long captured=1736812800000L;
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        try(com.tom_roush.pdfbox.pdmodel.PDDocument pdf=new com.tom_roush.pdfbox.pdmodel.PDDocument()){
            for(int i=0;i<302;i++)pdf.addPage(new com.tom_roush.pdfbox.pdmodel.PDPage());
            pdf.save(bytes);
        }
        long id=indexer.saveScan("Travel claim",new ByteArrayInputStream(bytes.toByteArray()),captured,"Claims",true);
        // Simulate an unfinished scan saved before camera OCR had a checkpoint queue.
        lib.db().delete("pdf_ocr","id=?",new String[]{Long.toString(id)});
        LocalRecognizer.pages=302;LocalRecognizer.stop=300;
        LocalRecognizer.override=page->page==0?"Starting invoice":page==301?"Final receipt":"";
        assertThrows(java.util.concurrent.CancellationException.class,indexer::resume);
        JSONObject pending=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals(300,pending.getInt("ocrPages"));assertEquals(300,LocalRecognizer.visits.size());
        lib.close();LocalRecognizer.stop=-1;
        PdfOcr recovered=new PdfOcr(Library.get(lib.context));
        assertEquals(id,recovered.next());
        AutoIndexJob.scheduleOcr(lib);
        android.app.job.JobInfo job=lib.context.getSystemService(android.app.job.JobScheduler.class).getPendingJob(AutoIndexJob.PDF_OCR);
        assertTrue(job.isPersisted());
        AutoIndexJob service=Robolectric.buildService(AutoIndexJob.class).create().get();
        android.app.job.JobParameters params=org.robolectric.shadow.api.Shadow.newInstanceOf(android.app.job.JobParameters.class);
        org.robolectric.util.ReflectionHelpers.setField(params,"jobId",job.getId());
        assertTrue(service.onStartJob(params));
        Indexer.worker.submit(()->{}).get(15,TimeUnit.SECONDS);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        for(int i=0;i<302;i++)assertEquals(i,LocalRecognizer.visits.get(i).intValue());
        assertEquals(302,LocalRecognizer.visits.size());
        JSONObject done=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        assertEquals(-1,done.getInt("ocrPages"));assertEquals(captured,done.getLong("creationDate"));
        assertEquals("Claims",done.getJSONArray("folders").getString(0));
        assertEquals("Filename and scan text",done.getString("coverage"));
        assertEquals(id,lib.search("starting invoice").getJSONObject(0).getLong("id"));
        assertEquals(id,lib.search("final receipt").getJSONObject(0).getLong("id"));
    }

    @Test public void replacedCameraPdfDiscardsOldPageText()throws Exception{
        Indexer indexer=new Indexer(RuntimeEnvironment.getApplication());
        Library lib=indexer.lib;
        long id=indexer.saveScan("Claim",new ByteArrayInputStream(new byte[]{1,2}),123,"",false);
        LocalRecognizer.override=page->"old contents";
        LocalRecognizer.stop=1;
        assertThrows(java.util.concurrent.CancellationException.class,()->indexer.index(id));
        try(Cursor c=lib.document(id)){
            assertTrue(c.moveToFirst());
            Files.write(lib.file(Library.str(c,"item")).toPath(),new byte[]{2,1});
        }
        lib.close();LocalRecognizer.stop=-1;LocalRecognizer.override=page->"replacement contents";
        new Indexer(lib.context).resume();
        assertEquals(java.util.Arrays.asList(0,0,1),LocalRecognizer.visits);
        assertEquals(0,lib.search("old").length());assertEquals(id,lib.search("replacement").getJSONObject(0).getLong("id"));
    }

    private String recognizePages(String name,int pages,ScanOcr.PageText reader)throws Exception{
        Indexer indexer=new Indexer(RuntimeEnvironment.getApplication());
        LocalRecognizer.pages=pages;LocalRecognizer.override=reader;
        long id=indexer.saveScan(name,new ByteArrayInputStream(new byte[]{1}),123,"",false);
        indexer.index(id);
        try(Cursor c=indexer.lib.document(id)){assertTrue(c.moveToFirst());return Library.str(c,"coverage");}
    }

    @Test public void noTextFailuresAndLargePagesHaveDistinctCoverage()throws Exception{
        assertEquals("Filename only · no text recognized",recognizePages("blank",2,i->" "));
        assertEquals(ScanOcr.FAILED,recognizePages("unreadable",1,i->{throw new IOException();}));
        String large="x".repeat(Extractor.MAX_TEXT-1);
        assertEquals("Partial scan text · index limit",recognizePages("long",3,i->i==0?large:"other"));
    }
}
