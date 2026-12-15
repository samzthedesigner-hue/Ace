const BOOT = String.raw`
import base64, json, os, re, subprocess, sys, time, uuid, hashlib, urllib.request, traceback
C = json.loads(base64.b64decode("__CONFIG__"))
ROOT, queue = "/tmp/ace_data", []
PHASE = "bootstrap"
if C["hf_token"]: os.environ["HF_TOKEN"] = C["hf_token"]

def send(kind=None, payload=None, attempts=4):
    if kind:
        queue.append({"key": str(uuid.uuid4()), "type": kind, "payload": payload})
    delay = 2
    while queue:
        body = json.dumps({"run_id": C["run_id"], "events": queue[:50]}).encode()
        req = urllib.request.Request(C["ingest_url"], body, {
            "authorization": "Bearer " + C["ingest_token"],
            "content-type": "application/json", "user-agent": "ace-kaggle"})
        try:
            with urllib.request.urlopen(req, timeout=20) as response:
                if response.status < 200 or response.status >= 300:
                    raise RuntimeError("telemetry HTTP " + str(response.status))
            del queue[:50]
            delay = 2
        except Exception as e:
            print("ACE_TELEMETRY_RETRY phase=%s attempt=%d error=%s" %
                  (PHASE, 5-attempts, str(e)[:300]), flush=True)
            attempts -= 1
            if attempts <= 0:
                print("ACE_TELEMETRY_PENDING events=%d" % len(queue), flush=True)
                return False
            time.sleep(delay)
            delay = min(delay * 2, 15)
    return True

def acquire(d):
    name = d["id"].rstrip("/").split("/")[-1].split("?")[0] or "file"
    if d["type"] == "kaggle":
        path = "/kaggle/input/" + name
        if not os.path.isdir(path):
            raise RuntimeError("Kaggle dataset mount not found: %s (looked for %s)" % (d["id"], path))
        return path
    dest = os.path.join(ROOT, hashlib.sha1(d["id"].encode()).hexdigest()[:8] + "-" + name)
    if d["type"] == "hf":
        from huggingface_hub import HfApi, snapshot_download
        info = HfApi().dataset_info(d["id"], files_metadata=True)
        lic = next((t[8:] for t in (info.tags or []) if t.startswith("license:")), "unknown")
        send("dataset_info", {"id": d["id"], "license": lic, "gated": bool(info.gated)})
        if info.gated and not C["hf_token"]:
            raise RuntimeError("%s is gated: accept its terms on Hugging Face and add a token" % d["id"])
        gb = sum(f.size or 0 for f in info.siblings) / 1e9
        if gb > C["max_gb"]:
            raise RuntimeError("%s is %.1f GB, over limit %.1f GB" % (d["id"], gb, C["max_gb"]))
        snapshot_download(d["id"], repo_type="dataset", revision=info.sha, local_dir=dest,
                          token=C["hf_token"] or None)
        return dest
    if d["type"] != "url":
        raise RuntimeError("Unsupported dataset type: " + str(d["type"]))
    size = 0
    with urllib.request.urlopen(d["id"], timeout=60) as r, open(dest, "wb") as f:
        while True:
            b = r.read(1 << 20)
            if not b:
                return dest
            size += len(b)
            if size > C["max_gb"] * 1e9:
                raise RuntimeError("download over size limit %.1f GB" % C["max_gb"])
            f.write(b)

try:
    os.makedirs(ROOT, exist_ok=True)
    manifest = []
    PHASE = "dataset_acquisition"
    for d in C["datasets"]:
        print("ACE_DATASET_START " + str(d.get("id", "")), flush=True)
        send("progress", {"acquiring": d["id"]})
        try:
            manifest.append(dict(d, path=acquire(d)))
        except Exception as e:
            detail = {"error": str(e)[:1500], "kind": "dataset",
                      "traceback": traceback.format_exc()[-5000:]}
            print("ACE_DATASET_FAILED " + json.dumps(detail), flush=True)
            send("dataset_failed", detail, attempts=8)
            raise SystemExit(1)
    mpath = ROOT + "/manifest.json"
    with open(mpath, "w") as mf:
        json.dump(manifest, mf)
    PHASE = "prepare_training"
    for n, t in json.loads(base64.b64decode(C["files_b64"])).items():
        target = "/kaggle/working/" + os.path.basename(n)
        with open(target, "w", encoding="utf-8") as f:
            f.write(t)
    script = base64.b64decode(C["script_b64"])
    actual_hash = hashlib.sha256(script).hexdigest()
    if actual_hash != C["sha256"]:
        raise RuntimeError("training script SHA-256 mismatch: expected %s, got %s" %
                           (C["sha256"], actual_hash))
    entry_name = os.path.basename(C["entry"])
    if not entry_name or entry_name in (".", ".."):
        raise RuntimeError("invalid training entry filename")
    entry = "/kaggle/working/" + entry_name
    with open(entry, "wb") as f:
        f.write(script)
    env = dict(os.environ, ACE_RUN_ID=C["run_id"], ACE_DATA_DIR=ROOT, ACE_MANIFEST=mpath,
               ACE_OUTPUT_DIR="/kaggle/working", ACE_HARDWARE=C["hardware"], PYTHONUNBUFFERED="1")
    PHASE = "training_start"
    send("training_started", {"sha256": actual_hash, "hardware": C["hardware"]}, attempts=8)
    print("ACE_TRAINING_STARTED entry=%s bytes=%d datasets=%d" %
          (entry_name, len(script), len(manifest)), flush=True)
    PHASE = "training"
    p = subprocess.Popen([sys.executable, "-u", entry], env=env, cwd="/kaggle/working",
        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
    lines, last, tail, lastck = [], time.time(), [], 0
    METRIC = re.compile(r"step\s+(\d+)\s*/\s*(\d+).*?loss\s*[:=]?\s*([0-9.]+)", re.I)
    for line in p.stdout:
        print(line, end="", flush=True)
        line = line.rstrip()[:2000]
        tail = (tail + [line])[-30:]
        lines.append(line)
        m = METRIC.search(line)
        if m:
            send("metric", {"step": int(m.group(1)), "total": int(m.group(2)), "loss": float(m.group(3))})
        elif line.startswith("ACE_METRIC "):
            try: send("metric", json.loads(line[11:]))
            except ValueError: pass
        if re.search(r"saved|checkpoint", line, re.I) and time.time() - lastck > 30:
            send("checkpoint", {"line": line[:300]}); lastck = time.time()
        if len(lines) >= 20 or time.time() - last > 15 or "PAUSED" in line:
            send("log", {"lines": lines}); lines, last = [], time.time()
    if lines:
        send("log", {"lines": lines})
    code = p.wait()
    files = [{"file": os.path.relpath(os.path.join(a, f), "/kaggle/working"),
              "bytes": os.path.getsize(os.path.join(a, f))}
             for a, _, fs in os.walk("/kaggle/working") for f in fs]
    send("output", {"files": files[:200]}, attempts=8)
    if code:
        send("failed", {"exit": code, "tail": tail, "kind": "training"}, attempts=8)
    else:
        send("completed", {}, attempts=8)
    for _ in range(5):
        if not queue: break
        time.sleep(10)
        send(attempts=3)
    sys.exit(code)
except SystemExit:
    raise
except Exception as e:
    detail = {"error": str(e)[:1500], "kind": "bootstrap", "phase": PHASE,
              "traceback": traceback.format_exc()[-5000:]}
    print("ACE_BOOTSTRAP_FAILED " + json.dumps(detail), flush=True)
    send("failed", detail, attempts=8)
    raise
`;

