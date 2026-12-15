package com.aegis.ace;

import android.content.Context;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import org.json.JSONArray;
import org.json.JSONObject;

/** Deploys the backend to Cloudflare (D1 database + Worker) using the tokens in the Vault. */
public class Setup {
    interface Say { void say(String s); }

    private static String asset(Context c, String name) throws IOException {
        return Api.text(c.getAssets().open(name));
    }

    private static JSONObject request(String method, String url, String bearer,
            byte[] body, String type) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setRequestMethod(method);
        h.setConnectTimeout(30000);
        h.setReadTimeout(120000);
        h.setRequestProperty("Authorization", "Bearer " + bearer);
        if (body != null) {
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", type);
            OutputStream o = h.getOutputStream();
            o.write(body);
            o.close();
        }
        int code = h.getResponseCode();
        InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
        String res = in == null ? "" : Api.text(in);
        if (code >= 400) throw new IOException("HTTP " + code + " " + res);
        return res.trim().startsWith("[") ? new JSONObject().put("result", new JSONArray(res))
                : new JSONObject(res.length() == 0 ? "{}" : res);
    }

    private static JSONObject cf(Context c, String method, String path, JSONObject body)
            throws Exception {
        JSONObject r = request(method, "https://api.cloudflare.com/client/v4" + path,
                Vault.get(c, "cft"), body == null ? null : body.toString().getBytes("UTF-8"),
                "application/json");
        if (!r.optBoolean("success", false)) throw new IOException("Cloudflare: "
                + r.optJSONArray("errors"));
        return r;
    }

    private static JSONObject supabase(Context c, String method, String path, JSONObject body)
            throws Exception {
        return request(method, "https://api.supabase.com/v1" + path, Vault.get(c, "sbt"),
                body == null ? null : body.toString().getBytes("UTF-8"), "application/json");
    }

    static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    static String deploy(Context c, Say say) throws Exception {
        String[] need = {"cft", "ku", "kt", "hf"};
        String[] names = {"Cloudflare token", "Kaggle username", "Kaggle token", "Hugging Face token"};
        for (int i = 0; i < need.length; i++)
            if (Vault.get(c, need[i]).length() == 0) throw new IOException("Missing: " + names[i]);

        say.say("1/8 Finding your Cloudflare account...");
        String account = Vault.get(c, "cfa");
        if (account.length() == 0) {
            JSONArray a = cf(c, "GET", "/accounts", null).getJSONArray("result");
            if (a.length() == 0) throw new IOException("No Cloudflare account found. Enter its ID.");
            account = a.getJSONObject(0).getString("id");
            Vault.put(c, "cfa", account);
        }
        String base = "/accounts/" + account;

        say.say("2/8 Preparing the database...");
        String dbId = null;
        JSONArray dbs = cf(c, "GET", base + "/d1/database?name=ace", null).getJSONArray("result");
        for (int i = 0; i < dbs.length(); i++)
            if (dbs.getJSONObject(i).getString("name").equals("ace"))
                dbId = dbs.getJSONObject(i).getString("uuid");
        if (dbId == null) dbId = cf(c, "POST", base + "/d1/database",
                new JSONObject().put("name", "ace")).getJSONObject("result").getString("uuid");

        say.say("3/8 Creating tables...");
        for (String sql : asset(c, "d1.sql").split(";\n")) {
            if (sql.trim().length() == 0) continue;
            cf(c, "POST", base + "/d1/database/" + dbId + "/query",
                    new JSONObject().put("sql", sql.trim()));
        }

        say.say("4/8 Checking your workers.dev address...");
        String sub = "";
        try {
            sub = cf(c, "GET", base + "/workers/subdomain", null)
                    .getJSONObject("result").optString("subdomain", "");
        } catch (Exception ignored) {}
        if (sub.length() == 0) {
            sub = "ace-" + randomHex(3);
            cf(c, "PUT", base + "/workers/subdomain", new JSONObject().put("subdomain", sub));
        }

        String sbUrl = "", sbKey = "";
        if (Vault.get(c, "sbt").length() > 0) {
            say.say("5/8 Setting up the Supabase backup...");
            String ref = Vault.get(c, "sbr");
            if (ref.length() == 0) {
                JSONArray p = supabase(c, "GET", "/projects", null).getJSONArray("result");
                if (p.length() != 1) throw new IOException(
                        "Enter your Supabase project ref (you have " + p.length() + " projects).");
                ref = p.getJSONObject(0).getString("id");
            }
            supabase(c, "POST", "/projects/" + ref + "/database/query",
                    new JSONObject().put("query", asset(c, "backup.sql")));
            JSONArray keys = supabase(c, "GET", "/projects/" + ref + "/api-keys?reveal=true", null)
                    .getJSONArray("result");
            for (int i = 0; i < keys.length(); i++) {
                JSONObject k = keys.getJSONObject(i);
                if (k.optString("name").equals("service_role") || sbKey.length() == 0
                        && k.optString("type").equals("secret")) sbKey = k.getString("api_key");
            }
            if (sbKey.length() == 0) throw new IOException("No Supabase service key found.");
            sbUrl = "https://" + ref + ".supabase.co";
        } else say.say("5/8 No Supabase token: skipping the backup.");

        say.say("6/8 Uploading the backend...");
        if (Vault.get(c, "key").length() == 0) Vault.put(c, "key", randomHex(32));
        JSONArray bindings = new JSONArray()
                .put(new JSONObject().put("type", "d1").put("name", "DB").put("id", dbId));
        String[][] secrets = {{"ACE_KEY", Vault.get(c, "key")}, {"KAGGLE_USER", Vault.get(c, "ku")},
                {"KAGGLE_TOKEN", Vault.get(c, "kt")}, {"HF_TOKEN", Vault.get(c, "hf")},
                {"SB_URL", sbUrl}, {"SB_KEY", sbKey}};
        for (String[] s : secrets) if (s[1].length() > 0)
            bindings.put(new JSONObject().put("type", "secret_text").put("name", s[0]).put("text", s[1]));
        JSONObject meta = new JSONObject().put("main_module", "worker.js")
                .put("compatibility_date", "2025-06-01").put("bindings", bindings);
        String boundary = "----ace" + randomHex(8);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        String head = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"metadata\"\r\n"
                + "Content-Type: application/json\r\n\r\n" + meta + "\r\n--" + boundary
                + "\r\nContent-Disposition: form-data; name=\"worker.js\"; filename=\"worker.js\"\r\n"
                + "Content-Type: application/javascript+module\r\n\r\n" + asset(c, "worker.js")
                + "\r\n--" + boundary + "--\r\n";
        body.write(head.getBytes("UTF-8"));
        JSONObject up = request("PUT", "https://api.cloudflare.com/client/v4" + base
                + "/workers/scripts/ace", Vault.get(c, "cft"), body.toByteArray(),
                "multipart/form-data; boundary=" + boundary);
        if (!up.optBoolean("success", false)) throw new IOException("Upload failed: " + up);

        say.say("7/8 Switching on the web address...");
        cf(c, "POST", base + "/workers/scripts/ace/subdomain",
                new JSONObject().put("enabled", true));
        String url = "https://ace." + sub + ".workers.dev";
        Vault.put(c, "url", url);

        say.say("8/8 Testing " + url + " ...");
        for (int i = 0; i < 15; i++) {
            try {
                request("GET", url + "/health", Vault.get(c, "key"), null, null);
                return "Backend is live:\n" + url + (sbUrl.length() > 0 ? "\nSupabase backup is on." : "");
            } catch (Exception e) {
                Thread.sleep(4000);
            }
        }
        throw new IOException("Deployed, but " + url + " is not answering yet. Try Test again in a minute.");
    }
}
