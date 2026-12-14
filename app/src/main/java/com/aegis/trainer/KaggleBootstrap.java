package com.aegis.trainer;

import android.util.Base64;
import org.json.JSONArray;

/** Builds a transient Kaggle-side acquisition adapter; it never modifies the imported training.py. */
final class KaggleBootstrap {
    private KaggleBootstrap(){}
    static String compose(String trainingSource, JSONArray sources) throws Exception {
        String code=Base64.encodeToString(trainingSource.getBytes("UTF-8"),Base64.NO_WRAP);
        String manifest=Base64.encodeToString(sources.toString().getBytes("UTF-8"),Base64.NO_WRAP);
        StringBuilder p=new StringBuilder();
        p.append("import os,sys,json,base64,runpy,time,hashlib,urllib.request,urllib.parse,pathlib,re\\n");
        p.append("ACE_SOURCE_MANIFEST=json.loads(base64.b64decode('").append(manifest).append("').decode('utf-8'))\\n");
        p.append("ACE_TRAINING_SOURCE=base64.b64decode('").append(code).append("')\\n");
        p.append("ACE_DATA_ROOT='/kaggle/working/ace_sources'\\n");
        p.append("pathlib.Path(ACE_DATA_ROOT).mkdir(parents=True,exist_ok=True)\\n");
        p.append("def _ace_name(url,headers):\\n");
        p.append("    cd=headers.get('Content-Disposition','')\\n");
        p.append("    m=re.search(r'filename\\*?=(?:UTF-8\\'\\')?[\"\\']?([^\"\\';]+)',cd,re.I)\\n");
        p.append("    name=m.group(1) if m else urllib.parse.unquote(pathlib.PurePosixPath(urllib.parse.urlparse(url).path).name)\\n");
        p.append("    name=re.sub(r'[^A-Za-z0-9._-]+','_',name).strip('._') or 'source.bin'\\n");
        p.append("    return name[:180]\\n");
        p.append("def _ace_fetch(item,index):\\n");
        p.append("    url=item['url']\\n");
        p.append("    if not url.lower().startswith('https://'): raise ValueError('ACE source URL must use HTTPS: '+url)\\n");
        p.append("    last=None\\n");
        p.append("    for attempt in range(4):\\n");
        p.append("        try:\\n");
        p.append("            req=urllib.request.Request(url,headers={'User-Agent':'ACE-data-fetch/1.0'})\\n");
        p.append("            with urllib.request.urlopen(req,timeout=120) as response:\\n");
        p.append("                final=response.geturl()\\n");
        p.append("                if not final.lower().startswith('https://'): raise ValueError('Source redirected away from HTTPS')\\n");
        p.append("                name=_ace_name(final,response.headers)\\n");
        p.append("                digest=hashlib.sha256((url+str(index)).encode()).hexdigest()[:10]\\n");
        p.append("                path=os.path.join(ACE_DATA_ROOT,digest+'_'+name)\\n");
        p.append("                total=0\\n");
        p.append("                with open(path+'.part','wb') as out:\\n");
        p.append("                    while True:\\n");
        p.append("                        chunk=response.read(1024*1024)\\n");
        p.append("                        if not chunk: break\\n");
        p.append("                        out.write(chunk); total+=len(chunk)\\n");
        p.append("                os.replace(path+'.part',path)\\n");
        p.append("                return {'url':url,'final_url':final,'path':path,'bytes':total,'content_type':response.headers.get('Content-Type','')}\\n");
        p.append("        except Exception as exc:\\n");
        p.append("            last=exc; time.sleep(min(2**attempt,15))\\n");
        p.append("    raise RuntimeError('ACE could not fetch '+url+': '+str(last))\\n");
        p.append("ACE_SOURCE_FILES=[]\\n");
        p.append("ACE_FETCHED=[]\\n");
        p.append("for _i,_source in enumerate(ACE_SOURCE_MANIFEST):\\n");
        p.append("    _result=_ace_fetch(_source,_i); ACE_FETCHED.append(_result); ACE_SOURCE_FILES.append(_result['path'])\\n");
        p.append("ACE_DATA_MANIFEST=os.path.join(ACE_DATA_ROOT,'manifest.json')\\n");
        p.append("with open(ACE_DATA_MANIFEST,'w',encoding='utf-8') as _f: json.dump(ACE_FETCHED,_f,ensure_ascii=False,indent=2)\\n");
        p.append("os.environ['ACE_DATA_ROOT']=ACE_DATA_ROOT\\n");
        p.append("os.environ['ACE_DATA_MANIFEST']=ACE_DATA_MANIFEST\\n");
        p.append("os.environ['ACE_SOURCE_FILES']=json.dumps(ACE_SOURCE_FILES)\\n");
        p.append("_ace_training=os.path.join('/kaggle/working','ace_imported_training.py')\\n");
        p.append("with open(_ace_training,'wb') as _f: _f.write(ACE_TRAINING_SOURCE)\\n");
        p.append("sys.argv=[_ace_training]+sys.argv[1:]\\n");
        p.append("runpy.run_path(_ace_training,run_name='__main__')\\n");
        return p.toString();
    }
}
