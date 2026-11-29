package app.unidocs.pocket;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/** Records a viewer selection even when Android has recreated Pocket's activity. */
public final class OpenHistoryReceiver extends BroadcastReceiver {
    static PendingIntent callback(Context context,long id){
        Uri uri=ContentUris.withAppendedId(Uri.parse("content://"+InboxProvider.AUTH+"/open"),id);
        Intent event=new Intent(context,OpenHistoryReceiver.class).setData(uri);
        return PendingIntent.getBroadcast(context,0,event,PendingIntent.FLAG_IMMUTABLE);
    }
    @Override public void onReceive(Context context,Intent intent){
        Uri uri=intent.getData();
        if(uri==null)return;
        Library.get(context).recordOpened(ContentUris.parseId(uri));
        Indexer.notifyUi("");
    }
}
