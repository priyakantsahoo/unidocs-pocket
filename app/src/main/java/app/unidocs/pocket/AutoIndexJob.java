package app.unidocs.pocket;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Android owns the wakeups. Source checks and OCR use the serialized indexing worker. */
public final class AutoIndexJob extends JobService {
    static final int PERIODIC = 101, STORAGE_CHANGE = 102, PDF_OCR = 103;
    // Only the service and main-thread request handoff update this flag.
    private static boolean recognizing;
    private static boolean resumeQueued;
    private static volatile long lastFullCheck=-1;
    private static boolean recentlyChecked(){
        long last=lastFullCheck;
        return last>=0&&android.os.SystemClock.elapsedRealtime()-last<TimeUnit.MINUTES.toMillis(3);
    }
    static synchronized void onResumeCheck(Context context){
        if(resumeQueued||recentlyChecked())return;
        resumeQueued=true;
        Indexer.worker.execute(()->{
            boolean yielded=false;
            try{if(!recentlyChecked())Indexer.worker.maintenance(()->checkSources(context));}
            catch(IndexWorker.YieldToUser busy){yielded=true;}
            catch(RuntimeException error){Indexer.notifyUi("Source check interrupted. Pocket will retry.");}
            finally{synchronized(AutoIndexJob.class){resumeQueued=false;}}
            if(yielded)onResumeCheck(context);
        });
    }
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<JobParameters, Future<?>> running = new HashMap<>();

    static void configure(Library lib) {
        Context context = lib.context;
        JobScheduler jobs = context.getSystemService(JobScheduler.class);
        boolean device = DeviceScan.active(context);
        boolean hasTrees;
        try (Cursor c = lib.query("SELECT 1 FROM sources WHERE uri<>? LIMIT 1", DeviceScan.SOURCE)) {
            hasTrees = c.moveToFirst();
        }
        scheduleOcr(lib);
        if (device || hasTrees) {
            if (jobs.getPendingJob(PERIODIC) == null) {
                jobs.schedule(builder(context, PERIODIC)
                    .setPeriodic(TimeUnit.MINUTES.toMillis(15))
                    .setPersisted(true).build());
            }
        } else {
            jobs.cancel(PERIODIC);
        }
        if (!device) jobs.cancel(STORAGE_CHANGE);
        else if (jobs.getPendingJob(STORAGE_CHANGE) == null) watchStorage(context);
    }

    static void scheduleOcr(Library lib){
        JobScheduler jobs=lib.context.getSystemService(JobScheduler.class);
        if(new PdfOcr(lib).next()!=-1 && jobs.getPendingJob(PDF_OCR)==null){
            submitOcrJob(lib);
        }
    }

    static void onOcrRequested(Library lib){
        new Handler(Looper.getMainLooper()).post(()->{
            // A fresh request may arrive as Android is retiring a completed job with this ID.
            if(!recognizing&&new PdfOcr(lib).next()!=-1)submitOcrJob(lib);
        });
    }

    private static void submitOcrJob(Library lib){
        lib.context.getSystemService(JobScheduler.class).schedule(builder(lib.context,PDF_OCR)
            .setPersisted(true).setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build());
    }

    private static JobInfo.Builder builder(Context context, int id) {
        return new JobInfo.Builder(id, new ComponentName(context, AutoIndexJob.class));
    }

    private static void watchStorage(Context context) {
        // Include volume-specific notifications as well as the merged external volume.
        JobInfo.TriggerContentUri changes = new JobInfo.TriggerContentUri(
            Uri.parse("content://media/"), JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS);
        context.getSystemService(JobScheduler.class).schedule(builder(context, STORAGE_CHANGE)
            .addTriggerContentUri(changes)
            .setTriggerContentUpdateDelay(TimeUnit.SECONDS.toMillis(15))
            .setTriggerContentMaxDelay(TimeUnit.MINUTES.toMillis(2)).build());
    }

    static void checkSources(Context context) {
        Indexer indexer = new Indexer(context);
        indexer.resume();
        indexer.refresh();
        configure(indexer.lib);
        lastFullCheck=android.os.SystemClock.elapsedRealtime();
    }

    private boolean changedDocuments(Uri[] changes){
        if(changes==null||changes.length==0||changes.length>40||!DeviceScan.active(this))return false;
        Indexer indexer=new Indexer(this);DeviceScan scan=new DeviceScan(indexer);
        java.util.Set<Uri> affectedTrees=new java.util.LinkedHashSet<>();
        for(Uri uri:changes)if(!scan.refreshMediaItem(uri,affectedTrees))return false;
        for(Uri tree:affectedTrees)indexer.scan(tree);
        indexer.publishChanges();
        new DuplicateReview(indexer.lib).updateFingerprints();
        return true;
    }
    @Override public boolean onStartJob(JobParameters params) {
        if(params.getJobId()==PDF_OCR)recognizing=true;
        Future<?> task = Indexer.worker.submit(() -> {
            boolean retry = false,yielded=false;
            try {
                Indexer.worker.maintenance(()->{
                    if(params.getJobId()==PDF_OCR){
                        PdfOcr queue=new PdfOcr(Library.get(this));
                        long id=queue.next();
                        if(id!=-1){Indexer.checkpoint();queue.run(id);}
                    }else if(params.getJobId()!=STORAGE_CHANGE||!changedDocuments(params.getTriggeredContentUris())){
                        checkSources(getApplicationContext());
                    }
                });
            } catch(IndexWorker.YieldToUser busy){yielded=true;} catch (RuntimeException error) {
                retry = true;
            }
            boolean shouldRetry = retry, continueAfterUser=yielded;
            main.post(() -> {
                if (running.remove(params) == null) return;
                if(continueAfterUser){onStartJob(params);return;}
                // Content-trigger jobs are one-shot. Replacing this job before completion
                // carries forward notifications received while the scan was running.
                if (params.getJobId() == STORAGE_CHANGE && DeviceScan.active(this)) watchStorage(this);
                if(params.getJobId()==PDF_OCR&&!shouldRetry&&new PdfOcr(Library.get(this)).next()!=-1){
                    onStartJob(params);
                    return;
                }
                if(params.getJobId()==PDF_OCR)recognizing=false;
                jobFinished(params, shouldRetry);
                Indexer.notifyStatus();
            });
        });
        running.put(params, task);
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if(params.getJobId()==PDF_OCR)recognizing=false;
        Future<?> task = running.remove(params);
        if (task != null) task.cancel(true);
        return true;
    }
}
