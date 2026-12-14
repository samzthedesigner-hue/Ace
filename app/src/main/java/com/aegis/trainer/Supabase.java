package com.aegis.trainer;
import android.content.Context;
import java.io.IOException;
import org.json.JSONObject;
/** Supabase REST connectivity and ACE job/event persistence. */
public final class Supabase {
 private Supabase(){}
 private static String base(Context c)throws IOException{String u=Vault.get(c,"sburl").trim();if(!u.startsWith("https://"))throw new IOException("Enter the HTTPS Supabase project URL in the Credential Vault.");return u.replaceAll("/+$","");}
 private static String key(Context c)throws IOException{String k=Vault.get(c,"sbkey");if(k.length()==0)throw new IOException("Add the Supabase API key in the Credential Vault.");return k;}
 private static String request(Context c,String path,String body)throws Exception{
  String k=key(c);java.net.HttpURLConnection h=(java.net.HttpURLConnection)new java.net.URL(base(c)+"/rest/v1/"+path).openConnection();
  h.setConnectTimeout(20000);h.setReadTimeout(30000);h.setRequestProperty("apikey",k);h.setRequestProperty("Authorization","Bearer "+k);h.setRequestProperty("Accept","application/json");
  if(body!=null){h.setRequestMethod("POST");h.setDoOutput(true);h.setRequestProperty("Content-Type","application/json");h.setRequestProperty("Prefer","resolution=merge-duplicates,return=minimal");h.getOutputStream().write(body.getBytes("UTF-8"));}
  int code=h.getResponseCode();String response=Api.read(code<400?h.getInputStream():h.getErrorStream());h.disconnect();if(code>=400)throw new IOException("Supabase HTTP "+code+": "+response);return response;
 }
 public static String test(Context c)throws Exception{request(c,"ace_events?select=id&limit=1",null);return "Supabase REST connection successful (ace_events readable).";}
 public static void recordJob(Context c,String run,String event,String payload)throws Exception{
  request(c,"ace_events",new org.json.JSONArray().put(new JSONObject().put("run",run).put("event",event).put("payload",payload==null?"":payload)).toString());
  request(c,"ace_jobs?on_conflict=run",new org.json.JSONArray().put(new JSONObject().put("run",run).put("status",event).put("details",payload==null?"":payload).put("updated_at",new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'",java.util.Locale.US).format(new java.util.Date()))).toString());
 }
}