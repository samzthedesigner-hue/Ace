package com.aegis.trainer;
import android.util.Base64;
import org.json.JSONArray;
/** Adds selected HF dataset acquisition only; no model weights are downloaded. */
final class KaggleHfAdapter {
 private KaggleHfAdapter(){}
 static String compose(String training,JSONArray urls,JSONArray datasets,String workerUrl,String runId)throws Exception{
  String script=KaggleBootstrap.compose(training,urls,workerUrl,runId);
  String encoded=Base64.encodeToString(datasets.toString().getBytes("UTF-8"),Base64.NO_WRAP);
  String marker="_ace_training=os.path.join('/kaggle/working','ace_imported_training.py')";
  String block="ACE_HF_DATASETS=json.loads(base64.b64decode('"+encoded+"').decode('utf-8'))\n"+
   "ACE_HF_DATA_ROOT=os.path.join(ACE_DATA_ROOT,'huggingface_datasets')\n"+
   "if ACE_HF_DATASETS:\n"+
   "    ACE_HF_TOKEN=os.environ.get('HF_TOKEN','')\n"+
   "    if not ACE_HF_TOKEN:\n        try:\n            from kaggle_secrets import UserSecretsClient\n            ACE_HF_TOKEN=UserSecretsClient().get_secret('HF_TOKEN') or ''\n        except Exception: pass\n"+
   "    try: from huggingface_hub import snapshot_download\n"+
   "    except ImportError:\n        import subprocess; subprocess.check_call([sys.executable,'-m','pip','install','--quiet','huggingface_hub'])\n        from huggingface_hub import snapshot_download\n"+
   "    os.makedirs(ACE_HF_DATA_ROOT,exist_ok=True)\n"+
   "    for _repo in ACE_HF_DATASETS:\n"+
   "        _dest=os.path.join(ACE_HF_DATA_ROOT,re.sub(r'[^A-Za-z0-9._-]+','_',_repo))\n"+
   "        snapshot_download(repo_id=_repo,repo_type='dataset',local_dir=_dest,token=ACE_HF_TOKEN or None)\n"+
   "os.environ['ACE_HF_DATA_ROOT']=ACE_HF_DATA_ROOT\nos.environ['ACE_HF_DATASETS']=json.dumps(ACE_HF_DATASETS)\n"+
   "_ace_emit('datasets_acquired',{'repositories':ACE_HF_DATASETS,'root':ACE_HF_DATA_ROOT})\n";
  if(!script.contains(marker))throw new IllegalStateException("Kaggle bootstrap insertion point missing.");
  return script.replace(marker,block+marker);
 }
}
