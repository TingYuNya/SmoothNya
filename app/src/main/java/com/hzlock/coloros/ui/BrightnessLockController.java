package com.hzlock.coloros.ui;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import com.hzlock.coloros.Prefs;
import com.hzlock.coloros.ShizukuBridge;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-layer cross-OEM screen brightness lock controller.
 *
 * <p>Solves the real reasons Android & ColorOS secretly dim brightness even after manual locking:
 * <ol>
 *   <li>Cross-OEM hardware scale calibration (255 vs ColorOS/HyperOS/OriginOS 4095 / 8191 / 16383)
 *       plus normalized {@code screen_brightness_float} writes so ColorOS panels are never under-driven.</li>
 *   <li>Persistent snapshot of original auto-brightness mode, brightness value, and Extra Dim state,
 *       faithfully restored on unlock or one-tap reset.</li>
 *   <li>Optional privileged reinforcement via already-authorized Shizuku or opt-in Root using AOSP
 *       {@code cmd display set-brightness <float>} (zero silent escalation).</li>
 *   <li>Honest read-only detection of hardware thermal brightness capping ({@code brightnessCap})
 *       without ever disabling system thermal safety.</li>
 * </ol>
 */
public final class BrightnessLockController {

    public static final float MIN_SAFE_BRIGHTNESS = 0.05f;
    public static final float MAX_BRIGHTNESS = 1.00f;
    public static final float DRIFT_TOLERANCE = 0.015f;
    public static final String KEY_SCREEN_BRIGHTNESS_FLOAT = "screen_brightness_float";
    public static final String KEY_REDUCE_BRIGHT_COLORS = "reduce_bright_colors_activated";

    private static final int[] STANDARD_PANEL_MAXIMA = new int[]{255, 1023, 2047, 4095, 8191, 16383};
    private static final Pattern PAT_BRIGHTNESS_CAP = Pattern.compile(
            "(?:m?brightnessCap|brightness_cap)\\s*[:=]\\s*([0-9]+(?:\\.[0-9]+)?)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PAT_THERMAL_REASON = Pattern.compile(
            "(?:thermal|throttl|hbm_limit|temperature)",
            Pattern.CASE_INSENSITIVE);

    private BrightnessLockController() {}

    public static final class BrightnessRange {
        public final int minInt;
        public final int maxInt;

        public BrightnessRange(int minInt, int maxInt) {
            this.minInt = Math.max(1, minInt);
            this.maxInt = Math.max(this.minInt + 1, maxInt);
        }
    }

    public static final class DriftStatus {
        public final boolean autoModeReEnabled;
        public final boolean extraDimEnabled;
        public final float currentFloat;
        public final boolean drifted;
        public final boolean dimmedLower;

        public DriftStatus(
                boolean autoModeReEnabled,
                boolean extraDimEnabled,
                float currentFloat,
                boolean drifted,
                boolean dimmedLower) {
            this.autoModeReEnabled = autoModeReEnabled;
            this.extraDimEnabled = extraDimEnabled;
            this.currentFloat = currentFloat;
            this.drifted = drifted;
            this.dimmedLower = dimmedLower;
        }
    }

    public static final class ApplyOutcome {
        public final boolean ok;
        public final boolean wroteSystemSettings;
        public final boolean reinforcedPrivileged;
        public final int scaledInt;
        public final int maxInt;
        public final String channelSummary;

        public ApplyOutcome(
                boolean ok,
                boolean wroteSystemSettings,
                boolean reinforcedPrivileged,
                int scaledInt,
                int maxInt,
                String channelSummary) {
            this.ok = ok;
            this.wroteSystemSettings = wroteSystemSettings;
            this.reinforcedPrivileged = reinforcedPrivileged;
            this.scaledInt = scaledInt;
            this.maxInt = maxInt;
            this.channelSummary = channelSummary;
        }
    }

    public static final class ThermalCapInfo {
        public final boolean active;
        public final float capFloat;

