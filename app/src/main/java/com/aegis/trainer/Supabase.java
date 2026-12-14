package com.aegis.trainer;
import android.content.Context;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;
/** Supabase access is proxied through authenticated Cloudflare; no privileged DB key is stored in ACE. */
public final class Supabase {
 private Supabase(){}
 private static String worker(Context c)throws IOException{String u=Vault.get(c,"cfurl").trim();if(!u.startsWith("https://"))throw new IOException("Set the deployed Cloudflare Worker HTTPS URL in ACE Vault.");return u.replaceAll("/+$","");}
 private static String call(Context c,String path)throws Exception{
  String token=Vault.get(c,"cfbridge");if(token.isEmpty())throw new IOException("Set the ACE bridge access token in the Vault.");
  HttpURLConnection h=(HttpURLConnection)new URL(worker(c)+path).openConnection();h.setConnectTimeout(20000);h.setReadTimeout(45000);
  h.setRequestProperty("Authorization","Bearer "+token);h.setRequestProperty("Accept","application/json");
  int code=h.getResponseCode();String body=Api.read(code<400?h.getInputStream():h.getErrorStream());h.disconnect();
  if(code>=400)throw new IOException("ACE backend HTTP "+code+": "+body);return body;
 }
 public static void recordJob(Context c,String run,String event,String payload)throws Exception{
  String token=Vault.get(c,"cfbridge");if(token.isEmpty())throw new IOException("ACE bridge token is not configured.");
  JSONObject body=new JSONObject().put("run",run).put("event_type",event).put("status",event).put("payload",new JSONObject().put("raw",payload==null?"":payload));
  HttpURLConnection h=(HttpURLConnection)new URL(worker(c)+"/v1/app/events").openConnection();h.setConnectTimeout(20000);h.setReadTimeout(30000);h.setRequestMethod("POST");h.setDoOutput(true);
  h.setRequestProperty("Authorization","Bearer "+token);h.setRequestProperty("Content-Type","application/json");h.getOutputStream().write(body.toString().getBytes("UTF-8"));
  int code=h.getResponseCode();String response=Api.read(code<400?h.getInputStream():h.getErrorStream());h.disconnect();if(code>=400)throw new IOException("ACE telemetry HTTP "+code+": "+response);
 }
 public static String test(Context c)throws Exception{JSONObject h=new JSONObject(call(c,"/v1/health"));if(!h.optBoolean("ok"))throw new IOException("Cloudflare backend health check failed.");call(c,"/v1/jobs");return "Authenticated backend and Supabase job retrieval are reachable.";}
 public static String sync(Context c)throws Exception{
  JSONObject jobs=new JSONObject(call(c,"/v1/jobs"));JSONArray ja=jobs.optJSONArray("jobs");
  AceDatabase db=new AceDatabase(c);int jc=0,ec=0;
  if(ja!=null)for(int i=0;i<ja.length();i++){db.saveJob(ja.getJSONObject(i));jc++;}
  String cursor=Vault.prefs(c).getString("supabase_event_cursor","1970-01-01T00:00:00Z");String latest=cursor;int offset=0;
  while(true){
   String path="/v1/events?after="+java.net.URLEncoder.encode(cursor,"UTF-8")+"&offset="+offset;
   JSONObject page=new JSONObject(call(c,path));JSONArray rows=page.optJSONArray("events");int count=rows==null?0:rows.length();
   if(rows!=null)for(int i=0;i<count;i++){JSONObject event=rows.getJSONObject(i);db.saveEvent(event);String created=event.optString("created_at","");if(created.compareTo(latest)>0)latest=created;ec++;}
   if(count<1000)break;offset+=1000;
  }
  db.close();if(latest.compareTo(cursor)>0)Vault.prefs(c).edit().putString("supabase_event_cursor",latest).apply();
  return "Supabase sync complete. Retrieved "+jc+" jobs and "+ec+" new telemetry events into ACE's local database.";
 }
 public static String history(Context c){AceDatabase db=new AceDatabase(c);String s=db.summary();db.close();return s;}
}
