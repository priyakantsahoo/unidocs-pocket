package app.unidocs.pocket;

import static org.junit.Assert.*;
import android.content.Context;
import android.os.Environment;
import android.os.Process;
import android.os.storage.StorageManager;
import org.junit.*;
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
    private File create(File root,String path,String body)throws IOException{
        File file=new File(root,path);file.getParentFile().mkdirs();
        Files.write(file.toPath(),body.getBytes(StandardCharsets.UTF_8));return file;
    }
    @Test public void scansPublicDocumentsOnlyAndRemovesIndexOnRevocation()throws Exception{
        Context context=Library.get(RuntimeEnvironment.getApplication()).context;
        File root=storage.newFolder("primary");
        ShadowStorageManager manager=Shadow.extract(context.getSystemService(StorageManager.class));
        manager.resetStorageVolumeList();
        manager.addStorageVolume(new StorageVolumeBuilder("vol",root,"Shared storage",Process.myUserHandle(),Environment.MEDIA_MOUNTED)
            .setIsPrimary(true).setFsUuid("12345678-1234-1234-1234-123456789012").build());
        File original=create(root,"Download/attachment.txt","Tax Invoice · Amount due 20 · cobalt sundial");
        create(root,"Android/data/other/private.txt","forbidden");
        create(root,"Android/obb/other/secret.txt","forbidden");
        create(root,"Android/media/example/Docs/note.md","field notebook");
        create(root,"Music/record.mp3","audio");
        Indexer indexer=new Indexer(context);Library lib=indexer.lib;DeviceScan scanner=new DeviceScan(indexer);
        lib.db().execSQL("DELETE FROM docs");lib.db().execSQL("DELETE FROM sources");
        indexer.importStream("mine.txt",Formats.TXT,new ByteArrayInputStream("inbox".getBytes(StandardCharsets.UTF_8)));
        ManagerEnvironment.granted=false;DeviceScan.select(context,true);scanner.scan();
        assertEquals(1,lib.snapshot().getJSONArray("docs").length());
        ManagerEnvironment.granted=true;
        assertTrue("permission",DeviceScan.granted());assertTrue("consent",DeviceScan.active(context));
        assertEquals("primary volume",root,DeviceScan.volumes(context).get("primary"));
        scanner.scan();scanner.scan();
        assertEquals(lib.snapshot().toString(),3,lib.snapshot().getJSONArray("docs").length());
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
        create(root,"Download/attachment.txt","revised octagon drawing");scanner.scan();
        assertEquals(1,lib.search("octagon").length());assertEquals(0,lib.search("sundial").length());
        ManagerEnvironment.granted=false;scanner.scan();
        assertEquals(0,lib.search("octagon").length());assertEquals(1,lib.snapshot().getJSONArray("docs").length());
        assertTrue(original.exists());DeviceScan.select(context,false);
    }
}