const CORS = { "access-control-allow-origin": "*", "access-control-allow-headers":
  "authorization,content-type,mcp-protocol-version,mcp-session-id",
  "access-control-allow-methods": "GET,POST,OPTIONS" };
const J = (d, status = 200, h = {}) => new Response(JSON.stringify(d),
  { status, headers: { "content-type": "application/json", ...CORS, ...h } });
class Fail extends Error { constructor(m, s = 400) { super(m); this.status = s; } }
const hex = b => [...new Uint8Array(b)].map(x => x.toString(16).padStart(2, "0")).join("");
const bytes = s => new TextEncoder().encode(s);
const sha = async s => hex(await crypto.subtle.digest("SHA-256", bytes(s)));
const sign = async (env, m) => hex(await crypto.subtle.sign("HMAC",
  await crypto.subtle.importKey("raw", bytes(env.ACE_KEY), { name: "HMAC", hash: "SHA-256" },
    false, ["sign"]), bytes(m)));
const b64 = s => { const b = bytes(s); let o = "";
  for (let i = 0; i < b.length; i += 32768) o += String.fromCharCode(...b.subarray(i, i + 32768));
  return btoa(o); };
const b64url = buf => btoa(String.fromCharCode(...new Uint8Array(buf)))
  .replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const rnd = n => hex(crypto.getRandomValues(new Uint8Array(n)));
