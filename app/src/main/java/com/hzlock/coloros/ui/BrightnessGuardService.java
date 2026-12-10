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
 * Persistent anti-stealth-dim brightness guardian service.
 *
 * <p>Combines four complementary defense layers while keeping zero standby power drain:
 * <ol>
 *   <li>Instant {@link ContentObserver} on {@code screen_brightness}, {@code screen_brightness_mode},
 *       {@code screen_brightness_float}, and {@code reduce_bright_colors_activated} with echo-safe
 *       verification to snap back any external dimming within milliseconds.</li>
 *   <li>Optional 1x1 completely transparent non-touchable {@code TYPE_APPLICATION_OVERLAY} window
 *       carrying {@code lp.screenBrightness} (only when overlay permission is already granted) to
 *       counter per-app {@code window.attributes.screenBrightness} dimming on compatible ROMs.</li>
 *   <li>Screen-wake ({@code ACTION_SCREEN_ON} / {@code ACTION_USER_PRESENT}) and foldable display
 *       switch ({@link DisplayManager.DisplayListener}) re-assertion with settle checks.</li>
 *   <li>Active-screen 3-second safety heartbeat (paused automatically when screen turns off) plus
 *       optional read-only thermal-cap monitoring when Shizuku / opt-in Root is authorized.</li>
 * </ol>
 */
public class BrightnessGuardService extends Service {

    public static final String ACTION_START_OR_UPDATE = "com.hzlock.coloros.action.BRIGHTNESS_LOCK_SYNC";
    public static final String ACTION_UNLOCK = "com.hzlock.coloros.action.BRIGHTNESS_UNLOCK";

    private static final String CHANNEL_ID = "smoothnya_brightness_lock";
    private static final int NOTIF_ID = 4203;
    private static final long HEARTBEAT_MS = 3000L;
    private static final long OBSERVER_DEBOUNCE_MS = 180L;
    private static final long SELF_WRITE_ECHO_MS = 260L;
    private static final long THERMAL_PROBE_INTERVAL_MS = 6000L;

    public interface GuardListener {
        void onBrightnessGuardStateChanged(
                boolean locked,
                float targetFloat,
                int interceptCount,
                BrightnessLockController.ThermalCapInfo thermalCap,
                String activeChannels);
    }

    private static final CopyOnWriteArrayList<GuardListener> LISTENERS = new CopyOnWriteArrayList<>();
    private static volatile BrightnessGuardService sActiveInstance = null;
    private static final AtomicInteger sInterceptCount = new AtomicInteger(0);
    private static volatile BrightnessLockController.ThermalCapInfo sThermalCap =
            BrightnessLockController.ThermalCapInfo.none();
    private static volatile String sLastChannels = "";
    private static volatile boolean sOverlayAnchorAttached = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService workerExec;
    private DisplayManager displayManager;
    private WindowManager windowManager;
    private View overlayAnchorView;
    private WindowManager.LayoutParams overlayLp;

