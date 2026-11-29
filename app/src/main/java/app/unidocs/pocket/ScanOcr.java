package app.unidocs.pocket;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import java.io.File;
import java.util.concurrent.CancellationException;

final class ScanOcr {
    interface PageText { String read(int page) throws Exception; }
    static final String FAILED="Filename only · retry OCR";

    interface Pages<T> { T process(int count,PageText reader) throws Exception; }

    static Extractor.Result read(Context context,File pdf){
        try{return withPages(context,pdf,ScanOcr::collect);}
        catch(CancellationException e){throw e;}
        catch(Exception e){return new Extractor.Result("",FAILED);}
    }

    static <T> T withPages(Context context,File pdf,Pages<T> operation)throws Exception{
        ActivityManager memory=context.getSystemService(ActivityManager.class);
        int edge=memory.isLowRamDevice()||memory.getMemoryClass()<=128?1600:2400;
        try(ParcelFileDescriptor fd=ParcelFileDescriptor.open(pdf,ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer renderer=new PdfRenderer(fd);
            TextRecognizer recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)){
            return operation.process(renderer.getPageCount(),i->{
                try(PdfRenderer.Page page=renderer.openPage(i)){
                    // Keep a single page in memory, including for long receipts or large source scans.
                    double scale=(double)edge/Math.max(page.getWidth(),page.getHeight());
                    int width=Math.max(1,(int)Math.round(page.getWidth()*scale));
                    int height=Math.max(1,(int)Math.round(page.getHeight()*scale));
                    Bitmap image=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
                    boolean canRecycle=true;
                    try{
                        image.eraseColor(Color.WHITE);
                        page.render(image,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        return Tasks.await(recognizer.process(InputImage.fromBitmap(image,0))).getText();
                    }catch(InterruptedException e){
                        // The recognizer may still hold this bitmap when a background job stops.
                        canRecycle=false;
                        throw e;
                    }finally{if(canRecycle)image.recycle();}
                }
            });
        }
    }

    static Extractor.Result collect(int pages,PageText source){
        StringBuilder text=new StringBuilder();
        int failed=0;
        boolean truncated=false;
        for(int i=0;i<pages;i++){
            Indexer.checkpoint();
            try{
                String recognized=source.read(i).replace('\0',' ').trim();
                if(recognized.isEmpty())continue;
                if(text.length()>0)text.append('\n');
                int count=Math.min(Extractor.MAX_TEXT-text.length(),recognized.length());
                text.append(recognized,0,count);
                if(text.length()==Extractor.MAX_TEXT){
                    truncated=count<recognized.length()||i+1<pages;
                    break;
                }
            }catch(InterruptedException e){Thread.currentThread().interrupt();throw new CancellationException();}
            catch(CancellationException e){throw e;}
            catch(Exception e){failed++;}
        }
        String coverage;
        if(failed>0)coverage=text.length()==0?FAILED:"Partial scan text · retry OCR";
        else if(truncated)coverage="Partial scan text · index limit";
        else coverage=text.length()==0?"Filename only · no text recognized":"Filename and scan text";
        return new Extractor.Result(text.toString(),coverage);
    }

    private ScanOcr(){}
}
