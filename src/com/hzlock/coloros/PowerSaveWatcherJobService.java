package com.hzlock.coloros;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;

public class PowerSaveWatcherJobService extends JobService {
    private static final String TAG = "HzLockPowerJob";
    private static final int JOB_ID = 1042;
    public static final String KEY_LOW_POWER = "low_power";
    public static final String KEY_SUPER_POWER_SAVE = "super_powersave_mode_state";
    public static final String KEY_OPLUS_POWER_SAVE = "oplus_power_save_mode";

    public static void syncSchedule(Context ctx) {
        syncSchedule(ctx, false);
    }

    public static void syncSchedule(Context ctx, boolean forceReschedule) {
        Context app = ctx.getApplicationContext();
        JobScheduler js = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;

        if (!Prefs.isDisableOnPowerSave(app)) {
            js.cancel(JOB_ID);
            return;
        }

        if (!forceReschedule && js.getPendingJob(JOB_ID) != null) {
            return;
        }

        try {
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(app, PowerSaveWatcherJobService.class))
                    .addTriggerContentUri(new JobInfo.TriggerContentUri(
                            Settings.Global.getUriFor(KEY_LOW_POWER), 0))
                    .addTriggerContentUri(new JobInfo.TriggerContentUri(
                            Settings.System.getUriFor(KEY_SUPER_POWER_SAVE), 0))
                    .addTriggerContentUri(new JobInfo.TriggerContentUri(
                            Settings.Global.getUriFor(KEY_OPLUS_POWER_SAVE), 0))
                    .setTriggerContentUpdateDelay(0)
                    .setTriggerContentMaxDelay(400)
                    .build();
            int res = js.schedule(job);
            if (res != JobScheduler.RESULT_SUCCESS) {
                Log.w(TAG, "Failed to schedule power-save watcher job: " + res);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Error scheduling power-save watcher job", t);
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        try {
            if (Prefs.isDisableOnPowerSave(this)
                    && RefreshController.resolveEffectiveTargetRateId(this) != Prefs.RATE_AUTO) {
                RefreshController.ApplyResult r = RefreshController.applyCurrent(this);
                Log.i(TAG, "Power-save state changed -> " + r.message);
            } else {
                RefreshController.requestTileUpdate(this);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Power-save trigger handling failed", t);
        } finally {
            syncSchedule(this, true);
        }
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        syncSchedule(this, true);
        return false;
    }
}
