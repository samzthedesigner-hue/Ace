package com.aegis.trainer;

import android.content.Context;
import java.io.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Read-only job log retrieval. Never automatically resubmits a completed or failed job. */
public class Tracker {
    static synchronized String run(Context c) throws Exception {
        StringBuilder result=new StringBuilder();
        String base=Vault.get(c,"sburl"), key=Vault.get(c,"sbkey");
        if(base.length()>0&&key.length()>0){
            String url=base.replaceAll("/+$","")+"/rest/v1/logs?select=id,run,msg&order=id.asc&limit=200&id=gt."+Vault.prefs(c).getLong("lastId",0);
            JSONArray rows=new JSONArray(Api.http(url,null,key,key));
            for(int i=0;i<rows.length();i++){JSONObject r=rows.getJSONObject(i);result.append(r.optString("run","job")).append(": ").append(r.optString("msg","")).append('\n');Vault.prefs(c).edit().putLong("lastId",r.optLong("id",0)).apply();}
        } else result.append("Supabase log sink is not configured. Showing Kaggle job status instead.\n");
        try{result.append("\nKaggle status:\n").append(Api.status(c));}catch(Exception e){result.append("\nKaggle status unavailable: ").append(e.getMessage());}
        String text=result.toString();File history=new File(c.getFilesDir(),"history.txt");FileOutputStream out=new FileOutputStream(history);out.write(text.getBytes("UTF-8"));out.close();return text.length()==0?"No logs available yet.":text;
    }
}
