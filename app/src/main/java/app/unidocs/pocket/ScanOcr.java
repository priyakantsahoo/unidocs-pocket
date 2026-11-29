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

final class ScanOcr {
    interface PageText { String read(int page) throws Exception; }
    static final String FAILED="Filename only · retry OCR";

    interface Pages<T> { T process(int count,PageText reader) throws Exception; }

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

    private ScanOcr(){}
}
