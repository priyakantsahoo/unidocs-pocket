package app.unidocs.pocket;

import static org.junit.Assert.*;
import android.content.Context;
import android.os.Environment;
import android.os.Process;
import android.os.storage.StorageManager;
import org.junit.*;
import org.json.*;
import org.junit.runner.RunWith;
import org.junit.rules.TemporaryFolder;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.*;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.*;
import java.io.*;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,shadows=DeviceScanTest.ManagerEnvironment.class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class DeviceScanTest {
    @Implements(Environment.class)
    public static class ManagerEnvironment extends ShadowEnvironment {
        static boolean granted;
        @Implementation(minSdk=30) protected static boolean isExternalStorageManager(){return granted;}
    }
    @Rule public TemporaryFolder storage=new TemporaryFolder();
    @Before public void clearCatalog(){
        Library lib=Library.get(RuntimeEnvironment.getApplication());
        lib.db().execSQL("DELETE FROM docs");
        lib.db().execSQL("DELETE FROM sources");
        lib.db().execSQL("DELETE FROM folders");
        lib.db().execSQL("DELETE FROM excluded");
    }
    private File create(File root,String path,String body)throws IOException{
        File file=new File(root,path);file.getParentFile().mkdirs();
        Files.write(file.toPath(),body.getBytes(StandardCharsets.UTF_8));return file;
    }
    private File mountPrimaryVolume(Context context)throws Exception{
        File root=storage.newFolder("primary");
        ShadowStorageManager manager=Shadow.extract(context.getSystemService(StorageManager.class));
        manager.resetStorageVolumeList();
        manager.addStorageVolume(new StorageVolumeBuilder("vol",root,"Shared storage",Process.myUserHandle(),Environment.MEDIA_MOUNTED)
            .setIsPrimary(true).setFsUuid("12345678-1234-1234-1234-123456789012").build());
        return root;
    }
    @Test public void scansPublicDocumentsOnlyAndRemovesIndexOnRevocation()throws Exception{
        Context context=Library.get(RuntimeEnvironment.getApplication()).context;
        File root=mountPrimaryVolume(context);
        File original=create(root,"Download/attachment.md","Tax Invoice · Amount due 20 · cobalt sundial");
        create(root,"Android/data/other/private.md","forbidden");
        create(root,"Android/obb/other/secret.md","forbidden");
        create(root,"Android/media/example/Docs/note.md","field notebook");
        create(root,"Music/record.mp3","audio");
        create(root,"Download/system.TXT","diagnosticlog");
        Indexer indexer=new Indexer(context);Library lib=indexer.lib;DeviceScan scanner=new DeviceScan(indexer);
        lib.db().execSQL("DELETE FROM docs");lib.db().execSQL("DELETE FROM sources");
        indexer.importStream("mine.md",Formats.MD,new ByteArrayInputStream("inbox".getBytes(StandardCharsets.UTF_8)));
        ManagerEnvironment.granted=false;DeviceScan.select(context,true);scanner.scan();
        assertEquals(1,lib.snapshot().getJSONArray("docs").length());
        ManagerEnvironment.granted=true;
        assertTrue("permission",DeviceScan.granted());assertTrue("consent",DeviceScan.active(context));
        assertEquals("primary volume",root,DeviceScan.volumes(context).get("primary"));
        scanner.scan();scanner.scan();
        assertEquals(lib.snapshot().toString(),3,lib.snapshot().getJSONArray("docs").length());
        assertEquals(0,lib.search("diagnosticlog").length());
        assertEquals(1,lib.search("sundial").length());assertEquals(1,lib.search("Invoice").length());
        assertEquals(0,lib.search("forbidden").length());assertEquals(1,lib.search("notebook").length());
        assertEquals(original.getCanonicalFile(),DeviceScan.readable(lib,original.getCanonicalPath()));
        long scannedId=lib.idFor("item",original.getCanonicalPath());
        InboxProvider provider=org.robolectric.Robolectric.setupContentProvider(InboxProvider.class);
        try(android.os.ParcelFileDescriptor fd=provider.openDocument(Long.toString(scannedId),"r",null)){
            assertEquals(original.length(),fd.getStatSize());
        }
        assertThrows(FileNotFoundException.class,()->provider.openDocument(Long.toString(scannedId),"rw",null));
        assertFalse(provider.isChildDocument("inbox",Long.toString(scannedId)));
        create(root,"Download/attachment.md","revised octagon drawing");scanner.scan();
        assertEquals(1,lib.search("octagon").length());assertEquals(0,lib.search("sundial").length());
        org.json.JSONArray listed=lib.snapshot().getJSONArray("docs");
        for(int i=0;i<listed.length();i++){
            org.json.JSONObject document=listed.getJSONObject(i);
            if("note.md".equals(document.getString("name"))){
                assertEquals(1,new FileDeletion(lib).delete(new org.json.JSONArray().put(document)).getInt("deleted"));
                assertFalse(new File(root,"Android/media/example/Docs/note.md").exists());
                assertEquals(0,lib.search("notebook").length());
            }
        }
        ManagerEnvironment.granted=false;scanner.scan();
        assertEquals(0,lib.search("octagon").length());assertEquals(1,lib.snapshot().getJSONArray("docs").length());
        assertTrue(original.exists());DeviceScan.select(context,false);
    }

    @Test public void smartInboxReviewAndExclusionsSurviveRescanning()throws Exception{
        Library lib=Library.get(RuntimeEnvironment.getApplication());
        File root=mountPrimaryVolume(lib.context);
        ManagerEnvironment.granted=true;DeviceScan.select(lib.context,true);
        DeviceScan scanner=new DeviceScan(new Indexer(lib.context));
        File original=create(root,"Download/letter.md","periwinkle");
        create(root,"Download/sub/note.md","amethyst");
        create(root,"Downloads/bill.md","separate sibling");
        scanner.scan();
        long id=lib.idFor("item",original.getCanonicalPath());
        String key=original.getParentFile().getCanonicalPath()+"/";
        lib.reviewed(new JSONArray().put(id));
        scanner.scan();
        try(android.database.Cursor c=lib.document(id)){
            assertTrue(c.moveToFirst());assertEquals(1,Library.num(c,"reviewed"));
            assertEquals(key,Library.str(c,"directory"));
        }
        lib.ignoreFolder(id);
        assertEquals(1,lib.snapshot().getJSONArray("docs").length());
        assertEquals(0,lib.search("periwinkle").length());assertEquals(0,lib.search("amethyst").length());
        File arrival=create(root,"Download/new.md","new arrival");
        scanner.scan();assertEquals(-1,lib.idFor("item",arrival.getCanonicalPath()));
        assertTrue(original.exists());assertTrue(arrival.exists());
        lib.db().delete("excluded","directory=?",new String[]{key});
        scanner.scan();assertEquals(4,lib.snapshot().getJSONArray("docs").length());
        long newId=lib.idFor("item",arrival.getCanonicalPath());
        lib.move(new JSONArray().put(newId),"","Travel",true);
        try(android.database.Cursor c=lib.document(newId)){assertTrue(c.moveToFirst());assertEquals(1,Library.num(c,"reviewed"));}
        assertEquals(1,lib.search("periwinkle").length());
        DeviceScan.select(lib.context,false);
    }

    @Test public void linkedCopiesFollowFileChangesAndExcludedFolders()throws Exception{
        Library lib=Library.get(RuntimeEnvironment.getApplication());
        File root=mountPrimaryVolume(lib.context);
        ManagerEnvironment.granted=true;
        DeviceScan.select(lib.context,true);
        try{
            create(root,"Download/first.md","same");
            File second=create(root,"Documents/second.md","same");
            Indexer indexer=new Indexer(lib.context);
            indexer.refresh();
            assertEquals(1,lib.snapshot().getJSONArray("copyGroups").length());
            long stamp=second.lastModified();
            create(root,"Documents/second.md","edit");
            assertTrue(second.setLastModified(stamp+3000));
            indexer.refresh();
            assertEquals(0,lib.snapshot().getJSONArray("copyGroups").length());
            create(root,"Documents/second.md","same");
            assertTrue(second.setLastModified(stamp+6000));
            indexer.refresh();
            assertEquals(1,lib.snapshot().getJSONArray("copyGroups").length());
            lib.ignoreFolder(lib.idFor("item",second.getCanonicalPath()));
            assertEquals(0,lib.snapshot().getJSONArray("copyGroups").length());
            lib.db().delete("excluded","directory=?",new String[]{second.getParentFile().getCanonicalPath()+"/"});
            indexer.refresh();
            assertEquals(1,lib.snapshot().getJSONArray("copyGroups").length());
            Files.delete(second.toPath());
            indexer.refresh();
            assertEquals(0,lib.snapshot().getJSONArray("copyGroups").length());
        }finally{
            DeviceScan.select(lib.context,false);
        }
    }

    @Test public void duplicateCleanupChecksBothCopiesAndPreservesTheKeeper()throws Exception{
        Library lib=Library.get(RuntimeEnvironment.getApplication());
        File root=mountPrimaryVolume(lib.context);
        ManagerEnvironment.granted=true;DeviceScan.select(lib.context,true);
        File keep=create(root,"Download/first.md","same");
        File remove=create(root,"Documents/renamed.md","same");
        File separate=create(root,"Documents/other.md","diff");
        new Indexer(lib.context).refresh();
        long keepId=lib.idFor("item",keep.getCanonicalPath()),removeId=lib.idFor("item",remove.getCanonicalPath());
        DuplicateReview review=new DuplicateReview(lib);
        JSONArray groups=lib.snapshot().getJSONArray("copyGroups");
        assertEquals(groups.toString(),1,groups.length());
        JSONObject group=groups.getJSONObject(0);
        assertEquals(2,group.getJSONArray("ids").length());
        String digest=group.getString("digest");
        JSONArray selected=new JSONArray().put(new JSONObject().put("id",removeId).put("name","renamed.md")
            .put("stamp",remove.lastModified()).put("bytes",remove.length()));
        create(root,"Download/first.md","edit");
        assertEquals(1,review.clean(keepId,digest,selected).getJSONArray("failures").length());
        assertTrue(remove.exists());
        create(root,"Download/first.md","same");
        assertEquals(1,review.clean(removeId,digest,selected).getJSONArray("failures").length());
        assertEquals(1,review.clean(keepId,digest,selected).getInt("deleted"));
        assertTrue(keep.exists());assertFalse(remove.exists());assertTrue(separate.exists());
        assertEquals(0,lib.snapshot().getJSONArray("copyGroups").length());
        DeviceScan.select(lib.context,false);
    }

    @Test public void backgroundJobFindsNewDownloadsAndMessagingDocuments()throws Exception{
        Context context=Library.get(RuntimeEnvironment.getApplication()).context;
        File root=mountPrimaryVolume(context);
        Library lib=Library.get(context);
        lib.db().execSQL("DELETE FROM docs");
        lib.db().execSQL("DELETE FROM sources");
        ManagerEnvironment.granted=true;
        DeviceScan.select(context,true);
        AutoIndexJob.checkSources(context);
        android.app.job.JobScheduler jobs=context.getSystemService(android.app.job.JobScheduler.class);
        assertTrue(jobs.getPendingJob(AutoIndexJob.PERIODIC).isPersisted());
        assertNotNull(jobs.getPendingJob(AutoIndexJob.STORAGE_CHANGE).getTriggerContentUris());
        create(root,"Download/unlabelled.md","Tax Invoice. Amount due for a lapis sundial.");
        create(root,"Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/share.md","Amethyst workshop");
        assertEquals(0,lib.search("lapis").length());

        AutoIndexJob service=org.robolectric.Robolectric.buildService(AutoIndexJob.class).create().get();
        android.app.job.JobParameters params=Shadow.newInstanceOf(android.app.job.JobParameters.class);
        org.robolectric.util.ReflectionHelpers.setField(params,"jobId",AutoIndexJob.STORAGE_CHANGE);
        assertTrue(service.onStartJob(params));
        Indexer.worker.submit(()->{}).get(20,java.util.concurrent.TimeUnit.SECONDS);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(1,lib.search("lapis").length());
        assertEquals(1,lib.search("amethyst").length());
        assertEquals(1,lib.search("Invoice").length());
        assertNotNull(jobs.getPendingJob(AutoIndexJob.STORAGE_CHANGE));
        DeviceScan.select(context,false);
        AutoIndexJob.checkSources(context);
        assertNull(jobs.getPendingJob(AutoIndexJob.STORAGE_CHANGE));
        assertNull(jobs.getPendingJob(AutoIndexJob.PERIODIC));
        assertEquals(0,lib.search("amethyst").length());
    }
}
