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
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cross-OEM anti-stealth-dim screen brightness lock controller.
 *
 * <p>Architecture informed by AOSP {@code BrightnessUtils} (HLG perceptual gamma space, Apache-2.0)
 * and {@code faded-penguin021/Tideo-Auto-Brightness} (MIT):
 * <ol>
 *   <li>Operates on real Android brightness planes only: {@code Settings.System.SCREEN_BRIGHTNESS}
 *       (in true device integer range, never writing synthetic custom float keys that mask drift)
 *       and real {@code DisplayPowerController} hardware output via {@code dumpsys display} +
 *       {@code cmd display set-brightness <linearFloat>}.</li>
 *   <li>Uses AOSP Hybrid Log-Gamma (HLG) curve conversion between perceptual slider space
 *       (0..100%) and linear display float space (0.0..1.0) so UI sliders match SystemUI 1:1.</li>
 *   <li>Adopts write-then-readback acknowledgment so OEM LUT quantization never causes observer
 *       fighting loops.</li>
 *   <li>Parses real {@code dumpsys display} fields ({@code mScreenBrightness},
 *       {@code mDisplayBrightness}, {@code mCurrentScreenBrightness},
 *       {@code mCachedBrightnessInfo.brightnessMax}, {@code brightnessMaxReason},
 *       {@code hbmTransitionPoint}, {@code mAppliedLowPower}) to catch silent ColorOS software
 *       dimming AND truthfully report hardware thermal caps without disabling thermal safety.</li>
 * </ol>
 */
public final class BrightnessLockController {

    public static final float MIN_SAFE_BRIGHTNESS = 0.05f;
    public static final float MAX_BRIGHTNESS = 1.00f;
    public static final String KEY_REDUCE_BRIGHT_COLORS = "reduce_bright_colors_activated";

    // AOSP SettingsLib BrightnessUtils HLG constants (Apache-2.0)
    private static final float HLG_R = 0.5f;
    private static final float HLG_A = 0.17883277f;
    private static final float HLG_B = 0.28466892f;
    private static final float HLG_C = 0.55991073f;

    private static final int[] STANDARD_PANEL_MAXIMA = new int[]{255, 1023, 2047, 4095, 8191, 16383};

    // Real DisplayPowerController fields verified against AOSP & Tideo DisplayBrightnessDump (MIT)
    private static final Pattern PAT_HW_BRIGHTNESS = Pattern.compile(
            "(?<![A-Za-z])(mScreenBrightness|mDisplayBrightness|mCurrentScreenBrightness|mActualBrightness)\\s*=\\s*([0-9]+(?:\\.[0-9]+)?(?:[eE][-+]?[0-9]+)?)");
    private static final Pattern PAT_BRIGHTNESS_MAX = Pattern.compile(
            "(?:brightnessMax|m?brightnessCap|brightness_cap)\\s*[:=]\\s*([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern PAT_BRIGHTNESS_MAX_REASON = Pattern.compile(
            "brightnessMaxReason\\s*=\\s*([A-Za-z0-9_]+)");
    private static final Pattern PAT_HBM_TRANSITION = Pattern.compile(
            "(?:hbmTransitionPoint|transition)\\s*[:=]\\s*([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern PAT_APPLIED_LOW_POWER = Pattern.compile(
            "mAppliedLowPower\\s*=\\s*(true|false)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAT_THERMAL_HINT = Pattern.compile(
            "(?:thermal|throttl|temperature)", Pattern.CASE_INSENSITIVE);

    private BrightnessLockController() {}

    public static final class BrightnessRange {
        public final int minInt;
        public final int maxInt;
        public final boolean manualOverride;

        public BrightnessRange(int minInt, int maxInt, boolean manualOverride) {
            this.minInt = Math.max(1, minInt);
            this.maxInt = Math.max(this.minInt + 1, maxInt);
            this.manualOverride = manualOverride;
        }
    }

    public static final class CurrentBrightnessReading {
        public final int rawInt;
        public final int minInt;
        public final int maxInt;
        public final float perceptualFraction;
        public final boolean autoMode;
        public final boolean extraDimActive;

