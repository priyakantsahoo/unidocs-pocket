package app.unidocs.pocket;

import android.content.Context;
import android.util.Xml;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import org.jsoup.Jsoup;
import org.xmlpull.v1.XmlPullParser;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class Extractor {
    static final long MAX_FILE = 64L * 1024 * 1024;
    static final String IMAGE_ONLY="Filename only · no readable text";
    static final int MAX_TEXT = 1_000_000;
    static final class Result {
        final String text, coverage;
        long saved,created;
        Result(String text,String coverage){this.text=text;this.coverage=coverage;}
    }
    private static final class Limit extends IOException {}
    private static final class Output extends Writer {
        final StringBuilder text=new StringBuilder();
        public void write(char[] chars,int offset,int length) throws IOException {
            int count=Math.min(MAX_TEXT-text.length(),length);
            text.append(chars,offset,count);
            if(count<length)throw new Limit();
        }
        public void flush(){} public void close(){}
    }
    static Result read(Context context,Formats format,File file,boolean datesOnly){
        if(file.length()>MAX_FILE)return new Result("","Filename only · over 64 MB");
        Output out=new Output();
        String coverage="Filename and text";
        Result dates=new Result("","");
        try {
            switch(format){
                case PDF:
                    PDFBoxResourceLoader.init(context);
                    MemoryUsageSetting memory=MemoryUsageSetting.setupMixed(16L<<20);
                    memory.setTempDir(context.getCacheDir());
                    try(PDDocument pdf=PDDocument.load(file,memory)){
                        com.tom_roush.pdfbox.pdmodel.PDDocumentInformation info=pdf.getDocumentInformation();
                        Calendar saved=info.getModificationDate(),created=info.getCreationDate();
                        dates.saved=saved==null?0:saved.getTimeInMillis();
                        dates.created=created==null?0:created.getTimeInMillis();
                        if(datesOnly)return dates;
                        if(!pdf.getCurrentAccessPermission().canExtractContent()){coverage="Filename only · protected PDF";break;}
                        PDFTextStripper stripper=new PDFTextStripper();
                        stripper.setEndPage(300);
                        stripper.writeText(pdf,out);
                        if(pdf.getNumberOfPages()>300)coverage="Partial text · first 300 pages";
                    }
                    break;
                case DOCX: case XLSX: case PPTX:
                    try(ZipFile zip=new ZipFile(file)){
                        officeDates(zip,dates);
                        if(datesOnly)return dates;
                        office(zip,format,out);
                    }
                    break;
                case HTML:
                    if(file.length()>4L<<20)return new Result("","Filename only · large HTML");
                    out.write(Jsoup.parse(file,null,"").text());break;
                case MD:
                    try(Reader in=textReader(file)){char[] block=new char[8192];int n;while((n=in.read(block))!=-1)out.write(block,0,n);}
                    break;
                default: return new Result("","Filename only · legacy Office");
            }
        } catch(Limit e){coverage="Partial text · index limit";}
        catch(Exception e){out.text.setLength(0);coverage="Filename only · unavailable or protected text";}
        String text=out.text.toString().replace('\u0000',' ').trim();
        Result result=new Result(text,text.isEmpty()&&(coverage.equals("Filename and text")||coverage.equals("Partial text · first 300 pages"))?IMAGE_ONLY:coverage);
        result.saved=dates.saved;result.created=dates.created;
        return result;
    }
    private static Reader textReader(File file)throws IOException{
        BufferedInputStream in=new BufferedInputStream(new FileInputStream(file));
        in.mark(3);int a=in.read(),b=in.read(),c=in.read();in.reset();
        Charset charset=StandardCharsets.UTF_8;
        if((a==254&&b==255)||(a==255&&b==254))charset=StandardCharsets.UTF_16;
        else if(a==239&&b==187&&c==191)in.skip(3);
        return new InputStreamReader(in,charset);
    }
    private static boolean include(String path,Formats format){
        if(format==Formats.DOCX)return path.matches("word/(document|header[0-9]+|footer[0-9]+|footnotes|endnotes)\\.xml");
        if(format==Formats.PPTX)return path.matches("ppt/(slides/slide|notesSlides/notesSlide)[0-9]+\\.xml");
        return path.equals("xl/sharedStrings.xml")||path.matches("xl/worksheets/sheet[0-9]+\\.xml");
    }
    private static void officeDates(ZipFile zip,Result dates){
        ZipEntry core=zip.getEntry("docProps/core.xml");
        if(core==null||core.getSize()<0||core.getSize()>65536)return;
        try(InputStream in=zip.getInputStream(core)){
            XmlPullParser xml=Xml.newPullParser();
            xml.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true);
            xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);
            xml.setInput(in,null);
            for(int event=xml.nextToken();event!=XmlPullParser.END_DOCUMENT;event=xml.nextToken()){
                if(event==XmlPullParser.DOCDECL)return;
                if(event!=XmlPullParser.START_TAG||!"http://purl.org/dc/terms/".equals(xml.getNamespace()))continue;
                String tag=xml.getName();
                if(!"modified".equals(tag)&&!"created".equals(tag))continue;
                String value=xml.nextText().trim();
                try{
                    long time=java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli();
                    if("modified".equals(tag))dates.saved=time;else dates.created=time;
                }catch(java.time.DateTimeException ignored){/* Optional property has no usable timestamp. */}
            }
        }catch(Exception ignored){/* Malformed properties must not prevent content indexing. */}
    }
    private static void office(ZipFile zip,Formats format,Output out)throws Exception{
        long budget=MAX_FILE;
        Enumeration<? extends ZipEntry> entries=zip.entries();
        while(entries.hasMoreElements()){
            ZipEntry entry=entries.nextElement();
            if(!include(entry.getName(),format))continue;
            if(entry.getSize()<0 || entry.getSize()>budget)throw new Limit();
            budget-=entry.getSize();
            try(InputStream in=zip.getInputStream(entry)){
                XmlPullParser xml=Xml.newPullParser();
                xml.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true);
                xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false);
                xml.setInput(in,null);
                boolean inText=false,sharedCell=false;
                for(int event=xml.getEventType();event!=XmlPullParser.END_DOCUMENT;event=xml.nextToken()){
                    if(event==XmlPullParser.DOCDECL)throw new IOException("Unexpected XML declaration");
                    String tag=xml.getName();
                    if(event==XmlPullParser.START_TAG){
                        if("c".equals(tag))sharedCell="s".equals(xml.getAttributeValue(null,"t"));
                        inText="t".equals(tag)||("v".equals(tag)&&!sharedCell);
                        if("tab".equals(tag)||"br".equals(tag))out.write(" ");
                    }else if((event==XmlPullParser.TEXT||event==XmlPullParser.CDSECT||event==XmlPullParser.ENTITY_REF)&&inText)out.write(xml.getText());
                    else if(event==XmlPullParser.END_TAG){
                        inText=false;
                        if("p".equals(tag)||"si".equals(tag)||"c".equals(tag))out.write(" ");
                    }
                }
            }
            out.write("\n");
        }
    }
}
