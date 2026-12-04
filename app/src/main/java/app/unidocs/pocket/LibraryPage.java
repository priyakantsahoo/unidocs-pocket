package app.unidocs.pocket;

import android.database.Cursor;
import org.json.*;
import java.util.*;

/** Filter and sort the entire catalog before materializing a bounded page. */
final class LibraryPage {
    static final int SIZE=32;
    private static final String LABEL="coalesce(d.override,d.label)";
    private static final String FAMILY="CASE format WHEN 'DOC' THEN 'Word' WHEN 'DOCX' THEN 'Word' WHEN 'XLS' THEN 'Excel' WHEN 'XLSX' THEN 'Excel' WHEN 'PPT' THEN 'PowerPoint' WHEN 'PPTX' THEN 'PowerPoint' WHEN 'MD' THEN 'Markdown' ELSE format END";
    private final Library lib;
    LibraryPage(Library lib){this.lib=lib;}
    private String order(String sort){
        String direction=sort.endsWith("-desc")?" DESC":" ASC";
        String field=sort.split("-")[0];
        switch(field){
            case "name":return "name_key"+direction+",d.id";
            case "date":
                String date="coalesce(nullif(saved,0),nullif(created,0),modified)";
                return "("+date+"<=0),"+date+direction+",name_key,d.id";
            case "type":return FAMILY+direction+",name_key,d.id";
            case "size":return "(size<0),size"+direction+",name_key,d.id";
            default:return "(last_opened>0),last_opened DESC,created DESC,name_key,d.id";
        }
    }
    static String idList(JSONArray ids)throws JSONException{
        StringJoiner join=new StringJoiner(",");
        for(int i=0;i<ids.length();i++)join.add(Long.toString(ids.getLong(i)));
        return join.toString();
    }
    private int count(String from,String[] args){
        try(Cursor c=lib.query("SELECT count(*) "+from,args)){c.moveToFirst();return c.getInt(0);}
    }
    private void ids(JSONArray result,String sql,String[] args){
        try(Cursor c=lib.query(sql,args)){while(c.moveToNext())result.put(c.getLong(0));}
    }
    JSONObject get(JSONObject request,boolean allIds)throws JSONException{
        String page=request.optString("page"),value=request.optString("value"),type=request.optString("type","All");
        String sort=lib.context.getSharedPreferences("ui",0).getString("documentSort","activity-desc");
        String from="FROM docs d WHERE "+lib.visible();
        List<String> args=new ArrayList<>();
        String match="";
        if(page.equals("Favorites"))from+=" AND favorite=1";
        if(page.equals("Unfiled"))from+=" AND NOT EXISTS (SELECT 1 FROM members m WHERE m.id=d.id)";
        if(page.equals("Smart Inbox"))from+=" AND reviewed=0 AND available=1";
        if(page.equals("Folder")){from+=" AND d.id IN (SELECT id FROM members WHERE folder=?)";args.add(value);}
        if(page.equals("Label")){
            List<String> labels=new ArrayList<>();labels.add(value);
            JSONArray known=Classifier.labels();
            for(int i=0;i<known.length();i++){String label=known.getString(i);if(!value.equals(label)&&value.equals(Classifier.group(label)))labels.add(label);}
            from+=" AND "+LABEL+" IN ("+String.join(",",Collections.nCopies(labels.size(),"?"))+")";args.addAll(labels);
        }
        if(page.equals("Type")||(page.equals("Search")&&!type.equals("All"))){from+=" AND "+FAMILY+"=?";args.add(page.equals("Type")?value:type);}
        if(page.equals("Search")){
            String q=request.optString("query").trim();
            if(!q.isEmpty()){
                match=Library.matchExpression(q);
                from+=" AND (instr(lower(d.name),lower(?))>0 OR instr(lower("+LABEL+"),lower(?))>0 OR d.id IN (SELECT id FROM members WHERE instr(lower(folder),lower(?))>0)";
                Collections.addAll(args,q,q,q);
                if(!match.isEmpty()){from+=" OR d.id IN (SELECT docid FROM idx WHERE idx MATCH ?)";args.add(match);}
                from+=")";
            }
        }
        String[] bind=args.toArray(new String[0]);
        String ordering=" ORDER BY "+(page.equals("Smart Inbox")?"directory,directory_label,":"")+order(sort);
        String select="SELECT d.id "+from;
        JSONArray ids=new JSONArray();JSONObject result=new JSONObject();
        if(allIds){ids(ids,select+ordering,bind);return result.put("ids",ids);}
        int total=count(from,bind);
        int offset=Math.min(Math.max(0,request.optInt("offset")/SIZE)*SIZE,Math.max(0,(total-1)/SIZE)*SIZE);
        if(page.equals("Library")&&sort.startsWith("activity")){
            int opened=count(from+" AND last_opened>0",bind);
            int fresh=Math.min(total-opened,Math.max(3,6-opened));
            ids(ids,select+" AND last_opened=0"+ordering+" LIMIT "+fresh,bind);
            ids(ids,select+" AND last_opened>0"+ordering+" LIMIT "+(6-fresh),bind);
        }else ids(ids,select+ordering+" LIMIT "+(page.equals("Library")?6:SIZE)+" OFFSET "+offset,bind);
        String keys=idList(ids);
        JSONArray records=lib.records(keys,false,page.equals("Smart Inbox"));
        Map<Long,JSONObject> byId=new HashMap<>();
        for(int i=0;i<records.length();i++){JSONObject row=records.getJSONObject(i);byId.put(row.getLong("id"),row);}
        if(!match.isEmpty()&&ids.length()>0){
            try(Cursor c=lib.query("SELECT docid,snippet(idx,'','',' … ',1,16) FROM idx WHERE idx MATCH ? AND docid IN ("+keys+")",match)){
                while(c.moveToNext()){JSONObject row=byId.get(c.getLong(0));if(row!=null)row.put("snippet",c.getString(1));}
            }
        }
        JSONArray sorted=new JSONArray();
        for(int i=0;i<ids.length();i++){JSONObject row=byId.get(ids.getLong(i));if(row!=null)sorted.put(row);}
        if(page.equals("Library"))result.put("pending",count("FROM docs d WHERE "+lib.visible()+" AND available=1 AND reviewed=0",new String[0]));
        return result.put("docs",sorted).put("total",total).put("offset",offset);
    }
}
