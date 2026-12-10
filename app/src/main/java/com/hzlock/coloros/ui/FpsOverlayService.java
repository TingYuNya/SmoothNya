package com.hzlock.coloros.ui;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.hzlock.coloros.core.governor.TelemetrySnapshot;
import com.hzlock.coloros.core.superres.SrAlgorithm;

/**
 * Lightweight, non-touch-blocking floating HUD overlay pill showing real display Hz, measured
 * FrameTime/FPS (or {@code N/A}), battery/thermal temperature (or {@code N/A}), and active
 * backend/algorithm. Strictly guarded by {@link Settings#canDrawOverlays(Context)} and obeys
 * Android 12+ untrusted touch safety ({@code FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE}).
 */
public final class FpsOverlayService extends Service {

    private static volatile boolean sRunning = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private LinearLayout pillRoot;
    private TextView tvLinePrimary;
    private TextView tvLineSecondary;

    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            if (!sRunning) return;
            updateOverlayReadout();
            handler.postDelayed(this, 600);
        }
    };

    public static boolean isRunning() {
        return sRunning;
    }

    public static boolean start(Context ctx) {
        if (ctx == null) return false;
        if (!Settings.canDrawOverlays(ctx)) {
            return false;
        }
        try {
            ctx.getApplicationContext().startService(new Intent(ctx, FpsOverlayService.class));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void stop(Context ctx) {
        sRunning = false;
        if (ctx == null) return;
        try {
            ctx.getApplicationContext().stopService(new Intent(ctx, FpsOverlayService.class));
        } catch (Throwable ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (pillRoot == null) {
            attachOverlayPill();
        }
        sRunning = (pillRoot != null);
        if (sRunning) {
            handler.removeCallbacks(refreshTask);
            handler.post(refreshTask);
        } else {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        handler.removeCallbacks(refreshTask);
        detachOverlayPill();
        super.onDestroy();
    }

    private void attachOverlayPill() {
        try {
            windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            if (windowManager == null) return;

            pillRoot = new LinearLayout(this);
            pillRoot.setOrientation(LinearLayout.VERTICAL);
            pillRoot.setBackground(HyperUiKit.roundBg(this, 0xCC111318, 14, 0.8f, 0x33FFFFFF));
            pillRoot.setPadding(
                    HyperUiKit.dp(this, 10),
                    HyperUiKit.dp(this, 6),
                    HyperUiKit.dp(this, 10),
                    HyperUiKit.dp(this, 6));
            // Keep opacity <= 0.8f for Android 12+ maximum obscuring opacity compliance
            pillRoot.setAlpha(0.78f);

            tvLinePrimary = new TextView(this);
            tvLinePrimary.setTextSize(11.5f);
            tvLinePrimary.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tvLinePrimary.setFontFeatureSettings("tnum");
            tvLinePrimary.setTextColor(Color.WHITE);
            tvLinePrimary.setText("-- Hz · FPS N/A · --°C");
            pillRoot.addView(tvLinePrimary);

            tvLineSecondary = new TextView(this);
            tvLineSecondary.setTextSize(10f);
            tvLineSecondary.setFontFeatureSettings("tnum");
            tvLineSecondary.setTextColor(0xFFB8C4D8);
            tvLineSecondary.setText("SmoothNya HUD");
            pillRoot.addView(tvLineSecondary);

            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            int lpFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    lpFlags,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = HyperUiKit.dp(this, 12);
            lp.y = HyperUiKit.dp(this, 42);
            lp.setTitle("SmoothNyaFpsOverlay");
            windowManager.addView(pillRoot, lp);
        } catch (Throwable ignored) {
            pillRoot = null;
        }
    }

    private void detachOverlayPill() {
        if (windowManager != null && pillRoot != null) {
            try {
                windowManager.removeViewImmediate(pillRoot);
            } catch (Throwable ignored) {}
        }
        pillRoot = null;
    }

    private void updateOverlayReadout() {
        if (tvLinePrimary == null || tvLineSecondary == null) return;
        try {
            String hzText = readDisplayHzText();
            PlatformRuntime rt = PlatformRuntime.getInstance(this);
            TelemetrySnapshot tel = rt.sampleTelemetryAndEvaluate(this);
            PlatformRuntime.EffectiveRuntimeState eff = rt.getEffectiveRuntimeState();

            String fpsText = TelemetrySnapshot.isAvailable(tel.getAppRealFps())
                    ? TelemetrySnapshot.formatMetric(tel.getAppRealFps(), "FPS")
                    : (TelemetrySnapshot.isAvailable(tel.getOutputFps())
                            ? TelemetrySnapshot.formatMetric(tel.getOutputFps(), "FPS")
                            : "FPS " + TelemetrySnapshot.NA);

            String frameMsText = TelemetrySnapshot.isAvailable(tel.getFrameTimeMs())
                    ? TelemetrySnapshot.formatMetric(tel.getFrameTimeMs(), "ms")
                    : TelemetrySnapshot.NA;

            String tempText;
            if (TelemetrySnapshot.isAvailable(tel.getBatteryTempC())) {
                tempText = TelemetrySnapshot.formatMetric(tel.getBatteryTempC(), "°C");
            } else if (TelemetrySnapshot.isAvailable(tel.getCpuTempC())) {
                tempText = "CPU " + TelemetrySnapshot.formatMetric(tel.getCpuTempC(), "°C");
            } else if (TelemetrySnapshot.isAvailable(tel.getAndroidThermalStatus())) {
                tempText = TelemetrySnapshot.formatThermalStatus(tel.getAndroidThermalStatus());
            } else {
                tempText = TelemetrySnapshot.NA;
            }

            tvLinePrimary.setText(hzText + " · " + fpsText + " (" + frameMsText + ") · " + tempText);

            String alg = eff.activeSrAlgorithm == SrAlgorithm.NATIVE_BYPASS
                    ? "Bypass"
                    : eff.activeSrAlgorithm.name();
            tvLineSecondary.setText(eff.activeBackendLabel + " · " + alg
                    + " · " + PlatformRuntime.formatGovernorTierZh(eff.governorTier));
        } catch (Throwable ignored) {}
    }

    private String readDisplayHzText() {
        try {
            DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            Display d = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
            if (d != null && d.getMode() != null) {
                return Math.round(d.getMode().getRefreshRate()) + " Hz";
            }
        } catch (Throwable ignored) {}
        return "-- Hz";
    }
}
