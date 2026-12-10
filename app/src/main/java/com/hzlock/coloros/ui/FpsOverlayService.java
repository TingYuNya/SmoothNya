package com.hzlock.coloros.ui;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.hzlock.coloros.DeviceProfile;
import com.hzlock.coloros.Prefs;
import com.hzlock.coloros.ShizukuBridge;
import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.ExecResult;
import com.hzlock.coloros.core.permission.PermissionBackend;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * High-responsiveness Real-Time Refresh Rate & Foreground FPS Engine, Floating HUD & Session Recorder.
 *
 * <ul>
 *   <li>Instant event-driven Display Refresh Rate via {@link DisplayManager.DisplayListener}
 *       reading live {@link Display#getRefreshRate()}.</li>
 *   <li>Ultra-responsive ~280ms sampling loop with a tight 450ms sliding hardware timestamp window
 *       over {@code dumpsys SurfaceFlinger --latency} (always displays real numeric FPS, e.g. 120 / 60 / 0 FPS,
 *       never stale text).</li>
 *   <li>Optional real-time sparkline curve right inside the top-center floating HUD pill.</li>
 *   <li>Background game/app session recording persisted cleanly to {@link FpsSessionStore}.</li>
 * </ul>
 */
public final class FpsOverlayService extends Service {

    private static final String ACTION_SYNC_STATE = "com.hzlock.coloros.action.FPS_SYNC";

    private static final long FPS_POLL_MS = 280L;
    private static final long LAYER_REFRESH_MS = 1200L;
    private static final long TEMP_POLL_MS = 2500L;
    private static final long SLIDING_WINDOW_NS = 500_000_000L;
    private static final long IDLE_CUTOFF_NS = 520_000_000L;
    private static final long CONTINUOUS_EDGE_TOLERANCE_NS = 120_000_000L;
    private static final int LIVE_RING_CAPACITY = 60;

    private static final Pattern TOP_PKG_PATTERN =
            Pattern.compile("(?:topResumedActivity|mResumedActivity|mCurrentFocus)=[^\\s]*\\s+([a-zA-Z0-9_\\.]+)/");
    private static final Pattern ACT_RECORD_PKG_PATTERN =
            Pattern.compile("u\\d+\\s+([a-zA-Z0-9_\\.]+)/");

    public interface TelemetryListener {
        void onSampleUpdated(FpsSessionStore.Sample latest, List<FpsSessionStore.Sample> liveWindow, boolean recording);
    }

    private static final Object DATA_LOCK = new Object();
    private static final Deque<FpsSessionStore.Sample> LIVE_RING = new ArrayDeque<>(LIVE_RING_CAPACITY);
    private static final List<FpsSessionStore.Sample> RECORDING_BUFFER = new ArrayList<>();
    private static final CopyOnWriteArrayList<TelemetryListener> LISTENERS = new CopyOnWriteArrayList<>();

    private static volatile boolean sOverlayWanted = false;
    private static volatile boolean sOverlayAttached = false;
    private static volatile boolean sRecording = false;
    private static volatile boolean sDashboardWatching = false;
    private static volatile long sRecordingStartMs = 0L;
    private static volatile FpsSessionStore.Sample sLatestSample = null;
    private static volatile FpsOverlayService sActiveService = null;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService probeExec;
    private DisplayManager displayManager;
    private WindowManager windowManager;

    private LinearLayout pillRoot;
    private View recDot;
    private TextView tvHz;
    private TextView tvFpsSep;
    private TextView tvFps;
    private TextView tvTempSep;
    private TextView tvTemp;
    private FpsChartView hudChart;

    private volatile float liveDisplayHz = 0f;
    private volatile float liveAppFps = -1f; // < 0 means no privileged FPS source; >= 0 is real numeric FPS
    private volatile boolean liveFpsSupported = false;
    private volatile float liveBatteryTempC = Float.NaN;

    private String cachedTopPkg = "";
    private String cachedLayerName = "";
    private long lastLayerResolveMs = 0L;
    private long lastTempSampleMs = 0L;
    private volatile boolean probeInFlight = false;

    private final DisplayManager.DisplayListener displayListener = new DisplayManager.DisplayListener() {
        @Override
        public void onDisplayAdded(int displayId) {
            refreshDisplayHzImmediately();
        }

        @Override
        public void onDisplayRemoved(int displayId) {
            refreshDisplayHzImmediately();
        }

        @Override
        public void onDisplayChanged(int displayId) {
            refreshDisplayHzImmediately();
        }
    };

    private final Runnable pollTicker = new Runnable() {
        @Override
        public void run() {
            if (!shouldStayAlive()) {
                stopSelf();
                return;
            }
            refreshDisplayHzImmediately();
            sampleBatteryTempIfDue();
            triggerSampleCycle();
            mainHandler.postDelayed(this, FPS_POLL_MS);
        }
    };

    // =========================================================================
    // Public Control API
    // =========================================================================

    public static boolean isRunning() {
        return sOverlayWanted && sOverlayAttached;
    }

    public static boolean isRecording() {
        return sRecording;
    }

    public static long getRecordingElapsedMs() {
        return sRecording && sRecordingStartMs > 0L
                ? Math.max(0L, System.currentTimeMillis() - sRecordingStartMs)
                : 0L;
    }

    public static FpsSessionStore.Sample getLatestSample() {
        return sLatestSample;
    }

    public static List<FpsSessionStore.Sample> getLiveRingSnapshot() {
        synchronized (DATA_LOCK) {
            return new ArrayList<>(LIVE_RING);
        }
    }

    public static List<FpsSessionStore.Sample> getRecordingBufferSnapshot() {
        synchronized (DATA_LOCK) {
            return new ArrayList<>(RECORDING_BUFFER);
        }
    }

    public static void addListener(TelemetryListener listener) {
        if (listener != null) {
            LISTENERS.addIfAbsent(listener);
        }
    }

    public static void removeListener(TelemetryListener listener) {
        if (listener != null) {
            LISTENERS.remove(listener);
        }
    }

    public static boolean start(Context ctx) {
        if (ctx == null || !Settings.canDrawOverlays(ctx)) {
            return false;
        }
        sOverlayWanted = true;
        return syncServiceState(ctx);
    }

    public static void stop(Context ctx) {
        sOverlayWanted = false;
        sOverlayAttached = false;
        if (ctx != null) {
            syncServiceState(ctx);
        }
    }

    public static void setDashboardWatching(Context ctx, boolean watching) {
        sDashboardWatching = watching;
        if (ctx != null) {
            syncServiceState(ctx);
        }
    }

    public static void applyHudPreferences(Context ctx) {
        FpsOverlayService svc = sActiveService;
        if (svc != null) {
            svc.mainHandler.post(svc::syncHudPreferencesUi);
        }
    }

    public static boolean startRecording(Context ctx) {
        if (ctx == null) return false;
        synchronized (DATA_LOCK) {
            RECORDING_BUFFER.clear();
        }
        sRecordingStartMs = System.currentTimeMillis();
        sRecording = true;
        return syncServiceState(ctx);
    }

    public static FpsSessionStore.SessionRecord stopRecordingAndSave(Context ctx) {
        List<FpsSessionStore.Sample> snapshot;
        synchronized (DATA_LOCK) {
            snapshot = new ArrayList<>(RECORDING_BUFFER);
            RECORDING_BUFFER.clear();
        }
        sRecording = false;
        sRecordingStartMs = 0L;
        if (ctx != null) {
            syncServiceState(ctx);
        }
        if (ctx == null || snapshot.isEmpty()) {
            return null;
        }
        try {
            File dir = FpsSessionStore.getSessionsDir(ctx);
            String dev = DeviceProfile.getDeviceDisplayName();
            return FpsSessionStore.saveSessionToDir(dir, dev, snapshot);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void stopEverything(Context ctx) {
        sOverlayWanted = false;
        sOverlayAttached = false;
        sRecording = false;
        sDashboardWatching = false;
        sRecordingStartMs = 0L;
        synchronized (DATA_LOCK) {
            RECORDING_BUFFER.clear();
        }
        if (ctx != null) {
            try {
                ctx.getApplicationContext().stopService(new Intent(ctx, FpsOverlayService.class));
            } catch (Throwable ignored) {}
        }
    }

    private static boolean shouldStayAlive() {
        return sOverlayWanted || sRecording || sDashboardWatching;
    }

    private static boolean syncServiceState(Context ctx) {
        try {
            Context appCtx = ctx.getApplicationContext();
            if (shouldStayAlive()) {
                Intent i = new Intent(appCtx, FpsOverlayService.class);
                i.setAction(ACTION_SYNC_STATE);
                appCtx.startService(i);
                return true;
            } else {
                appCtx.stopService(new Intent(appCtx, FpsOverlayService.class));
                return true;
            }
        } catch (Throwable ignored) {
            return false;
        }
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
        sActiveService = this;
        if (!shouldStayAlive()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (displayManager == null) {
            displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        }
        if (probeExec == null || probeExec.isShutdown()) {
            probeExec = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "smoothnya-fps-fastprobe");
                t.setDaemon(true);
                return t;
            });
        }

        if (sOverlayWanted) {
            if (Settings.canDrawOverlays(this)) {
                if (pillRoot == null) {
                    attachOverlayPill();
                }
                sOverlayAttached = (pillRoot != null);
                syncHudPreferencesUi();
            } else {
                sOverlayWanted = false;
                sOverlayAttached = false;
                detachOverlayPill();
            }
        } else {
            sOverlayAttached = false;
            detachOverlayPill();
        }

        if (!shouldStayAlive()) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (displayManager != null) {
            try {
                displayManager.unregisterDisplayListener(displayListener);
                displayManager.registerDisplayListener(displayListener, mainHandler);
            } catch (Throwable ignored) {}
        }
        mainHandler.removeCallbacks(pollTicker);
        mainHandler.post(pollTicker);
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        sActiveService = null;
        sOverlayAttached = false;
        mainHandler.removeCallbacks(pollTicker);
        if (displayManager != null) {
            try {
                displayManager.unregisterDisplayListener(displayListener);
            } catch (Throwable ignored) {}
        }
        if (probeExec != null) {
            probeExec.shutdownNow();
            probeExec = null;
        }
        detachOverlayPill();
        super.onDestroy();
    }

    // =========================================================================
    // Floating Capsule HUD (Top-Center, Numeric Only, Optional Live Sparkline)
    // =========================================================================

    private void attachOverlayPill() {
        try {
            windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            if (windowManager == null) return;

            pillRoot = new LinearLayout(this);
            pillRoot.setOrientation(LinearLayout.VERTICAL);
            pillRoot.setGravity(Gravity.CENTER_HORIZONTAL);
            pillRoot.setBackground(HyperUiKit.roundBg(this, 0xCC12141A, 15, 0.8f, 0x33FFFFFF));
            pillRoot.setPadding(
                    HyperUiKit.dp(this, 10),
                    HyperUiKit.dp(this, 5),
                    HyperUiKit.dp(this, 10),
                    HyperUiKit.dp(this, 5));
            // Android 12+ untrusted touch safety compliance (<= 0.80f)
            pillRoot.setAlpha(0.80f);

            LinearLayout metricsRow = new LinearLayout(this);
            metricsRow.setOrientation(LinearLayout.HORIZONTAL);
            metricsRow.setGravity(Gravity.CENTER_VERTICAL);

            recDot = new View(this);
            recDot.setBackground(HyperUiKit.roundBg(this, 0xFFEF4444, 4, 0f, 0));
            LinearLayout.LayoutParams rdLp = new LinearLayout.LayoutParams(
                    HyperUiKit.dp(this, 7), HyperUiKit.dp(this, 7));
            rdLp.rightMargin = HyperUiKit.dp(this, 6);
            recDot.setVisibility(View.GONE);
            metricsRow.addView(recDot, rdLp);

            tvHz = new TextView(this);
            tvHz.setTextSize(12.5f);
            tvHz.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvHz.setFontFeatureSettings("tnum");
            tvHz.setTextColor(0xFF34D399);
            tvHz.setText("-- Hz");
            metricsRow.addView(tvHz);

            tvFpsSep = createSeparatorView();
            tvFpsSep.setVisibility(View.GONE);
            metricsRow.addView(tvFpsSep);

            tvFps = new TextView(this);
            tvFps.setTextSize(12.5f);
            tvFps.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvFps.setFontFeatureSettings("tnum");
            tvFps.setTextColor(Color.WHITE);
            tvFps.setVisibility(View.GONE);
            metricsRow.addView(tvFps);

            tvTempSep = createSeparatorView();
            tvTempSep.setVisibility(View.GONE);
            metricsRow.addView(tvTempSep);

            tvTemp = new TextView(this);
            tvTemp.setTextSize(11.5f);
            tvTemp.setFontFeatureSettings("tnum");
            tvTemp.setTextColor(0xFFD1D5DB);
            tvTemp.setVisibility(View.GONE);
            metricsRow.addView(tvTemp);

            pillRoot.addView(metricsRow);

            hudChart = new FpsChartView(this, true);
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                    HyperUiKit.dp(this, 168), HyperUiKit.dp(this, 34));
            chLp.topMargin = HyperUiKit.dp(this, 4);
            hudChart.setVisibility(Prefs.isHudShowCurve(this) ? View.VISIBLE : View.GONE);
            pillRoot.addView(hudChart, chLp);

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
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.x = 0;
            lp.y = HyperUiKit.dp(this, 38);
            lp.setTitle("SmoothNyaFpsOverlay");
            windowManager.addView(pillRoot, lp);
        } catch (Throwable ignored) {
            pillRoot = null;
        }
    }

    private void syncHudPreferencesUi() {
        if (hudChart != null) {
            hudChart.setVisibility(Prefs.isHudShowCurve(this) ? View.VISIBLE : View.GONE);
        }
        renderPillOnMainThread();
    }

    private TextView createSeparatorView() {
        TextView sep = new TextView(this);
        sep.setText(" · ");
        sep.setTextSize(11.5f);
        sep.setTextColor(0x66FFFFFF);
        return sep;
    }

    private void detachOverlayPill() {
        if (windowManager != null && pillRoot != null) {
            try {
                windowManager.removeViewImmediate(pillRoot);
            } catch (Throwable ignored) {}
        }
        pillRoot = null;
        hudChart = null;
    }

    // =========================================================================
    // Fast 280ms Sampling Pipeline
    // =========================================================================

    private void refreshDisplayHzImmediately() {
        float hz = readLiveDisplayHz();
        if (hz > 0f) {
            liveDisplayHz = hz;
        }
        renderPillOnMainThread();
    }

    private float readLiveDisplayHz() {
        try {
            if (displayManager == null) {
                displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            }
            Display d = displayManager != null ? displayManager.getDisplay(Display.DEFAULT_DISPLAY) : null;
            if (d == null) return 0f;
            float live = d.getRefreshRate();
            if (live > 0.5f && live < 500f) {
                return live;
            }
            Display.Mode mode = d.getMode();
            if (mode != null && mode.getRefreshRate() > 0.5f) {
                return mode.getRefreshRate();
            }
        } catch (Throwable ignored) {}
        return 0f;
    }

    private void sampleBatteryTempIfDue() {
        long now = System.currentTimeMillis();
        if (now - lastTempSampleMs < TEMP_POLL_MS && !Float.isNaN(liveBatteryTempC)) {
            return;
        }
        lastTempSampleMs = now;
        try {
            Intent batt = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (batt != null) {
                int tenths = batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (tenths > -200 && tenths < 1200) {
                    liveBatteryTempC = tenths / 10.0f;
                }
            }
        } catch (Throwable ignored) {}
    }

    private void triggerSampleCycle() {
        if (probeInFlight || probeExec == null || probeExec.isShutdown()) {
            return;
        }
        if (!hasPrivilegedShellChannel()) {
            liveFpsSupported = false;
            liveAppFps = -1f;
            recordAndDispatchSample(System.currentTimeMillis(), "", liveDisplayHz, -1f, liveBatteryTempC);
            return;
        }
        probeInFlight = true;
        probeExec.execute(() -> {
            try {
                long nowMs = System.currentTimeMillis();
                if (cachedLayerName.isEmpty() || (nowMs - lastLayerResolveMs) >= LAYER_REFRESH_MS) {
                    resolveForegroundLayer();
                    lastLayerResolveMs = nowMs;
                }
                if (!cachedLayerName.isEmpty()) {
                    String latencyOut = runPrivilegedShell(
                            "dumpsys SurfaceFlinger --latency \"" + sanitizeShellArg(cachedLayerName) + "\"");
                    LatencySample sample = parseSurfaceFlingerLatency(
                            latencyOut, System.nanoTime(), liveDisplayHz);
                    if (sample.validHeader) {
                        if (sample.panelHz > 1f) {
                            liveDisplayHz = sample.panelHz;
                        }
                        liveFpsSupported = true;
                        liveAppFps = sample.fps;
                        if (sample.fps > 0.5f) {
                            try {
                                PlatformRuntime.getInstance(this).getFrameTimeWindow()
                                        .recordFrameDurationMs((float) (1000.0 / sample.fps));
                            } catch (Throwable ignored) {}
                        }
                    } else {
                        cachedLayerName = "";
                    }
                }
                recordAndDispatchSample(
                        System.currentTimeMillis(),
                        cachedTopPkg,
                        liveDisplayHz,
                        liveFpsSupported ? liveAppFps : -1f,
                        liveBatteryTempC);
            } catch (Throwable ignored) {
            } finally {
                probeInFlight = false;
            }
        });
    }

    private void recordAndDispatchSample(
            long tsMs, String pkg, float hz, float fps, float tempC) {
        FpsSessionStore.Sample s = new FpsSessionStore.Sample(tsMs, pkg, hz, fps, tempC);
        sLatestSample = s;
        List<FpsSessionStore.Sample> windowCopy;
        synchronized (DATA_LOCK) {
            while (LIVE_RING.size() >= LIVE_RING_CAPACITY) {
                LIVE_RING.removeFirst();
            }
            LIVE_RING.addLast(s);
            if (sRecording) {
                RECORDING_BUFFER.add(s);
            }
            windowCopy = new ArrayList<>(LIVE_RING);
        }
        mainHandler.post(() -> {
            renderPillOnMainThread();
            if (hudChart != null && hudChart.getVisibility() == View.VISIBLE) {
                int lineColor = (liveFpsSupported && liveAppFps >= 0f)
                        ? colorForRate(Math.round(liveAppFps))
                        : colorForRate(Math.round(liveDisplayHz));
                hudChart.applyTheme(true, lineColor);
                hudChart.setSamples(windowCopy, Math.max(60f, liveDisplayHz));
            }
            boolean rec = sRecording;
            for (TelemetryListener l : LISTENERS) {
                try {
                    l.onSampleUpdated(s, windowCopy, rec);
                } catch (Throwable ignored) {}
            }
        });
    }

    private boolean hasPrivilegedShellChannel() {
        try {
            BackendManager bm = PlatformRuntime.getInstance(this).getBackendManager();
            if (bm.isRootOptIn() && bm.isBackendOperational(BackendId.ROOT)) {
                return true;
            }
        } catch (Throwable ignored) {}
        return ShizukuBridge.isPermissionGranted();
    }

    private String runPrivilegedShell(String cmd) {
        try {
            BackendManager bm = PlatformRuntime.getInstance(this).getBackendManager();
            if (bm.isRootOptIn() && bm.isBackendOperational(BackendId.ROOT)) {
                PermissionBackend root = bm.getBackend(BackendId.ROOT);
                if (root != null) {
                    ExecResult res = root.executeShell(cmd, 1200L);
                    if (res != null && res.getStdout() != null && !res.getStdout().isEmpty()) {
                        return res.getStdout();
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (ShizukuBridge.isPermissionGranted()) {
            ShizukuBridge.ShellResult res = ShizukuBridge.runShellCommandWithOutputSync(cmd);
            if (res != null && res.stdout != null && !res.stdout.isEmpty()) {
                return res.stdout;
            }
        }
        return "";
    }

    private void resolveForegroundLayer() {
        String actOut = runPrivilegedShell(
                "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'");
        String pkg = extractPackageName(actOut);
        if (pkg.isEmpty()) {
            return;
        }
        if (!pkg.equals(cachedTopPkg) || cachedLayerName.isEmpty()) {
            cachedTopPkg = pkg;
            String layersOut = runPrivilegedShell(
                    "dumpsys SurfaceFlinger --list | grep -F \"" + sanitizeShellArg(pkg) + "\"");
            String picked = pickBestLayerForPackage(layersOut, pkg);
            if (!picked.isEmpty()) {
                cachedLayerName = picked;
            }
        }
    }

    private void renderPillOnMainThread() {
        if (tvHz == null || pillRoot == null) return;
        if (recDot != null) {
            recDot.setVisibility(sRecording ? View.VISIBLE : View.GONE);
        }

        int roundedHz = Math.round(liveDisplayHz);
        if (roundedHz > 0) {
            tvHz.setText(roundedHz + " Hz");
            tvHz.setTextColor(colorForRate(roundedHz));
        } else {
            tvHz.setText("-- Hz");
            tvHz.setTextColor(Color.WHITE);
        }

        // Always numeric FPS (e.g. 120 FPS / 60 FPS / 0 FPS) — never shows "静止"
        if (liveFpsSupported && liveAppFps >= 0f) {
            tvFpsSep.setVisibility(View.VISIBLE);
            tvFps.setVisibility(View.VISIBLE);
            int roundedFps = Math.max(0, Math.round(liveAppFps));
            tvFps.setText(roundedFps + " FPS");
            tvFps.setTextColor(roundedFps == 0 ? 0xFFB0B6C2 : colorForRate(roundedFps));
        } else {
            tvFpsSep.setVisibility(View.GONE);
            tvFps.setVisibility(View.GONE);
        }

        boolean showTemp = Prefs.isHudShowTemp(this) && !Float.isNaN(liveBatteryTempC);
        if (showTemp) {
            tvTempSep.setVisibility(View.VISIBLE);
            tvTemp.setVisibility(View.VISIBLE);
            tvTemp.setText(String.format(Locale.US, "%.0f°C", liveBatteryTempC));
            tvTemp.setTextColor(liveBatteryTempC >= 43.0f ? 0xFFF87171 : 0xFFD1D5DB);
        } else {
            tvTempSep.setVisibility(View.GONE);
            tvTemp.setVisibility(View.GONE);
        }
    }

    public static int colorForRate(int rate) {
        if (rate >= 115) return 0xFF34D399; // Crisp Emerald
        if (rate >= 85) return 0xFF38BDF8;  // Sky Cyan
        if (rate >= 55) return 0xFFFBBF24;  // Warm Amber
        if (rate <= 0) return 0xFF9CA3AF;   // Calm Neutral Gray for 0 FPS
        return 0xFFF87171;                  // Soft Coral
    }

    private static String sanitizeShellArg(String raw) {
        return raw.replace("\"", "").replace("`", "").replace("$", "").replace(";", "");
    }

    // =========================================================================
    // Pure-JVM Testable Parsers (Fast 450ms Sliding Window)
    // =========================================================================

    public static final class LatencySample {
        public final boolean validHeader;
        public final float panelHz;
        public final float fps;

        public LatencySample(boolean validHeader, float panelHz, float fps) {
            this.validHeader = validHeader;
            this.panelHz = panelHz;
            this.fps = fps;
        }
    }

    public static String extractPackageName(String dumpsysLine) {
        if (dumpsysLine == null || dumpsysLine.isEmpty()) return "";
        Matcher m1 = TOP_PKG_PATTERN.matcher(dumpsysLine);
        if (m1.find()) return m1.group(1);
        Matcher m2 = ACT_RECORD_PKG_PATTERN.matcher(dumpsysLine);
        if (m2.find()) return m2.group(1);
        return "";
    }

    public static String pickBestLayerForPackage(String sfListOutput, String packageName) {
        if (sfListOutput == null || sfListOutput.isEmpty() || packageName == null || packageName.isEmpty()) {
            return "";
        }
        String bestSurfaceView = "";
        String bestVri = "";
        String bestLegacy = "";
        String[] lines = sfListOutput.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || !line.contains(packageName)) continue;
            if (line.contains("InputSink") || line.contains("ActivityRecord{")
                    || line.contains("Background for") || line.contains("Bounds for")) {
                continue;
            }
            String candidate = unwrapRequestedLayerName(line);
            if (candidate.isEmpty() || !candidate.contains(packageName)) continue;

            if (candidate.contains("SurfaceView[") && candidate.contains("(BLAST)")) {
                return candidate;
            }
            if (candidate.contains("SurfaceView[") && bestSurfaceView.isEmpty()) {
                bestSurfaceView = candidate;
            } else if (candidate.startsWith("VRI-" + packageName + "/")) {
                bestVri = candidate;
            } else if (candidate.contains(packageName + "/")) {
                bestLegacy = candidate;
            }
        }
        if (!bestSurfaceView.isEmpty()) return bestSurfaceView;
        if (!bestVri.isEmpty()) return bestVri;
        return bestLegacy;
    }

    private static String unwrapRequestedLayerName(String line) {
        String s = line;
        if (s.startsWith("RequestedLayerState{")) {
            s = s.substring("RequestedLayerState{".length());
            int pIdx = s.indexOf(" parentId=");
            if (pIdx > 0) {
                s = s.substring(0, pIdx);
            } else if (s.endsWith("}")) {
                s = s.substring(0, s.length() - 1);
            }
        }
        return s.trim();
    }

    /**
     * Computes snappy real-time foreground FPS using a tight 450ms sliding hardware timestamp window.
     * Drops cleanly to {@code 0f} within 520ms when rendering halts, avoiding 1s+ ghost latency.
     */
    public static LatencySample parseSurfaceFlingerLatency(String rawOutput, long nowNs, float fallbackDisplayHz) {
        if (rawOutput == null || rawOutput.trim().isEmpty()) {
            return new LatencySample(false, 0f, -1f);
        }
        String[] lines = rawOutput.split("\\r?\\n");
        long periodNs = -1L;
        List<Long> presentTimes = new ArrayList<>(128);
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (periodNs < 0L) {
                try {
                    long parsed = Long.parseLong(line);
                    if (parsed > 1_000_000L && parsed < 100_000_000L) {
                        periodNs = parsed;
                        continue;
                    }
                } catch (NumberFormatException ignored) {
                    return new LatencySample(false, 0f, -1f);
                }
            }
            String[] cols = line.split("\\s+");
            if (cols.length >= 2) {
                try {
                    long actualPresent = Long.parseLong(cols[1]);
                    if (actualPresent > 0L && actualPresent < Long.MAX_VALUE - 10_000L) {
                        presentTimes.add(actualPresent);
                    }
                } catch (NumberFormatException ignored) {}
            }
        }
        if (periodNs <= 0L) {
            return new LatencySample(false, 0f, -1f);
        }
        float panelHz = (float) (1_000_000_000.0 / periodNs);
        if (presentTimes.isEmpty()) {
            return new LatencySample(true, panelHz, 0f);
        }

        long latest = presentTimes.get(presentTimes.size() - 1);
        long refNow = Math.max(nowNs, latest);
        if ((refNow - latest) > IDLE_CUTOFF_NS) {
            return new LatencySample(true, panelHz, 0f);
        }

        long windowStart = refNow - SLIDING_WINDOW_NS;
        long firstInWin = -1L;
        long lastInWin = -1L;
        int count = 0;
        for (long ts : presentTimes) {
            if (ts >= windowStart && ts <= refNow) {
                if (firstInWin < 0L) firstInWin = ts;
                lastInWin = ts;
                count++;
            }
        }
        if (count == 0) {
            return new LatencySample(true, panelHz, 0f);
        }

        float fps;
        long spanNs = lastInWin - firstInWin;
        boolean coversLeadingEdge = (firstInWin - windowStart) <= CONTINUOUS_EDGE_TOLERANCE_NS;
        boolean coversTrailingEdge = (refNow - lastInWin) <= CONTINUOUS_EDGE_TOLERANCE_NS;
        if (count >= 4 && coversLeadingEdge && coversTrailingEdge && spanNs >= 150_000_000L) {
            // Continuous rendering across the full 500ms window: exact inter-frame cadence (no quantization jitter)
            fps = (float) (((count - 1) * 1_000_000_000.0) / spanNs);
        } else {
            // Sparse UI updates, bursts, or deceleration: true frame count over window (never inflates 2 frames to 120 FPS)
            fps = (float) ((count * 1_000_000_000.0) / SLIDING_WINDOW_NS);
        }

        float ceiling = Math.max(panelHz, fallbackDisplayHz > 0f ? fallbackDisplayHz : 120f) + 2f;
        fps = Math.max(0f, Math.min(fps, ceiling));
        return new LatencySample(true, panelHz, fps);
    }
}
