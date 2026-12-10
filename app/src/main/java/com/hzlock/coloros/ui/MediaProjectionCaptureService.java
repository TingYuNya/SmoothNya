package com.hzlock.coloros.ui;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.hzlock.coloros.MainActivity;
import com.hzlock.coloros.R;

/**
 * Compliant Android 10+/14+ {@code FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION} foreground service
 * started strictly BEFORE acquiring {@link android.media.projection.MediaProjection}.
 *
 * <p>Displays a clear ongoing notification with a one-tap Stop action and cleanly terminates
 * {@link com.hzlock.coloros.core.superres.SuperResolutionEngine} and
 * {@link com.hzlock.coloros.core.framegen.FrameGenerationEngine} on stop, revocation, or task exit.
 */
public final class MediaProjectionCaptureService extends Service {

    public static final String ACTION_START_FGS = "com.hzlock.coloros.action.START_MP_FGS";
    public static final String ACTION_ATTACH_PROJECTION = "com.hzlock.coloros.action.ATTACH_MP";
    public static final String ACTION_STOP = "com.hzlock.coloros.action.STOP_MP";

    public static final String EXTRA_RESULT_CODE = "mp_result_code";
    public static final String EXTRA_RESULT_DATA = "mp_result_data";

    private static final String CHANNEL_ID = "smoothnya_capture_fgs";
    private static final int NOTIFICATION_ID = 20042;

    private static volatile boolean sFgsRunning = false;

    public static boolean isFgsRunning() {
        return sFgsRunning;
    }

    /**
     * Starts the foreground service BEFORE requesting or acquiring a MediaProjection handle,
     * satisfying Android 10–15 {@code FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION} requirements.
     */
    public static void startForegroundFirst(Context ctx) {
        if (ctx == null) return;
        Intent intent = new Intent(ctx.getApplicationContext(), MediaProjectionCaptureService.class);
        intent.setAction(ACTION_START_FGS);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.getApplicationContext().startForegroundService(intent);
        } else {
            ctx.getApplicationContext().startService(intent);
        }
    }

    /**
     * Delivers single-use user consent result into the already-running foreground service so
     * {@code getMediaProjection()} executes strictly after {@code startForeground()}.
     */
    public static void attachProjectionResult(Context ctx, int resultCode, Intent resultData) {
        if (ctx == null) return;
        Intent intent = new Intent(ctx.getApplicationContext(), MediaProjectionCaptureService.class);
        intent.setAction(ACTION_ATTACH_PROJECTION);
        intent.putExtra(EXTRA_RESULT_CODE, resultCode);
        intent.putExtra(EXTRA_RESULT_DATA, resultData);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.getApplicationContext().startForegroundService(intent);
        } else {
            ctx.getApplicationContext().startService(intent);
        }
    }

    public static void stopService(Context ctx) {
        sFgsRunning = false;
        if (ctx == null) return;
        try {
            ctx.getApplicationContext().stopService(
                    new Intent(ctx.getApplicationContext(), MediaProjectionCaptureService.class));
        } catch (Throwable ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START_FGS;
        if (ACTION_STOP.equals(action)) {
            shutdownPipelinesAndSelf();
            return START_NOT_STICKY;
        }

        ensureForegroundStarted();

        if (ACTION_ATTACH_PROJECTION.equals(action) && intent != null) {
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
            Intent resultData = extractParcelableIntent(intent);
            PlatformRuntime.getInstance(this)
                    .onMediaProjectionConsentGranted(resultCode, resultData, sFgsRunning);
            updateNotification();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        shutdownPipelinesAndSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        sFgsRunning = false;
        try {
            PlatformRuntime.getInstance(this).stopCaptureAndEnhancementPipelines();
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private void shutdownPipelinesAndSelf() {
        sFgsRunning = false;
        try {
            PlatformRuntime.getInstance(this).stopCaptureAndEnhancementPipelines();
        } catch (Throwable ignored) {}
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {}
        stopSelf();
    }

    private void ensureForegroundStarted() {
        ensureNotificationChannel();
        Notification notification = buildOngoingNotification();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            sFgsRunning = true;
        } catch (Throwable t) {
            sFgsRunning = false;
            PlatformRuntime.getInstance(this)
                    .appendTrace("MediaProjection FGS start failed: " + t.getMessage());
            stopSelf();
        }
    }

    private void updateNotification() {
        if (!sFgsRunning) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIFICATION_ID, buildOngoingNotification());
            }
        } catch (Throwable ignored) {}
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "SmoothNya 屏幕捕获增强服务",
                        NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("免 Root 实时超分辨率 / 光流插帧屏幕捕获前台通知（可随时一键停止）");
                nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) {}
    }

    private Notification buildOngoingNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(this, 10, openIntent, piFlags);

        Intent stopIntent = new Intent(this, MediaProjectionCaptureService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 11, stopIntent, piFlags);

        PlatformRuntime.EffectiveRuntimeState eff =
                PlatformRuntime.getInstance(this).getEffectiveRuntimeState();
        String body = eff.activeSrPath.getHonestLabel() + " · " + eff.activeSrAlgorithm.getDisplayName();

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setSmallIcon(R.drawable.ic_qs_hz)
                .setContentTitle("丝滑喵屏幕增强捕获运行中")
                .setContentText(body)
                .setOngoing(true)
                .setContentIntent(contentPi)
                .addAction(new Notification.Action.Builder(null, "停止捕获", stopPi).build())
                .build();
    }

    @SuppressWarnings("deprecation")
    private static Intent extractParcelableIntent(Intent src) {
        if (Build.VERSION.SDK_INT >= 33) {
            return src.getParcelableExtra(EXTRA_RESULT_DATA, Intent.class);
        }
        return src.getParcelableExtra(EXTRA_RESULT_DATA);
    }
}
