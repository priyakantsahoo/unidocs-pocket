package app.unidocs.pocket;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.view.View;
import android.webkit.*;
import android.widget.Toast;
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult;
import org.json.*;
import java.io.*;
import java.util.*;

public final class MainActivity extends Activity {
    private static final int FILES=1,TREE=2,EXPORT=3,DEVICE_PERMISSION=4,SMART_SCAN=5;
    private static final String ORIGIN="https://pocket.invalid/";
    private WebView web;
    private final java.util.concurrent.ExecutorService searches=java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile int latestSearch;
    private Library lib;
    private Indexer indexer;
    private long exportId=-1;
    private boolean systemHandoff,welcomeOnReturn,preparingScanner,resumed,returningFromScanner;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Runnable refresh=()->{if(web!=null)web.evaluateJavascript("window.refreshPocket && refreshPocket()",null);};
    private final Indexer.Listener listener=new Indexer.Listener(){
      public void sourceStatus(){main.post(()->{if(web!=null)web.evaluateJavascript("window.sourceStatus && sourceStatus()",null);});}
      public void changed(String message){main.post(()->{
        if(isDestroyed())return;
        if(!message.isEmpty())toast(message);
        main.removeCallbacks(refresh);main.postDelayed(refresh,140);
    });}};
    private interface Job {void run() throws Exception;}
    private void work(Job job){
        Indexer.worker.user(()->{try{job.run();}catch(Exception e){Indexer.notifyUi("Could not complete this action. "+message(e));}finally{Indexer.notifyUi("");}});
    }
    private static String message(Exception e){return e.getMessage()==null?"Check file access and try again.":e.getMessage();}
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);lib=Library.get(this);indexer=new Indexer(this);
        if(state!=null)exportId=state.getLong("exportId",-1);
        web=new WebView(this);web.setBackgroundColor(Color.rgb(167,223,230));setContentView(web);
        if(Build.VERSION.SDK_INT>=30){
            web.setOnApplyWindowInsetsListener((v,i)->{
                android.graphics.Insets bars=i.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());
                if(Build.VERSION.SDK_INT>=35)v.setPadding(bars.left,bars.top,bars.right,bars.bottom);
                return i;
            });
        }
        WebView.setWebContentsDebuggingEnabled((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0);
        WebSettings settings=web.getSettings();settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);settings.setBlockNetworkLoads(true);
        web.addJavascriptInterface(new Bridge(),"Pocket");
        web.setWebViewClient(new WebViewClient(){
            public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return true;}
            public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request){
                String url=request.getUrl().toString();String asset=url.startsWith(ORIGIN)?url.substring(ORIGIN.length()):"";
                if(Arrays.asList("index.html","pocket.css","format-icons.js","pocket.js","review.js","welcome.webp").contains(asset)){
                    String type=asset.endsWith(".html")?"text/html":asset.endsWith(".css")?"text/css":asset.endsWith(".webp")?"image/webp":"application/javascript";
                    try{return new WebResourceResponse(type,asset.endsWith(".webp")?null:"UTF-8",getAssets().open("ui/"+asset));}catch(IOException ignored){}
                }
                return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
            }
        });
        web.loadUrl(ORIGIN+"index.html");
        Indexer.listener=listener;
        receive(getIntent());
    }
    private void handoff(Intent intent,int request){
        systemHandoff=true;
        try{startActivityForResult(intent,request);}
        catch(RuntimeException e){systemHandoff=false;throw e;}
    }
    private void welcome(){if(web!=null)web.evaluateJavascript("window.showPocketWelcome && showPocketWelcome()",null);}
    @Override protected void onUserLeaveHint(){super.onUserLeaveHint();welcomeOnReturn=!systemHandoff;}
    @Override protected void onStart(){super.onStart();if(welcomeOnReturn)welcome();}
    @Override protected void onPause(){resumed=false;super.onPause();}
    @Override protected void onResume(){super.onResume();resumed=true;systemHandoff=false;welcomeOnReturn=false;Indexer.listener=listener;
        if(DeviceScan.selected(this)&&!DeviceScan.granted()){
            DeviceScan.select(this,false);work(()->DeviceScan.forget(lib));
        }
        if(!returningFromScanner)AutoIndexJob.onResumeCheck(getApplicationContext());
        returningFromScanner=false;
        main.post(refresh);}
    @Override protected void onDestroy(){
        if(Indexer.listener==listener)Indexer.listener=null;main.removeCallbacksAndMessages(null);
        if(web!=null){web.removeJavascriptInterface("Pocket");web.destroy();web=null;}
        searches.shutdownNow();
        super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putLong("exportId",exportId);}
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);
        if(Intent.ACTION_MAIN.equals(intent.getAction())&&intent.hasCategory(Intent.CATEGORY_LAUNCHER))welcome();
        receive(intent);}
    @Override public void onBackPressed(){web.evaluateJavascript("typeof pocketBack==='function' && pocketBack()",result->{if(!"true".equals(result))finish();});}
    private void receive(Intent intent){
        if(intent==null)return;String action=intent.getAction();
        if(!Intent.ACTION_SEND.equals(action)&&!Intent.ACTION_SEND_MULTIPLE.equals(action))return;
        LinkedHashSet<Uri> items=new LinkedHashSet<>();
        if(Intent.ACTION_SEND.equals(action)){
            Object stream=intent.getParcelableExtra(Intent.EXTRA_STREAM);if(stream instanceof Uri)items.add((Uri)stream);
        }else{
            ArrayList<?> streams=intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if(streams!=null)for(Object item:streams)if(item instanceof Uri)items.add((Uri)item);
        }
        collect(intent,items);
        if(items.isEmpty())return;
        new AlertDialog.Builder(this).setTitle("Save to Pocket?")
            .setMessage("Keep "+items.size()+" shared document(s) in your Pocket inbox.")
            .setNegativeButton("Cancel",(d,w)->setIntent(new Intent()))
            .setPositiveButton("Save",(d,w)->{setIntent(new Intent());imports(items);}).show();
    }
    private static void collect(Intent intent,Set<Uri> items){
        ClipData clip=intent.getClipData();
        if(clip!=null)for(int i=0;i<clip.getItemCount();i++){Uri uri=clip.getItemAt(i).getUri();if(uri!=null)items.add(uri);}
        if(intent.getData()!=null)items.add(intent.getData());
    }
    private void imports(Set<Uri> uris){
        toast("Importing documents…");
        work(()->{
            int saved=0,existing=0,failed=0;
            for(Uri uri:uris){
                try{if(indexer.importFile(uri).equals("Already in Pocket"))existing++;else saved++;}
                catch(Exception e){failed++;}
            }
            DuplicateReview.schedule(lib);
            InboxProvider.notifyInbox(lib);
            Indexer.notifyUi(saved+" saved"+(existing>0?" · "+existing+" already in Pocket":"")+(failed>0?" · "+failed+" unsupported or unreadable":""));
        });
    }
    private void startSmartScan(){
        if(preparingScanner)return;
        preparingScanner=true;
        GmsDocumentScannerOptions options=new GmsDocumentScannerOptions.Builder()
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
            .setGalleryImportAllowed(false).build();
        toast("Opening Smart Scan…");
        GmsDocumentScanning.getClient(options).getStartScanIntent(this).addOnCompleteListener(task->{
            preparingScanner=false;
            if(isDestroyed()||isFinishing()||!resumed)return;
            if(!task.isSuccessful()){
                new AlertDialog.Builder(this).setTitle("Smart Scan unavailable")
                    .setMessage("Smart Scan needs a supported phone with Google Play services. Connect once to download the scanner, then try again.")
                    .setPositiveButton("OK",null).show();
                return;
            }
            try{
                systemHandoff=true;
                startIntentSenderForResult(task.getResult(),SMART_SCAN,null,0,0,0);
            }catch(IntentSender.SendIntentException e){systemHandoff=false;toast("Could not open Smart Scan. Try again.");}
        });
    }
    private void saveScan(Intent data){
        GmsDocumentScanningResult result=GmsDocumentScanningResult.fromActivityResultIntent(data);
        if(result==null||result.getPdf()==null){toast("Smart Scan returned no PDF. Please scan again.");return;}
        ScanSaveDialog.forPdf(result.getPdf().getUri(),System.currentTimeMillis())
            .show(getFragmentManager(),"saveScan");
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==DEVICE_PERMISSION){
            if(DeviceScan.granted())enableDeviceScan();
            else toast("Device scan is off. You can still connect a folder or import files.");
            return;
        }
        if(request==SMART_SCAN){
            // The warm camera round trip is part of the current library session.
            returningFromScanner=systemHandoff;
            if(result==RESULT_OK&&data!=null)saveScan(data);
            else if(result!=RESULT_CANCELED)toast("Smart Scan could not finish. Please try again.");
            return;
        }
        if(result!=RESULT_OK||data==null)return;
        Uri uri=data.getData();
        if(request==FILES){Set<Uri> uris=new LinkedHashSet<>();collect(data,uris);imports(uris);}
        if(request==TREE&&uri!=null){work(()->{
            if(InboxProvider.AUTH.equals(uri.getAuthority()))throw new IOException("Pocket already indexes its inbox.");
            int grants=data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            getContentResolver().takePersistableUriPermission(uri,grants);indexer.connect(uri);
        });}
        if(request==EXPORT&&uri!=null){
            long id=exportId;exportId=-1;work(()->{
                try(Cursor c=lib.document(id)){if(!c.moveToFirst())throw new FileNotFoundException();
                    Uri source=lib.uri(c);
                    if(source.equals(uri))throw new IOException("Choose a different destination.");
                    try(InputStream in=getContentResolver().openInputStream(source);OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                        Indexer.copy(in,out,Long.MAX_VALUE,null);
                    }
                    Indexer.notifyUi("Copy saved");
                }
            });
        }
    }
    private void enableDeviceScan(){
        DeviceScan.select(this,true);toast("Scanning documents on this device…");
        work(()->{AutoIndexJob.configure(lib);new DeviceScan(indexer).scan();new DuplicateReview(lib).updateFingerprints();});main.post(refresh);
    }
    private void permissionScreen(boolean enabling){
        if(!DeviceScan.supported())return;
        if(enabling&&DeviceScan.granted()){enableDeviceScan();return;}
        try{
            Intent intent=new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+getPackageName()));
            handoff(intent,enabling?DEVICE_PERMISSION:-1);
        }catch(ActivityNotFoundException e){
            try{
                Intent fallback=new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                handoff(fallback,enabling?DEVICE_PERMISSION:-1);
            }catch(ActivityNotFoundException missing){toast("This phone does not offer the All files access settings screen.");}
        }
    }
    private void documentAction(String action,long id){
        try(Cursor c=lib.document(id)){
            if(!c.moveToFirst())throw new FileNotFoundException();Uri uri=lib.uri(c);
            String mime=Formats.valueOf(Library.str(c,"format")).mime,name=Library.str(c,"name");
            if("export".equals(action)){
                exportId=id;handoff(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE,name),EXPORT);return;
            }
            Intent send;
            if("open".equals(action))send=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime);
            else send=new Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,uri);
            send.setClipData(ClipData.newRawUri(name,uri));send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser=Intent.createChooser(send,"open".equals(action)?"Open document":"Share a copy");
            if("open".equals(action)){
                chooser.putExtra(Intent.EXTRA_CHOSEN_COMPONENT_INTENT_SENDER,OpenHistoryReceiver.callback(this,id).getIntentSender());
            }
            handoff(chooser,-1);
        }catch(Exception e){toast("Could not open the document. Check access and installed apps.");}
    }
    public final class Bridge {
        @JavascriptInterface public void reviewDocuments(String ids)throws JSONException{lib.reviewed(new JSONArray(ids));}
        @JavascriptInterface public void ignoreDirectory(long id){lib.ignoreFolder(id);}
        @JavascriptInterface public void restoreDirectory(String key){
            lib.db().delete("excluded","directory=?",new String[]{key});
            work(indexer::refresh);
        }
        @JavascriptInterface public void cleanDuplicates(long keep,String digest,String items){
            work(()->{
                JSONObject report;
                try{
                    DuplicateReview review=new DuplicateReview(lib);
                    report=review.clean(keep,digest,new JSONArray(items));
                    DuplicateReview.schedule(lib);
                }catch(Exception e){report=new JSONObject().put("error","Cleanup was interrupted. Check the file locations.");}
                JSONObject result=report;
                runOnUiThread(()->{if(web!=null)web.evaluateJavascript("window.duplicatesCleaned("+keep+","+result+")",null);});
            });
        }
        @JavascriptInterface public boolean setFavorite(long id,boolean favorite){return lib.setFavorite(id,favorite);}
        @JavascriptInterface public void saveSort(String value){
            if("activity-desc".equals(value)||(value!=null&&value.matches("(name|date|size|type)-(asc|desc)")))
                getSharedPreferences("ui",0).edit().putString("documentSort",value).apply();
        }
        @JavascriptInterface public String settings()throws JSONException{return lib.settings().toString();}
        @JavascriptInterface public String page(String request,boolean idsOnly)throws JSONException{
            return new LibraryPage(lib).get(new JSONObject(request),idsOnly).toString();
        }
        @JavascriptInterface public String records(String ids)throws JSONException{
            return lib.records(LibraryPage.idList(new JSONArray(ids))).toString();
        }
        @JavascriptInterface public String copies(long id)throws JSONException{return new DuplicateReview(lib).groups(id).toString();}
        @JavascriptInterface public String counts()throws JSONException{return lib.folderCounts().toString();}
        @JavascriptInterface public void searchPage(String request,int token){
            latestSearch=token;
            searches.execute(()->{
                if(latestSearch!=token)return;
                JSONObject result;
                try{result=new LibraryPage(lib).get(new JSONObject(request),false);}
                catch(Exception error){result=new JSONObject();try{result.put("error","Search could not finish. Try again.");}catch(JSONException ignored){}}
                String json=result.toString();
                main.post(()->{if(web!=null&&latestSearch==token)web.evaluateJavascript("window.searchComplete("+token+","+json+")",null);});
            });
        }
        @JavascriptInterface public void picker(boolean tree){runOnUiThread(()->{
            try{
                Intent i=new Intent(tree?Intent.ACTION_OPEN_DOCUMENT_TREE:Intent.ACTION_OPEN_DOCUMENT);
                if(!tree)i.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
                i.putExtra(Intent.EXTRA_LOCAL_ONLY,true);handoff(i,tree?TREE:FILES);
            }catch(ActivityNotFoundException e){toast("A system document picker is required.");}
        });}
        @JavascriptInterface public void deviceScan(String action){
            runOnUiThread(()->{
                if("enable".equals(action))permissionScreen(true);
                else if("settings".equals(action))permissionScreen(false);
                else if("stop".equals(action)){
                    DeviceScan.select(MainActivity.this,false);work(()->{DeviceScan.forget(lib);AutoIndexJob.configure(lib);Indexer.notifyUi("Device scan stopped and its index removed");});
                }
            });
        }
        @JavascriptInterface public void smartScan(){runOnUiThread(MainActivity.this::startSmartScan);}
        @JavascriptInterface public boolean recognizePdf(long id){
            if(!new PdfOcr(lib).request(id))return false;
            AutoIndexJob.onOcrRequested(lib);
            Indexer.notifyUi("");
            return true;
        }
        @JavascriptInterface public void retryOcr(long id){
            work(()->{
                if(lib.retryScan(id)){lib.queueCameraOcr(id);indexer.finishScanInBackground(id);InboxProvider.notifyInbox(lib);}
            });
        }
        @JavascriptInterface public void refreshSources(){work(()->{Indexer manual=new Indexer(getApplicationContext());manual.verifyUnknown=true;manual.resume();manual.refresh();Indexer.notifyUi("Library refreshed");});}
        @JavascriptInterface public void document(String action,long id){runOnUiThread(()->documentAction(action,id));}
        @JavascriptInterface public String folder(String op,String original,String name){
            try{
                if(!op.equals("remove")&&(name.trim().isEmpty()||name.length()>60))return "Use a name between 1 and 60 characters.";
                if(op.equals("create"))lib.db().execSQL("INSERT INTO folders(name) VALUES(?)",new Object[]{name});
                if(op.equals("rename"))lib.db().execSQL("UPDATE folders SET name=? WHERE name=?",new Object[]{name,original});
                if(op.equals("remove"))lib.db().delete("folders","name=?",new String[]{original});
                return "";
            }catch(Exception e){return "That folder name is already in use.";}
        }
        @JavascriptInterface public void file(long id,String folders)throws JSONException{lib.memberships(id,new JSONArray(folders));}
        @JavascriptInterface public void move(String ids,String source,String destination,boolean create){
            work(()->{
                String error="";
                try{lib.move(new JSONArray(ids),source,destination,create);}
                catch(Exception failure){error="Move failed. Check the folder name and try again.";}
                String result=JSONObject.quote(error);
                main.post(()->{if(web!=null)web.evaluateJavascript("window.moveFinished("+result+")",null);});
            });
        }
        @JavascriptInterface public void deleteFiles(String items){
            work(()->{
                JSONObject report=new FileDeletion(lib).delete(new JSONArray(items));
                runOnUiThread(()->{if(web!=null)web.evaluateJavascript("window.bulkDeleted && window.bulkDeleted("+report+")",null);});
            });
        }
        @JavascriptInterface public boolean resolveSuggestion(long id,String expected,String label){
            return lib.chooseLabel(id,label,expected);
        }
        @JavascriptInterface public void label(long id,String value){lib.override(id,value);}
    }
}