const now = () => new Date().toISOString();
const later = ms => new Date(Date.now() + ms).toISOString();
const esc = s => String(s).replace(/[&<>"']/g, c => "&#" + c.charCodeAt(0) + ";");
const pj = s => { try { return JSON.parse(s); } catch { return s; } };
const enc = encodeURIComponent;
const FINAL = ["completed", "failed", "dataset_failed", "rejected", "submit_failed", "interrupted"];
const HW = { t4: "NvidiaTeslaT4", p100: "NvidiaTeslaP100" };

const all = async (env, sql, ...b) => (await env.DB.prepare(sql).bind(...b).all()).results;
const exec = (env, sql, ...b) => env.DB.prepare(sql).bind(...b).run();
const fixRun = r => r && { ...r, datasets: pj(r.datasets), config: pj(r.config) };
const getRun = async (env, id) => {
  const [r] = await all(env, "SELECT * FROM runs WHERE id=?", id);
  if (!r) throw new Fail("not found", 404);
  return fixRun(r);
};

let mirrorError = "";
async function sb(env, path, method = "GET", body, prefer) {
  const r = await fetch(`${env.SB_URL}/rest/v1/${path}`, { method, signal: AbortSignal.timeout(8000),
    body: body && JSON.stringify(body), headers: { apikey: env.SB_KEY,
      authorization: "Bearer " + env.SB_KEY, "content-type": "application/json",
      ...(prefer && { prefer }) } });
  if (!r.ok) throw new Error(`${r.status} ${(await r.text()).slice(0, 200)}`);
  return method === "GET" ? r.json() : null;
}
async function mirror(env, table, rows) {
  if (!env.SB_URL || !env.SB_KEY || !rows.length) return;
  try {
    await sb(env, `${table}?on_conflict=${table === "events" ? "id" : "id"}`, "POST",
      rows, "resolution=merge-duplicates,return=minimal");
    mirrorError = "";
  } catch (e) { mirrorError = e.message; }
}
const mirrorRun = async (env, id) => {
  const r = await getRun(env, id);
  await mirror(env, "runs", [r]);
};
async function addEvent(env, run_id, type, payload, source = "backend") {
  const key = crypto.randomUUID();
  await exec(env, "INSERT INTO events (run_id,event_key,type,payload,source,created_at) VALUES (?,?,?,?,?,?)",
    run_id, key, type, JSON.stringify(payload), source, now());
  const [e] = await all(env, "SELECT * FROM events WHERE event_key=?", key);
  await mirror(env, "events", [{ ...e, payload: pj(e.payload) }]);
}
async function setStatus(env, id, status, extra = {}, only) {
  const kernel = extra.kernel;
  const res = await exec(env, `UPDATE runs SET status=?, kernel=COALESCE(?,kernel), updated_at=? WHERE id=?${only ? " AND status=?" : ""}`,
    ...[status, kernel ?? null, now(), id, ...(only ? [only] : [])]);
  if (only && !res.meta.changes) return null;
  await mirrorRun(env, id);
  return getRun(env, id);
}

async function kaggle(env, path, body) {
  const r = await fetch("https://www.kaggle.com/api/v1/" + path, {
    method: body ? "POST" : "GET", body: body && JSON.stringify(body),
    headers: { authorization: `Bearer ${env.KAGGLE_TOKEN}`, "content-type": "application/json" } });
  const d = await r.json().catch(() => ({}));
  if (!r.ok || d.error) throw new Fail("kaggle: " + (d.error || d.message || r.status), 502);
  return d;
}

async function push(env, run, origin) {
  try {
    const [s] = await all(env, "SELECT * FROM scripts WHERE id=?", run.script_id);
    const hw = run.config.hardware;
    const cfg = { run_id: run.id, ingest_url: origin + "/ingest", ingest_token: await sign(env, run.id),
      script_b64: b64(s.content), entry: s.name, sha256: s.sha256, datasets: run.datasets,
      files_b64: b64(JSON.stringify(run.config.files || {})), hardware: hw,
      max_gb: run.config.max_gb, hf_token: env.HF_TOKEN || "" };
    const name = "ace-" + run.id.slice(0, 13);
    await kaggle(env, "kernels/push", { slug: `${env.KAGGLE_USER}/${name}`, newTitle: name,
      text: BOOT.replace("__CONFIG__", b64(JSON.stringify(cfg))), language: "python",
      kernelType: "script", isPrivate: true, enableInternet: true, enableGpu: hw !== "cpu",
      ...(HW[hw] && { machineShape: HW[hw] }),
      datasetDataSources: run.datasets.filter(d => d.type === "kaggle").map(d => d.id) });
    await setStatus(env, run.id, "queued", { kernel: name }, "submitting");
    return { run_id: run.id, status: "queued" };
  } catch (e) {
    await setStatus(env, run.id, "submit_failed");
    const kind = /401|403|unauthor|forbidden|permission/i.test(e.message) ? "authentication" : "backend";
    await addEvent(env, run.id, "failed", { error: e.message, kind });
    throw e;
  }
}

const str = { type: "string" }, num = { type: "number" }, list = { type: "array" };
const op = (scope, args, run) => ({ scope, args, run });
const OPS = {
  runs: op("history:read", {}, async env => (await all(env,
    "SELECT * FROM runs ORDER BY created_at DESC LIMIT 50")).map(fixRun)),
  status: op("status:read", { run_id: str }, async (env, a) => {
    let run = await getRun(env, a.run_id);
    if (run.kernel && ["queued", "running"].includes(run.status)) {
      const k = await kaggle(env, `kernels/status?userName=${env.KAGGLE_USER}&kernelSlug=${run.kernel}`);
      const state = String(k.status || "").toUpperCase();
      run.kaggle = k.status;
      if (state === "RUNNING" && run.status !== "running") {
        run = await setStatus(env, run.id, "running");
      } else if (state === "COMPLETE" && run.status !== "completed") {
        run = await setStatus(env, run.id, "completed");
        await addEvent(env, run.id, "completed", { source: "kaggle_status", kaggle_status: k.status });
      } else if (state === "ERROR" || state === "FAILED") {
        run = await setStatus(env, run.id, "failed");
        await addEvent(env, run.id, "failed", {
          kind: "kaggle_kernel", error: "Kaggle kernel ended with status " + k.status,
          source: "kaggle_status"
        });
      } else if (/CANCEL/.test(state)) {
        run = await setStatus(env, run.id, "interrupted");
        await addEvent(env, run.id, "failed", {
          kind: "kaggle_kernel", error: "Kaggle kernel was cancelled: " + k.status,
          source: "kaggle_status"
        });
      }
    }
    return run;
  }),
  events: op("logs:read", { run_id: str, after: num }, async (env, a) =>
    (await all(env, `SELECT * FROM events WHERE id>? ${a.run_id ? "AND run_id=?" : ""} ORDER BY id LIMIT 200`,
      ...[Number(a.after) || 0, ...(a.run_id ? [a.run_id] : [])]))
      .map(e => ({ ...e, payload: pj(e.payload) }))),
  scripts: op("scripts:read", {}, env => all(env,
    "SELECT id,name,sha256,author,created_at FROM scripts ORDER BY created_at DESC LIMIT 100")),
  script: op("scripts:read", { id: str }, async (env, a) => {
    const [s] = await all(env, "SELECT * FROM scripts WHERE id=?", a.id);
    if (!s) throw new Fail("not found", 404);
    return s; }),
  save_script: op("scripts:write", { name: str, content: str }, async (env, a, who) => {
    if (!/^[\w.-]{1,64}$/.test(a.name || "") || !a.content || a.content.length > 500000)
      throw new Fail("bad script");
    const row = { id: crypto.randomUUID(), name: a.name, content: a.content,
      sha256: await sha(a.content), author: who.name, created_at: now() };
    await exec(env, "INSERT INTO scripts VALUES (?,?,?,?,?,?)", row.id, row.name, row.content,
      row.sha256, row.author, row.created_at);
    await mirror(env, "scripts", [row]);
    return { id: row.id, sha256: row.sha256 }; }),
  submit: op("train:submit", { script_id: str, datasets: list, hardware: str, files: { type: "object" },
      max_gb: num, run_id: str }, async (env, a, who, origin) => {
    const id = a.run_id || crypto.randomUUID();
    const [old] = await all(env, "SELECT status FROM runs WHERE id=?", id);
    if (old) return { run_id: id, status: old.status };
    const datasets = a.datasets || [];
    for (const d of datasets) {
      const ok = d.type === "url" ? /^https:\/\//.test(d.id)
        : ["hf", "kaggle"].includes(d.type) && /^[\w.-]+(\/[\w.-]+)?$/.test(d.id);
      if (!ok) throw new Fail("bad dataset: " + d.id);
    }
    const hardware = ["cpu", "t4", "p100"].includes(a.hardware) ? a.hardware : "cpu";
    const files = a.files || {};
    let total = 0;
    for (const [n, t] of Object.entries(files)) {
      total += String(t).length;
      if (!/^[\w.-]{1,64}$/.test(n) || total > 400000) throw new Fail("bad files");
    }
    const [s] = await all(env, "SELECT id FROM scripts WHERE id=?", a.script_id);
    if (!s) throw new Fail("script not found", 404);
    const auto = who.owner || who.scopes.includes("train:auto");
    const t = now();
    await exec(env, "INSERT INTO runs VALUES (?,?,?,?,?,?,?,?,?)", id, a.script_id,
      auto ? "submitting" : "pending_approval", JSON.stringify(datasets),
      JSON.stringify({ hardware, files, max_gb: Number(a.max_gb) || 10 }), null, who.name, t, t);
    await mirrorRun(env, id);
    await addEvent(env, id, "job_submitted", { by: who.name, hardware });
    return auto ? push(env, await getRun(env, id), origin)
      : { run_id: id, status: "pending_approval" }; }),
  approve: op("owner", { run_id: str }, async (env, a, who, origin) => {
    const run = await setStatus(env, a.run_id, "submitting", {}, "pending_approval");
    if (!run) throw new Fail("not waiting for approval");
    return push(env, run, origin); }),
  reject: op("owner", { run_id: str }, async (env, a) =>
    !!(await setStatus(env, a.run_id, "rejected", {}, "pending_approval"))),
  search_datasets: op("datasets:read", { q: str }, (env, a) => hfSearch(a.q)),
  domains: op("datasets:read", {}, () => Object.keys(DOMAINS)),
  browse: op("datasets:read", { domain: str }, async (env, a) => {
    const terms = DOMAINS[a.domain];
    if (!terms) throw new Fail("unknown domain");
    const seen = new Map();
    for (const t of terms.slice(0, 3)) for (const d of await hfSearch(t, 20)) seen.set(d.id, d);
    return [...seen.values()].slice(0, 50); }),
  datasets_from_models: op("datasets:read", { q: str }, async (env, a) => {
    const r = await fetch(`https://huggingface.co/api/models?limit=50&full=true&search=${enc(a.q || "")}`);
    return [...new Set((await r.json()).flatMap(m => (m.tags || [])
      .filter(t => t.startsWith("dataset:")).map(t => t.slice(8))))].map(id => ({ id })); }),
  sync: op("logs:read", { after: num }, async (env, a) => ({
    runs: (await all(env, "SELECT * FROM runs ORDER BY created_at DESC LIMIT 50")).map(fixRun),
    events: (await all(env, "SELECT * FROM events WHERE id>? ORDER BY id LIMIT 200", Number(a.after) || 0))
      .map(e => ({ ...e, payload: pj(e.payload) })) })),
  selftest: op("owner", {}, async env => {
    const out = {};
    const t = async (name, f) => {
      try { out[name] = { ok: true, detail: String(await f()).slice(0, 120) }; }
      catch (e) { out[name] = { ok: false, detail: e.message.slice(0, 200) }; } };
    await t("database", async () => (await all(env, "SELECT count(*) AS n FROM runs"))[0].n + " runs");
    await t("kaggle", async () => { await kaggle(env, `kernels/list?user=${env.KAGGLE_USER}&pageSize=1`);
      return "token accepted"; });
    await t("huggingface", async () => {
      const r = await fetch("https://huggingface.co/api/whoami-v2", { headers: { authorization: "Bearer " + env.HF_TOKEN } });
      if (!r.ok) throw new Error("authentication failed: HTTP " + r.status);
      return "signed in as " + (await r.json()).name; });
    await t("backup", async () => env.SB_URL ? (await sb(env, "runs?select=id&limit=1"), "reachable") : "not configured");
    return out; }),
  upload_start: op("owner", { name: str, size: num }, (env, a) => kaggle(env, "blobs/upload",
    { type: "dataset", name: a.name, contentLength: a.size,
      lastModifiedEpochSeconds: Math.floor(Date.now() / 1000) })),
  upload_finish: op("owner", { name: str, token: str }, async (env, a) => {
    const slug = ("d-" + a.name.toLowerCase().replace(/[^a-z0-9]+/g, "-") + "xxxx").slice(0, 46);
    const files = [{ token: a.token }];
    try {
      await kaggle(env, "datasets/create/new", { ownerSlug: env.KAGGLE_USER, slug, title: slug,
        licenseName: "unknown", isPrivate: true, files });
    } catch (_) {
      await kaggle(env, `datasets/create/version/${env.KAGGLE_USER}/${slug}`,
        { versionNotes: "update", files });
    }
    return { id: `${env.KAGGLE_USER}/${slug}` }; }),
  create_agent: op("owner", { name: str, days: num }, async (env, a) => {
    const token = "ace_agt_" + rnd(32);
    await exec(env, "INSERT INTO agents (id,name,token_hash,scopes,expires_at) VALUES (?,?,?,?,?)",
      crypto.randomUUID(), a.name, await sha(token), JSON.stringify(SCOPES),
      later((a.days || 30) * 864e5));
    return { token }; }),
  pair: op("owner", {}, async env => {
    const raw = rnd(6).toUpperCase();
    await exec(env, "DELETE FROM pairs WHERE expires_at<?", now());
    await exec(env, "INSERT INTO pairs VALUES (?,?)", await sha(raw.toLowerCase()), later(600000));
    return { code: raw.match(/.{4}/g).join("-"), expires_minutes: 10 }; }),
  agents: op("owner", {}, env => all(env,
    "SELECT id,name,expires_at FROM agents WHERE revoked=0 ORDER BY name")),
  revoke_agent: op("owner", { id: str }, async (env, a) => {
    await exec(env, "UPDATE agents SET revoked=1 WHERE id=?", a.id); return true; }),
  backup_status: op("owner", {}, async env => {
    if (!env.SB_URL) return { configured: false };
    try { await sb(env, "runs?select=id&limit=1"); return { configured: true, ok: true, lastError: mirrorError }; }
    catch (e) { return { configured: true, ok: false, error: e.message }; } }),
  backup_now: op("owner", {}, async env => {
    if (!env.SB_URL) throw new Fail("backup not configured");
    const n = {};
    for (const t of ["scripts", "runs", "events"]) {
      const rows = (await all(env, `SELECT * FROM ${t}`)).map(r => t === "scripts" ? r
        : t === "runs" ? fixRun(r) : { ...r, payload: pj(r.payload) });
      for (let i = 0; i < rows.length; i += 200) await sb(env, `${t}?on_conflict=id`, "POST",
        rows.slice(i, i + 200), "resolution=merge-duplicates,return=minimal");
      n[t] = rows.length;
    }
    return n; }),
  restore: op("owner", {}, async env => {
    if (!env.SB_URL) throw new Fail("backup not configured");
    const n = {};
    for (const t of ["scripts", "runs", "events"]) {
      let off = 0, count = 0;
      for (;;) {
        const rows = await sb(env, `${t}?order=${t === "events" ? "id" : "created_at"}.asc&limit=500&offset=${off}`);
        for (const r of rows) {
          const j = v => typeof v === "string" ? v : JSON.stringify(v);
          if (t === "scripts") await exec(env, "INSERT OR REPLACE INTO scripts VALUES (?,?,?,?,?,?)",
            r.id, r.name, r.content, r.sha256, r.author, r.created_at);
          else if (t === "runs") await exec(env, "INSERT OR REPLACE INTO runs VALUES (?,?,?,?,?,?,?,?,?)",
            r.id, r.script_id, r.status, j(r.datasets), j(r.config), r.kernel, r.requested_by, r.created_at, r.updated_at);
          else await exec(env, "INSERT OR REPLACE INTO events VALUES (?,?,?,?,?,?,?)",
            r.id, r.run_id, r.event_key, r.type, j(r.payload), r.source, r.created_at);
        }
        count += rows.length;
        if (rows.length < 500) break;
        off += 500;
      }
      n[t] = count;
    }
    return n; })
};
const DOMAINS = {
  "English and languages": ["english text corpus", "multilingual text", "translation"],
  "Mathematics": ["mathematics", "math word problems", "theorem proving"],
  "Physics": ["physics", "physics questions"], "Chemistry": ["chemistry", "molecules"],
  "Biology": ["biology", "genomics"], "Medicine": ["medical", "clinical notes", "medical questions"],
  "Computer science": ["computer science", "algorithms"], "Programming": ["code", "programming instructions"],
  "Software engineering": ["software engineering", "commits", "code review"],
  "Artificial intelligence": ["machine learning", "instruction tuning"],
  "History": ["history"], "Geography": ["geography"], "Economics": ["economics", "finance"],
  "Law": ["legal", "law cases"], "Psychology": ["psychology"], "Sociology": ["sociology"],
  "Philosophy": ["philosophy"], "Engineering": ["engineering"], "General knowledge": ["general knowledge", "trivia questions"],
  "Science": ["science", "science questions"], "Arts and culture": ["art", "culture"],
  "Music": ["music"], "Audio and speech": ["speech", "audio"], "Images": ["image captions", "images"],
  "Video": ["video"],
  "Stories: Fiction": ["fiction stories", "short fiction"], "Stories: Folklore": ["folklore", "folk tales"],
  "Stories: Myths": ["myths"], "Stories: Legends": ["legends"], "Stories: Novels": ["novels", "books fiction"],
  "Stories: Short stories": ["short stories"], "Stories: Children's": ["children's stories", "bedtime stories"],
  "Stories: Poetry": ["poetry", "poems"], "Stories: Drama": ["drama plays", "screenplays"],
  "Stories: Biographies": ["biographies"], "Stories: Historical narratives": ["historical narratives"],
  "Stories: Religious and cultural": ["religious texts", "cultural stories"],
  "Stories: Traditional narratives": ["traditional narratives", "oral tradition"]
};
async function hfSearch(q, limit = 30) {
  const r = await fetch(`https://huggingface.co/api/datasets?limit=${limit}&sort=downloads&search=${enc(q || "")}`);
  if (!r.ok) throw new Fail("huggingface: HTTP " + r.status, 502);
  return (await r.json()).map(d => ({ id: d.id, downloads: d.downloads || 0, gated: !!d.gated,
    license: ((d.tags || []).find(t => t.startsWith("license:")) || "license:unknown").slice(8) }));
}
const SCOPES = ["status:read", "logs:read", "history:read", "scripts:read", "scripts:write",
  "datasets:read", "train:submit"];

async function auth(req, env) {
  const token = (req.headers.get("authorization") || "").replace(/^Bearer /, "");
  if (!token || !env.ACE_KEY) throw new Fail("unauthorised", 401);
  const h = await sha(token);
  if (h === await sha(env.ACE_KEY)) return { name: "owner", owner: true, scopes: [] };
  const [a] = await all(env, "SELECT * FROM agents WHERE token_hash=? AND revoked=0", h);
  if (!a || new Date(a.expires_at) < new Date()) throw new Fail("unauthorised", 401);
  return { name: "agent:" + a.name, owner: false, scopes: pj(a.scopes) };
}
const allowed = (who, o) => who.owner || who.scopes.includes(o.scope);

async function call(env, who, name, args, origin) {
  const o = Object.hasOwn(OPS, name) ? OPS[name] : null;
  const ok = !!o && allowed(who, o);
  await exec(env, "INSERT INTO audit (actor,op,ok,created_at) VALUES (?,?,?,?)",
    who.name, String(name), ok ? 1 : 0, now());
  if (!ok) throw new Fail("not permitted", 403);
  return o.run(env, args || {}, who, origin);
}

async function ingest(req, env) {
  const { run_id, events } = await req.json();
  if (req.headers.get("authorization") !== "Bearer " + await sign(env, String(run_id)))
    throw new Fail("unauthorised", 401);
  for (const e of events) await exec(env,
    "INSERT OR IGNORE INTO events (run_id,event_key,type,payload,source,created_at) VALUES (?,?,?,?,?,?)",
    run_id, e.key, e.type, JSON.stringify(e.payload), "kaggle", now());
  const rows = await all(env, `SELECT * FROM events WHERE event_key IN (${events.map(() => "?").join(",")})`,
    ...events.map(e => e.key));
  await mirror(env, "events", rows.map(e => ({ ...e, payload: pj(e.payload) })));
  const map = { training_started: "running", completed: "completed",
    failed: "failed", dataset_failed: "dataset_failed" };
  for (const e of events) if (map[e.type]) await setStatus(env, run_id, map[e.type]);
  return J({ ok: true });
}

async function mcp(req, env, who, origin) {
  const { id, method, params = {} } = await req.json();
  if (id === undefined) return new Response(null, { status: 202, headers: CORS });
  const reply = result => J({ jsonrpc: "2.0", id, result });
  if (method === "initialize") return reply({ protocolVersion: params.protocolVersion || "2025-06-18",
    capabilities: { tools: {} }, serverInfo: { name: "ace", version: "1.0" } });
  if (method === "ping") return reply({});
  if (method === "tools/list") return reply({ tools: Object.entries(OPS)
    .filter(([, o]) => allowed(who, o)).map(([name, o]) => ({ name,
      description: "ACE: " + name.replaceAll("_", " "),
      inputSchema: { type: "object", properties: o.args } })) });
  if (method === "tools/call") {
    try {
      const out = await call(env, who, params.name, params.arguments, origin);
      return reply({ content: [{ type: "text", text: JSON.stringify(out) }] });
    } catch (e) {
      return reply({ isError: true, content: [{ type: "text", text: e.message }] });
    }
  }
  return J({ jsonrpc: "2.0", id, error: { code: -32601, message: "unknown method" } });
}

// ---- OAuth 2.1 (lets Claude / ChatGPT connect; approval needs a pairing code from the app) ----
const html = body => new Response('<!doctype html><meta name=viewport content="width=device-width,initial-scale=1">' +
  '<body style="font-family:sans-serif;background:#0A1638;color:#fff;padding:24px;max-width:480px;margin:auto">' + body,
  { headers: { "content-type": "text/html; charset=utf-8" } });
const fields = p => ["client_id", "redirect_uri", "state", "code_challenge"]
  .map(k => `<input type=hidden name=${k} value="${esc(p.get(k) || "")}">`).join("");

async function authorize(req, env, origin) {
  const url = new URL(req.url);
  const p = req.method === "POST" ? new URLSearchParams(await req.text()) : url.searchParams;
  const [c] = await all(env, "SELECT * FROM clients WHERE id=?", p.get("client_id") || "");
  const ru = p.get("redirect_uri") || "";
  if (!c || !pj(c.redirects).includes(ru)) return html("<h3>Unknown app or redirect.</h3>");
  if (!p.get("code_challenge") || (p.get("code_challenge_method") || "S256") !== "S256")
    return html("<h3>PKCE (S256) is required.</h3>");
  const form = (msg = "") => html(`<h2>Connect to ACE</h2><p><b>${esc(c.name || "An app")}</b> wants to use your ACE workspace: status, logs, scripts, datasets and training requests. Training requests still wait for your approval in the app.</p>` +
    `<p>${esc(new URL(ru).host)}</p><form method=post>${fields(p)}<input name=code placeholder="Pairing code from the ACE app" ` +
    `style="width:100%;padding:12px;font-size:18px"><br><br><button style="padding:12px 24px;font-size:18px">Allow</button></form><p style="color:#ff8a8a">${esc(msg)}</p>`);
  if (req.method !== "POST") return form();
  const hash = await sha((p.get("code") || "").toLowerCase().replace(/[^0-9a-f]/g, ""));
  const [pair] = await all(env, "SELECT * FROM pairs WHERE code_hash=? AND expires_at>?", hash, now());
  if (!pair) return form("Wrong or expired code.");
  await exec(env, "DELETE FROM pairs WHERE code_hash=?", hash);
  const code = rnd(24);
  await exec(env, "INSERT INTO oauth_codes VALUES (?,?,?,?,?)", await sha(code), c.id, ru,
    p.get("code_challenge"), later(300000));
  const to = new URL(ru);
  to.searchParams.set("code", code);
  if (p.get("state")) to.searchParams.set("state", p.get("state"));
  return Response.redirect(to.toString(), 302);
}

async function issue(env, name, existing) {
  const access = "ace_at_" + rnd(32), refresh = "ace_rt_" + rnd(32);
  if (existing) await exec(env, "UPDATE agents SET token_hash=?, refresh_hash=?, expires_at=? WHERE id=?",
    await sha(access), await sha(refresh), later(3600000), existing);
  else await exec(env, "INSERT INTO agents (id,name,token_hash,refresh_hash,scopes,expires_at) VALUES (?,?,?,?,?,?)",
    crypto.randomUUID(), name, await sha(access), await sha(refresh), JSON.stringify(SCOPES), later(3600000));
  return J({ access_token: access, token_type: "Bearer", expires_in: 3600, refresh_token: refresh },
    200, { "cache-control": "no-store" });
}

async function token(req, env) {
  const ct = req.headers.get("content-type") || "";
  const p = ct.includes("json") ? new Map(Object.entries(await req.json()))
    : new URLSearchParams(await req.text());
  const bad = m => J({ error: "invalid_grant", error_description: m }, 400);
  if (p.get("grant_type") === "refresh_token") {
    const [a] = await all(env, "SELECT * FROM agents WHERE refresh_hash=? AND revoked=0",
      await sha(p.get("refresh_token") || ""));
    return a ? issue(env, a.name, a.id) : bad("bad refresh token");
  }
  if (p.get("grant_type") !== "authorization_code") return J({ error: "unsupported_grant_type" }, 400);
  const h = await sha(p.get("code") || "");
  const [c] = await all(env, "SELECT * FROM oauth_codes WHERE code_hash=?", h);
  await exec(env, "DELETE FROM oauth_codes WHERE code_hash=?", h);
  if (!c || c.expires_at < now() || c.client_id !== p.get("client_id") ||
      c.redirect !== p.get("redirect_uri")) return bad("bad code");
  const verifier = bytes(p.get("code_verifier") || "");
  if (b64url(await crypto.subtle.digest("SHA-256", verifier)) !== c.challenge) return bad("PKCE failed");
  const [cl] = await all(env, "SELECT name FROM clients WHERE id=?", c.client_id);
  return issue(env, "oauth:" + (cl && cl.name || "app"));
}

async function register(req, env) {
  const b = await req.json();
  const uris = (b.redirect_uris || []).filter(u => /^https:\/\//.test(u) || /^http:\/\/(localhost|127\.0\.0\.1)/.test(u));
  if (!uris.length) return J({ error: "invalid_redirect_uri" }, 400);
  const id = "ace_c_" + rnd(12);
  await exec(env, "INSERT INTO clients VALUES (?,?,?)", id, String(b.client_name || "App").slice(0, 60), JSON.stringify(uris));
  return J({ client_id: id, client_name: b.client_name, redirect_uris: uris,
    token_endpoint_auth_method: "none", grant_types: ["authorization_code", "refresh_token"],
    response_types: ["code"] }, 201);
}

async function rest(req, env, who, origin) {
  const u = new URL(req.url), p = u.pathname;
  const data = async (opName, args = {}) => J({ data: await call(env, who, opName, args, origin) });
  if (req.method === "GET" && p === "/v1/runs") return data("runs");
  if (req.method === "GET" && p === "/v1/events") return data("events", {
    after: Number(u.searchParams.get("after")) || 0,
    run_id: u.searchParams.get("run_id") || ""
  });
  if (req.method === "GET" && p === "/v1/scripts") return data("scripts");
  if (req.method === "GET" && p === "/v1/datasets/domains") return data("domains");
  if (req.method === "GET" && p === "/v1/datasets") return data("search_datasets", {
    q: u.searchParams.get("search") || ""
  });
  if (req.method === "GET" && p === "/v1/datasets/from-models") return data("datasets_from_models", {
    q: u.searchParams.get("search") || ""
  });
  let m = p.match(/^\/v1\/runs\/([^/]+)(\/events)?$/);
  if (req.method === "GET" && m) {
    const run_id = decodeURIComponent(m[1]);
    return m[2] ? data("events", { run_id, after: Number(u.searchParams.get("after")) || 0 })
      : data("status", { run_id });
  }
  m = p.match(/^\/v1\/scripts\/([^/]+)$/);
  if (req.method === "GET" && m) return data("script", { id: decodeURIComponent(m[1]) });
  if (req.method === "POST" && p === "/v1/scripts") {
    const b = await req.json();
    return J({ data: await call(env, who, "save_script", b, origin) }, 201);
  }
  if (req.method === "POST" && p === "/v1/runs") {
    const b = await req.json();
    return J({ data: await call(env, who, "submit", b, origin) }, 202);
  }
  return J({ error: "not found" }, 404);
}

const openapi = origin => ({
  openapi: "3.1.0",
  info: { title: "ACE REST API", version: "1.0.0", description: "Authenticated REST access to ACE. Agent submissions remain pending owner approval." },
  servers: [{ url: origin }],
  components: { securitySchemes: { bearerAuth: { type: "http", scheme: "bearer", bearerFormat: "ACE agent or OAuth access token" } },
    schemas: { ScriptInput: { type: "object", required: ["name", "content"], properties: {
      name: { type: "string" }, content: { type: "string" } } },
      RunInput: { type: "object", required: ["script_id", "datasets"], properties: {
        script_id: { type: "string" }, datasets: { type: "array", items: { type: "object", required: ["type", "id"],
          properties: { type: { type: "string", enum: ["hf", "kaggle", "url"] }, id: { type: "string" } } } },
        hardware: { type: "string", enum: ["cpu", "t4", "p100"] }, files: { type: "object" },
        max_gb: { type: "number" }, run_id: { type: "string" } } } } },
  security: [{ bearerAuth: [] }],
  paths: {
    "/v1/runs": { get: { summary: "List recent training runs", responses: { "200": { description: "Runs" } } },
      post: { summary: "Submit a training run (agent requests require owner approval)", requestBody: { required: true,
        content: { "application/json": { schema: { "$ref": "#/components/schemas/RunInput" } } } },
        responses: { "202": { description: "Accepted or awaiting approval" } } } },
    "/v1/runs/{run_id}": { get: { summary: "Get run status and details", parameters: [{ name: "run_id", in: "path", required: true, schema: { type: "string" } }],
      responses: { "200": { description: "Run" }, "404": { description: "Not found" } } } },
    "/v1/runs/{run_id}/events": { get: { summary: "Get events for a run", parameters: [{ name: "run_id", in: "path", required: true, schema: { type: "string" } }, { name: "after", in: "query", schema: { type: "integer" } }],
      responses: { "200": { description: "Run events" } } } },
    "/v1/events": { get: { summary: "List events", parameters: [{ name: "after", in: "query", schema: { type: "integer" } }, { name: "run_id", in: "query", schema: { type: "string" } }],
      responses: { "200": { description: "Events" } } } },
    "/v1/scripts": { get: { summary: "List scripts", responses: { "200": { description: "Scripts" } } },
      post: { summary: "Save a script", requestBody: { required: true, content: { "application/json": { schema: { "$ref": "#/components/schemas/ScriptInput" } } } },
        responses: { "201": { description: "Script saved" } } } },
    "/v1/scripts/{id}": { get: { summary: "Get a script", parameters: [{ name: "id", in: "path", required: true, schema: { type: "string" } }],
      responses: { "200": { description: "Script" }, "404": { description: "Not found" } } } },
    "/v1/datasets": { get: { summary: "Search Hugging Face datasets", parameters: [{ name: "search", in: "query", schema: { type: "string" } }],
      responses: { "200": { description: "Dataset matches" } } } },
    "/v1/datasets/domains": { get: { summary: "List dataset catalogue domains", responses: { "200": { description: "Domains" } } } },
    "/v1/datasets/from-models": { get: { summary: "Find datasets referenced by models", parameters: [{ name: "search", in: "query", schema: { type: "string" } }],
      responses: { "200": { description: "Datasets" } } } }
  }
});

export default {
  async fetch(req, env) {
    const u = new URL(req.url), path = u.pathname, origin = u.origin;
    if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: CORS });
    try {
      if (path === "/health") return J({ ok: true });
      if (path === "/openapi.json" && req.method === "GET") return J(openapi(origin), 200, { "cache-control": "public, max-age=300" });
      if (path.startsWith("/.well-known/oauth-protected-resource")) return J({
        resource: origin + "/mcp", authorization_servers: [origin],
        bearer_methods_supported: ["header"], scopes_supported: SCOPES });
      if (path.startsWith("/.well-known/oauth-authorization-server")) return J({
        issuer: origin, authorization_endpoint: origin + "/authorize", token_endpoint: origin + "/token",
        registration_endpoint: origin + "/register", response_types_supported: ["code"],
        grant_types_supported: ["authorization_code", "refresh_token"],
        code_challenge_methods_supported: ["S256"], token_endpoint_auth_methods_supported: ["none"] });
      if (path === "/register" && req.method === "POST") return await register(req, env);
      if (path === "/authorize") return await authorize(req, env, origin);
      if (path === "/token" && req.method === "POST") return await token(req, env);
      if (path === "/ingest" && req.method === "POST") return await ingest(req, env);
      let who;
      try { who = await auth(req, env); }
      catch (e) {
        if (path === "/mcp" && e.status === 401) return J({ error: "unauthorised" }, 401,
          { "www-authenticate": `Bearer resource_metadata="${origin}/.well-known/oauth-protected-resource"` });
        throw e;
      }
      if (path === "/mcp" && req.method === "POST") return await mcp(req, env, who, origin);
      if (path === "/api" && req.method === "POST") {
        const { op: name, args } = await req.json();
        return J({ result: await call(env, who, name, args, origin) });
      }
      if (path.startsWith("/v1/")) return await rest(req, env, who, origin);
      return J({ error: "not found" }, 404);
    } catch (e) {
      return J({ error: e.message }, e.status || 500);
    }
  }
};
