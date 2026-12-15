package com.aegis.ace;

import android.app.*;
import android.content.*;
import android.os.Build;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

public class Sync {
    static synchronized String run(Context c) throws Exception {
        Db db = Db.get(c);
        Set<String> paused = new HashSet<String>(
                Vault.prefs(c).getStringSet("paused", new HashSet<String>()));
        boolean first = db.lastEvent() == 0;
        int count = 0;
        JSONArray a;
        do {
            a = (JSONArray) Api.call(c, "events",
                    new JSONObject().put("after", db.lastEvent()));
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.getJSONObject(i);
                String type = e.getString("type");
                if (type.equals("log") && e.optString("payload").contains("PAUSED: push again")) {
                    paused.add(e.getString("run_id"));
                    Vault.prefs(c).edit().putStringSet("paused",
                            new HashSet<String>(paused)).apply();
                }
                if (!first && (type.equals("completed") || type.endsWith("failed")))
                    notify(c, "Run " + type.replace('_', ' '));
                db.saveEvent(e);
                count++;
            }
        } while (a.length() == 200);

        JSONArray runs = (JSONArray) Api.call(c, "runs", null);
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.getJSONObject(i);
            String s = r.getString("status");
            if (s.equals("queued") || s.equals("running"))
                r = (JSONObject) Api.call(c, "status",
                        new JSONObject().put("run_id", r.getString("id")));
            db.saveRun(r);
            if (paused.contains(r.getString("id")) && r.getString("status").equals("completed")) {
                resubmit(c, r, UUID.nameUUIDFromBytes(r.getString("id").getBytes("UTF-8")).toString());
                paused.remove(r.getString("id"));
                Vault.prefs(c).edit().putStringSet("paused",
                        new HashSet<String>(paused)).apply();
            }
        }
        Vault.prefs(c).edit().putLong("synced", System.currentTimeMillis()).apply();
        return count + " new events.";
    }

    static Object resubmit(Context c, JSONObject r, String id) throws Exception {
        JSONObject cfg = r.getJSONObject("config");
        return Api.call(c, "submit", new JSONObject().put("run_id", id)
                .put("script_id", r.getString("script_id"))
                .put("datasets", r.getJSONArray("datasets"))
                .put("hardware", cfg.optString("hardware", "cpu"))
                .put("files", cfg.optJSONObject("files"))
                .put("max_gb", cfg.optDouble("max_gb", 10)));
    }

    static void notify(Context c, String text) {
        NotificationManager m = (NotificationManager)
                c.getSystemService(Context.NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            m.createNotificationChannel(new NotificationChannel("ace", "Training",
                    NotificationManager.IMPORTANCE_DEFAULT));
            b = new Notification.Builder(c, "ace");
        } else b = new Notification.Builder(c);
        b.setSmallIcon(R.drawable.icon).setContentTitle("ACE").setContentText(text)
                .setAutoCancel(true).setContentIntent(PendingIntent.getActivity(c, 0,
                        new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        m.notify((int) System.currentTimeMillis(), b.build());
    }
}