        public CurrentBrightnessReading(
                int rawInt,
                int minInt,
                int maxInt,
                float perceptualFraction,
                boolean autoMode,
                boolean extraDimActive) {
            this.rawInt = rawInt;
            this.minInt = minInt;
            this.maxInt = maxInt;
            this.perceptualFraction = perceptualFraction;
            this.autoMode = autoMode;
            this.extraDimActive = extraDimActive;
        }
    }

    public static final class WriteAck {
        public final boolean ok;
        public final int requestedRawInt;
        public final int acknowledgedRawInt;
        public final int maxInt;
        public final boolean privilegedReinforced;

        public WriteAck(
                boolean ok,
                int requestedRawInt,
                int acknowledgedRawInt,
                int maxInt,
                boolean privilegedReinforced) {
            this.ok = ok;
            this.requestedRawInt = requestedRawInt;
            this.acknowledgedRawInt = acknowledgedRawInt;
            this.maxInt = maxInt;
            this.privilegedReinforced = privilegedReinforced;
        }
    }

    public static final class DisplayHardwareSnapshot {
        public final boolean valid;
        public final String sourceField;
        public final float actualLinear;        // [0..1] real DPC output (NaN if unavailable)
        public final float brightnessMax;       // [0..1] effective max (NaN if unavailable)
        public final String maxReason;          // "0" / "none" / "thermal" / etc.
        public final float hbmTransitionPoint;  // NaN if unavailable
        public final boolean appliedLowPower;   // true if battery saver dim factor active
        public final boolean thermalCapping;

        public DisplayHardwareSnapshot(
                boolean valid,
                String sourceField,
                float actualLinear,
                float brightnessMax,
                String maxReason,
                float hbmTransitionPoint,
                boolean appliedLowPower,
                boolean thermalCapping) {
            this.valid = valid;
            this.sourceField = sourceField != null ? sourceField : "";
            this.actualLinear = actualLinear;
            this.brightnessMax = brightnessMax;
            this.maxReason = maxReason != null ? maxReason : "";
            this.hbmTransitionPoint = hbmTransitionPoint;
            this.appliedLowPower = appliedLowPower;
            this.thermalCapping = thermalCapping;
        }

        public static DisplayHardwareSnapshot unavailable() {
            return new DisplayHardwareSnapshot(
                    false, "", Float.NaN, Float.NaN, "", Float.NaN, false, false);
        }
    }

    // =========================================================================
    // Pure Math: AOSP HLG Gamma Curve & Cross-OEM Scale Calibration (Unit-Tested)
    // =========================================================================

    public static float clampTargetFloat(float raw) {
        if (!Float.isFinite(raw)) {
            return 0.70f;
        }
        return Math.max(MIN_SAFE_BRIGHTNESS, Math.min(MAX_BRIGHTNESS, raw));
    }

    public static int floatToPercent(float perceptualFraction) {
        return Math.round(clampTargetFloat(perceptualFraction) * 100f);
    }

    public static float percentToFloat(int percent) {
        int clamped = Math.max(Math.round(MIN_SAFE_BRIGHTNESS * 100f), Math.min(100, percent));
        return clamped / 100f;
    }

    /**
     * Converts a perceptual UI slider position [0.0..1.0] (gamma space) to AOSP linear display
     * brightness float [minLinear..maxLinear] using the standard HLG inverse EOTF.
     */
    public static float perceptualToLinearFloat(float perceptual01, float minLinear, float maxLinear) {
        float norm = Float.isFinite(perceptual01) ? Math.max(0f, Math.min(1f, perceptual01)) : 0.5f;
        float ret;
        if (norm <= HLG_R) {
            float ratio = norm / HLG_R;
            ret = ratio * ratio;
        } else {
            ret = (float) Math.exp((norm - HLG_C) / HLG_A) + HLG_B;
        }
        float clampedHlg = Math.max(0f, Math.min(12f, ret));
        float lo = Math.max(0.001f, Math.min(0.5f, minLinear));
        float hi = Math.max(lo, Math.min(1.0f, maxLinear));
        return lo + (hi - lo) * (clampedHlg / 12f);
    }

