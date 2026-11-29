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
            {Formats.TXT,"Ticket PNR 904, coach B, sapphire".getBytes(StandardCharsets.UTF_16),"sapphire"},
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