        public ThermalCapInfo(boolean active, float capFloat) {
            this.active = active;
            this.capFloat = capFloat;
        }

        public static ThermalCapInfo none() {
            return new ThermalCapInfo(false, Float.NaN);
        }
    }

    // =========================================================================
    // Pure Math & Parsing Helpers (Unit-Tested on JVM)
    // =========================================================================

    public static float clampTargetFloat(float raw) {
        if (!Float.isFinite(raw)) {
            return 0.70f;
        }
        return Math.max(MIN_SAFE_BRIGHTNESS, Math.min(MAX_BRIGHTNESS, raw));
    }

    public static int floatToPercent(float normalized) {
        return Math.round(clampTargetFloat(normalized) * 100f);
    }

    public static float percentToFloat(int percent) {
        int clamped = Math.max(Math.round(MIN_SAFE_BRIGHTNESS * 100f), Math.min(100, percent));
        return clamped / 100f;
    }

    /**
     * Infers the true OEM integer brightness ceiling (255 / 1023 / 2047 / 4095 / 8191 / 16383)
     * by combining framework config, observed integer brightness, and normalized float brightness.
     */
    public static int inferMaxBrightnessInt(int configMax, int observedInt, float observedFloat) {
        int resolved = configMax > 0 ? configMax : 255;

        if (Float.isFinite(observedFloat)
                && observedFloat >= 0.05f
                && observedFloat <= 1.0f
                && observedInt > 0) {
            int estimated = Math.round(observedInt / observedFloat);
            if (estimated > Math.round(resolved * 1.15f)) {
                resolved = snapToPanelCeiling(estimated);
            }
        }

        if (observedInt > resolved) {
            resolved = snapToPanelCeiling(observedInt);
        }
        return Math.max(255, resolved);
    }

    private static int snapToPanelCeiling(int value) {
        for (int ceiling : STANDARD_PANEL_MAXIMA) {
            if (value <= ceiling + Math.max(8, ceiling / 40)) {
                return ceiling;
            }
        }
        return value;
    }

    public static int floatToScaledInt(float normalized, int minInt, int maxInt) {
        float c = clampTargetFloat(normalized);
        int lo = Math.max(1, minInt);
        int hi = Math.max(lo + 1, maxInt);
        int scaled = Math.round(lo + (hi - lo) * c);
        return Math.max(lo, Math.min(hi, scaled));
    }

    public static float scaledIntToFloat(int rawInt, int minInt, int maxInt) {
        int lo = Math.max(0, minInt);
        int hi = Math.max(lo + 1, maxInt);
        if (rawInt <= lo) {
            return MIN_SAFE_BRIGHTNESS;
        }
        float ratio = (rawInt - lo) / (float) (hi - lo);
        return Math.max(0.0f, Math.min(1.0f, ratio));
    }

    public static boolean isSignificantDrift(float currentFloat, float targetFloat) {
        if (!Float.isFinite(currentFloat) || currentFloat < 0f) {
            return false;
        }
        float clampedTarget = clampTargetFloat(targetFloat);
        return Math.abs(currentFloat - clampedTarget) > DRIFT_TOLERANCE;
    }

    public static boolean isDimmedBelowTarget(float currentFloat, float targetFloat) {
        if (!Float.isFinite(currentFloat) || currentFloat < 0f) {
            return false;
        }
        float clampedTarget = clampTargetFloat(targetFloat);
        return (clampedTarget - currentFloat) > DRIFT_TOLERANCE;
    }

