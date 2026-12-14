package com.aegis.trainer;

import android.content.Context;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

public class Api {
    static final String BASE = "https://www.kaggle.com/api/v1/";
    static File dir(Context c) { File d = new File(c.getFilesDir(), "project"); d.mkdirs(); return d; }
    static String read(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384]; int n;
        try { while ((n = in.read(b)) > 0) o.write(b, 0, n); } finally { in.close(); }
        return o.toString("UTF-8");
    }
    static void copy(InputStream in, OutputStream out) throws IOException {
        try { byte[] b = new byte[16384]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n); }
        finally { try { in.close(); } finally { out.close(); } }
    }
    static String http(String url, String body, String bearer, String apikey) throws IOException {
        HttpURLConnection h = (HttpURLConnection)new URL(url).openConnection();
        h.setConnectTimeout(30000); h.setReadTimeout(60000);
        if (bearer != null && bearer.length() > 0) h.setRequestProperty("Authorization", "Bearer " + bearer);
        if (apikey != null) h.setRequestProperty("apikey", apikey);
        if (body != null) { h.setDoOutput(true); h.setRequestMethod("POST"); h.setRequestProperty("Content-Type", "application/json");
            OutputStream o = h.getOutputStream(); o.write(body.getBytes("UTF-8")); o.close(); }
        int code = h.getResponseCode(); String res = read(code < 400 ? h.getInputStream() : h.getErrorStream()); h.disconnect();
        if (code >= 400) throw new IOException("HTTP " + code + ": " + res); return res;
    }
    static String kaggle(Context c, String path, JSONObject body) throws Exception {
        String token = Vault.get(c, "token"); if (token.length() == 0) throw new IOException("Add your Kaggle API token in Keys first.");
        HttpURLConnection h = (HttpURLConnection)new URL(BASE + path).openConnection();
        h.setConnectTimeout(30000); h.setReadTimeout(120000); h.setRequestProperty("Authorization", "Bearer " + token);
        if (body != null) { h.setRequestMethod("POST"); h.setDoOutput(true); h.setRequestProperty("Content-Type", "application/json"); OutputStream o = h.getOutputStream(); o.write(body.toString().getBytes("UTF-8")); o.close(); }
        int code = h.getResponseCode(); String res = read(code < 400 ? h.getInputStream() : h.getErrorStream()); h.disconnect();
        if (code >= 400) throw new IOException("Kaggle HTTP " + code + ": " + res);
        try { String err = new JSONObject(res).optString("error", ""); if (err.length() > 0 && !"null".equals(err)) throw new IOException(err); } catch (org.json.JSONException ignored) {}
        return res;
    }
    static Set<String> datasets(Context c) { return new HashSet<String>(Vault.prefs(c).getStringSet("datasets", new HashSet<String>())); }
    static String upload(Context c, File f) throws Exception {
        String user = Vault.get(c, "user"); String slug = "ace-" + f.getName().toLowerCase().replaceAll("[^a-z0-9]+", "-");
        if (slug.length() > 50) slug = slug.substring(0,50); while (slug.length() < 6) slug += "x";
        JSONObject start = new JSONObject().put("type", "dataset").put("name", f.getName()).put("contentLength", f.length()).put("lastModifiedEpochSeconds", f.lastModified()/1000);
        JSONObject blob = new JSONObject(kaggle(c,"blobs/upload",start)); HttpURLConnection h = (HttpURLConnection)new URL(blob.getString("createUrl")).openConnection();
        h.setRequestMethod("PUT"); h.setDoOutput(true); h.setFixedLengthStreamingMode(f.length()); copy(new FileInputStream(f),h.getOutputStream()); int code=h.getResponseCode(); h.disconnect(); if(code>=300) throw new IOException("Upload failed HTTP "+code);
        JSONArray files = new JSONArray().put(new JSONObject().put("token",blob.getString("token"))); JSONObject j = new JSONObject().put("ownerSlug",user).put("slug",slug).put("title",f.getName()).put("licenseName","unknown").put("isPrivate",true).put("files",files);
        kaggle(c,"datasets/create/new",j); Set<String> have=datasets(c); have.add(user+"/"+slug); Vault.prefs(c).edit().putStringSet("datasets",have).apply(); return "Uploaded private Kaggle dataset: "+user+"/"+slug;
    }
    static File trainingFile(Context c) throws IOException {
        String name=Vault.prefs(c).getString("training_file",""); if(name.length()==0) throw new IOException("Import a training.py file first.");
        File f=new File(dir(c),name); if(!f.isFile() || !f.getName().endsWith(".py")) throw new IOException("The selected training.py file is missing. Import it again."); return f;
    }
    static String push(Context c) throws Exception {
        String user=Vault.get(c,"user"); if(user.length()==0) throw new IOException("Enter your Kaggle username in Keys.");
        File f=trainingFile(c); String slug="ace-"+f.getName().toLowerCase().replaceAll("[^a-z0-9]+","-"); if(slug.length()>50)slug=slug.substring(0,50); if(slug.length()<6)slug="ace-training";
        String source=read(new FileInputStream(f)); if(source.trim().length()==0) throw new IOException("The selected training.py file is empty.");
        String worker=Vault.get(c,"cfurl"); if(!worker.startsWith("https://")) throw new IOException("Configure the deployed Cloudflare Worker URL in ACE Vault before submitting training."); String runner=KaggleHfAdapter.compose(source,RemoteSources.list(c),HuggingFaceDatasets.selected(c),worker,user+"/"+slug);
        JSONObject j=new JSONObject().put("slug",user+"/"+slug).put("newTitle","ACE training — "+f.getName()).put("text",runner).put("language","python").put("kernelType","script").put("isPrivate",true).put("enableGpu",false).put("machineShape","").put("enableInternet",true).put("datasetDataSources",new JSONArray(datasets(c)));
        String response=kaggle(c,"kernels/push",j); try{Supabase.recordJob(c,user+"/"+slug,"SUBMITTED",response);}catch(Exception sync){android.util.Log.w("ACE","Supabase job sync unavailable",sync);} Vault.prefs(c).edit().putString("kernel_slug",slug).putString("kernel_owner",user).putLong("lastPush",System.currentTimeMillis()).putBoolean("active",true).apply();
        return "Submitted imported training file to Kaggle with GPU disabled.\n"+response;
    }
    static String status(Context c) throws Exception {
        String user=Vault.prefs(c).getString("kernel_owner",Vault.get(c,"user")); String slug=Vault.prefs(c).getString("kernel_slug","ace-training");
        String result=kaggle(c,"kernels/status?userName="+java.net.URLEncoder.encode(user,"UTF-8")+"&kernelSlug="+java.net.URLEncoder.encode(slug,"UTF-8"),null); try{Supabase.recordJob(c,user+"/"+slug,"STATUS",result);}catch(Exception sync){android.util.Log.w("ACE","Supabase status sync unavailable",sync);} return result;
    }
    static File download(Context c) throws Exception {
        String repo=Vault.get(c,"repo"); if(repo.length()==0)throw new IOException("Set the Hugging Face repository in Keys.");
        File done=new File(c.getFilesDir(),"ace-q4.gguf"), part=new File(c.getFilesDir(),"ace-q4.part"); if(done.exists())return done;
        URL url=new URL("https://huggingface.co/"+repo+"/resolve/main/ace-q4.gguf"); String token=Vault.get(c,"hf");
        for(int hop=0;hop<5;hop++){ HttpURLConnection h=(HttpURLConnection)url.openConnection(); h.setInstanceFollowRedirects(false); h.setConnectTimeout(30000);h.setReadTimeout(60000); if(url.getHost().equals("huggingface.co")&&token.length()>0)h.setRequestProperty("Authorization","Bearer "+token); long have=part.length();if(have>0)h.setRequestProperty("Range","bytes="+have+"-");int code=h.getResponseCode();if(code>=300&&code<400){url=new URL(url,h.getHeaderField("Location"));continue;}if(code!=200&&code!=206)throw new IOException("Hugging Face HTTP "+code);long size=h.getContentLength();long expected=size<0?-1:(code==206?have+size:size);copy(h.getInputStream(),new FileOutputStream(part,code==206));if(expected>0&&part.length()<expected)throw new IOException("Download interrupted; tap again to resume.");if(!part.renameTo(done))throw new IOException("Could not save downloaded artifact.");return done;}throw new IOException("Too many redirects.");
    }
}
