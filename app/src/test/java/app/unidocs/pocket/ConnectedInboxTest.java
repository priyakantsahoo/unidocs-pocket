package app.unidocs.pocket;

import static org.junit.Assert.*;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowContentResolver;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class ConnectedInboxTest {
    static final String AUTH="test.files";
    public static class Source extends ContentProvider {
        File data;
        final List<String> visits=new ArrayList<>();
        public boolean onCreate(){return true;}
        public Cursor query(Uri uri,String[] cols,String selection,String[] args,String sort){
            MatrixCursor result=new MatrixCursor(cols);
            String id=DocumentsContract.getDocumentId(uri);
            if(!uri.getPath().endsWith("/children")){result.addRow(new Object[]{"Work"});return result;}
            visits.add(id);
            if(id.equals("root")){
                result.addRow(new Object[]{"a","Reports",Document.MIME_TYPE_DIR,0,0});
                result.addRow(new Object[]{"b","Invoices",Document.MIME_TYPE_DIR,0,0});
            }else if(id.equals("a")){
                result.addRow(new Object[]{"x","offer.md","text/markdown",data.length(),123});
                result.addRow(new Object[]{"c","Old",Document.MIME_TYPE_DIR,0,0});
            }else result.addRow(new Object[]{id+"2","note.md","text/markdown",data.length(),123});
            return result;
        }
        public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
            return ParcelFileDescriptor.open(data,ParcelFileDescriptor.MODE_READ_ONLY);
        }
        public String getType(Uri u){return "text/markdown";}
        public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
        public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
        public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    }
    @Test public void exclusionsRespectOpaqueProviderDirectoryHierarchy()throws Exception{
        Context context=RuntimeEnvironment.getApplication();
        android.content.pm.ProviderInfo info=new android.content.pm.ProviderInfo();
        info.authority=AUTH;
        Source provider=new Source();
        provider.attachInfo(context,info);
        provider.data=File.createTempFile("provider",".md",context.getCacheDir());
        try(FileWriter out=new FileWriter(provider.data)){out.write("business notebook");}
        ShadowContentResolver.registerProviderInternal(AUTH,provider);
        Library lib=Library.get(context);
        lib.db().execSQL("DELETE FROM docs");lib.db().execSQL("DELETE FROM excluded");
        Uri tree=DocumentsContract.buildTreeDocumentUri(AUTH,"root");
        for(String fileId:Arrays.asList("x","b2","c2")){
            Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,fileId);
            org.robolectric.Shadows.shadowOf(context.getContentResolver()).registerInputStreamSupplier(uri,
                ()->new ByteArrayInputStream("business notebook".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        Indexer indexer=new Indexer(context);indexer.connect(tree);
        long id=lib.idFor("item",DocumentsContract.buildDocumentUriUsingTree(tree,"x").toString());
        assertTrue(id>0);
        try(Cursor c=lib.document(id)){assertTrue(c.moveToFirst());assertEquals("Work/Reports",Library.str(c,"directory_label"));}
        lib.ignoreFolder(id);provider.visits.clear();indexer.scan(tree);
        assertEquals(Arrays.asList("root","b"),provider.visits);
        assertEquals(1,lib.snapshot().getJSONArray("docs").length());
        assertEquals(1,lib.search("notebook").length());
        assertTrue(provider.data.exists());
    }
}
