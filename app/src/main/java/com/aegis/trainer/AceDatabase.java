package com.aegis.trainer;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import org.json.JSONObject;
/** Durable local mirror of Supabase training jobs and telemetry events. */
public final class AceDatabase extends SQLiteOpenHelper {
 public AceDatabase(Context c){super(c,"ace_training.db",null,1);}
 public void onCreate(SQLiteDatabase db){
  db.execSQL("CREATE TABLE jobs(run TEXT PRIMARY KEY,status TEXT,details TEXT,created_at TEXT,updated_at TEXT)");
  db.execSQL("CREATE TABLE events(event_id TEXT PRIMARY KEY,run TEXT,event_type TEXT,payload TEXT,source TEXT,created_at TEXT)");
 }
 public void onUpgrade(SQLiteDatabase db,int oldVersion,int newVersion){}
 public synchronized void saveJob(JSONObject j){ContentValues v=new ContentValues();v.put("run",j.optString("run"));v.put("status",j.optString("status"));v.put("details",j.optJSONObject("details")==null?"{}":j.optJSONObject("details").toString());v.put("created_at",j.optString("created_at"));v.put("updated_at",j.optString("updated_at"));getWritableDatabase().insertWithOnConflict("jobs",null,v,SQLiteDatabase.CONFLICT_REPLACE);}
 public synchronized void saveEvent(JSONObject j){ContentValues v=new ContentValues();v.put("event_id",j.optString("event_id"));v.put("run",j.optString("run"));v.put("event_type",j.optString("event_type"));v.put("payload",j.optJSONObject("payload")==null?"{}":j.optJSONObject("payload").toString());v.put("source",j.optString("source"));v.put("created_at",j.optString("created_at"));getWritableDatabase().insertWithOnConflict("events",null,v,SQLiteDatabase.CONFLICT_IGNORE);}
 public synchronized String summary(){
  SQLiteDatabase db=getReadableDatabase();StringBuilder s=new StringBuilder("LOCAL TRAINING HISTORY\n");
  Cursor c=db.rawQuery("SELECT run,status,updated_at FROM jobs ORDER BY updated_at DESC LIMIT 50",null);
  try{while(c.moveToNext())s.append("\n").append(c.getString(0)).append(" — ").append(c.getString(1)).append(" (").append(c.getString(2)).append(")");}finally{c.close();}
  Cursor e=db.rawQuery("SELECT run,event_type,payload,created_at FROM events ORDER BY created_at DESC LIMIT 150",null);
  try{while(e.moveToNext())s.append("\n").append(e.getString(3)).append(" | ").append(e.getString(0)).append(" | ").append(e.getString(1)).append(": ").append(e.getString(2));}finally{e.close();}
  return s.toString();
 }
}
