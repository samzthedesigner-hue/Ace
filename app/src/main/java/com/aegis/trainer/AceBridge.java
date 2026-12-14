package com.aegis.trainer;
import android.content.Context;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** Authenticated Cloudflare Worker relay. Secrets and raw credential values never leave ACE. */
public final class AceBridge {
 private AceBridge(){}
 private static String base(Context c)throws IOException{
  String u=Vault.get(c,"cfurl").trim();
  if(!u.startsWith("https://"))throw new IOException("Set the deployed Cloudflare Worker HTTPS URL in the ACE Vault.");
  return u.replaceAll("/+$","");
 }
 private static String token(Context c)throws IOException{
  String t=Vault.get(c,"cfbridge");if(t.isEmpty())throw new IOException("Set the ACE bridge token in the Vault; it must match the Worker's ACE_BRIDGE_TOKEN secret.");return t;
 }
 private static String device(Context c){
  String id=Vault.prefs(c).getString("bridge_device","");
  if(id.isEmpty()){id=UUID.randomUUID().toString();Vault.prefs(c).edit().putString("bridge_device",id).apply();}
  return id;
 }
 private static String request(Context c,String path,String method,String body)throws Exception{
  HttpURLConnection h=(HttpURLConnection)new URL(base(c)+path).openConnection();
  h.setConnectTimeout(15000);h.setReadTimeout(30000);h.setRequestMethod(method);
  h.setRequestProperty("Authorization","Bearer "+token(c));h.setRequestProperty("Accept","application/json");
  if(body!=null){h.setDoOutput(true);h.setRequestProperty("Content-Type","application/json");h.getOutputStream().write(body.getBytes("UTF-8"));}
  int code=h.getResponseCode();String response=Api.read(code<400?h.getInputStream():h.getErrorStream());h.disconnect();
  if(code>=400)throw new IOException("Cloudflare bridge HTTP "+code+": "+response);return response;
 }
 public static String test(Context c)throws Exception{
  JSONObject r=new JSONObject(request(c,"/v1/health","GET",null));
  return "Cloudflare Worker reachable. "+r.optString("service","ACE bridge")+" — "+r.optString("status","ok");
 }
 public static String pollAndExecute(Context c)throws Exception{
  JSONObject envelope=new JSONObject(request(c,"/v1/commands/next?device="+java.net.URLEncoder.encode(device(c),"UTF-8"),"GET",null));
  JSONArray commands=envelope.optJSONArray("commands");if(commands==null||commands.length()==0)return "Cloudflare bridge connected; no pending commands.";
  StringBuilder report=new StringBuilder();
  for(int i=0;i<commands.length();i++){
   JSONObject cmd=commands.getJSONObject(i);String id=cmd.optString("id","");String action=cmd.optString("action","");
   String result;boolean ok=true;
   try{
    switch(action){
     case "check_status": result=Api.status(c);break;
     case "submit_training": result=Api.push(c);break;
     case "get_logs": result=Tracker.run(c);break;
     default: throw new IOException("Unsupported ACE bridge action: "+action);
    }
   }catch(Exception e){ok=false;result=e.getMessage()==null?e.toString():e.getMessage();}
   JSONObject payload=new JSONObject().put("ok",ok).put("result",result).put("device",device(c));
   request(c,"/v1/commands/"+java.net.URLEncoder.encode(id,"UTF-8")+"/result","POST",payload.toString());
   report.append(action).append(": ").append(ok?"completed":"failed").append("\n");
  }
  return report.toString().trim();
 }
}
