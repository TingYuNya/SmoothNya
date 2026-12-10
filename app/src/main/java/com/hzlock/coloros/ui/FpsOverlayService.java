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
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.hzlock.coloros.ShizukuBridge;
import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.ExecResult;
import com.hzlock.coloros.core.permission.PermissionBackend;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Developer-Options-grade floating Refresh Rate & Real Foreground FPS HUD.
 *
 * <p>Design goals:
 * <ul>
 *   <li>Instant event-driven Display Refresh Rate via {@link DisplayManager.DisplayListener}
 *       reading live {@link Display#getRefreshRate()} (reflects LTPO / VRR render rate on API 30+).</li>
 *   <li>True hardware-composited foreground app/game FPS via {@code dumpsys SurfaceFlinger --latency}
 *       on a background thread whenever Shizuku or Root is authorized (zero fake numbers).</li>
 *   <li>Ultra-compact, single-row color-coded pill without debug jargon, strictly obeying
 *       Android 12+ untrusted touch safety ({@code FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE}, alpha <= 0.80).</li>
 * </ul>
 */
public final class FpsOverlayService extends Service {

    private static volatile boolean sRunning = false;

    private static final long FPS_POLL_MS = 650L;
    private static final long LAYER_REFRESH_MS = 1800L;
    private static final long TEMP_POLL_MS = 3000L;
    private static final long STATIC_IDLE_THRESHOLD_NS = 1_250_000_000L;

    private static final Pattern TOP_PKG_PATTERN =
            Pattern.compile("(?:topResumedActivity|mResumedActivity|mCurrentFocus)=[^\\s]*\\s+([a-zA-Z0-9_\\.]+)/");
    private static final Pattern ACT_RECORD_PKG_PATTERN =
            Pattern.compile("u\\d+\\s+([a-zA-Z0-9_\\.]+)/");

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService probeExec;
    private DisplayManager displayManager;
    private WindowManager windowManager;

    private LinearLayout pillRoot;
    private TextView tvHz;
    private TextView tvFpsSep;
    private TextView tvFps;
    private TextView tvTempSep;
    private TextView tvTemp;

    private volatile float liveDisplayHz = 0f;
    private volatile float liveAppFps = -1f; // < 0 means unavailable (no privileged backend); 0 means static screen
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
            if (!sRunning) return;
            refreshDisplayHzImmediately();
            sampleBatteryTempIfDue();
            triggerPrivilegedFpsProbe();
            mainHandler.postDelayed(this, FPS_POLL_MS);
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
        if (displayManager == null) {
            displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
        }
        if (probeExec == null || probeExec.isShutdown()) {
            probeExec = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "smoothnya-fps-probe");
                t.setDaemon(true);
                return t;
            });
        }
        if (pillRoot == null) {
            attachOverlayPill();
        }
        sRunning = (pillRoot != null);
        if (sRunning) {
            if (displayManager != null) {
                try {
                    displayManager.unregisterDisplayListener(displayListener);
                    displayManager.registerDisplayListener(displayListener, mainHandler);
                } catch (Throwable ignored) {}
            }
            mainHandler.removeCallbacks(pollTicker);
            mainHandler.post(pollTicker);
        } else {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        sRunning = false;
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

    private void attachOverlayPill() {
        try {
            windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            if (windowManager == null) return;

            pillRoot = new LinearLayout(this);
            pillRoot.setOrientation(LinearLayout.HORIZONTAL);
            pillRoot.setGravity(Gravity.CENTER_VERTICAL);
            pillRoot.setBackground(HyperUiKit.roundBg(this, 0xCC12141A, 16, 0.8f, 0x33FFFFFF));
            pillRoot.setPadding(
                    HyperUiKit.dp(this, 10),
                    HyperUiKit.dp(this, 5),
                    HyperUiKit.dp(this, 10),
                    HyperUiKit.dp(this, 5));
            // Android 12+ maximum obscuring opacity compliance (<= 0.8f)
            pillRoot.setAlpha(0.80f);

            tvHz = new TextView(this);
            tvHz.setTextSize(13f);
            tvHz.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tvHz.setFontFeatureSettings("tnum");
            tvHz.setTextColor(0xFF34D399);
            tvHz.setText("-- Hz");
            pillRoot.addView(tvHz);

            tvFpsSep = createSeparatorView();
            tvFpsSep.setVisibility(LinearLayout.GONE);
            pillRoot.addView(tvFpsSep);

            tvFps = new TextView(this);
            tvFps.setTextSize(12.5f);
            tvFps.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tvFps.setFontFeatureSettings("tnum");
            tvFps.setTextColor(Color.WHITE);
            tvFps.setVisibility(LinearLayout.GONE);
            pillRoot.addView(tvFps);

            tvTempSep = createSeparatorView();
            tvTempSep.setVisibility(LinearLayout.GONE);
            pillRoot.addView(tvTempSep);

            tvTemp = new TextView(this);
            tvTemp.setTextSize(11.5f);
            tvTemp.setFontFeatureSettings("tnum");
            tvTemp.setTextColor(0xFFD1D5DB);
            tvTemp.setVisibility(LinearLayout.GONE);
            pillRoot.addView(tvTemp);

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
    }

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
            // Display.getRefreshRate() reflects live renderFrameRate on API 30+ (unlike static Mode peak)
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

    private void triggerPrivilegedFpsProbe() {
        if (probeInFlight || probeExec == null || probeExec.isShutdown()) {
            return;
        }
        if (!hasPrivilegedShellChannel()) {
            if (liveFpsSupported) {
                liveFpsSupported = false;
                liveAppFps = -1f;
                mainHandler.post(this::renderPillOnMainThread);
            }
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
                        // Layer likely destroyed or recreated -> re-resolve on next tick
                        cachedLayerName = "";
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                probeInFlight = false;
                if (sRunning) {
                    mainHandler.post(this::renderPillOnMainThread);
                }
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
                    ExecResult res = root.executeShell(cmd, 1500L);
                    if (res != null && res.isOk() && res.getStdout() != null) {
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
        int roundedHz = Math.round(liveDisplayHz);
        if (roundedHz > 0) {
            tvHz.setText(roundedHz + " Hz");
            tvHz.setTextColor(colorForRate(roundedHz));
        } else {
            tvHz.setText("-- Hz");
            tvHz.setTextColor(Color.WHITE);
        }

        if (liveFpsSupported && liveAppFps >= 0f) {
            tvFpsSep.setVisibility(LinearLayout.VISIBLE);
            tvFps.setVisibility(LinearLayout.VISIBLE);
            int roundedFps = Math.round(liveAppFps);
            if (roundedFps <= 0) {
                tvFps.setText("静止");
                tvFps.setTextColor(0xFF9CA3AF);
            } else {
                tvFps.setText(roundedFps + " FPS");
                tvFps.setTextColor(colorForRate(roundedFps));
            }
        } else {
            tvFpsSep.setVisibility(LinearLayout.GONE);
            tvFps.setVisibility(LinearLayout.GONE);
        }

        if (!Float.isNaN(liveBatteryTempC)) {
            tvTempSep.setVisibility(LinearLayout.VISIBLE);
            tvTemp.setVisibility(LinearLayout.VISIBLE);
            tvTemp.setText(String.format(Locale.US, "%.0f°C", liveBatteryTempC));
            tvTemp.setTextColor(liveBatteryTempC >= 43.0f ? 0xFFF87171 : 0xFFD1D5DB);
        } else {
            tvTempSep.setVisibility(LinearLayout.GONE);
            tvTemp.setVisibility(LinearLayout.GONE);
        }
    }

    private static int colorForRate(int rate) {
        if (rate >= 115) return 0xFF34D399; // Crisp Emerald
        if (rate >= 85) return 0xFF38BDF8;  // Sky Cyan
        if (rate >= 55) return 0xFFFBBF24;  // Warm Amber
        return 0xFFF87171;                  // Soft Coral
    }

    private static String sanitizeShellArg(String raw) {
        return raw.replace("\"", "").replace("`", "").replace("$", "").replace(";", "");
    }

    // -------------------------------------------------------------------------
    // Pure-JVM Testable Parsers (SurfaceFlinger --list & --latency)
    // -------------------------------------------------------------------------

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

    /**
     * Selects the best rendering BufferLayer for a foreground package from
     * {@code dumpsys SurfaceFlinger --list}, supporting Android 9–17 formats
     * (including Android 17 {@code RequestedLayerState{...}} and {@code VRI-...} wrappers).
     */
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
                return candidate; // Highest priority: live game / video BLAST SurfaceView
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
     * Computes real live foreground FPS from {@code dumpsys SurfaceFlinger --latency <layer>} output.
     * Uses exact hardware {@code actualPresentTimeNs} timestamps over the trailing 1-second window.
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
        if ((refNow - latest) > STATIC_IDLE_THRESHOLD_NS) {
            return new LatencySample(true, panelHz, 0f);
        }

        long windowStart = refNow - 1_000_000_000L;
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
        if (count == 1) {
            return new LatencySample(true, panelHz, 1f);
        }

        long spanNs = lastInWin - firstInWin;
        float fps;
        if (spanNs >= 250_000_000L) {
            // Accurate instantaneous frame cadence across active frames in the trailing 1s window
            fps = (float) (((count - 1) * 1_000_000_000.0) / spanNs);
            // If frames stopped midway in the 1s window, don't overestimate past actual count
            if ((refNow - lastInWin) > 250_000_000L) {
                fps = Math.min(fps, count);
            }
        } else {
            fps = count;
        }
        float ceiling = Math.max(panelHz, fallbackDisplayHz > 0f ? fallbackDisplayHz : 120f) + 2f;
        fps = Math.max(0f, Math.min(fps, ceiling));
        return new LatencySample(true, panelHz, fps);
    }
}
