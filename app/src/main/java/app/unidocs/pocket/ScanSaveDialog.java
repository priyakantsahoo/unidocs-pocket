package app.unidocs.pocket;

import android.app.AlertDialog;
import android.app.Dialog;
import android.app.DialogFragment;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.*;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Holds the scanner result until the user confirms the name and destination. */
public final class ScanSaveDialog extends DialogFragment {
    private final ArrayList<String> folders=new ArrayList<>();
    private final Handler main=new Handler(Looper.getMainLooper());
    private EditText name,newFolder;
    private Spinner destination;
    private TextView error;
    private boolean saving,finished;
    private String problem="";

    static ScanSaveDialog forPdf(Uri uri,long captured){
        Bundle args=new Bundle();
        args.putParcelable("pdf",uri);
        args.putLong("captured",captured);
        ScanSaveDialog dialog=new ScanSaveDialog();
        dialog.setArguments(args);
        return dialog;
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        setRetainInstance(true);
    }

    @Override public Dialog onCreateDialog(Bundle state){
        Context context=getActivity();
        View form=getActivity().getLayoutInflater().inflate(R.layout.save_scan,null);
        name=form.findViewById(R.id.scan_name);
        destination=form.findViewById(R.id.scan_folder);
        newFolder=form.findViewById(R.id.scan_new_folder);
        error=form.findViewById(R.id.scan_error);
        String suggested="Scan "+new SimpleDateFormat("yyyy-MM-dd HH-mm-ss",Locale.ROOT)
            .format(new Date(getArguments().getLong("captured")));
        name.setText(state==null?suggested:state.getString("name",suggested));
        folders.clear();
        try(Cursor c=Library.get(context).query("SELECT name FROM folders ORDER BY name COLLATE NOCASE")){
            while(c.moveToNext())folders.add(c.getString(0));
        }
        ArrayList<String> choices=new ArrayList<>();
        choices.add("Unfiled");
        choices.addAll(folders);
        choices.add("Create a new folder…");
        ArrayAdapter<String> adapter=new ArrayAdapter<>(context,android.R.layout.simple_spinner_item,choices);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        destination.setAdapter(adapter);
        if(state!=null){
            destination.setSelection(state.getBoolean("creating")?choices.size()-1:1+folders.indexOf(state.getString("folder")));
            newFolder.setText(state.getString("newFolder"));
        }
        destination.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View view,int position,long id){
                newFolder.setVisibility(position==folders.size()+1?View.VISIBLE:View.GONE);
            }
            public void onNothingSelected(AdapterView<?> parent){}
        });
        return new AlertDialog.Builder(context).setTitle("Save scan").setView(form)
            .setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
    }

    @Override public void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        if(getDialog()==null)return;
        state.putString("name",name.getText().toString());
        int selected=destination.getSelectedItemPosition();
        if(selected>0&&selected<=folders.size())state.putString("folder",folders.get(selected-1));
        state.putBoolean("creating",selected==folders.size()+1);
        state.putString("newFolder",newFolder.getText().toString());
    }

    @Override public void onStart(){
        super.onStart();
        if(finished){dismissAllowingStateLoss();return;}
        AlertDialog dialog=(AlertDialog)getDialog();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->save());
        updateForm();
    }

    @Override public void onDestroyView(){
        // A retained dialog must detach its old window without dismissing the fragment.
        if(getDialog()!=null)getDialog().setDismissMessage(null);
        super.onDestroyView();
        name=null;destination=null;newFolder=null;error=null;
    }

    private void updateForm(){
        AlertDialog dialog=(AlertDialog)getDialog();
        if(dialog==null||dialog.getButton(AlertDialog.BUTTON_POSITIVE)==null)return;
        setCancelable(!saving);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!saving);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(saving?"Saving…":"Save");
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!saving);
        name.setEnabled(!saving);destination.setEnabled(!saving);newFolder.setEnabled(!saving);
        error.setText(problem);error.setVisibility(problem.isEmpty()?View.GONE:View.VISIBLE);
    }

    private void save(){
        if(saving)return;
        String filename;
        try{filename=Indexer.pdfName(name.getText().toString());}
        catch(IllegalArgumentException e){name.setError(e.getMessage());name.requestFocus();return;}
        int selected=destination.getSelectedItemPosition();
        boolean create=selected==folders.size()+1;
        String folder=create?newFolder.getText().toString().trim():selected>0?folders.get(selected-1):"";
        if(create&&folder.isEmpty()){newFolder.setError("Enter a folder name.");newFolder.requestFocus();return;}
        Uri uri=getArguments().getParcelable("pdf");
        long captured=getArguments().getLong("captured");
        Indexer indexer=new Indexer(getActivity().getApplicationContext());
        saving=true;problem="";updateForm();
        Indexer.worker.execute(()->{
            long id;
            try(InputStream in=indexer.resolver.openInputStream(uri)){
                id=indexer.saveScan(filename,in,captured,folder,create);
            }catch(Exception e){
                main.post(()->{
                    saving=false;
                    problem=e instanceof IllegalArgumentException?e.getMessage():"Could not save the scan. Check available storage and try again.";
                    updateForm();
                });
                return;
            }
            main.post(()->{finished=true;if(isAdded())dismissAllowingStateLoss();});
            Indexer.notifyUi(filename+" saved"+(folder.isEmpty()?"":" to "+folder)+". Recognizing text…");
            try{
                InboxProvider.notifyInbox(indexer.lib);
                indexer.index(id);
                new DuplicateReview(indexer.lib).updateFingerprints();
            }catch(RuntimeException e){
                Indexer.notifyUi("PDF saved. Refresh the library to finish indexing.");
            }finally{Indexer.notifyUi("");}
        });
    }
}
