package com.aegis.trainer;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.util.Locale;

/** User-managed remote HTTPS sources, stored independently of the imported training.py. */
public final class RemoteSources {
    private static final String PREF="remote_sources_json";
    private RemoteSources(){}
    public static JSONArray list(Context c) throws Exception {
        String raw=Vault.prefs(c).getString(PREF,"[]");
        JSONArray a=new JSONArray(raw);
        JSONArray clean=new JSONArray();
        for(int i=0;i<a.length();i++){
            JSONObject o=a.getJSONObject(i);
            String u=o.optString("url","").trim();
            if(valid(u)) clean.put(new JSONObject().put("url",u).put("label",o.optString("label","Source "+(i+1))));
        }
        return clean;
    }
    public static String text(Context c) {
        try {StringBuilder b=new StringBuilder();JSONArray a=list(c);for(int i=0;i<a.length();i++){if(i>0)b.append('\n');b.append(a.getJSONObject(i).optString("url"));}return b.toString();}
        catch(Exception e){return "";}
    }
    public static void save(Context c,String lines) throws Exception {
        JSONArray a=new JSONArray();
        java.util.HashSet<String> seen=new java.util.HashSet<>();
        for(String line:lines.split("\\r?\\n")){
            String u=line.trim();if(u.length()==0)continue;
            if(!valid(u))throw new IllegalArgumentException("Only valid HTTPS URLs with a public hostname are accepted: "+u);
            if(seen.add(u))a.put(new JSONObject().put("url",u).put("label","Remote source "+a.length()));
        }
        Vault.prefs(c).edit().putString(PREF,a.toString()).apply();
    }
    public static boolean valid(String value){
        try{
            URI u=URI.create(value);String scheme=u.getScheme();String host=u.getHost();
            if(!"https".equalsIgnoreCase(scheme)||host==null||u.getUserInfo()!=null)return false;
            String h=host.toLowerCase(Locale.ROOT);
            if(h.equals("localhost")||h.endsWith(".localhost")||h.endsWith(".local")||h.equals("metadata.google.internal"))return false;
            if(h.matches("(127\\.|10\\.|192\\.168\\.|169\\.254\\.).*"))return false;
            return true;
        }catch(Exception e){return false;}
    }
}
