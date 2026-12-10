package com.hzlock.coloros;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;

import com.hzlock.coloros.ui.BrightnessGuardService;
import com.hzlock.coloros.ui.BrightnessLockController;

import java.util.concurrent.atomic.AtomicBoolean;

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
                    && Prefs.isBrightnessLockEnabled(context)
                    && (BrightnessLockController.canWriteSystemSettings(context)
                    || BrightnessLockController.hasPrivilegedShell(context))) {
                BrightnessGuardService.startOrUpdate(
                        context,
                        Prefs.getBrightnessTargetFloat(context),
                        Prefs.getBrightnessTargetRawInt(context));
            }
            if (Prefs.isAutoRestoreOnBoot(context)
                    && Prefs.getTargetRateId(context) != Prefs.RATE_AUTO) {
                RefreshController.ApplyResult r = RefreshController.applyCurrent(context);
                Log.i(TAG, "Boot restore result: ok=" + r.ok + " msg=" + r.message);
                int effective = RefreshController.resolveEffectiveTargetRateId(context);
                Display defDisplay = DeviceProfile.getDefaultDisplaySafe(context);
                if (r.ok && !r.pausedByPowerSave && effective != Prefs.RATE_AUTO && defDisplay != null) {
                    final PendingResult pr = goAsync();
                    final AtomicBoolean finished = new AtomicBoolean(false);
                    final Runnable finishOnce = () -> {
                        if (finished.compareAndSet(false, true) && pr != null) {
                            try {
                                pr.finish();
                            } catch (Throwable ignored) {}
                        }
                    };
                    // Safety timeout well below BroadcastReceiver's 10s ANR window
                    new Handler(Looper.getMainLooper()).postDelayed(finishOnce, 5000L);
                    RefreshController.verifyAndEscalateAsync(
                            context,
                            defDisplay,
                            effective,
                            Prefs.isStrongLock(context),
                            vr -> {
                                Log.i(TAG, "Boot verify: verified=" + vr.verified
                                        + " escalated=" + vr.escalated
                                        + " path=" + vr.pathId
                                        + " live=" + vr.liveHz + "Hz");
                                finishOnce.run();
                            });
                }
            } else {
                RefreshController.requestTileUpdate(context);
            }
        }
    }
}
