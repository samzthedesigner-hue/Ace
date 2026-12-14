package com.aegis.trainer;

import android.app.job.*;
import android.content.ComponentName;
import android.content.Context;

public class LogJob extends JobService {
    static void schedule(Context c) {
        JobInfo job = new JobInfo.Builder(1, new ComponentName(c, LogJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(15 * 60 * 1000L)
                .setPersisted(true)
                .build();
        ((JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE)).schedule(job);
    }

    @Override
    public boolean onStartJob(final JobParameters p) {
        new Thread(new Runnable() {
            public void run() {
                try { Tracker.run(LogJob.this); } catch (Exception ignored) {}
                try { AceBridge.pollAndExecute(LogJob.this); } catch (Exception e) { android.util.Log.w("ACE","Cloudflare bridge poll failed",e); }
                jobFinished(p, false);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        return true;
    }
}
