package com.aegis.trainer;
import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
/** Refreshes Kaggle status, then synchronises central telemetry into ACE's local SQLite mirror. */
public class Tracker {
 public static synchronized String run(Context c)throws Exception{
  String kaggle;
  try{kaggle=Api.status(c);}catch(Exception e){kaggle="Kaggle status unavailable: "+e.getMessage();}
  String synced=Supabase.sync(c);
  String history=Supabase.history(c);
  File f=new File(c.getFilesDir(),"history.txt");
  FileOutputStream out=new FileOutputStream(f);out.write(history.getBytes("UTF-8"));out.close();
  return synced+"\nKAGGLE STATUS\n"+kaggle+"\n\n"+history;
 }
}
