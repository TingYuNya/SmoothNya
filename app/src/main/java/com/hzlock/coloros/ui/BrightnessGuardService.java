package com.hzlock.coloros.ui;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import com.hzlock.coloros.MainActivity;
import com.hzlock.coloros.Prefs;
import com.hzlock.coloros.R;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Persistent anti-stealth-dim screen brightness guardian service.
 *
 * <p>Combines four real Android/OEM defense layers without fighting the ROM's LUT:
 * <ol>
 *   <li>Instant {@link ContentObserver} on real {@code Settings.System.SCREEN_BRIGHTNESS},
 *       {@code SCREEN_BRIGHTNESS_MODE}, and {@code reduce_bright_colors_activated} with
 *       Tideo-style write-then-readback echo tracking (never fooled by synthetic float keys).</li>
 *   <li>Active-screen 1.5s hardware audit via {@code dumpsys display} (when Shizuku or opt-in Root
 *       is authorized): calibrates the exact linear {@code mScreenBrightness} output, catches
 *       silent OEM software dimming even when {@code Settings.System} stays unchanged, enforces
 *       via {@code cmd display set-brightness}, and honestly surfaces hardware thermal caps.</li>
 *   <li>Optional user-controlled 1x1 transparent {@code TYPE_APPLICATION_OVERLAY} anchor using
 *       the exact HLG-calibrated linear float to defeat per-app window dimming.</li>
 *   <li>Screen-wake & foldable display-switch re-assertion with settle checks; automatically
 *       suspends periodic audits while screen is OFF for zero standby battery drain.</li>
 * </ol>
 */
public class BrightnessGuardService extends Service {

    public static final String ACTION_START_OR_UPDATE = "com.hzlock.coloros.action.BRIGHTNESS_LOCK_SYNC";
    public static final String ACTION_UNLOCK = "com.hzlock.coloros.action.BRIGHTNESS_UNLOCK";

    private static final String CHANNEL_ID = "smoothnya_brightness_lock";
    private static final int NOTIF_ID = 4203;
    private static final long HEARTBEAT_MS = 1800L;
    private static final long OBSERVER_DEBOUNCE_MS = 120L;
    private static final long SELF_WRITE_ECHO_MS = 240L;
    private static final float HW_LINEAR_DRIFT_TOLERANCE = 0.025f;

    public interface GuardListener {
        void onBrightnessGuardStateChanged(
                boolean locked,
                float perceptualTarget,
                int interceptCount,
                BrightnessLockController.DisplayHardwareSnapshot hwSnapshot,
                String activeChannels);
    }

    private static final CopyOnWriteArrayList<GuardListener> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile BrightnessGuardService sActiveInstance = null;
    private static final AtomicInteger sInterceptCount = new AtomicInteger(0);
    private static volatile BrightnessLockController.DisplayHardwareSnapshot sHardwareSnapshot =
            BrightnessLockController.DisplayHardwareSnapshot.unavailable();
    private static volatile int sAckRawInt = -1;
    private static volatile int sReqRawInt = -1;
    private static volatile int sPanelMaxInt = 255;
    private static volatile float sCalibratedLinearTarget = Float.NaN;
    private static volatile boolean sOverlayAnchorAttached = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService workerExec;
    private DisplayManager displayManager;
    private WindowManager windowManager;
    private View overlayAnchorView;
    private WindowManager.LayoutParams overlayLp;

    private volatile boolean screenInteractive = true;
    private volatile long lastSelfWriteUptimeMs = 0L;
    private int lastDisplayPhysicalW = -1;
    private int lastDisplayPhysicalH = -1;
    private boolean observerRegistered = false;
    private boolean receiverRegistered = false;
    private boolean foregroundPromoted = false;
    private int lastNotifPercent = -1;
    private int lastNotifIntercepts = -1;

