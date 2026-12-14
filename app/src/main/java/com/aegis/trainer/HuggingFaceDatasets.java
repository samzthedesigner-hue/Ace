package com.aegis.trainer;
import android.content.Context;
import java.net.URLEncoder;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;
/** Dataset-only discovery. Model repositories are inspected only for dataset references; no model weights are downloaded. */
public final class HuggingFaceDatasets {
 private static final String RESULTS="hf_dataset_results",SELECTED="hf_dataset_selected";
 private HuggingFaceDatasets(){}
 private static void add(Map<String,JSONObject> out,String id,String source,long downloads,int likes,boolean priv)throws Exception{
  if(id==null)return;id=id.trim();
  if(!id.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))return;
  JSONObject old=out.get(id);
  if(old==null)out.put(id,new JSONObject().put("id",id).put("downloads",downloads).put("likes",likes).put("private",priv).put("discovered_from",source));
 }
 private static void extractModelDatasets(JSONObject model,Map<String,JSONObject> out)throws Exception{
  String modelId=model.optString("id","");
  JSONObject card=model.optJSONObject("cardData");
  if(card!=null){
   JSONArray refs=card.optJSONArray("datasets");
   if(refs!=null)for(int i=0;i<refs.length();i++){
    Object v=refs.opt(i);String id=v instanceof JSONObject?((JSONObject)v).optString("id",((JSONObject)v).optString("name","")):String.valueOf(v);
    add(out,id,"model card: "+modelId,0,0,false);
   }
  }
  JSONArray tags=model.optJSONArray("tags");
  if(tags!=null)for(int i=0;i<tags.length();i++){String tag=tags.optString(i,"");if(tag.startsWith("dataset:"))add(out,tag.substring(8),"model tag: "+modelId,0,0,false);}
 }
 public static String search(Context c,String q)throws Exception{
  if(q==null||q.trim().length()<2)throw new IllegalArgumentException("Enter at least two search characters.");
  String query=URLEncoder.encode(q.trim(),"UTF-8"),token=Vault.get(c,"hf");Map<String,JSONObject> found=new LinkedHashMap<>();
  JSONArray datasets=new JSONArray(Api.http("https://huggingface.co/api/datasets?search="+query+"&limit=100&full=true&sort=downloads&direction=-1",null,token.length()==0?null:token,null));
  for(int i=0;i<datasets.length();i++){JSONObject x=datasets.getJSONObject(i);add(found,x.optString("id",""),"dataset search",x.optLong("downloads",0),x.optInt("likes",0),x.optBoolean("private",false));}
  // Model cards are discovery indexes only. The resulting dataset IDs, not model repositories or weights, enter the catalogue.
  try{
   JSONArray models=new JSONArray(Api.http("https://huggingface.co/api/models?search="+query+"&limit=100&full=true&sort=downloads&direction=-1",null,token.length()==0?null:token,null));
   for(int i=0;i<models.length();i++)extractModelDatasets(models.getJSONObject(i),found);
  }catch(Exception ignored){/* Dataset search remains useful if model-card discovery is unavailable. */}
  JSONArray clean=new JSONArray();for(JSONObject item:found.values())clean.put(item);
  Vault.prefs(c).edit().putString(RESULTS,clean.toString()).apply();
  return "Found "+clean.length()+" dataset repositories, including dataset references discovered from matching model cards. ACE downloads selected dataset repositories only; no model weights are downloaded.";
 }
 public static JSONArray results(Context c)throws Exception{return new JSONArray(Vault.prefs(c).getString(RESULTS,"[]"));}
 public static Set<String> selectedSet(Context c){return new HashSet<String>(Vault.prefs(c).getStringSet(SELECTED,new HashSet<String>()));}
 public static JSONArray selected(Context c)throws Exception{JSONArray a=new JSONArray();for(String id:selectedSet(c))a.put(id);return a;}
 public static void saveSelected(Context c,Set<String> ids){HashSet<String>s=new HashSet<>();for(String id:ids)if(id!=null&&id.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))s.add(id);Vault.prefs(c).edit().putStringSet(SELECTED,s).apply();}
}
