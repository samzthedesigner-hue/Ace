package com.aegis.trainer;
import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
/** Syncs Supabase's central telemetry store into ACE's durable local SQLite mirror. */
public class Tracker {
 public static synchronized String run(Context c)throws Exception{
  String synced=Supabase.sync(c);String history=Supabase.history(c);
  File f=new File(c.getFilesDir(),"history.txt");FileOutputStream out=new FileOutputStream(f);out.write(history.getBytes("UTF-8"));out.close();
  return synced+"\n\n"+history;
 }
}