    private volatile boolean screenInteractive = true;
    private volatile long lastSelfWriteUptimeMs = 0L;
    private volatile long lastThermalProbeUptimeMs = 0L;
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
            long delay = sinceSelf < SELF_WRITE_ECHO_MS ? (SELF_WRITE_ECHO_MS - sinceSelf + 80L) : OBSERVER_DEBOUNCE_MS;
            mainHandler.removeCallbacks(observerVerifyRunnable);
            mainHandler.postDelayed(observerVerifyRunnable, delay);
        }
    };

    private final Runnable observerVerifyRunnable = () -> verifyAndEnforceLockedBrightness(true);

    private final Runnable settleCheckRunnable = () -> {
        if (Prefs.isBrightnessLockEnabled(this) && screenInteractive) {
            verifyAndEnforceLockedBrightness(false);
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
                verifyAndEnforceLockedBrightness(true);
                maybeProbeThermalCapAsync();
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
            if (screenInteractive && Prefs.isBrightnessLockEnabled(BrightnessGuardService.this)) {
                scheduleWakeAndDisplaySettle();
            }
        }
    };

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

    public static BrightnessLockController.ThermalCapInfo getThermalCapInfo() {
        return sThermalCap;
    }

    public static boolean isOverlayAnchorAttached() {
        return sOverlayAnchorAttached;
    }

    public static String getLastActiveChannels(Context ctx) {
        String s = sLastChannels;
        if (s != null && !s.isEmpty()) {
            return s;
        }
        return BrightnessLockController.describeActiveChannels(ctx);
    }

    /**
     * Enables or updates brightness lock target, snapshots original brightness on first lock,
     * and launches/updates the background anti-dim guardian service.
     */
    public static boolean startOrUpdate(Context ctx, float targetFloat) {
        if (ctx == null) return false;
        Context appCtx = ctx.getApplicationContext();
        float clamped = BrightnessLockController.clampTargetFloat(targetFloat);
        boolean wasLocked = Prefs.isBrightnessLockEnabled(appCtx);
        if (!wasLocked) {
            BrightnessLockController.snapshotOriginalIfNeeded(appCtx);
            sInterceptCount.set(0);
            sThermalCap = BrightnessLockController.ThermalCapInfo.none();
        }
        Prefs.setBrightnessTargetFloat(appCtx, clamped);
        Prefs.setBrightnessLockEnabled(appCtx, true);

        BrightnessGuardService running = sActiveInstance;
        if (running != null) {
            running.mainHandler.post(() -> running.applyTargetNow(clamped, true));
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

    /**
     * Unlocks brightness, stops the guardian service, detaches the overlay anchor, and faithfully
     * restores the pre-lock brightness mode and level.
     */
    public static void unlockAndRestore(Context ctx) {
        if (ctx == null) return;
        Context appCtx = ctx.getApplicationContext();
        Prefs.setBrightnessLockEnabled(appCtx, false);
        sThermalCap = BrightnessLockController.ThermalCapInfo.none();
        sOverlayAnchorAttached = false;
        try {
            appCtx.stopService(new Intent(appCtx, BrightnessGuardService.class));
        } catch (Throwable ignored) {}

        // Restore original settings off the main thread so privileged fallback never stalls UI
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

        promoteToForeground(Prefs.getBrightnessTargetFloat(this));
        registerWatchers();

        float target = Prefs.getBrightnessTargetFloat(this);
        applyTargetNow(target, true);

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
    // Enforcement, Interception & Thermal Readout
    // =========================================================================

    private void applyTargetNow(float targetFloat, boolean updateNotif) {
        float clamped = BrightnessLockController.clampTargetFloat(targetFloat);
        syncOverlayAnchor(clamped);
        lastSelfWriteUptimeMs = SystemClock.uptimeMillis();
        if (updateNotif) {
            updateForegroundNotification(clamped);
        }
        ExecutorService exec = workerExec;
        if (exec == null || exec.isShutdown()) return;
        exec.execute(() -> {
            BrightnessLockController.ApplyOutcome out =
                    BrightnessLockController.applyLockedBrightness(this, clamped, true);
            lastSelfWriteUptimeMs = SystemClock.uptimeMillis();
            sLastChannels = out.channelSummary;
            mainHandler.post(() -> dispatchStateToListeners(this));
        });
    }

    private void verifyAndEnforceLockedBrightness(boolean countAsInterceptIfDrifted) {
        if (!Prefs.isBrightnessLockEnabled(this)) {
            stopSelf();
            return;
        }
        float target = Prefs.getBrightnessTargetFloat(this);
        syncOverlayAnchor(target);

        ExecutorService exec = workerExec;
        if (exec == null || exec.isShutdown()) return;
        exec.execute(() -> {
            BrightnessLockController.DriftStatus drift =
                    BrightnessLockController.checkSystemDrift(this, target);
            if (!drift.drifted) {
                return;
            }
            if (countAsInterceptIfDrifted && drift.dimmedLower) {
                sInterceptCount.incrementAndGet();
            }
            lastSelfWriteUptimeMs = SystemClock.uptimeMillis();
            BrightnessLockController.ApplyOutcome out =
                    BrightnessLockController.applyLockedBrightness(this, target, true);
            lastSelfWriteUptimeMs = SystemClock.uptimeMillis();
            sLastChannels = out.channelSummary;
            mainHandler.post(() -> {
                updateForegroundNotification(target);
                dispatchStateToListeners(this);
            });
        });
    }

    private void scheduleWakeAndDisplaySettle() {
        float target = Prefs.getBrightnessTargetFloat(this);
        applyTargetNow(target, false);
        mainHandler.removeCallbacks(settleCheckRunnable);
        mainHandler.postDelayed(settleCheckRunnable, 260L);
        mainHandler.postDelayed(() -> {
            if (Prefs.isBrightnessLockEnabled(this) && screenInteractive) {
                verifyAndEnforceLockedBrightness(true);
            }
        }, 900L);
    }

    private void maybeProbeThermalCapAsync() {
        if (!BrightnessLockController.hasPrivilegedShell(this)) {
            if (sThermalCap.active) {
                sThermalCap = BrightnessLockController.ThermalCapInfo.none();
                dispatchStateToListeners(this);
            }
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - lastThermalProbeUptimeMs < THERMAL_PROBE_INTERVAL_MS) {
            return;
        }
        lastThermalProbeUptimeMs = now;
        final float target = Prefs.getBrightnessTargetFloat(this);
        ExecutorService exec = workerExec;
        if (exec == null || exec.isShutdown()) return;
        exec.execute(() -> {
            BrightnessLockController.ThermalCapInfo next =
                    BrightnessLockController.probeThermalCapSync(this, target);
            BrightnessLockController.ThermalCapInfo prev = sThermalCap;
            boolean changed = prev.active != next.active
                    || (next.active && Math.abs(prev.capFloat - next.capFloat) > 0.02f);
            sThermalCap = next;
            if (changed) {
                mainHandler.post(() -> dispatchStateToListeners(this));
            }
        });
    }

    // =========================================================================
    // Optional 1x1 Transparent Anti-App-Dim Overlay Anchor
    // =========================================================================

    private void syncOverlayAnchor(float targetFloat) {
        if (!Settings.canDrawOverlays(this)) {
            detachOverlayAnchor();
            return;
        }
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
                // Keep window alpha=1.0 on a Color.TRANSPARENT 1x1 pixel so WMS considers the
                // window visible when evaluating screenBrightness override while drawing nothing.
                overlayLp.alpha = 1.0f;
                overlayLp.screenBrightness = targetFloat;
                overlayLp.setTitle("SmoothNyaBrightnessAnchor");
                windowManager.addView(overlayAnchorView, overlayLp);
                sOverlayAnchorAttached = true;
            } else if (Math.abs(overlayLp.screenBrightness - targetFloat) > 0.002f) {
                overlayLp.screenBrightness = targetFloat;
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
                        Settings.System.getUriFor(BrightnessLockController.KEY_SCREEN_BRIGHTNESS_FLOAT),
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

    private void promoteToForeground(float targetFloat) {
        try {
            ensureChannel();
            Notification notif = buildNotification(targetFloat);
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, notif);
            }
            foregroundPromoted = true;
        } catch (Throwable ignored) {
            // Gracefully stay as normal service if OEM blocks FGS
        }
    }

    private void updateForegroundNotification(float targetFloat) {
        if (!foregroundPromoted) return;
        int pct = BrightnessLockController.floatToPercent(targetFloat);
        int intercepts = sInterceptCount.get();
        if (pct == lastNotifPercent && intercepts == lastNotifIntercepts) {
            return;
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(targetFloat));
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
    private Notification buildNotification(float targetFloat) {
        int pct = BrightnessLockController.floatToPercent(targetFloat);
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
        return b.setSmallIcon(R.drawable.ic_qs_hz)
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
        BrightnessLockController.ThermalCapInfo cap = sThermalCap;
        String channels = getLastActiveChannels(ctx);
        for (GuardListener l : LISTENERS) {
            try {
                l.onBrightnessGuardStateChanged(locked, target, count, cap, channels);
            } catch (Throwable ignored) {}
        }
    }
}
