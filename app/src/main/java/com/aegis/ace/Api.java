package com.aegis.ace;

import android.content.Context;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONObject;

public class Api {
    static void copy(InputStream in, OutputStream out) throws IOException {
        try {
            byte[] b = new byte[16384];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        } finally {
            in.close();
            out.close();
        }
    }

    static String text(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        copy(in, o);
        return o.toString("UTF-8");
    }

    /** Runs one backend operation and returns its result (object or array). */
    static Object call(Context c, String op, JSONObject args) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(
                Vault.get(c, "url") + "/api").openConnection();
        h.setConnectTimeout(30000);
        h.setReadTimeout(90000);
        h.setDoOutput(true);
        h.setRequestProperty("Authorization", "Bearer " + Vault.get(c, "key"));
        h.setRequestProperty("Content-Type", "application/json");
        JSONObject body = new JSONObject().put("op", op)
                .put("args", args == null ? new JSONObject() : args);
        OutputStream o = h.getOutputStream();
        o.write(body.toString().getBytes("UTF-8"));
        o.close();
        int code = h.getResponseCode();
        InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
        String res = in == null ? "" : text(in);
        if (code >= 400) throw new IOException("HTTP " + code + " " + res);
        return new JSONObject(res).get("result");
    }

    /** Plain-language failure type: network, authentication, backend or other. */
    static String explain(Exception e) {
        String m = String.valueOf(e.getMessage());
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException
                || e instanceof java.net.ConnectException)
            return "Network failure: no connection to the backend (" + m + ")";
        if (m.startsWith("HTTP 401") || m.startsWith("HTTP 403"))
            return "Authentication failure: the backend rejected your key. " + m;
        if (m.startsWith("HTTP 5") || m.contains("kaggle:") || m.contains("database:"))
            return "Backend failure: " + m;
        return m;
    }

    static boolean ping(Context c) {
        try {
            HttpURLConnection h = (HttpURLConnection)
                    new URL(Vault.get(c, "url") + "/health").openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(8000);
            boolean ok = h.getResponseCode() == 200;
            h.disconnect();
            return ok;
        } catch (Exception e) {
            return false;
        }
    }

    /** Uploads a file as a private Kaggle dataset and returns its id. */
    static String upload(Context c, File f) throws Exception {
        JSONObject blob = (JSONObject) call(c, "upload_start",
                new JSONObject().put("name", f.getName()).put("size", f.length()));
        HttpURLConnection h = (HttpURLConnection)
                new URL(blob.getString("createUrl")).openConnection();
        h.setRequestMethod("PUT");
        h.setDoOutput(true);
        h.setFixedLengthStreamingMode(f.length());
        copy(new FileInputStream(f), h.getOutputStream());
        if (h.getResponseCode() >= 300) throw new IOException("Upload failed");
        return ((JSONObject) call(c, "upload_finish", new JSONObject()
                .put("name", f.getName()).put("token", blob.getString("token"))))
                .getString("id");
    }
}
