export { AceBridgeDO };
const json=(data,status=200)=>new Response(JSON.stringify(data),{status,headers:{"content-type":"application/json; charset=utf-8","cache-control":"no-store","access-control-allow-origin":"*","access-control-allow-headers":"authorization,content-type","access-control-allow-methods":"GET,POST,OPTIONS"}});
function equal(a,b){if(!a||!b||a.length!==b.length)return false;let d=0;for(let i=0;i<a.length;i++)d|=a.charCodeAt(i)^b.charCodeAt(i);return d===0;}
async function db(env,path,init={}){
 if(!env.SUPABASE_URL||!env.SUPABASE_SERVICE_ROLE_KEY)throw new Error("Supabase backend secrets are not configured.");
 const r=await fetch(env.SUPABASE_URL.replace(/\/+$/,"")+"/rest/v1/"+path,{...init,headers:{apikey:env.SUPABASE_SERVICE_ROLE_KEY,Authorization:"Bearer "+env.SUPABASE_SERVICE_ROLE_KEY,"content-type":"application/json",Prefer:"resolution=merge-duplicates,return=representation",...(init.headers||{})}});
 const t=await r.text();if(!r.ok)throw new Error("Supabase HTTP "+r.status+": "+t.slice(0,500));return t?JSON.parse(t):[];
}
export default {async fetch(request,env){
 if(request.method==="OPTIONS")return json({ok:true});
 const url=new URL(request.url),path=url.pathname;
 if(path==="/v1/kaggle/events"&&request.method==="POST"){
  if(!equal(request.headers.get("authorization")||"","Bearer "+(env.ACE_KAGGLE_INGEST_TOKEN||"")))return json({error:"unauthorised"},401);
  try{const b=await request.json();if(typeof b.run!=="string"||!b.run||typeof b.event_type!=="string")return json({error:"run and event_type required"},400);
   const run=b.run.slice(0,180);await db(env,"ace_training_jobs?on_conflict=run",{method:"POST",body:JSON.stringify([{run,status:b.status||"running",details:b.job_details||{},updated_at:new Date().toISOString()}])});
   await db(env,"ace_training_events?on_conflict=event_id",{method:"POST",body:JSON.stringify([{event_id:b.event_id||crypto.randomUUID(),run,event_type:b.event_type.slice(0,60),payload:b.payload||{},source:"kaggle"}])});
   return json({ok:true});
  }catch(e){return json({error:e.message||"telemetry write failed"},502);}
 }
 if(!equal(request.headers.get("authorization")||"","Bearer "+(env.ACE_BRIDGE_TOKEN||"")))return json({error:"unauthorised"},401);
 if(path==="/v1/health"&&request.method==="GET")return json({ok:true,status:"ok",service:"ACE authenticated backend",protocol:"v2"});
 try{
  if(path==="/v1/app/events"&&request.method==="POST"){
   const b=await request.json();if(typeof b.run!=="string"||typeof b.event_type!=="string")return json({error:"run and event_type required"},400);
   const run=b.run.slice(0,180);await db(env,"ace_training_jobs?on_conflict=run",{method:"POST",body:JSON.stringify([{run,status:b.status||b.event_type,details:b.details||b.payload||{},updated_at:new Date().toISOString()}])});
   await db(env,"ace_training_events?on_conflict=event_id",{method:"POST",body:JSON.stringify([{event_id:b.event_id||crypto.randomUUID(),run,event_type:b.event_type,payload:b.payload||{},source:"ace"}])});
   return json({ok:true});
  }
  if(path==="/v1/jobs"&&request.method==="GET")return json({jobs:await db(env,"ace_training_jobs?select=run,status,details,created_at,updated_at&order=updated_at.desc&limit=100")});
  if(path==="/v1/events"&&request.method==="GET"){
   const after=url.searchParams.get("after")||"1970-01-01T00:00:00Z";
   const offset=Math.max(0,Math.min(1000000,parseInt(url.searchParams.get("offset")||"0",10)||0));
   return json({events:await db(env,"ace_training_events?select=event_id,run,event_type,payload,source,created_at&created_at=gt."+encodeURIComponent(after)+"&order=created_at.asc,event_id.asc&limit=1000&offset="+offset)});
  }
  const em=path.match(/^\/v1\/jobs\/([^/]+)\/events$/);
  if(em&&request.method==="GET")return json({events:await db(env,"ace_training_events?select=event_id,run,event_type,payload,source,created_at&run=eq."+encodeURIComponent(decodeURIComponent(em[1]))+"&order=created_at.asc&limit=1000")});
  const id=env.ACE_BRIDGE.idFromName("primary"),stub=env.ACE_BRIDGE.get(id);
  return await stub.fetch(new Request("https://bridge.internal"+path+url.search,request));
 }catch(e){return json({error:e.message||"backend error"},502);}
}};
export class AceBridgeDO {
 constructor(state,env){this.state=state;this.env=env;this.ready=state.storage.sql.exec("CREATE TABLE IF NOT EXISTS commands(id TEXT PRIMARY KEY,action TEXT NOT NULL,payload TEXT NOT NULL,status TEXT NOT NULL,created_at INTEGER NOT NULL,updated_at INTEGER NOT NULL,device TEXT,result TEXT)");}
 async fetch(request){
  await this.ready;const u=new URL(request.url),p=u.pathname;
  if(p==="/v1/commands"&&request.method==="POST"){
   const b=await request.json();if(!["check_status","submit_training","get_logs"].includes(b.action))return json({error:"unsupported action"},400);
   const id=crypto.randomUUID(),now=Date.now();this.state.storage.sql.exec("INSERT INTO commands(id,action,payload,status,created_at,updated_at) VALUES(?,?,?,?,?,?)",id,b.action,JSON.stringify(b.payload||{}),"pending",now,now);
   return json({id,status:"pending",action:b.action},202);
  }
  if(p==="/v1/commands/next"&&request.method==="GET"){
   const device=u.searchParams.get("device")||"ace-device",now=Date.now();
   this.state.storage.sql.exec("UPDATE commands SET status='pending',device=NULL WHERE status='claimed' AND updated_at<?",now-120000);
   const rows=[...this.state.storage.sql.exec("SELECT id,action,payload FROM commands WHERE status='pending' ORDER BY created_at LIMIT 5")],commands=[];
   for(const row of rows){const changed=this.state.storage.sql.exec("UPDATE commands SET status='claimed',device=?,updated_at=? WHERE id=? AND status='pending'",device,now,row.id);if(changed.rowsWritten)commands.push({id:row.id,action:row.action,payload:JSON.parse(row.payload)});}
   return json({commands});
  }
  const m=p.match(/^\/v1\/commands\/([a-f0-9-]+)\/result$/i);
  if(m&&request.method==="POST"){
   const b=await request.json(),changed=this.state.storage.sql.exec("UPDATE commands SET status=?,result=?,updated_at=? WHERE id=? AND status='claimed' AND device=?",b.ok?"completed":"failed",JSON.stringify(b),Date.now(),m[1],b.device||"");
   if(!changed.rowsWritten)return json({error:"command not claimed by this device"},409);return json({id:m[1],status:b.ok?"completed":"failed"});
  }
  if(p==="/v1/commands"&&request.method==="GET"){const rows=[...this.state.storage.sql.exec("SELECT id,action,status,created_at,updated_at,result FROM commands ORDER BY created_at DESC LIMIT 100")];return json({commands:rows.map(r=>({...r,result:r.result?JSON.parse(r.result):null}))});}
  return json({error:"not found"},404);
 }
}
