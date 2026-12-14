package com.aegis.trainer;
import android.util.Base64;
import org.json.JSONArray;
/** Wraps, but never rewrites, the user's imported training.py; reports Kaggle telemetry to ACE Worker. */
final class KaggleBootstrap {
 private KaggleBootstrap(){}
 static String compose(String trainingSource,JSONArray sources,String workerUrl)throws Exception{
  String code=Base64.encodeToString(trainingSource.getBytes("UTF-8"),Base64.NO_WRAP);
  String manifest=Base64.encodeToString(sources.toString().getBytes("UTF-8"),Base64.NO_WRAP);
  String url=Base64.encodeToString((workerUrl==null?"":workerUrl.replaceAll("/+$","")).getBytes("UTF-8"),Base64.NO_WRAP);
  StringBuilder p=new StringBuilder();
  p.append("import os,sys,json,base64,runpy,time,hashlib,urllib.request,urllib.parse,pathlib,re,uuid,traceback,io,contextlib\\n");
  p.append("ACE_SOURCE_MANIFEST=json.loads(base64.b64decode('").append(manifest).append("').decode('utf-8'))\\n");
  p.append("ACE_TRAINING_SOURCE=base64.b64decode('").append(code).append("')\\n");
  p.append("ACE_DATA_ROOT='/kaggle/working/ace_sources'\\npathlib.Path(ACE_DATA_ROOT).mkdir(parents=True,exist_ok=True)\\n");
  p.append("ACE_WORKER=base64.b64decode('").append(url).append("').decode('utf-8')\\nACE_RUN=os.environ.get('ACE_RUN_ID','kaggle-training')\\nACE_EVENT_TOKEN=os.environ.get('ACE_JOB_TOKEN','')\\n");
  p.append("if not ACE_EVENT_TOKEN:\\n    try:\\n        from kaggle_secrets import UserSecretsClient\\n        ACE_EVENT_TOKEN=UserSecretsClient().get_secret('ACE_JOB_TOKEN') or ''\\n    except Exception: pass\\n");
  p.append("def _ace_emit(kind,payload,status='running'):\\n    if not ACE_WORKER or not ACE_EVENT_TOKEN: return\\n    body=json.dumps({'run':ACE_RUN,'event_type':kind,'event_id':str(uuid.uuid4()),'status':status,'payload':payload}).encode()\\n    req=urllib.request.Request(ACE_WORKER+'/v1/kaggle/events',data=body,headers={'Authorization':'Bearer '+ACE_EVENT_TOKEN,'Content-Type':'application/json'},method='POST')\\n    try:\\n        with urllib.request.urlopen(req,timeout=15) as response: response.read()\\n    except Exception as exc: print('ACE telemetry delivery warning:',str(exc),file=sys.__stderr__)\\n");
  p.append("class _AceTee(io.TextIOBase):\\n    def __init__(self,stream): self.stream=stream; self.buf=''\\n    def write(self,text):\\n        self.stream.write(text); self.stream.flush(); self.buf+=text\\n        while '\\n' in self.buf:\\n            line,self.buf=self.buf.split('\\n',1)\\n            if line.strip(): _ace_emit('log',{'message':line[:6000]})\\n        return len(text)\\n    def flush(self): self.stream.flush()\\n");
  p.append("_ace_emit('job_started',{'message':'Kaggle execution started','data_root':ACE_DATA_ROOT})\\n");
  p.append("def _ace_name(url,headers):\\n    cd=headers.get('Content-Disposition','')\\n    m=re.search(r'filename\\\\*?=(?:UTF-8\\\\'\\\\')?[\\\"\\\\']?([^\\\"\\\\';]+)',cd,re.I)\\n    name=m.group(1) if m else urllib.parse.unquote(pathlib.PurePosixPath(urllib.parse.urlparse(url).path).name)\\n    name=re.sub(r'[^A-Za-z0-9._-]+','_',name).strip('._') or 'source.bin'\\n    return name[:180]\\n");
  p.append("def _ace_fetch(item,index):\\n    url=item['url']\\n    if not url.lower().startswith('https://'): raise ValueError('ACE source URL must use HTTPS: '+url)\\n    last=None\\n    for attempt in range(4):\\n        try:\\n            req=urllib.request.Request(url,headers={'User-Agent':'ACE-data-fetch/1.0'})\\n            with urllib.request.urlopen(req,timeout=120) as response:\\n                final=response.geturl()\\n                if not final.lower().startswith('https://'): raise ValueError('Source redirected away from HTTPS')\\n                name=_ace_name(final,response.headers); digest=hashlib.sha256((url+str(index)).encode()).hexdigest()[:10]; path=os.path.join(ACE_DATA_ROOT,digest+'_'+name); total=0\\n                with open(path+'.part','wb') as out:\\n                    while True:\\n                        chunk=response.read(1024*1024)\\n                        if not chunk: break\\n                        out.write(chunk); total+=len(chunk)\\n                os.replace(path+'.part',path)\\n                return {'url':url,'final_url':final,'path':path,'bytes':total,'content_type':response.headers.get('Content-Type','')}\\n        except Exception as exc: last=exc; time.sleep(min(2**attempt,15))\\n    raise RuntimeError('ACE could not fetch '+url+': '+str(last))\\n");
  p.append("ACE_SOURCE_FILES=[]; ACE_FETCHED=[]\\nfor _i,_source in enumerate(ACE_SOURCE_MANIFEST):\\n    _result=_ace_fetch(_source,_i); ACE_FETCHED.append(_result); ACE_SOURCE_FILES.append(_result['path'])\\n");
  p.append("ACE_DATA_MANIFEST=os.path.join(ACE_DATA_ROOT,'manifest.json')\\nwith open(ACE_DATA_MANIFEST,'w',encoding='utf-8') as _f: json.dump(ACE_FETCHED,_f,ensure_ascii=False,indent=2)\\n");
  p.append("os.environ['ACE_DATA_ROOT']=ACE_DATA_ROOT; os.environ['ACE_DATA_MANIFEST']=ACE_DATA_MANIFEST; os.environ['ACE_SOURCE_FILES']=json.dumps(ACE_SOURCE_FILES)\\n");
  p.append("_ace_training=os.path.join('/kaggle/working','ace_imported_training.py')\\nwith open(_ace_training,'wb') as _f: _f.write(ACE_TRAINING_SOURCE)\\nsys.argv=[_ace_training]+sys.argv[1:]\\n");
  p.append("try:\\n    with contextlib.redirect_stdout(_AceTee(sys.stdout)),contextlib.redirect_stderr(_AceTee(sys.stderr)):\\n        runpy.run_path(_ace_training,run_name='__main__')\\n    _ace_emit('job_completed',{'message':'training.py completed','datasets':ACE_FETCHED},'completed')\\nexcept BaseException as _exc:\\n    _ace_emit('job_failed',{'error':str(_exc),'traceback':traceback.format_exc()[-12000:]},'failed')\\n    raise\\n");
  return p.toString();
 }
}
