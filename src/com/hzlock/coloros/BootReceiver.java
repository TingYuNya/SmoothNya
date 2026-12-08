package com.hzlock.coloros;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "HzLockBoot";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            PowerSaveWatcherJobService.syncSchedule(context, true);
            if (Prefs.isAutoRestoreOnBoot(context)
                    && Prefs.getTargetRateId(context) != Prefs.RATE_AUTO) {
                RefreshController.ApplyResult r = RefreshController.applyCurrent(context);
                Log.i(TAG, "Boot restore result: ok=" + r.ok + " msg=" + r.message);
            } else {
                RefreshController.requestTileUpdate(context);
            }
        }
    }
}
