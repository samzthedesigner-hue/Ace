package com.aegis.ace;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int IMPORT_FILE = 1, UPLOAD_DATA = 2;
    private static final String[] HW = {"cpu", "t4", "p100"};
    private static final String[] HW_NAMES = {"CPU", "GPU: 2x T4", "GPU: P100"};
    private LinearLayout body;
    private TextView status, conn;
    private EditText editor;
    private File openFile;
    private int tab = 0;
    private final Handler timer = new Handler();
    private final Runnable tick = new Runnable() {
        public void run() {
            if (tab == 2 && Vault.get(MainActivity.this, "key").length() > 0) sync();
            timer.postDelayed(this, 60000);
        }
    };

    interface Task { Object run() throws Exception; }
    interface Done { void done(Object result) throws Exception; }
    interface Click { void click() throws Exception; }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0A1638);
        root.setFitsSystemWindows(true);
        LinearLayout tabs = new LinearLayout(this);
        String[] names = {"Notebook", "Data", "Runs", "Setup"};
        for (int i = 0; i < names.length; i++) {
            final int n = i;
            Button btn = new Button(this);
            btn.setText(names[i]);
            btn.setAllCaps(false);
            btn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { saveFile(); tab = n; draw(); }
            });
            tabs.addView(btn, new LinearLayout.LayoutParams(0, -2, 1));
        }
        root.addView(tabs);
        conn = new TextView(this);
        conn.setPadding(24, 8, 24, 0);
        conn.setText("● Backend: checking...");
        root.addView(conn);
        status = new TextView(this);
        status.setTextIsSelectable(true);
        status.setPadding(24, 8, 24, 8);
        root.addView(status);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(24, 0, 24, 24);
        ScrollView sv = new ScrollView(this);
        sv.addView(body);
        root.addView(sv);
        setContentView(root);
        draw();
        SyncJob.schedule(this);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(
                new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);
    }

    @Override
    protected void onResume() {
        super.onResume();
        timer.postDelayed(tick, 60000);
        ping();
    }

    @Override
    protected void onPause() {
        super.onPause();
        timer.removeCallbacks(tick);
        saveFile();
    }

    // ---------- small UI helpers ----------
    private void ping() {
        new Thread(new Runnable() {
            public void run() {
                final boolean ok = Vault.get(MainActivity.this, "url").length() > 0
                        && Api.ping(MainActivity.this);
                runOnUiThread(new Runnable() {
                    public void run() {
                        conn.setText(ok ? "● Backend online" : "● Backend offline (history stays available)");
                        conn.setTextColor(ok ? 0xFF59D98E : 0xFFFF7A7A);
                    }
                });
            }
        }).start();
    }

    private void label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setPadding(0, 16, 0, 8);
        body.addView(t);
    }

    private Button button(String s, final Click r) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try { r.click(); } catch (Exception e) { status.setText("Error: " + e.getMessage()); }
            }
        });
        body.addView(b);
        return b;
    }

    private EditText input(String hint, String value, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        body.addView(e);
        return e;
    }

    private void work(final Task t, final Done d) {
        status.setText("Working...");
        new Thread(new Runnable() {
            public void run() {
                Object r = null;
                Exception error = null;
                try { r = t.run(); } catch (Exception e) { error = e; }
                final Object result = r;
                final Exception failed = error;
                runOnUiThread(new Runnable() {
                    public void run() {
                        if (failed != null) { status.setText("Error: " + Api.explain(failed)); return; }
                        status.setText("Done.");
                        try { d.done(result); }
                        catch (Exception e) { status.setText("Error: " + e.getMessage()); }
                    }
                });
            }
        }).start();
    }

    private final Done show = new Done() {
        public void done(Object r) { status.setText(String.valueOf(r)); }
    };

    private void confirm(String message, String yes, final Click go) {
        new AlertDialog.Builder(this).setMessage(message).setNegativeButton("Cancel", null)
                .setPositiveButton(yes, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        try { go.click(); } catch (Exception e) { status.setText(e.getMessage()); }
                    }
                }).show();
    }

    private void sync() {
        work(new Task() {
            public Object run() throws Exception { return Sync.run(MainActivity.this); }
        }, new Done() {
            public void done(Object r) throws Exception {
                if (tab == 2) draw();
                status.setText(String.valueOf(r));
            }
        });
    }

    private void draw() {
        body.removeAllViews();
        try {
            if (tab == 0) notebookTab();
            else if (tab == 1) dataTab();
            else if (tab == 2) runsTab();
            else setupTab();
        } catch (Exception e) {
            status.setText("Error: " + e.getMessage());
        }
    }

    // ---------- notebook ----------
    private SharedPrefs p() { return new SharedPrefs(); }

    private class SharedPrefs {
        String get(String k, String d) { return Vault.prefs(MainActivity.this).getString(k, d); }
        void put(String k, String v) { Vault.prefs(MainActivity.this).edit().putString(k, v).apply(); }
    }

    private String nbName() { return p().get("nb", "Notebook 1"); }

    private File nbDir() {
        File d = new File(new File(getFilesDir(), "nb"), nbName());
        d.mkdirs();
        return d;
    }

    private File[] nbFiles() {
        File dir = nbDir();
        File[] listed = dir.listFiles();
        List<File> regular = new ArrayList<File>();
        if (listed != null) {
            for (File f : listed) if (f.isFile()) regular.add(f);
        }
        if (regular.isEmpty()) {
            File starter = new File(dir, "training.py");
            if (starter.exists() && !starter.isFile()) starter = new File(dir, "main.py");
            try {
                if (!starter.exists()) starter.createNewFile();
                if (starter.isFile()) regular.add(starter);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot create a Python file in this notebook: " + e.getMessage());
            }
        }
        if (regular.isEmpty())
            throw new IllegalStateException("This notebook has no regular files. Use + file to create one.");
        File[] files = regular.toArray(new File[regular.size()]);
        Arrays.sort(files);
        return files;
    }

    private String entryName() {
        String e = p().get("entry:" + nbName(), "");
        File selected = e.length() == 0 ? null : new File(nbDir(), e);
        return selected != null && selected.isFile() ? e : nbFiles()[0].getName();
    }

    private void saveFile() {
        if (openFile == null || editor == null || !openFile.isFile()) return;
        try {
            FileOutputStream o = new FileOutputStream(openFile);
            o.write(editor.getText().toString().getBytes("UTF-8"));
            o.close();
        } catch (Exception e) {
            status.setText("Save failed: " + e.getMessage());
        }
    }

    private void notebookTab() throws Exception {
        final File[] files = nbFiles();
        if (openFile == null || !openFile.isFile() || !openFile.getParentFile().equals(nbDir()))
            openFile = files[0];
        button("Notebook: " + nbName() + "  (change)", new Click() {
            public void click() { chooseNotebook(); }
        });
        HorizontalScrollView hs = new HorizontalScrollView(this);
        LinearLayout row = new LinearLayout(this);
        for (final File f : files) {
            Button b = new Button(this);
            b.setAllCaps(false);
            b.setText((f.getName().equals(entryName()) ? "★ " : "") + f.getName());
            b.setEnabled(!f.equals(openFile));
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { saveFile(); openFile = f; draw(); }
            });
            row.addView(b);
        }
        Button add = new Button(this);
        add.setText("+ file");
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { newFile(); }
        });
        row.addView(add);
        hs.addView(row);
        body.addView(hs);

        editor = new EditText(this);
        editor.setGravity(Gravity.TOP);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        editor.setTextSize(12);
        editor.setMinLines(14);
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setHorizontallyScrolling(true);
        editor.setText(openFile.length() > 400000 ? "File too large to edit here."
                : Api.text(new FileInputStream(openFile)));
        editor.setEnabled(openFile.length() <= 400000);
        body.addView(editor);

        LinearLayout tools = new LinearLayout(this);
        tools.addView(small("Paste", new Click() {
            public void click() {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (!cm.hasPrimaryClip() || cm.getPrimaryClip().getItemCount() == 0) return;
                editor.setText(cm.getPrimaryClip().getItemAt(0).coerceToText(MainActivity.this));
                saveFile();
            }
        }));
        tools.addView(small("★ Entry", new Click() {
            public void click() { p().put("entry:" + nbName(), openFile.getName()); draw(); }
        }));
        tools.addView(small("Import", new Click() {
            public void click() { pick(IMPORT_FILE); }
        }));
        tools.addView(small("Delete", new Click() {
            public void click() {
                confirm("Delete " + openFile.getName() + "?", "Delete", new Click() {
                    public void click() { openFile.delete(); openFile = null; draw(); }
                });
            }
        }));
        body.addView(tools);

        label("Hardware");
        final Spinner sp = new Spinner(this);
        sp.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, HW_NAMES));
        sp.setSelection(Integer.parseInt(p().get("hw:" + nbName(), "0")));
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> a, View v, int i, long id) {
                p().put("hw:" + nbName(), "" + i);
            }
            public void onNothingSelected(AdapterView<?> a) { }
        });
        body.addView(sp);
        label("Entry file: " + entryName() + "   Data selected: " + selected().length());
        Button run = button("▶  Run", new Click() {
            public void click() throws Exception { runNotebook(); }
        });
        run.setTextSize(18);
        label("Each notebook runs as its own Kaggle job. Start one on CPU and another on GPU "
                + "and both run at the same time (Kaggle's session limits apply).");
    }

    private Button small(String s, final Click r) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try { r.click(); } catch (Exception e) { status.setText("Error: " + e.getMessage()); }
            }
        });
        b.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        return b;
    }

    private void chooseNotebook() {
        File root = new File(getFilesDir(), "nb");
        String[] dirs = root.list();
        final List<String> names = new ArrayList<String>(Arrays.asList(dirs == null ? new String[0] : dirs));
        names.add("+ New notebook");
        new AlertDialog.Builder(this).setTitle("Notebooks")
                .setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int i) {
                        if (i < names.size() - 1) { saveFile(); p().put("nb", names.get(i)); openFile = null; draw(); }
                        else newNotebook();
                    }
                }).show();
    }

    private void newNotebook() {
        final EditText n = new EditText(this);
        n.setHint("Name");
        new AlertDialog.Builder(this).setTitle("New notebook").setView(n)
                .setPositiveButton("Create", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String s = n.getText().toString().trim().replace("/", "_");
                        if (s.length() == 0) return;
                        saveFile();
                        p().put("nb", s);
                        openFile = null;
                        draw();
                    }
                }).show();
    }

    private void newFile() {
        final EditText n = new EditText(this);
        n.setHint("e.g. model.py");
        new AlertDialog.Builder(this).setTitle("New file").setView(n)
                .setPositiveButton("Create", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String s = n.getText().toString().trim();
                        if (!s.matches("[\\w.-]{1,64}")) { status.setText("Use letters, digits, . - _ only."); return; }
                        saveFile();
                        openFile = new File(nbDir(), s);
                        try { openFile.createNewFile(); } catch (IOException ignored) {}
                        draw();
                    }
                }).show();
    }

    private void runNotebook() throws Exception {
        saveFile();
        final String entry = entryName();
        final int hw = Integer.parseInt(p().get("hw:" + nbName(), "0"));
        final JSONArray data = selected();
        final JSONObject extra = new JSONObject();
        for (File f : nbFiles()) {
            if (!f.isFile() || f.getName().equals(entry) || f.length() > 200000) continue;
            extra.put(f.getName(), Api.text(new FileInputStream(f)));
        }
        confirm("Run " + entry + " on " + HW_NAMES[hw] + " with " + data.length() + " datasets"
                + (extra.length() > 0 ? " and " + extra.length() + " extra files" : "") + "?", "Run", new Click() {
            public void click() {
                work(new Task() {
                    public Object run() throws Exception {
                        File entryFile = new File(nbDir(), entry);
                        if (!entryFile.isFile())
                            throw new IOException("Entry is not a regular file: " + entry);
                        JSONObject s = (JSONObject) Api.call(MainActivity.this, "save_script",
                                new JSONObject().put("name", entry).put("content",
                                        Api.text(new FileInputStream(entryFile))));
                        return Api.call(MainActivity.this, "submit", new JSONObject()
                                .put("script_id", s.getString("id")).put("datasets", data)
                                .put("hardware", HW[hw]).put("files", extra).put("max_gb", 10));
                    }
                }, show);
            }
        });
    }

    // ---------- data ----------
    private JSONArray selected() throws Exception {
        return new JSONArray(Vault.prefs(this).getString("data", "[]"));
    }

    private void select(String type, String id) throws Exception {
        JSONArray a = selected();
        for (int i = 0; i < a.length(); i++)
            if (a.getJSONObject(i).getString("id").equals(id)) return;
        a.put(new JSONObject().put("type", type).put("id", id));
        Vault.prefs(this).edit().putString("data", a.toString()).apply();
    }

    private void dataTab() throws Exception {
        final EditText q = input("Search words, e.g. folklore", "", false);
        button("Search datasets", new Click() {
            public void click() { search("search_datasets", q.getText().toString()); }
        });
        button("Find datasets named by models", new Click() {
            public void click() { search("datasets_from_models", q.getText().toString()); }
        });
        final EditText add = input("org/name, kaggle:user/slug or https://...", "", false);
        button("Add source", new Click() {
            public void click() throws Exception {
                String s = add.getText().toString().trim();
                if (s.length() == 0) return;
                if (s.startsWith("https://")) select("url", s);
                else if (s.startsWith("kaggle:")) select("kaggle", s.substring(7));
                else select("hf", s);
                draw();
            }
        });
        button("Browse by domain (incl. stories)", new Click() {
            public void click() { browse(); }
        });
        button("My catalogue", new Click() {
            public void click() throws Exception { showCatalogue(); }
        });
        button("Upload my own file", new Click() {
            public void click() { pick(UPLOAD_DATA); }
        });
        label("Selected (tap to remove):");
        final JSONArray a = selected();
        for (int i = 0; i < a.length(); i++) {
            final int n = i;
            button(a.getJSONObject(i).getString("type") + ": " + a.getJSONObject(i).getString("id"),
                    new Click() {
                public void click() {
                    a.remove(n);
                    Vault.prefs(MainActivity.this).edit().putString("data", a.toString()).apply();
                    draw();
                }
            });
        }
    }

    private void search(final String op, final String q) {
        work(new Task() {
            public Object run() throws Exception {
                return Api.call(MainActivity.this, op, new JSONObject().put("q", q));
            }
        }, new Done() {
            public void done(Object r) throws Exception {
                showDatasets((JSONArray) r, q);
            }
        });
    }

    /** Shows datasets with licence and access info; chosen ones are selected and catalogued. */
    private void showDatasets(final JSONArray a, final String domain) throws Exception {
        final String[] ids = new String[a.length()], labels = new String[a.length()];
        final boolean[] on = new boolean[a.length()];
        JSONArray chosen = selected();
        for (int i = 0; i < ids.length; i++) {
            JSONObject d = a.get(i) instanceof JSONObject ? a.getJSONObject(i)
                    : new JSONObject().put("id", a.getString(i));
            ids[i] = d.getString("id");
            labels[i] = ids[i] + (d.has("license") ? "   [" + d.getString("license") + "]" : "")
                    + (d.optBoolean("gated") ? "   LOCKED: needs access" : "");
            for (int k = 0; k < chosen.length(); k++)
                if (chosen.getJSONObject(k).getString("id").equals(ids[i])) on[i] = true;
            Db.get(this).saveCatalog(ids[i], d.optString("license", "unknown"),
                    d.optBoolean("gated"), domain);
        }
        new AlertDialog.Builder(this).setTitle(ids.length + " datasets (check your licence terms)")
                .setMultiChoiceItems(labels, on, new DialogInterface.OnMultiChoiceClickListener() {
                    public void onClick(DialogInterface d, int i, boolean c) { on[i] = c; }
                })
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Apply", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        try {
                            JSONArray now = new JSONArray();
                            JSONArray old = selected();
                            for (int k = 0; k < old.length(); k++) {
                                boolean listed = false;
                                for (String id : ids) if (id.equals(old.getJSONObject(k).getString("id"))) listed = true;
                                if (!listed) now.put(old.getJSONObject(k));
                            }
                            Vault.prefs(MainActivity.this).edit().putString("data", now.toString()).apply();
                            for (int i = 0; i < ids.length; i++) if (on[i]) select("hf", ids[i]);
                            draw();
                        } catch (Exception e) { status.setText("Error: " + e.getMessage()); }
                    }
                }).show();
    }

    private void browse() {
        work(new Task() {
            public Object run() throws Exception { return Api.call(MainActivity.this, "domains", null); }
        }, new Done() {
            public void done(Object r) throws Exception {
                JSONArray a = (JSONArray) r;
                final String[] names = new String[a.length()];
                for (int i = 0; i < names.length; i++) names[i] = a.getString(i);
                new AlertDialog.Builder(MainActivity.this).setTitle("Browse by domain")
                        .setItems(names, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, final int i) {
                                work(new Task() {
                                    public Object run() throws Exception {
                                        return Api.call(MainActivity.this, "browse",
                                                new JSONObject().put("domain", names[i]));
                                    }
                                }, new Done() {
                                    public void done(Object r) throws Exception {
                                        showDatasets((JSONArray) r, names[i]);
                                    }
                                });
                            }
                        }).show();
            }
        });
    }

    private void showCatalogue() throws Exception {
        List<JSONObject> all = Db.get(this).catalog();
        JSONArray a = new JSONArray();
        for (JSONObject o : all) a.put(o);
        if (a.length() == 0) { status.setText("Catalogue is empty. Search or browse first."); return; }
        showDatasets(a, "catalogue");
    }

    // ---------- runs ----------
    private void runsTab() throws Exception {
        button("Sync now", new Click() { public void click() { sync(); } });
        long at = Vault.prefs(this).getLong("synced", 0);
        label(at == 0 ? "Never synced." : "Last sync: " + new java.util.Date(at));
        for (final JSONObject r : Db.get(this).runs()) {
            JSONObject cfg = r.optJSONObject("config");
            int pct = Db.get(this).progress(r.getString("id"));
            String kind = Db.get(this).failureKind(r.getString("id"));
            button(r.getString("status") + (kind.length() > 0 ? " (" + kind + ")" : "")
                    + (pct >= 0 ? "  " + pct + "%" : "")
                    + "  " + (cfg == null ? "" : cfg.optString("hardware", ""))
                    + "  " + r.getString("id").substring(0, 8) + "\n" + r.optString("created_at"),
                    new Click() { public void click() throws Exception { open(r); } });
        }
    }

    private void open(final JSONObject r) throws Exception {
        final String id = r.getString("id");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 16, 32, 0);
        int pct = Db.get(this).progress(id);
        if (pct >= 0) {
            ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(pct);
            box.addView(bar);
        }
        TextView log = new TextView(this);
        log.setText(Db.get(this).log(id));
        log.setTextIsSelectable(true);
        ScrollView logScroll = new ScrollView(this);
        logScroll.addView(log);
        box.addView(logScroll);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(r.getString("status")
                + (pct >= 0 ? "  " + pct + "%" : "")).setView(box).setNegativeButton("Close", null);
        if (r.getString("status").equals("pending_approval")) {
            b.setPositiveButton("Approve", decide("approve", id));
            b.setNeutralButton("Reject", decide("reject", id));
        } else {
            b.setPositiveButton("Run again", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) {
                    work(new Task() {
                        public Object run() throws Exception {
                            return Sync.resubmit(MainActivity.this, r, java.util.UUID.randomUUID().toString());
                        }
                    }, show);
                }
            });
        }
        b.show();
    }

    private DialogInterface.OnClickListener decide(final String op, final String id) {
        return new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int w) {
                work(new Task() {
                    public Object run() throws Exception {
                        return Api.call(MainActivity.this, op, new JSONObject().put("run_id", id));
                    }
                }, show);
            }
        };
    }

    // ---------- setup ----------
    private final String[] vaultKeys = {"cft", "cfa", "ku", "kt", "hf", "sbt", "sbr"};
    private final String[] vaultHints = {"Cloudflare API token", "Cloudflare account ID (optional)",
            "Kaggle username", "Kaggle API token", "Hugging Face token",
            "Supabase access token (optional, for backup)", "Supabase project ref (optional)"};
    private final boolean[] vaultSecret = {true, false, false, true, true, true, false};
    private EditText[] vaultInputs;

    private void saveVault() throws Exception {
        for (int i = 0; i < vaultKeys.length; i++) {
            String s = vaultInputs[i].getText().toString().trim();
            if (s.length() > 0) Vault.put(this, vaultKeys[i], s);
            if (vaultSecret[i]) vaultInputs[i].setText("");
        }
    }

    private void setupTab() {
        label("Vault (secret fields stay blank once saved)");
        vaultInputs = new EditText[vaultKeys.length];
        for (int i = 0; i < vaultKeys.length; i++)
            vaultInputs[i] = input(vaultHints[i], vaultSecret[i] ? "" : Vault.get(this, vaultKeys[i]), vaultSecret[i]);
        button("Save to Vault", new Click() {
            public void click() throws Exception { saveVault(); status.setText("Saved."); }
        });
        button("Set up backend", new Click() {
            public void click() throws Exception {
                saveVault();
                status.setText("Starting...");
                new Thread(new Runnable() {
                    public void run() {
                        String r;
                        try {
                            r = Setup.deploy(MainActivity.this, new Setup.Say() {
                                public void say(final String s) {
                                    runOnUiThread(new Runnable() { public void run() { status.setText(s); } });
                                }
                            });
                        } catch (Exception e) { r = "Setup failed: " + e.getMessage(); }
                        final String out = r;
                        runOnUiThread(new Runnable() { public void run() { status.setText(out); } });
                    }
                }).start();
            }
        });
        button("Test connection", new Click() {
            public void click() throws Exception {
                saveVault();
                work(new Task() {
                    public Object run() throws Exception {
                        Api.call(MainActivity.this, "runs", null);
                        return "Connected to " + Vault.get(MainActivity.this, "url");
                    }
                }, show);
            }
        });
        label("Connect Claude, ChatGPT or another AI");
        button("Allow an AI to connect", new Click() {
            public void click() {
                work(new Task() {
                    public Object run() throws Exception {
                        return Api.call(MainActivity.this, "pair", null);
                    }
                }, new Done() {
                    public void done(Object r) throws Exception {
                        status.setText("Pairing code (10 min, one use):\n" + ((JSONObject) r).getString("code")
                                + "\n\nIn the AI app, add a custom connector with this address:\n"
                                + Vault.get(MainActivity.this, "url") + "/mcp\n"
                                + "When its sign-in page opens, enter the code.");
                    }
                });
            }
        });
        final EditText agent = input("Agent name (for a manual key)", "", false);
        button("Create agent key (30 days)", new Click() {
            public void click() {
                final String n = agent.getText().toString().trim();
                if (n.length() == 0) return;
                work(new Task() {
                    public Object run() throws Exception {
                        return Api.call(MainActivity.this, "create_agent", new JSONObject().put("name", n).put("days", 30));
                    }
                }, new Done() {
                    public void done(Object r) throws Exception {
                        status.setText("Copy now, shown once:\n" + ((JSONObject) r).getString("token"));
                    }
                });
            }
        });
        button("Connected agents (tap to revoke)", new Click() {
            public void click() {
                work(new Task() {
                    public Object run() throws Exception { return Api.call(MainActivity.this, "agents", null); }
                }, new Done() {
                    public void done(Object r) throws Exception {
                        final JSONArray a = (JSONArray) r;
                        List<String> names = new ArrayList<String>();
                        for (int i = 0; i < a.length(); i++) names.add(a.getJSONObject(i).getString("name"));
                        new AlertDialog.Builder(MainActivity.this).setTitle("Revoke which?")
                                .setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, final int i) {
                                        work(new Task() {
                                            public Object run() throws Exception {
                                                Api.call(MainActivity.this, "revoke_agent",
                                                        new JSONObject().put("id", a.getJSONObject(i).getString("id")));
                                                return "Revoked.";
                                            }
                                        }, show);
                                    }
                                }).setNegativeButton("Cancel", null).show();
                    }
                });
            }
        });
        button("Self-test all connections", new Click() {
            public void click() {
                work(new Task() {
                    public Object run() throws Exception {
                        JSONObject r = (JSONObject) Api.call(MainActivity.this, "selftest", null);
                        StringBuilder s = new StringBuilder();
                        java.util.Iterator<String> it = r.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            JSONObject c = r.getJSONObject(k);
                            s.append(c.getBoolean("ok") ? "PASS  " : "FAIL  ").append(k)
                                    .append(": ").append(c.getString("detail")).append('\n');
                        }
                        return s.toString();
                    }
                }, show);
            }
        });
        label("Backup (Supabase)");
        button("Backup status", new Click() {
            public void click() { callShow("backup_status"); }
        });
        button("Back up everything now", new Click() {
            public void click() { callShow("backup_now"); }
        });
        button("Restore from backup", new Click() {
            public void click() {
                confirm("Copy the backup into the main database?", "Restore", new Click() {
                    public void click() { callShow("restore"); }
                });
            }
        });
    }

    private void callShow(final String op) {
        work(new Task() {
            public Object run() throws Exception { return Api.call(MainActivity.this, op, null); }
        }, show);
    }

    // ---------- file picking ----------
    private void pick(int code) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, code);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (res != RESULT_OK || data == null) return;
        try {
            Uri uri = data.getData();
            Cursor cur = getContentResolver().query(uri, null, null, null, null);
            cur.moveToFirst();
            String name = cur.getString(cur.getColumnIndex(OpenableColumns.DISPLAY_NAME))
                    .replaceAll("[^\\w.-]", "_");
            cur.close();
            if (req == IMPORT_FILE) {
                File f = new File(nbDir(), name);
                Api.copy(getContentResolver().openInputStream(uri), new FileOutputStream(f));
                openFile = f;
                tab = 0;
                draw();
                return;
            }
            final File f = new File(getCacheDir(), name);
            Api.copy(getContentResolver().openInputStream(uri), new FileOutputStream(f));
            confirm("Upload " + name + " (" + (f.length() / 1024 + 1) + " KB) to Kaggle?", "Upload", new Click() {
                public void click() {
                    work(new Task() {
                        public Object run() throws Exception { return Api.upload(MainActivity.this, f); }
                    }, new Done() {
                        public void done(Object id) throws Exception {
                            select("kaggle", (String) id);
                            draw();
                            status.setText("Uploaded. Give Kaggle a few minutes before using it.");
                        }
                    });
                }
            });
        } catch (Exception e) {
            status.setText("Import failed: " + e.getMessage());
        }
    }
}