    private final ContentObserver brightnessObserver = new ContentObserver(mainHandler) {
        @Override
        public void onChange(boolean selfChange) {
            onChange(selfChange, null);
        }

        @Override
        public void onChange(boolean selfChange, Uri uri) {
            if (!Prefs.isBrightnessLockEnabled(BrightnessGuardService.this)) {
                return;
            }
            long sinceSelf = SystemClock.uptimeMillis() - lastSelfWriteUptimeMs;
            long delay = sinceSelf < SELF_WRITE_ECHO_MS
                    ? (SELF_WRITE_ECHO_MS - sinceSelf + 60L)
                    : OBSERVER_DEBOUNCE_MS;
            mainHandler.removeCallbacks(observerVerifyRunnable);
            mainHandler.postDelayed(observerVerifyRunnable, delay);
        }
    };

    private final Runnable observerVerifyRunnable = () -> verifySettingsAndEnforce(true, false);

    private final Runnable settleCheckRunnable = () -> {
        if (Prefs.isBrightnessLockEnabled(this) && screenInteractive) {
            verifySettingsAndEnforce(false, true);
        }
    };

    private final Runnable heartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!Prefs.isBrightnessLockEnabled(BrightnessGuardService.this)) {
                stopSelf();
                return;
            }
            if (screenInteractive) {
                verifySettingsAndEnforce(true, true);
                mainHandler.postDelayed(this, HEARTBEAT_MS);
            }
        }
    };

    private final BroadcastReceiver screenStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String act = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(act)) {
                screenInteractive = false;
                mainHandler.removeCallbacks(heartbeatRunnable);
                mainHandler.removeCallbacks(settleCheckRunnable);
            } else if (Intent.ACTION_SCREEN_ON.equals(act) || Intent.ACTION_USER_PRESENT.equals(act)) {
                screenInteractive = true;
                scheduleWakeAndDisplaySettle();
                mainHandler.removeCallbacks(heartbeatRunnable);
                mainHandler.postDelayed(heartbeatRunnable, HEARTBEAT_MS);
            }
        }
    };

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
            if (screenInteractive && Prefs.isBrightnessLockEnabled(BrightnessGuardService.this)) {
                scheduleWakeAndDisplaySettle();
            }
        }

        @Override
        public void onDisplayRemoved(int displayId) {
            if (screenInteractive && Prefs.isBrightnessLockEnabled(BrightnessGuardService.this)) {
                scheduleWakeAndDisplaySettle();
            }
        }

        @Override
        public void onDisplayChanged(int displayId) {
            if (!screenInteractive || !Prefs.isBrightnessLockEnabled(BrightnessGuardService.this)) {
                return;
            }
            // Only re-assert on real physical screen switch (e.g. foldable inner <-> outer),
            // never on routine refresh-rate ticks or our own brightness writes.
            if (didPhysicalDisplaySizeChange()) {
                scheduleWakeAndDisplaySettle();
            }
        }
    };

    private boolean didPhysicalDisplaySizeChange() {
        try {
            if (displayManager == null) return false;
            android.view.Display d = displayManager.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            if (d == null) return false;
            android.view.Display.Mode mode = d.getMode();
            if (mode == null) return false;
            int w = mode.getPhysicalWidth();
            int h = mode.getPhysicalHeight();
            if (lastDisplayPhysicalW < 0 || lastDisplayPhysicalH < 0) {
                lastDisplayPhysicalW = w;
                lastDisplayPhysicalH = h;
                return false;
            }
            if (w != lastDisplayPhysicalW || h != lastDisplayPhysicalH) {
                lastDisplayPhysicalW = w;
                lastDisplayPhysicalH = h;
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    // =========================================================================
    // Public Static API
    // =========================================================================

    public static void addListener(GuardListener listener) {
        if (listener != null) {
            LISTENERS.addIfAbsent(listener);
        }
    }

    public static void removeListener(GuardListener listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }

    public static boolean isRunning() {
        return sActiveInstance != null;
    }

    public static int getInterceptCount() {
        return sInterceptCount.get();
    }

    public static BrightnessLockController.DisplayHardwareSnapshot getHardwareSnapshot() {
        return sHardwareSnapshot;
    }

    public static int getPanelMaxInt() {
        return sPanelMaxInt;
    }

    public static int getAcknowledgedRawInt() {
        return sAckRawInt;
    }

    public static boolean isOverlayAnchorAttached() {
        return sOverlayAnchorAttached;
    }

    public static boolean startOrUpdate(Context ctx, float perceptualFraction) {
        return startOrUpdate(ctx, perceptualFraction, -1);
    }

    /**
     * Enables or updates brightness lock target. When {@code explicitRawInt > 0} (e.g. via
     * "Sync Current" or QS tile), locks at that exact lossless integer level.
     */
    public static boolean startOrUpdate(Context ctx, float perceptualFraction, int explicitRawInt) {
        if (ctx == null) return false;
        Context appCtx = ctx.getApplicationContext();
        float clamped = BrightnessLockController.clampTargetFloat(perceptualFraction);
        boolean wasLocked = Prefs.isBrightnessLockEnabled(appCtx);
        if (!wasLocked) {
            BrightnessLockController.snapshotOriginalIfNeeded(appCtx);
            sInterceptCount.set(0);
            sHardwareSnapshot = BrightnessLockController.DisplayHardwareSnapshot.unavailable();
        }
        Prefs.setBrightnessTargetFloat(appCtx, clamped);
        Prefs.setBrightnessTargetRawInt(appCtx, explicitRawInt);
        Prefs.setBrightnessLockEnabled(appCtx, true);
        // Reset linear anchor so hardware calibration re-anchors to the new target cleanly
        sCalibratedLinearTarget = Float.NaN;
        BrightnessTileService.requestTileUpdate(appCtx);

        BrightnessGuardService running = sActiveInstance;
        if (running != null) {
            running.mainHandler.post(() -> running.applyTargetAndCalibrate(clamped, explicitRawInt, true));
            return true;
        }

        Intent intent = new Intent(appCtx, BrightnessGuardService.class);
        intent.setAction(ACTION_START_OR_UPDATE);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                appCtx.startForegroundService(intent);
            } else {
                appCtx.startService(intent);
            }
            return true;
        } catch (Throwable ignored) {
            try {
                appCtx.startService(intent);
                return true;
            } catch (Throwable ignored2) {
                return false;
            }
        }
    }

    public static void refreshGuardOptions(Context ctx) {
        BrightnessGuardService running = sActiveInstance;
        if (running != null && ctx != null) {
            float pct = Prefs.getBrightnessTargetFloat(ctx);
            int raw = Prefs.getBrightnessTargetRawInt(ctx);
            running.mainHandler.post(() -> running.applyTargetAndCalibrate(pct, raw, true));
        }
    }

    public static void unlockAndRestore(Context ctx) {
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        Prefs.setBrightnessLockEnabled(appCtx, false);
        Prefs.setBrightnessTargetRawInt(appCtx, -1);
        sHardwareSnapshot = BrightnessLockController.DisplayHardwareSnapshot.unavailable();
        sCalibratedLinearTarget = Float.NaN;
        sAckRawInt = -1;
        sReqRawInt = -1;
        sOverlayAnchorAttached = false;
        BrightnessTileService.requestTileUpdate(appCtx);
        try {
            appCtx.stopService(new Intent(appCtx, BrightnessGuardService.class));
        } catch (Throwable ignored) {}

        ExecutorService restoreExec = Executors.newSingleThreadExecutor();
        restoreExec.execute(() -> {
            try {
                BrightnessLockController.restoreOriginalAndClearSnapshot(appCtx);
                new Handler(Looper.getMainLooper()).post(() -> dispatchStateToListeners(appCtx));
            } finally {
                restoreExec.shutdown();
            }
        });
    }

    // =========================================================================
    // Service Lifecycle
    // =========================================================================

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_UNLOCK.equals(intent.getAction())) {
            unlockAndRestore(this);
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!Prefs.isBrightnessLockEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        sActiveInstance = this;
        if (workerExec == null || workerExec.isShutdown()) {
            workerExec = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "smoothnya-brightness-guard");
                t.setDaemon(true);
                return t;
            });
        }
        if (displayManager == null) {
            displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        }
        updateScreenInteractiveState();

        float targetPct = Prefs.getBrightnessTargetFloat(this);
        int targetRaw = Prefs.getBrightnessTargetRawInt(this);
        promoteToForeground(targetPct);
        registerWatchers();

        applyTargetAndCalibrate(targetPct, targetRaw, true);

        mainHandler.removeCallbacks(heartbeatRunnable);
        if (screenInteractive) {
            mainHandler.postDelayed(heartbeatRunnable, HEARTBEAT_MS);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        sActiveInstance = null;
        sOverlayAnchorAttached = false;
        mainHandler.removeCallbacksAndMessages(null);
        unregisterWatchers();
        detachOverlayAnchor();
        demoteFromForeground();
        if (workerExec != null) {
            workerExec.shutdownNow();
            workerExec = null;
        }
        dispatchStateToListeners(this);
        super.onDestroy();
    }

    // =========================================================================
    // Enforcement, Calibration & Hardware Drift Audit
    // =========================================================================

    private void applyTargetAndCalibrate(float perceptualTarget, int explicitRawInt, boolean updateNotif) {
        float clampedPct = BrightnessLockController.clampTargetFloat(perceptualTarget);
        float hlgFallbackLinear = BrightnessLockController.perceptualToLinearFloat(clampedPct, 0.01f, 1.0f);
        float anchorLinear = Float.isFinite(sCalibratedLinearTarget) ? sCalibratedLinearTarget : hlgFallbackLinear;
        syncOverlayAnchor(anchorLinear);
        lastSelfWriteUptimeMs = SystemClock.uptimeMillis();
        if (updateNotif) {
            updateForegroundNotification(clampedPct);
        }

        ExecutorService exec = workerExec;
        if (exec == null || exec.isShutdown()) return;
        exec.execute(() -> {
            // 1. Write Settings.System cleanly & read back ROM-acknowledged raw int (never fights LUT)
            BrightnessLockController.WriteAck ack = BrightnessLockController.applyLockedBrightness(
                    this, clampedPct, explicitRawInt, Float.NaN, false);
            lastSelfWriteUptimeMs = SystemClock.uptimeMillis();
            sReqRawInt = ack.requestedRawInt;
            sAckRawInt = ack.acknowledgedRawInt;
            sPanelMaxInt = ack.maxInt;

            // 2. If Shizuku / opt-in Root is available, read back the true DisplayPowerController
            //    linear mScreenBrightness after a brief settle so we anchor to the ROM's EXACT curve!
            if (Prefs.isBrightnessHwReinforceEnabled(this)
                    && BrightnessLockController.hasPrivilegedShell(this)) {
                try {
                    Thread.sleep(130L);
                } catch (InterruptedException ignored) {}
                BrightnessLockController.DisplayHardwareSnapshot snap =
                        BrightnessLockController.probeDisplayHardwareSync(this, hlgFallbackLinear);
                sHardwareSnapshot = snap;
                if (snap.valid && Float.isFinite(snap.actualLinear) && snap.actualLinear >= 0.01f) {
                    if (!snap.thermalCapping) {
                        sCalibratedLinearTarget = snap.actualLinear;
                    } else {
                        sCalibratedLinearTarget = hlgFallbackLinear;
                    }
                    final float syncedLinear = sCalibratedLinearTarget;
                    mainHandler.post(() -> syncOverlayAnchor(syncedLinear));
                }
            } else {
                sHardwareSnapshot = BrightnessLockController.DisplayHardwareSnapshot.unavailable();
            }

            mainHandler.post(() -> dispatchStateToListeners(this));
        });
    }

    private void verifySettingsAndEnforce(boolean countAsIntercept, boolean includeHardwareAudit) {
        if (!Prefs.isBrightnessLockEnabled(this)) {
            stopSelf();
            return;
        }
        final float targetPct = Prefs.getBrightnessTargetFloat(this);
        final int savedExplicitRaw = Prefs.getBrightnessTargetRawInt(this);
        final float hlgFallbackLinear = BrightnessLockController.perceptualToLinearFloat(targetPct, 0.01f, 1.0f);
        final float overlayLinear = Float.isFinite(sCalibratedLinearTarget) ? sCalibratedLinearTarget : hlgFallbackLinear;
        syncOverlayAnchor(overlayLinear);

        ExecutorService exec = workerExec;
        if (exec == null || exec.isShutdown()) return;
        exec.execute(() -> {
            BrightnessLockController.CurrentBrightnessReading cur =
                    BrightnessLockController.readCurrentSystemBrightness(this);
            sPanelMaxInt = cur.maxInt;

            int expectedRaw = (sAckRawInt >= cur.minInt && sAckRawInt <= cur.maxInt)
                    ? sAckRawInt
                    : (savedExplicitRaw >= cur.minInt && savedExplicitRaw <= cur.maxInt
                            ? savedExplicitRaw
                            : BrightnessLockController.perceptualToRawInt(targetPct, cur.minInt, cur.maxInt));

            boolean wantDisableExtraDim = Prefs.isBrightnessDisableExtraDim(this);
            boolean extraDimViolation = wantDisableExtraDim
                    && cur.extraDimActive
                    && (BrightnessLockController.hasWriteSecureSettings(this)
                            || BrightnessLockController.hasPrivilegedShell(this));

            boolean isSelfEcho = (cur.rawInt == sAckRawInt || cur.rawInt == sReqRawInt);
            boolean rawDrifted = !isSelfEcho
                    && BrightnessLockController.isRawIntDrifted(cur.rawInt, expectedRaw, cur.maxInt);
            boolean rawDimmed = !isSelfEcho
                    && BrightnessLockController.isRawIntDimmedBelow(cur.rawInt, expectedRaw, cur.maxInt);

            boolean settingsNeedFix = cur.autoMode || extraDimViolation || rawDrifted;

            // Optional Plane 2: Real DisplayPowerController hardware output audit via dumpsys display!
            boolean hardwareSilentDim = false;
            if (includeHardwareAudit
                    && Prefs.isBrightnessHwReinforceEnabled(this)
                    && BrightnessLockController.hasPrivilegedShell(this)) {
                float expectedLinear = Float.isFinite(sCalibratedLinearTarget)
                        ? sCalibratedLinearTarget
                        : hlgFallbackLinear;
                BrightnessLockController.DisplayHardwareSnapshot snap =
                        BrightnessLockController.probeDisplayHardwareSync(this, expectedLinear);
                sHardwareSnapshot = snap;

                if (snap.valid && Float.isFinite(snap.actualLinear) && !snap.thermalCapping) {
                    if (Float.isNaN(sCalibratedLinearTarget)) {
                        sCalibratedLinearTarget = snap.actualLinear;
                    } else if ((sCalibratedLinearTarget - snap.actualLinear) > HW_LINEAR_DRIFT_TOLERANCE) {
                        // ColorOS / OEM silently lowered real hardware brightness without changing Settings!
                        hardwareSilentDim = true;
                    }
                }
            }

            if (!settingsNeedFix && !hardwareSilentDim) {
                mainHandler.post(() -> dispatchStateToListeners(this));
                return;
            }

            if (countAsIntercept && (cur.autoMode || extraDimViolation || rawDimmed || hardwareSilentDim)) {
                sInterceptCount.incrementAndGet();
            }

            lastSelfWriteUptimeMs = SystemClock.uptimeMillis();
            BrightnessLockController.WriteAck ack = BrightnessLockController.applyLockedBrightness(
                    this,
                    targetPct,
                    expectedRaw,
                    sCalibratedLinearTarget,
                    hardwareSilentDim || cur.autoMode || extraDimViolation);
            lastSelfWriteUptimeMs = SystemClock.uptimeMillis();
            sReqRawInt = ack.requestedRawInt;
            sAckRawInt = ack.acknowledgedRawInt;

            mainHandler.post(() -> {
                updateForegroundNotification(targetPct);
                dispatchStateToListeners(this);
            });
        });
    }

    private void scheduleWakeAndDisplaySettle() {
        float targetPct = Prefs.getBrightnessTargetFloat(this);
        int targetRaw = Prefs.getBrightnessTargetRawInt(this);
        applyTargetAndCalibrate(targetPct, targetRaw, false);
        mainHandler.removeCallbacks(settleCheckRunnable);
        mainHandler.postDelayed(settleCheckRunnable, 280L);
        mainHandler.postDelayed(() -> {
            if (Prefs.isBrightnessLockEnabled(this) && screenInteractive) {
                verifySettingsAndEnforce(true, true);
            }
        }, 950L);
    }

    // =========================================================================
    // Optional 1x1 Transparent Anti-App-Dim Overlay Anchor (User-Controlled)
    // =========================================================================

    private void syncOverlayAnchor(float linearBrightness) {
        boolean wantOverlay = Prefs.isBrightnessOverlayGuardEnabled(this)
                && Settings.canDrawOverlays(this);
        if (!wantOverlay) {
            detachOverlayAnchor();
            return;
        }
        float safeLinear = Float.isFinite(linearBrightness)
                ? Math.max(0.01f, Math.min(1.0f, linearBrightness))
                : 0.35f;
        try {
            if (windowManager == null) {
                windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            }
            if (windowManager == null) return;

            if (overlayAnchorView == null || overlayLp == null) {
                overlayAnchorView = new View(this);
                overlayAnchorView.setBackgroundColor(Color.TRANSPARENT);
                int type = Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
                int lpFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
                overlayLp = new WindowManager.LayoutParams(
                        1,
                        1,
                        type,
                        lpFlags,
                        PixelFormat.TRANSLUCENT);
                overlayLp.gravity = Gravity.TOP | Gravity.LEFT;
                overlayLp.x = 0;
                overlayLp.y = 0;
                overlayLp.alpha = 1.0f;
                overlayLp.screenBrightness = safeLinear;
                overlayLp.setTitle("SmoothNyaBrightnessAnchor");
                windowManager.addView(overlayAnchorView, overlayLp);
                sOverlayAnchorAttached = true;
            } else if (Math.abs(overlayLp.screenBrightness - safeLinear) > 0.002f) {
                overlayLp.screenBrightness = safeLinear;
                windowManager.updateViewLayout(overlayAnchorView, overlayLp);
            }
        } catch (Throwable ignored) {
            detachOverlayAnchor();
        }
    }

    private void detachOverlayAnchor() {
        if (windowManager != null && overlayAnchorView != null) {
            try {
                windowManager.removeViewImmediate(overlayAnchorView);
            } catch (Throwable ignored) {}
        }
        overlayAnchorView = null;
        overlayLp = null;
        sOverlayAnchorAttached = false;
    }

    // =========================================================================
    // Watchers & Silent Foreground Notification
    // =========================================================================

    private void registerWatchers() {
        if (!observerRegistered) {
            try {
                ContentResolver cr = getContentResolver();
                cr.registerContentObserver(
                        Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
                        false,
                        brightnessObserver);
                cr.registerContentObserver(
                        Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
                        false,
                        brightnessObserver);
                cr.registerContentObserver(
                        Settings.Secure.getUriFor(BrightnessLockController.KEY_REDUCE_BRIGHT_COLORS),
                        false,
                        brightnessObserver);
                observerRegistered = true;
            } catch (Throwable ignored) {}
        }

        if (!receiverRegistered) {
            try {
                IntentFilter filter = new IntentFilter();
                filter.addAction(Intent.ACTION_SCREEN_ON);
                filter.addAction(Intent.ACTION_SCREEN_OFF);
                filter.addAction(Intent.ACTION_USER_PRESENT);
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    registerReceiver(screenStateReceiver, filter);
                }
                receiverRegistered = true;
            } catch (Throwable ignored) {}
        }

        if (displayManager != null) {
            try {
                displayManager.unregisterDisplayListener(displayListener);
                displayManager.registerDisplayListener(displayListener, mainHandler);
            } catch (Throwable ignored) {}
        }
    }

    private void unregisterWatchers() {
        if (observerRegistered) {
            try {
                getContentResolver().unregisterContentObserver(brightnessObserver);
            } catch (Throwable ignored) {}
            observerRegistered = false;
        }
        if (receiverRegistered) {
            try {
                unregisterReceiver(screenStateReceiver);
            } catch (Throwable ignored) {}
            receiverRegistered = false;
        }
        if (displayManager != null) {
            try {
                displayManager.unregisterDisplayListener(displayListener);
            } catch (Throwable ignored) {}
        }
    }

    private void updateScreenInteractiveState() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                screenInteractive = pm.isInteractive();
            }
        } catch (Throwable ignored) {
            screenInteractive = true;
        }
    }

    private void promoteToForeground(float targetPct) {
        try {
            ensureChannel();
            Notification notif = buildNotification(targetPct);
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, notif);
            }
            foregroundPromoted = true;
        } catch (Throwable ignored) {}
    }

    private void updateForegroundNotification(float targetPct) {
        if (!foregroundPromoted) return;
        int pct = BrightnessLockController.floatToPercent(targetPct);
        int intercepts = sInterceptCount.get();
        if (pct == lastNotifPercent && intercepts == lastNotifIntercepts) {
            return;
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(targetPct));
            }
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private void demoteFromForeground() {
        if (!foregroundPromoted) return;
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {}
        foregroundPromoted = false;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "亮度锁定守护",
                        NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("锁定屏幕亮度并实时拦截系统或应用偷降亮度");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) {}
    }

    @SuppressWarnings("deprecation")
    private Notification buildNotification(float targetPct) {
        int pct = BrightnessLockController.floatToPercent(targetPct);
        int intercepts = sInterceptCount.get();
        lastNotifPercent = pct;
        lastNotifIntercepts = intercepts;

        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 31, openIntent, piFlags);

        Intent unlockIntent = new Intent(this, BrightnessGuardService.class);
        unlockIntent.setAction(ACTION_UNLOCK);
        PendingIntent unlockPi = PendingIntent.getService(this, 32, unlockIntent, piFlags);

        String sub = intercepts > 0
                ? ("已拦截 " + intercepts + " 次自动或后台降亮 · 可随时点下方解锁")
                : "实时守护中，防止系统或应用偷偷降低亮度";

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setSmallIcon(R.drawable.ic_nav_brightness)
                .setContentTitle("丝滑喵 · 亮度已锁定 " + pct + "%")
                .setContentText(sub)
                .setOngoing(true)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "解锁并恢复", unlockPi).build())
                .build();
    }

    private static void dispatchStateToListeners(Context ctx) {
        boolean locked = Prefs.isBrightnessLockEnabled(ctx);
        float target = Prefs.getBrightnessTargetFloat(ctx);
        int count = sInterceptCount.get();
        BrightnessLockController.DisplayHardwareSnapshot snap = sHardwareSnapshot;
        String channels = BrightnessLockController.describeActiveChannels(ctx);
        for (GuardListener l : LISTENERS) {
            try {
                l.onBrightnessGuardStateChanged(locked, target, count, snap, channels);
            } catch (Throwable ignored) {}
        }
    }
}