    /**
     * Converts AOSP linear display brightness float [minLinear..maxLinear] back to perceptual
     * UI slider position [0.0..1.0] (gamma space) using standard HLG OETF.
     */
    public static float linearFloatToPerceptual(float linearVal, float minLinear, float maxLinear) {
        if (!Float.isFinite(linearVal)) {
            return 0.5f;
        }
        float lo = Math.max(0.0f, Math.min(0.5f, minLinear));
        float hi = Math.max(lo + 0.001f, Math.min(1.0f, maxLinear));
        float norm = Math.max(0f, Math.min(1f, (linearVal - lo) / (hi - lo))) * 12f;
        float ret;
        if (norm <= 1f) {
            ret = (float) Math.sqrt(norm) * HLG_R;
        } else {
            ret = HLG_A * (float) Math.log(Math.max(1e-5f, norm - HLG_B)) + HLG_C;
        }
        return Math.max(0f, Math.min(1f, ret));
    }

    /**
     * Infers the true OEM integer ceiling (255 / 1023 / 2047 / 4095 / 8191 / 16383) without
     * relying on synthetic custom Settings keys. Respects explicit user override if set (> 0).
     */
    public static int inferMaxBrightnessInt(int manualOverride, int configMax, int observedInt) {
        if (manualOverride >= 255) {
            return manualOverride;
        }
        int resolved = configMax >= 255 ? configMax : 255;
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

    public static int perceptualToRawInt(float perceptualFraction, int minInt, int maxInt) {
        float c = clampTargetFloat(perceptualFraction);
        int lo = Math.max(1, minInt);
        int hi = Math.max(lo + 1, maxInt);
        int raw = Math.round(lo + (hi - lo) * c);
        return Math.max(lo, Math.min(hi, raw));
    }

    public static float rawIntToPerceptual(int rawInt, int minInt, int maxInt) {
        int lo = Math.max(0, minInt);
        int hi = Math.max(lo + 1, maxInt);
        if (rawInt <= lo) {
            return MIN_SAFE_BRIGHTNESS;
        }
        float ratio = (rawInt - lo) / (float) (hi - lo);
        return Math.max(MIN_SAFE_BRIGHTNESS, Math.min(1.0f, ratio));
    }

    /**
     * Tolerance in raw integer units (~1.2% of full range, minimum 3 units) so OEM quantization
     * never triggers false drift alerts while real dimming is caught immediately.
     */
    public static int rawIntTolerance(int maxInt) {
        return Math.max(3, Math.round(Math.max(255, maxInt) * 0.012f));
    }

    public static boolean isRawIntDrifted(int currentRaw, int expectedRaw, int maxInt) {
        if (currentRaw < 0 || expectedRaw < 0) return false;
        return Math.abs(currentRaw - expectedRaw) > rawIntTolerance(maxInt);
    }

    public static boolean isRawIntDimmedBelow(int currentRaw, int expectedRaw, int maxInt) {
        if (currentRaw < 0 || expectedRaw < 0) return false;
        return (expectedRaw - currentRaw) > rawIntTolerance(maxInt);
    }

    /**
     * Parses real {@code dumpsys display} output for active DisplayPowerController brightness,
     * HBM transition boundary, thermal cap ceiling, and battery-saver dim flag.
     */
    public static DisplayHardwareSnapshot parseDisplayHardwareSnapshot(
            String dumpsysOutput, float expectedLinearTarget) {
        if (dumpsysOutput == null || dumpsysOutput.trim().isEmpty()) {
            return DisplayHardwareSnapshot.unavailable();
        }
        String srcField = "";
        float actualLinear = Float.NaN;
        Matcher mHw = PAT_HW_BRIGHTNESS.matcher(dumpsysOutput);
        while (mHw.find()) {
            try {
                float v = Float.parseFloat(mHw.group(2));
                if (Float.isFinite(v) && v >= 0f && v <= 1.05f) {
                    srcField = mHw.group(1);
                    actualLinear = Math.min(1.0f, v);
                    break;
                }
            } catch (Throwable ignored) {}
        }

        float minCap = Float.NaN;
        Matcher mMax = PAT_BRIGHTNESS_MAX.matcher(dumpsysOutput);
        while (mMax.find()) {
            try {
                float cap = Float.parseFloat(mMax.group(1));
                if (Float.isFinite(cap) && cap > 0.01f && cap <= 1.0f) {
                    if (Float.isNaN(minCap) || cap < minCap) {
                        minCap = cap;
                    }
                }
            } catch (Throwable ignored) {}
        }

        String maxReason = "";
        Matcher mReason = PAT_BRIGHTNESS_MAX_REASON.matcher(dumpsysOutput);
        if (mReason.find()) {
            maxReason = mReason.group(1);
        }

        float hbmTrans = Float.NaN;
        Matcher mHbm = PAT_HBM_TRANSITION.matcher(dumpsysOutput);
        if (mHbm.find()) {
            try {
                float v = Float.parseFloat(mHbm.group(1));
                if (Float.isFinite(v) && v > 0.05f && v <= 1.0f) {
                    hbmTrans = v;
                }
            } catch (Throwable ignored) {}
        }

        boolean lowPower = false;
        Matcher mLow = PAT_APPLIED_LOW_POWER.matcher(dumpsysOutput);
        if (mLow.find()) {
            lowPower = "true".equalsIgnoreCase(mLow.group(1));
        }

        boolean reasonNonZero = !maxReason.isEmpty()
                && !"0".equals(maxReason)
                && !"none".equalsIgnoreCase(maxReason)
                && !"normal".equalsIgnoreCase(maxReason);
        boolean hasThermalHint = PAT_THERMAL_HINT.matcher(dumpsysOutput).find();
        boolean isJustHbmBoundary = !Float.isNaN(hbmTrans)
                && !Float.isNaN(minCap)
                && Math.abs(minCap - hbmTrans) < 0.01f
                && !reasonNonZero;

        boolean thermalCap = false;
        if (!Float.isNaN(minCap) && minCap < 0.99f && !isJustHbmBoundary) {
            boolean capsTarget = Float.isNaN(expectedLinearTarget)
                    || (minCap < expectedLinearTarget - 0.025f);
            if (capsTarget && (reasonNonZero || hasThermalHint)) {
                thermalCap = true;
            }
        }

        boolean valid = !Float.isNaN(actualLinear) || !Float.isNaN(minCap);
        return new DisplayHardwareSnapshot(
                valid,
                srcField,
                actualLinear,
                minCap,
                maxReason,
                hbmTrans,
                lowPower,
                thermalCap);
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
        int manualOverride = ctx != null ? Prefs.getBrightnessScaleOverride(ctx) : 0;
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
        if (ctx != null) {
            try {
                observedInt = Settings.System.getInt(
                        ctx.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
            } catch (Throwable ignored) {}
        }

        int finalMax = inferMaxBrightnessInt(manualOverride, configMax, observedInt);
        return new BrightnessRange(configMin, finalMax, manualOverride >= 255);
    }

    public static CurrentBrightnessReading readCurrentSystemBrightness(Context ctx) {
        BrightnessRange range = detectBrightnessRange(ctx);
        if (ctx == null) {
            return new CurrentBrightnessReading(
                    perceptualToRawInt(0.70f, range.minInt, range.maxInt),
                    range.minInt, range.maxInt, 0.70f, false, false);
        }
        ContentResolver cr = ctx.getContentResolver();
        int raw = -1;
        int mode = Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL;
        int extraDim = 0;
        try {
            raw = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
        } catch (Throwable ignored) {}
        try {
            mode = Settings.System.getInt(
                    cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        } catch (Throwable ignored) {}
        try {
            extraDim = Settings.Secure.getInt(cr, KEY_REDUCE_BRIGHT_COLORS, 0);
        } catch (Throwable ignored) {}

        int effectiveMax = Math.max(range.maxInt, raw > 0 ? snapToPanelCeiling(raw) : range.maxInt);
        if (raw < 0) {
            raw = perceptualToRawInt(0.70f, range.minInt, effectiveMax);
        }
        float pct = rawIntToPerceptual(raw, range.minInt, effectiveMax);
        return new CurrentBrightnessReading(
                raw,
                range.minInt,
                effectiveMax,
                pct,
                mode != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
                extraDim == 1);
    }

    /**
     * Snapshots original brightness mode, raw integer value, and Extra Dim state once prior to lock.
     */
    public static void snapshotOriginalIfNeeded(Context ctx) {
        if (ctx == null || Prefs.hasBrightnessSnapshot(ctx)) {
            return;
        }
        ContentResolver cr = ctx.getContentResolver();
        int origMode = Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        int origInt = -1;
        int origExtraDim = -1;
        try {
            origMode = Settings.System.getInt(
                    cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
        } catch (Throwable ignored) {}
        try {
            origInt = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
        } catch (Throwable ignored) {}
        try {
            origExtraDim = Settings.Secure.getInt(cr, KEY_REDUCE_BRIGHT_COLORS, -1);
        } catch (Throwable ignored) {}

        Prefs.saveBrightnessSnapshot(ctx, origMode, origInt, Float.NaN, origExtraDim);
    }

    /**
     * Writes locked brightness cleanly to real {@code Settings.System.SCREEN_BRIGHTNESS} and
     * performs immediate read-back acknowledgment (Tideo DC-002 pattern). Never writes synthetic
     * custom keys. Optionally reinforces via {@code cmd display set-brightness <linearFloat>}
     * when Shizuku / opt-in Root is already authorized.
     */
    public static WriteAck applyLockedBrightness(
            Context ctx,
            float perceptualFraction,
            int explicitRawInt,
            float calibratedLinearOverride,
            boolean reinforceHardwareCmd) {
        if (ctx == null) {
            return new WriteAck(false, -1, -1, 255, false);
        }
        BrightnessRange range = detectBrightnessRange(ctx);
        float clampedPct = clampTargetFloat(perceptualFraction);
        int requestedRaw = (explicitRawInt >= range.minInt && explicitRawInt <= range.maxInt)
                ? explicitRawInt
                : perceptualToRawInt(clampedPct, range.minInt, range.maxInt);

        ContentResolver cr = ctx.getContentResolver();
        boolean wroteSys = false;
        if (canWriteSystemSettings(ctx)) {
            try {
                Settings.System.putInt(
                        cr,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, requestedRaw);
                wroteSys = true;
            } catch (Throwable ignored) {}
        }

        boolean wantDisableExtraDim = Prefs.isBrightnessDisableExtraDim(ctx);
        boolean extraDimStillOn = false;
        if (wantDisableExtraDim) {
            try {
                extraDimStillOn = Settings.Secure.getInt(cr, KEY_REDUCE_BRIGHT_COLORS, 0) == 1;
            } catch (Throwable ignored) {}
            if (extraDimStillOn && hasWriteSecureSettings(ctx)) {
                try {
                    Settings.Secure.putInt(cr, KEY_REDUCE_BRIGHT_COLORS, 0);
                    extraDimStillOn = false;
                } catch (Throwable ignored) {}
            }
        }

        boolean privOk = false;
        if (reinforceHardwareCmd && Prefs.isBrightnessHwReinforceEnabled(ctx) && hasPrivilegedShell(ctx)) {
            float linearFloat = (Float.isFinite(calibratedLinearOverride)
                    && calibratedLinearOverride >= 0.01f
                    && calibratedLinearOverride <= 1.0f)
                    ? calibratedLinearOverride
                    : perceptualToLinearFloat(clampedPct, 0.01f, 1.0f);
            String fStr = String.format(Locale.US, "%.4f", linearFloat);
            StringBuilder cmd = new StringBuilder();
            cmd.append("settings put system screen_brightness_mode 0; ");
            if (extraDimStillOn) {
                cmd.append("settings put secure reduce_bright_colors_activated 0; ");
            }
            if (Build.VERSION.SDK_INT >= 30) {
                // Direct DisplayManagerService.setBrightness() in linear space; updates DPC immediately!
                cmd.append("cmd display set-brightness ").append(fStr);
            } else {
                cmd.append("settings put system screen_brightness ").append(requestedRaw);
            }
            privOk = runPrivilegedCommandQuiet(ctx, cmd.toString());
        } else if (!wroteSys && hasPrivilegedShell(ctx)) {
            // Fallback when WRITE_SETTINGS isn't granted but Shizuku/Root is authorized
            String cmd = "settings put system screen_brightness_mode 0; settings put system screen_brightness " + requestedRaw;
            privOk = runPrivilegedCommandQuiet(ctx, cmd);
        }

        // Read back what the OS actually stored so OEM LUT quantization never loops
        int readBack = requestedRaw;
        try {
            int rb = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, -1);
            if (rb >= 0) {
                readBack = rb;
            }
        } catch (Throwable ignored) {}

        return new WriteAck(wroteSys || privOk, requestedRaw, readBack, range.maxInt, privOk);
    }

    /**
     * Faithfully restores the user's pre-lock brightness mode, integer level, and Extra Dim state.
     */
    public static void restoreOriginalAndClearSnapshot(Context ctx) {
        if (ctx == null || !Prefs.hasBrightnessSnapshot(ctx)) {
            return;
        }
        int origMode = Prefs.getBrightnessOrigMode(ctx);
        int origInt = Prefs.getBrightnessOrigInt(ctx);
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
            if (origInt > 0 && origInt <= 65535) {
                cmd.append("settings put system screen_brightness ").append(origInt).append("; ");
            }
            if (origMode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                    || origMode == Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) {
                cmd.append("settings put system screen_brightness_mode ").append(origMode).append("; ");
            }
            if (origExtraDim == 0 || origExtraDim == 1) {
                cmd.append("settings put secure reduce_bright_colors_activated ").append(origExtraDim);
            }
            if (cmd.length() > 0) {
                runPrivilegedCommandQuiet(ctx, cmd.toString());
            }
        }
    }

    /**
     * Read-only hardware display brightness & thermal cap probe via {@code dumpsys display}.
     * Only runs when Shizuku or opt-in Root is already authorized (zero silent escalation).
     */
    public static DisplayHardwareSnapshot probeDisplayHardwareSync(
            Context ctx, float expectedLinearTarget) {
        if (ctx == null || !hasPrivilegedShell(ctx)) {
            return DisplayHardwareSnapshot.unavailable();
        }
        String out = runPrivilegedCommandWithOutput(
                ctx,
                "dumpsys display | grep -E 'mScreenBrightness=|mDisplayBrightness=|mCurrentScreenBrightness=|mActualBrightness=|brightnessMax|hbmTransitionPoint|mAppliedLowPower|mBrightnessReason' | head -n 28");
        return parseDisplayHardwareSnapshot(out, expectedLinearTarget);
    }

    public static String describeActiveChannels(Context ctx) {
        if (ctx == null) return "系统设置实时拦截";
        StringBuilder sb = new StringBuilder();
        if (canWriteSystemSettings(ctx)) {
            sb.append("系统设置监听");
        }
        if (Prefs.isBrightnessOverlayGuardEnabled(ctx) && Settings.canDrawOverlays(ctx)) {
            if (sb.length() > 0) sb.append(" + ");
            sb.append("悬浮窗防应用降亮");
        }
        if (Prefs.isBrightnessHwReinforceEnabled(ctx) && ShizukuBridge.isPermissionGranted()) {
            if (sb.length() > 0) sb.append(" + ");
            sb.append("Shizuku 硬件复核");
        } else if (Prefs.isBrightnessHwReinforceEnabled(ctx) && Prefs.isRootAuthEnabled(ctx)) {
            if (sb.length() > 0) sb.append(" + ");
            sb.append("Root 硬件复核");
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
            try {
                p.getOutputStream().close();
            } catch (Throwable ignored) {}
            final Process proc = p;
            final StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                    char[] buf = new char[512];
                    int n;
                    while ((n = br.read(buf)) != -1 && sb.length() < 8192) {
                        sb.append(buf, 0, Math.min(n, 8192 - sb.length()));
                    }
                } catch (Throwable ignored) {}
            }, "smoothnya-su-drain");
            reader.setDaemon(true);
            reader.start();

            boolean exited = p.waitFor(4L, TimeUnit.SECONDS);
            if (!exited) {
                p.destroyForcibly();
                reader.join(300L);
                return null;
            }
            reader.join(500L);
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
