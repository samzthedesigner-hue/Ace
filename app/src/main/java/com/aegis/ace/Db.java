package com.aegis.ace;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

public class Db extends SQLiteOpenHelper {
    private static Db instance;

    static synchronized Db get(Context c) {
        if (instance == null) instance = new Db(c.getApplicationContext());
        return instance;
    }

    private Db(Context c) {
        super(c, "ace.db", null, 2);
    }

    @Override
    public void onCreate(SQLiteDatabase d) {
        d.execSQL("create table runs(id text primary key, status text, at text, json text)");
        d.execSQL("create table events(id integer primary key, run_id text, type text, "
                + "payload text, at text)");
        catalog(d);
    }

    private void catalog(SQLiteDatabase d) {
        d.execSQL("create table if not exists catalog(id text primary key, source text, "
                + "license text, gated integer, domain text)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase d, int a, int b) {
        catalog(d);
    }

    void saveCatalog(String id, String license, boolean gated, String domain) {
        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("source", "huggingface");
        v.put("license", license);
        v.put("gated", gated ? 1 : 0);
        v.put("domain", domain);
        getWritableDatabase().insertWithOnConflict("catalog", null, v,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    List<JSONObject> catalog() throws Exception {
        List<JSONObject> out = new ArrayList<JSONObject>();
        Cursor c = getReadableDatabase().rawQuery(
                "select id, license, gated, domain from catalog order by domain, id", null);
        while (c.moveToNext()) out.add(new JSONObject().put("id", c.getString(0))
                .put("license", c.getString(1)).put("gated", c.getInt(2) == 1)
                .put("domain", c.getString(3)));
        c.close();
        return out;
    }

    private JSONObject last(String runId, String types) {
        Cursor c = getReadableDatabase().rawQuery("select payload from events where run_id=? "
                + "and type in (" + types + ") order by id desc limit 1", new String[]{runId});
        try {
            return c.moveToFirst() ? new JSONObject(c.getString(0)) : null;
        } catch (Exception e) {
            return null;
        } finally {
            c.close();
        }
    }

    /** Percent complete from the latest metric, or -1 when unknown. */
    int progress(String runId) {
        JSONObject m = last(runId, "'metric'");
        if (m == null || m.optDouble("total", 0) <= 0) return -1;
        return (int) Math.min(100, 100 * m.optDouble("step", 0) / m.optDouble("total"));
    }

    /** training, dataset, backend or authentication; empty when the run did not fail. */
    String failureKind(String runId) {
        JSONObject f = last(runId, "'failed','dataset_failed'");
        return f == null ? "" : f.optString("kind", "");
    }

    String summary(String runId) {
        StringBuilder s = new StringBuilder();
        JSONObject m = last(runId, "'metric'");
        if (m != null) s.append("Latest metric: ").append(m).append('\n');
        Cursor c = getReadableDatabase().rawQuery("select count(*) from events where run_id=? "
                + "and type='checkpoint'", new String[]{runId});
        if (c.moveToFirst() && c.getInt(0) > 0) {
            s.append("Checkpoints: ").append(c.getInt(0));
            JSONObject k = last(runId, "'checkpoint'");
            if (k != null) s.append(" (last: ").append(k.optString("line")).append(')');
            s.append('\n');
        }
        c.close();
        JSONObject o = last(runId, "'output'");
        if (o != null) {
            long total = 0;
            JSONArray files = o.optJSONArray("files");
            for (int i = 0; files != null && i < files.length(); i++)
                total += files.optJSONObject(i).optLong("bytes");
            s.append("Output: ").append(files == null ? 0 : files.length())
                    .append(" files, ").append(total / 1024).append(" KB\n");
        }
        JSONObject f = last(runId, "'failed','dataset_failed'");
        if (f != null) s.append("Failure (").append(f.optString("kind", "unknown")).append("): ")
                .append(f.optString("error", "exit " + f.optInt("exit"))).append('\n');
        return s.toString();
    }

    void saveRun(JSONObject r) throws Exception {
        ContentValues v = new ContentValues();
        v.put("id", r.getString("id"));
        v.put("status", r.getString("status"));
        v.put("at", r.optString("created_at"));
        v.put("json", r.toString());
        getWritableDatabase().insertWithOnConflict("runs", null, v,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    void saveEvent(JSONObject e) throws Exception {
        ContentValues v = new ContentValues();
        v.put("id", e.getLong("id"));
        v.put("run_id", e.optString("run_id"));
        v.put("type", e.getString("type"));
        v.put("payload", e.optString("payload"));
        v.put("at", e.optString("created_at"));
        getWritableDatabase().insertWithOnConflict("events", null, v,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    long lastEvent() {
        Cursor c = getReadableDatabase().rawQuery("select max(id) from events", null);
        long n = c.moveToFirst() ? c.getLong(0) : 0;
        c.close();
        return n;
    }

    List<JSONObject> runs() throws Exception {
        List<JSONObject> out = new ArrayList<JSONObject>();
        Cursor c = getReadableDatabase().rawQuery(
                "select json from runs order by at desc", null);
        while (c.moveToNext()) out.add(new JSONObject(c.getString(0)));
        c.close();
        return out;
    }

    String log(String runId) {
        StringBuilder s = new StringBuilder();
        Cursor c = getReadableDatabase().rawQuery("select type, payload from "
                + "(select * from events where run_id=? order by id desc limit 100) "
                + "order by id", new String[]{runId});
        while (c.moveToNext()) {
            s.append('[').append(c.getString(0)).append("] ");
            try {
                JSONObject p = new JSONObject(c.getString(1));
                if (p.has("lines")) {
                    for (int i = 0; i < p.getJSONArray("lines").length(); i++)
                        s.append('\n').append(p.getJSONArray("lines").getString(i));
                } else s.append(p.toString());
            } catch (Exception e) {
                s.append(c.getString(1));
            }
            s.append('\n');
        }
        c.close();
        return summary(runId) + "\n" + (s.length() == 0 ? "No events yet." : s.toString());
    }
}
