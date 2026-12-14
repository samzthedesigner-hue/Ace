package com.aegis.trainer;
import android.content.Context;
import java.net.URLEncoder;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
/** Dataset-only Hugging Face catalogue client. Never searches for or downloads model weights. */
public final class HuggingFaceDatasets {
 private static final String RESULTS="hf_dataset_results", SELECTED="hf_dataset_selected";
 private HuggingFaceDatasets(){}
 public static String search(Context c,String q)throws Exception{
  if(q==null||q.trim().length()<2)throw new IllegalArgumentException("Enter at least two search characters.");
  String url="https://huggingface.co/api/datasets?search="+URLEncoder.encode(q.trim(),"UTF-8")+"&limit=50&full=true&sort=downloads&direction=-1";
  String token=Vault.get(c,"hf"); JSONArray raw=new JSONArray(Api.http(url,null,token.length()==0?null:token,null)), clean=new JSONArray();
  for(int i=0;i<raw.length();i++){JSONObject x=raw.getJSONObject(i);String id=x.optString("id","");if(id.length()>0)clean.put(new JSONObject().put("id",id).put("downloads",x.optLong("downloads",0)).put("likes",x.optInt("likes",0)).put("private",x.optBoolean("private",false)));}
  Vault.prefs(c).edit().putString(RESULTS,clean.toString()).apply();
  return "Found "+clean.length()+" dataset repositories on Hugging Face. Choose repositories to acquire; no model weights are downloaded.";
 }
 public static JSONArray results(Context c)throws Exception{return new JSONArray(Vault.prefs(c).getString(RESULTS,"[]"));}
 public static Set<String> selectedSet(Context c){return new HashSet<String>(Vault.prefs(c).getStringSet(SELECTED,new HashSet<String>()));}
 public static JSONArray selected(Context c)throws Exception{JSONArray a=new JSONArray();for(String id:selectedSet(c))a.put(id);return a;}
 public static void saveSelected(Context c,Set<String> ids){HashSet<String>s=new HashSet<>();for(String id:ids)if(id!=null&&id.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))s.add(id);Vault.prefs(c).edit().putStringSet(SELECTED,s).apply();}
}
