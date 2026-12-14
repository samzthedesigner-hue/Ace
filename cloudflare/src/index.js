export { AceBridgeDO };

const json = (data, status = 200) => new Response(JSON.stringify(data), {
  status, headers: { "content-type": "application/json; charset=utf-8",
    "cache-control": "no-store", "access-control-allow-origin": "*",
    "access-control-allow-headers": "authorization,content-type",
    "access-control-allow-methods": "GET,POST,OPTIONS" }
});
function authorised(request, env) {
  const supplied = request.headers.get("authorization") || "";
  const expected = "Bearer " + (env.ACE_BRIDGE_TOKEN || "");
  if (!env.ACE_BRIDGE_TOKEN || supplied.length !== expected.length) return false;
  let diff = 0; for (let i = 0; i < expected.length; i++) diff |= supplied.charCodeAt(i) ^ expected.charCodeAt(i);
  return diff === 0;
}
export default {
 async fetch(request, env) {
  if (request.method === "OPTIONS") return json({ok:true});
  if (!authorised(request, env)) return json({error:"unauthorised"},401);
  const url = new URL(request.url), path = url.pathname;
  if (path === "/v1/health" && request.method === "GET")
    return json({ok:true,status:"ok",service:"ACE Cloudflare bridge",protocol:"v1"});
  const id = env.ACE_BRIDGE.idFromName("primary"), stub = env.ACE_BRIDGE.get(id);
  return stub.fetch(new Request("https://bridge.internal"+path+url.search, request));
 }
};

export class AceBridgeDO {
 constructor(state, env) {
  this.state = state; this.env = env;
  this.ready = state.storage.sql.exec(`CREATE TABLE IF NOT EXISTS commands (
   id TEXT PRIMARY KEY, action TEXT NOT NULL, payload TEXT NOT NULL,
   status TEXT NOT NULL, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL,
   device TEXT, result TEXT
  )`);
 }
 async fetch(request) {
  await this.ready;
  const u = new URL(request.url), p = u.pathname;
  if (p === "/v1/commands" && request.method === "POST") {
   const body = await request.json();
   const allowed = ["check_status","submit_training","get_logs"];
   if (!allowed.includes(body.action)) return json({error:"unsupported action"},400);
   const id = crypto.randomUUID(), now = Date.now();
   this.state.storage.sql.exec("INSERT INTO commands (id,action,payload,status,created_at,updated_at) VALUES (?,?,?,?,?,?)",
    id,body.action,JSON.stringify(body.payload || {}),"pending",now,now);
   return json({id,status:"pending",action:body.action},202);
  }
  if (p === "/v1/commands/next" && request.method === "GET") {
   const device = u.searchParams.get("device") || "ace-device";
   const rows = [...this.state.storage.sql.exec("SELECT id,action,payload FROM commands WHERE status='pending' ORDER BY created_at LIMIT 5")];
   const commands = [];
   for (const row of rows) {
    this.state.storage.sql.exec("UPDATE commands SET status='claimed',device=?,updated_at=? WHERE id=? AND status='pending'",device,Date.now(),row.id);
    commands.push({id:row.id,action:row.action,payload:JSON.parse(row.payload)});
   }
   return json({commands});
  }
  const resultMatch = p.match(/^\/v1\/commands\/([a-f0-9-]+)\/result$/i);
  if (resultMatch && request.method === "POST") {
   const body=await request.json(), id=resultMatch[1], now=Date.now();
   this.state.storage.sql.exec("UPDATE commands SET status=?,result=?,updated_at=? WHERE id=? AND status IN ('claimed','pending')",
    body.ok ? "completed" : "failed",JSON.stringify(body),now,id);
   return json({id,status:body.ok?"completed":"failed"});
  }
  if (p === "/v1/commands" && request.method === "GET") {
   const rows=[...this.state.storage.sql.exec("SELECT id,action,status,created_at,updated_at,result FROM commands ORDER BY created_at DESC LIMIT 100")];
   return json({commands:rows.map(r=>({...r,result:r.result?JSON.parse(r.result):null}))});
  }
  return json({error:"not found"},404);
 }
}