    /**
     * Parses read-only {@code dumpsys display} output to detect whether system hardware thermal
     * throttling is currently imposing a brightness cap below the user's locked target.
     */
    public static ThermalCapInfo parseThermalCapFromDumpsys(String dumpsysOutput, float targetFloat) {
        if (dumpsysOutput == null || dumpsysOutput.trim().isEmpty()) {
            return ThermalCapInfo.none();
        }
        float minCap = Float.NaN;
        boolean mentionsThermal = PAT_THERMAL_REASON.matcher(dumpsysOutput).find();
        Matcher m = PAT_BRIGHTNESS_CAP.matcher(dumpsysOutput);
        while (m.find()) {
            try {
                float cap = Float.parseFloat(m.group(1));
                if (Float.isFinite(cap) && cap > 0.01f && cap < 0.995f) {
                    if (Float.isNaN(minCap) || cap < minCap) {
                        minCap = cap;
                    }
                }
            } catch (Throwable ignored) {}
        }
        if (Float.isNaN(minCap)) {
            return ThermalCapInfo.none();
        }
        float clampedTarget = clampTargetFloat(targetFloat);
        boolean activelyCapping = (minCap < clampedTarget - 0.03f) && (mentionsThermal || minCap < 0.95f);
        return activelyCapping ? new ThermalCapInfo(true, minCap) : ThermalCapInfo.none();
    }

    // =========================================================================
    // Android System Integration
    // =========================================================================

