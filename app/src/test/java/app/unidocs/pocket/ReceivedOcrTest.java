package app.unidocs.pocket;

import android.app.job.*;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.*;
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject;
import java.io.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,shadows=ReceivedOcrTest.LocalPages.class,instrumentedPackages="app.unidocs.pocket")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class ReceivedOcrTest {
    @Implements(value=ScanOcr.class,isInAndroidSdk=false)
    public static class LocalPages {
        static final List<Integer> visits=new ArrayList<>();
        static int stop=-1;
        @Implementation protected static Object withPages(Context context,File pdf,ScanOcr.Pages<?> task)throws Exception{
            return task.process(3,page->{
                if(page==stop)throw new CancellationException();
                visits.add(page);
                return new String[]{"Tax invoice. Amount due 75.","Copper lantern","Cobalt glass"}[page];
            });
        }
    }
    private final Context context=RuntimeEnvironment.getApplication();
    private final Indexer indexer=new Indexer(context);
    private final Library lib=indexer.lib;
    private final PdfOcr queue=new PdfOcr(lib);
    @Before public void clear(){
        lib.db().execSQL("DELETE FROM docs");lib.db().execSQL("DELETE FROM excluded");
        LocalPages.visits.clear();LocalPages.stop=-1;
        PDFBoxResourceLoader.init(context);
    }
    private byte[] imagePdf(String title)throws Exception{
        try(PDDocument pdf=new PDDocument();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            pdf.getDocumentInformation().setTitle(title);
            PDImageXObject image=new PDImageXObject(pdf,new ByteArrayInputStream(new byte[]{0,64,100,-1}),null,2,2,8,PDDeviceGray.INSTANCE);
            for(int i=0;i<3;i++){
                PDPage page=new PDPage();pdf.addPage(page);
                try(PDPageContentStream stream=new PDPageContentStream(pdf,page)){stream.drawImage(image,40,100,250,250);}
            }
            pdf.save(out);return out.toByteArray();
        }
    }
    @Test public void importedPdfResumesAtNextPageAfterDatabaseReopenAndRunsWithResourceConstraints()throws Exception{
        byte[] pdf=imagePdf("Invoice");
        indexer.importStream("WhatsApp attachment.pdf",Formats.PDF,new ByteArrayInputStream(pdf),123);
        org.json.JSONObject doc=lib.snapshot().getJSONArray("docs").getJSONObject(0);
        long id=doc.getLong("id");
        assertTrue(doc.getBoolean("canRecognize"));assertEquals(0,lib.search("lantern").length());
        assertTrue(queue.request(id));assertTrue(queue.request(id));assertEquals(id,queue.next());
        AutoIndexJob.scheduleOcr(lib);
        JobInfo job=lib.context.getSystemService(JobScheduler.class).getPendingJob(AutoIndexJob.PDF_OCR);
        assertTrue(job.isPersisted());assertTrue(job.isRequireBatteryNotLow());assertTrue(job.isRequireStorageNotLow());
        LocalPages.stop=1;assertThrows(CancellationException.class,()->queue.run(id));
        assertEquals(1,lib.snapshot().getJSONArray("docs").getJSONObject(0).getInt("ocrPages"));
        lib.close();LocalPages.stop=-1;
        AutoIndexJob service=Robolectric.buildService(AutoIndexJob.class).create().get();
        JobParameters params=org.robolectric.shadow.api.Shadow.newInstanceOf(JobParameters.class);
        org.robolectric.util.ReflectionHelpers.setField(params,"jobId",AutoIndexJob.PDF_OCR);
        assertTrue(service.onStartJob(params));
        Indexer.worker.submit(()->{}).get(15,TimeUnit.SECONDS);
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(Arrays.asList(0,1,2),LocalPages.visits);
        assertEquals(-1,queue.next());assertEquals(id,lib.search("cobalt glass").getJSONObject(0).getLong("id"));
        assertFalse(queue.request(id));
        assertEquals(0,Library.strings(lib.query("SELECT id FROM pdf_ocr_pages")).length());
        try(Cursor c=lib.document(id)){
            assertTrue(c.moveToFirst());assertEquals(123,Library.num(c,"modified"));
            assertArrayEquals(pdf,java.nio.file.Files.readAllBytes(lib.file(Library.str(c,"item")).toPath()));
        }
        assertFalse(new File(context.getCacheDir(),PdfOcr.CACHE_FILE).exists());
    }

    @Test public void connectedDocumentResetsCheckpointsOnReplacementAndKeepsIndexOnUnchangedRescan()throws Exception{
        Uri tree=DocumentsContract.buildTreeDocumentUri("test.pdfs","root");
        Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,"attachment");
        byte[][] source={imagePdf("original")};
        Shadows.shadowOf(context.getContentResolver()).registerInputStreamSupplier(uri,()->new ByteArrayInputStream(source[0]));
        lib.db().execSQL("INSERT OR IGNORE INTO sources VALUES(?,'Downloads','Connected')",new Object[]{tree.toString()});
        long id=indexer.link(uri.toString(),tree.toString(),"download.pdf",Formats.PDF,source[0].length,0,"Downloads/","Downloads");
        assertTrue(queue.request(id));LocalPages.stop=2;assertThrows(CancellationException.class,()->queue.run(id));
        source[0]=imagePdf("replacement");LocalPages.stop=-1;queue.run(id);
        assertEquals(Arrays.asList(0,1,0,1,2),LocalPages.visits);
        indexer.link(uri.toString(),tree.toString(),"new name.pdf",Formats.PDF,source[0].length,0,"Downloads/","Downloads");
        assertEquals(id,lib.search("copper lantern").getJSONObject(0).getLong("id"));
        assertEquals(id,lib.search("new name").getJSONObject(0).getLong("id"));
        assertEquals("Filename and scan text",lib.snapshot().getJSONArray("docs").getJSONObject(0).getString("coverage"));
        assertFalse(queue.request(id));
    }

    @Test public void missingProviderMetadataUsesMeasuredLengthAndRechecksOnDemand()throws Exception{
        Uri tree=DocumentsContract.buildTreeDocumentUri("test.pdfs","root");
        Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,"memo");
        byte[][] source={"original".getBytes("UTF-8")};
        int[] reads={0};
        Shadows.shadowOf(context.getContentResolver()).registerInputStreamSupplier(uri,()->{reads[0]++;return new ByteArrayInputStream(source[0]);});
        lib.db().execSQL("INSERT OR IGNORE INTO sources VALUES(?,'Downloads','Connected')",new Object[]{tree.toString()});
        long id=indexer.link(uri.toString(),tree.toString(),"memo.md",Formats.MD,-1,0,"Downloads/","Downloads");
        int initial=reads[0];assertTrue(initial>0);
        indexer.link(uri.toString(),tree.toString(),"memo.md",Formats.MD,-1,0,"Downloads/","Downloads");
        assertEquals(initial,reads[0]);
        try(Cursor c=lib.document(id)){assertTrue(c.moveToFirst());assertEquals(8,Library.num(c,"measured_size"));}
        source[0]="replaced".getBytes("UTF-8");indexer.verifyUnknown=true;
        indexer.link(uri.toString(),tree.toString(),"memo.md",Formats.MD,-1,0,"Downloads/","Downloads");
        assertEquals(1,lib.search("replaced").length());
    }

    @Test public void protectedReplacementIsRecheckedBeforeRecognizing()throws Exception{
        byte[] input=imagePdf("source");
        indexer.importStream("policy.pdf",Formats.PDF,new ByteArrayInputStream(input));
        long id=lib.snapshot().getJSONArray("docs").getJSONObject(0).getLong("id");
        assertTrue(queue.request(id));
        try(PDDocument pdf=PDDocument.load(input);Cursor c=lib.document(id)){
            assertTrue(c.moveToFirst());
            com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission limits=new com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission();
            limits.setCanExtractContent(false);
            pdf.protect(new com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner-test","",limits));
            pdf.save(lib.file(Library.str(c,"item")));
        }
        queue.run(id);
        assertTrue(LocalPages.visits.isEmpty());
        assertFalse(queue.request(id));assertEquals(-1,queue.next());
        assertTrue(lib.snapshot().getJSONArray("docs").getJSONObject(0).getString("coverage").contains("protected"));
    }

    @Test public void textPdfIsIneligibleAndDeletingQueuedImportCleansItsPages()throws Exception{
        try(InputStream in=getClass().getResourceAsStream("/attachment.pdf")){
            indexer.importStream("Readable.pdf",Formats.PDF,in);
        }
        assertFalse(queue.request(lib.snapshot().getJSONArray("docs").getJSONObject(0).getLong("id")));
        indexer.importStream("image.pdf",Formats.PDF,new ByteArrayInputStream(imagePdf("image")));
        long id=lib.snapshot().getJSONArray("docs").getJSONObject(0).getLong("id");
        assertTrue(queue.request(id));LocalPages.stop=2;assertThrows(CancellationException.class,()->queue.run(id));
        lib.db().delete("docs","id=?",new String[]{Long.toString(id)});
        assertEquals(-1,queue.next());assertEquals(0,Library.strings(lib.query("SELECT id FROM pdf_ocr_pages")).length());
    }
}