    public static boolean canWriteSystemSettings(Context ctx) {
        if (ctx == null) return false;
        try {
            return Settings.System.canWrite(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean hasWriteSecureSettings(Context ctx) {
        if (ctx == null) return false;
        try {
            return ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean hasPrivilegedShell(Context ctx) {
        if (ShizukuBridge.isPermissionGranted()) {
            return true;
        }
        return ctx != null && Prefs.isRootAuthEnabled(ctx);
    }

    public static BrightnessRange detectBrightnessRange(Context ctx) {
        int configMin = 1;
        int configMax = 255;

        try {
            Resources sysRes = Resources.getSystem();
            int minId = sysRes.getIdentifier("config_screenBrightnessSettingMinimum", "integer", "android");
            if (minId != 0) {
                int v = sysRes.getInteger(minId);
                if (v >= 0 && v < 1000) configMin = Math.max(1, v);
            }
            int maxId = sysRes.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android");
            if (maxId != 0) {
                int v = sysRes.getInteger(maxId);
                if (v >= 255) configMax = v;
            }
        } catch (Throwable ignored) {}

        if (ctx != null) {
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    try {
                        Method mMax = PowerManager.class.getMethod("getMaximumScreenBrightnessSetting");
                        Object r = mMax.invoke(pm);
                        if (r instanceof Integer && (Integer) r >= 255) {
                            configMax = Math.max(configMax, (Integer) r);
                        }
                    } catch (Throwable ignored) {}
                    try {
                        Method mMin = PowerManager.class.getMethod("getMinimumScreenBrightnessSetting");
                        Object r = mMin.invoke(pm);
                        if (r instanceof Integer && (Integer) r >= 0) {
                            configMin = Math.max(1, (Integer) r);
                        }
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
        }

        int observedInt = -1;
        float observedFloat = Float.NaN;
        if (ctx != null) {
            ContentResolver cr = ctx.getContentResolver();
            try {
                observedInt = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
            } catch (Throwable ignored) {}
            try {
                observedFloat = Settings.System.getFloat(cr, KEY_SCREEN_BRIGHTNESS_FLOAT, Float.NaN);
            } catch (Throwable ignored) {}
        }

        int finalMax = inferMaxBrightnessInt(configMax, observedInt, observedFloat);
        return new BrightnessRange(configMin, finalMax);
    }

    public static float readCurrentNormalizedBrightness(Context ctx) {
        if (ctx == null) return 0.70f;
        ContentResolver cr = ctx.getContentResolver();
        try {
            float f = Settings.System.getFloat(cr, KEY_SCREEN_BRIGHTNESS_FLOAT, Float.NaN);
            if (Float.isFinite(f) && f >= 0.0f && f <= 1.0f) {
                return Math.max(MIN_SAFE_BRIGHTNESS, f);
            }
        } catch (Throwable ignored) {}

        try {
            int rawInt = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
            if (rawInt >= 0) {
                BrightnessRange range = detectBrightnessRange(ctx);
                return clampTargetFloat(scaledIntToFloat(rawInt, range.minInt, range.maxInt));
            }
        } catch (Throwable ignored) {}
        return 0.70f;
    }

    public static DriftStatus checkSystemDrift(Context ctx, float targetFloat) {
        if (ctx == null) {
            return new DriftStatus(false, false, Float.NaN, false, false);
        }
        ContentResolver cr = ctx.getContentResolver();
        int mode = Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL;
        try {
            mode = Settings.System.getInt(
                    cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        } catch (Throwable ignored) {}
        boolean autoMode = (mode != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);

        int extraDim = 0;
        try {
            extraDim = Settings.Secure.getInt(cr, KEY_REDUCE_BRIGHT_COLORS, 0);
        } catch (Throwable ignored) {}
        boolean extraDimOn = (extraDim == 1);

        float curFloat = Float.NaN;
        try {
            float f = Settings.System.getFloat(cr, KEY_SCREEN_BRIGHTNESS_FLOAT, Float.NaN);
            if (Float.isFinite(f) && f >= 0.0f && f <= 1.0f) {
                curFloat = f;
            }
        } catch (Throwable ignored) {}
        if (Float.isNaN(curFloat)) {
            try {
                int raw = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
                if (raw >= 0) {
                    BrightnessRange range = detectBrightnessRange(ctx);
                    curFloat = scaledIntToFloat(raw, range.minInt, range.maxInt);
                }
            } catch (Throwable ignored) {}
        }

        boolean valueDrifted = isSignificantDrift(curFloat, targetFloat);
        boolean dimmedLower = autoMode || extraDimOn || isDimmedBelowTarget(curFloat, targetFloat);
        return new DriftStatus(autoMode, extraDimOn, curFloat, autoMode || extraDimOn || valueDrifted, dimmedLower);
    }

    /**
     * Snapshots the user's pre-lock brightness mode, value, and Extra Dim state once.
     */
    public static void snapshotOriginalIfNeeded(Context ctx) {
        if (ctx == null || Prefs.hasBrightnessSnapshot(ctx)) {
            return;
        }
        ContentResolver cr = ctx.getContentResolver();
        int origMode = Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        int origInt = -1;
        float origFloat = Float.NaN;
        int origExtraDim = -1;
        try {
            origMode = Settings.System.getInt(
                    cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
        } catch (Throwable ignored) {}
        try {
            origInt = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
        } catch (Throwable ignored) {}
        try {
            origFloat = Settings.System.getFloat(cr, KEY_SCREEN_BRIGHTNESS_FLOAT, Float.NaN);
        } catch (Throwable ignored) {}
        try {
            origExtraDim = Settings.Secure.getInt(cr, KEY_REDUCE_BRIGHT_COLORS, -1);
        } catch (Throwable ignored) {}

        Prefs.saveBrightnessSnapshot(ctx, origMode, origInt, origFloat, origExtraDim);
    }

    /**
     * Enforces locked brightness through standard {@code WRITE_SETTINGS} first, plus optional
     * {@code WRITE_SECURE_SETTINGS} Extra-Dim guard and optional privileged {@code cmd display}
     * reinforcement when Shizuku or opt-in Root is already authorized.
     */
    public static ApplyOutcome applyLockedBrightness(
            Context ctx, float targetFloat, boolean allowPrivilegedReinforce) {
        if (ctx == null) {
            return new ApplyOutcome(false, false, false, 0, 255, "未初始化");
        }
        float clamped = clampTargetFloat(targetFloat);
        BrightnessRange range = detectBrightnessRange(ctx);
        int scaledInt = floatToScaledInt(clamped, range.minInt, range.maxInt);
        ContentResolver cr = ctx.getContentResolver();

        boolean wroteSys = false;
        if (canWriteSystemSettings(ctx)) {
            try {
                Settings.System.putInt(
                        cr,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, scaledInt);
                wroteSys = true;
            } catch (Throwable ignored) {}
            try {
                Settings.System.putFloat(cr, KEY_SCREEN_BRIGHTNESS_FLOAT, clamped);
            } catch (Throwable ignored) {
                // Some OEMs restrict writing screen_brightness_float from normal apps; integer write still holds.
            }
        }

        // Disable Extra Dim ("极暗") if active and we already hold WRITE_SECURE_SETTINGS
        boolean extraDimActive = false;
        try {
            extraDimActive = Settings.Secure.getInt(cr, KEY_REDUCE_BRIGHT_COLORS, 0) == 1;
        } catch (Throwable ignored) {}
        if (extraDimActive && hasWriteSecureSettings(ctx)) {
            try {
                Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_COLORS, 0);
                extraDimActive = false;
            } catch (Throwable ignored) {}
        }

        boolean privOk = false;
        if (allowPrivilegedReinforce && hasPrivilegedShell(ctx)) {
            String fStr = String.format(Locale.US, "%.4f", clamped);
            StringBuilder cmd = new StringBuilder();
            cmd.append("settings put system screen_brightness_mode 0; ");
            cmd.append("settings put system screen_brightness ").append(scaledInt).append("; ");
            cmd.append("settings put system screen_brightness_float ").append(fStr).append("; ");
            if (extraDimActive) {
                cmd.append("settings put secure reduce_bright_colors_activated 0; ");
            }
            if (Build.VERSION.SDK_INT >= 30) {
                cmd.append("cmd display set-brightness ").append(fStr);
            }
            privOk = runPrivilegedCommandQuiet(ctx, cmd.toString());
        }

        StringBuilder ch = new StringBuilder();
        if (wroteSys) ch.append("系统设置监听");
        if (Settings.canDrawOverlays(ctx)) {
            if (ch.length() > 0) ch.append(" + ");
            ch.append("悬浮窗防应用降亮");
        }
        if (privOk || hasPrivilegedShell(ctx)) {
            if (ch.length() > 0) ch.append(" + ");
            ch.append(ShizukuBridge.isPermissionGranted() ? "Shizuku 底层加固" : "Root 底层加固");
        }
        if (ch.length() == 0) {
            ch.append("待授予修改系统设置权限");
        }

        return new ApplyOutcome(
                wroteSys || privOk,
                wroteSys,
                privOk,
                scaledInt,
                range.maxInt,
                ch.toString());
    }

    /**
     * Faithfully restores the user's pre-lock brightness mode, level, and Extra Dim state.
     */
    public static void restoreOriginalAndClearSnapshot(Context ctx) {
        if (ctx == null) return;
        if (!Prefs.hasBrightnessSnapshot(ctx)) {
            return;
        }
        int origMode = Prefs.getBrightnessOrigMode(ctx);
        int origInt = Prefs.getBrightnessOrigInt(ctx);
        float origFloat = Prefs.getBrightnessOrigFloat(ctx);
        int origExtraDim = Prefs.getBrightnessOrigExtraDim(ctx);
        Prefs.clearBrightnessSnapshot(ctx);

        ContentResolver cr = ctx.getContentResolver();
        if (canWriteSystemSettings(ctx)) {
            try {
                if (origInt > 0) {
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, origInt);
                }
            } catch (Throwable ignored) {}
            try {
                if (Float.isFinite(origFloat) && origFloat >= 0f && origFloat <= 1f) {
                    Settings.System.putFloat(cr, KEY_SCREEN_BRIGHTNESS_FLOAT, origFloat);
                }
            } catch (Throwable ignored) {}
            try {
                if (origMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                        || origMode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, origMode);
                }
            } catch (Throwable ignored) {}
        }
        if (origExtraDim >= 0 && hasWriteSecureSettings(ctx)) {
            try {
                Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_COLORS, origExtraDim);
            } catch (Throwable ignored) {}
        }
        if (hasPrivilegedShell(ctx)) {
            StringBuilder cmd = new StringBuilder();
            if (origInt > 0) {
                cmd.append("settings put system screen_brightness ").append(origInt).append("; ");
            }
            if (Float.isFinite(origFloat) && origFloat >= 0f && origFloat <= 1f) {
                String fStr = String.format(Locale.US, "%.4f", origFloat);
                cmd.append("settings put system screen_brightness_float ").append(fStr).append("; ");
                if (Build.VERSION.SDK_INT >= 30 && origMode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
                    cmd.append("cmd display set-brightness ").append(fStr).append("; ");
                }
            }
            if (origMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                    || origMode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
                cmd.append("settings put system screen_brightness_mode ").append(origMode).append("; ");
            }
            if (origExtraDim >= 0) {
                cmd.append("settings put secure reduce_bright_colors_activated ").append(origExtraDim);
            }
            if (cmd.length() > 0) {
                runPrivilegedCommandQuiet(ctx, cmd.toString());
            }
        }
    }

    /**
     * Read-only thermal brightness cap probe (only runs when Shizuku or opt-in Root is active).
     */
    public static ThermalCapInfo probeThermalCapSync(Context ctx, float targetFloat) {
        if (ctx == null || !hasPrivilegedShell(ctx)) {
            return ThermalCapInfo.none();
        }
        String out = runPrivilegedCommandWithOutput(
                ctx,
                "dumpsys display | grep -iE 'brightnessCap|mBrightnessCap|mThrottlingStatus|mBrightnessReason' | head -n 20");
        return parseThermalCapFromDumpsys(out, targetFloat);
    }

    public static String describeActiveChannels(Context ctx) {
        if (ctx == null) return "系统设置监听";
        StringBuilder sb = new StringBuilder();
        if (canWriteSystemSettings(ctx)) {
            sb.append("系统设置实时拦截");
        }
        if (Settings.canDrawOverlays(ctx)) {
            if (sb.length() > 0) sb.append(" + ");
            sb.append("悬浮窗防应用降亮");
        }
        if (ShizukuBridge.isPermissionGranted()) {
            if (sb.length() > 0) sb.append(" + ");
            sb.append("Shizuku 底层加固");
        } else if (Prefs.isRootAuthEnabled(ctx)) {
            if (sb.length() > 0) sb.append(" + ");
            sb.append("Root 底层加固");
        }
        return sb.length() > 0 ? sb.toString() : "待授予「修改系统设置」权限";
    }

    private static boolean runPrivilegedCommandQuiet(Context ctx, String shellCmd) {
        if (shellCmd == null || shellCmd.isEmpty()) return false;
        if (ShizukuBridge.isPermissionGranted()) {
            return ShizukuBridge.runShellCommandSync(shellCmd);
        }
        if (ctx != null && Prefs.isRootAuthEnabled(ctx)) {
            return runRootCommandSync(shellCmd) != null;
        }
        return false;
    }

    private static String runPrivilegedCommandWithOutput(Context ctx, String shellCmd) {
        if (shellCmd == null || shellCmd.isEmpty()) return "";
        if (ShizukuBridge.isPermissionGranted()) {
            ShizukuBridge.ShellResult r = ShizukuBridge.runShellCommandWithOutputSync(shellCmd);
            return (r != null && r.ok && r.stdout != null) ? r.stdout : "";
        }
        if (ctx != null && Prefs.isRootAuthEnabled(ctx)) {
            String out = runRootCommandSync(shellCmd);
            return out != null ? out : "";
        }
        return "";
    }

    private static String runRootCommandSync(String shellCmd) {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", shellCmd)
                    .redirectErrorStream(true)
                    .start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                char[] buf = new char[512];
                int n;
                while ((n = br.read(buf)) != -1 && sb.length() < 8192) {
                    sb.append(buf, 0, n);
                }
            }
            p.waitFor();
            return p.exitValue() == 0 ? sb.toString() : null;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {}
            }
        }
    }
}
