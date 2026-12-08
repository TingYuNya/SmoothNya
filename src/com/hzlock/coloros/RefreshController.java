package com.hzlock.coloros;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.PowerManager;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.util.Log;
import android.view.Display;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Universal refresh-rate controller targeting Oplus display framework devices (OPPO, OnePlus,
 * and realme across ColorOS 11-17, OxygenOS 12-17, and realme UI 2-8) with best-effort
 * Settings.System fallback for non-Oplus / stripped builds.
 *
 * Includes live interface descriptor probing, ColorOS 16/16.1 multi-path compatibility
 * escalation, MEMC-chip 70-level direct voting, persistent dirty-vote cleanup, real-time
 * Display.Mode verification, and privacy-safe diagnostics.
 */
public final class RefreshController {
    private static final String TAG = "SmoothNya";

    private static final String SERVICE_OPLUS = "oplusscreenmode";
    private static final String DESCRIPTOR_OPLUS = "com.oplus.screenmode.IOplusScreenMode";
    private static final String MGR_OPLUS = "com.oplus.screenmode.OplusDisplayModeManager";

    private static final String SERVICE_OPPO_LEGACY = "opposcreenmode";
    private static final String DESCRIPTOR_OPPO_LEGACY = "com.oppo.screenmode.IOppoScreenMode";

    private static final String SERVICE_VRR = "oplus_vrr_service";

    // Verified default transaction codes on ColorOS 12-17 / OxygenOS 12-17
    private static final int DEFAULT_TX_REQUEST_RATE = 4;
    private static final int DEFAULT_TX_ENTER_PS_ON_RATE = 11; // ColorOS 11 legacy only (no-op on 12-17)
    private static final int DEFAULT_TX_REQUEST_RATE_WITH_TOKEN = 13;
    private static final int DEFAULT_TX_ENTER_PS_ON_RATE_WITH_TOKEN = 16;
    private static final int DEFAULT_TX_KEEP_HIGH_REFRESH_RATE = 18; // ONEWAY
    private static final int DEFAULT_TX_REQUEST_MEMC_RATE = 21;
    private static final int DEFAULT_TX_REQUEST_NEAR_FLASH_WITH_TOKEN = 31;

    private static final String SECURE_SHUTDOWN_ADFR_OTI = "settings_shutdown_adfr_oti";
    private static final String SECURE_OPLUS_REFRESH_RATE = "oplus_customize_screen_refresh_rate";
    private static final String SYSTEM_ADFR_FACTORY_MODE = "adfr_factory_mode";
    private static final String KEY_DISPLAY_PWM_SWITCH = "display_pwm_settings_switch";
    private static final String KEY_DISPLAY_SINGLE_PULSE_SWITCH = "display_single_pulse_settings_switch";
    private static final String KEY_DISPLAY_DC_SWITCH = "display_dc_settings_switch";

    // Lock path identifiers
    public static final String PATH_PS140_NULL = "ps140_null";
    public static final String PATH_PS140_TOKEN = "ps140_token";
    public static final String PATH_PS140_LEGACY = "ps140_legacy";
    public static final String PATH_MGR_PS140 = "mgr_ps140";
    public static final String PATH_NEARFLASH_150 = "nearflash150";
    public static final String PATH_NORM70_NULL = "norm70_null";
    public static final String PATH_MEMC70 = "memc70";
    public static final String PATH_NORM70_TOKEN = "norm70_token";
    public static final String PATH_NORM70_LEGACY = "norm70_legacy";
    public static final String PATH_FOD130 = "fod130";
    public static final String PATH_SHIZUKU_SIM = "shizuku_sim";
    public static final String PATH_SYS_SETTINGS = "sys_settings";
    public static final String PATH_AUTO = "auto";

    private static final float HZ_MATCH_TOLERANCE = 3.5f;
    private static final int INITIAL_VERIFY_DELAY_MS = 320;
    private static final int STEP_VERIFY_DELAY_MS = 240;

    // Persistent process-lifetime token mirroring OplusDisplayModeManager.mToken
    private static final Binder sSessionToken = new Binder();

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService VERIFY_EXEC = Executors.newSingleThreadExecutor();
    private static final AtomicInteger sVerifyGen = new AtomicInteger(0);

    private static volatile BinderEndpoint sCachedEndpoint;
    private static volatile Boolean sHasVrrService;

    // Runtime foreground app tracking & deduplication cache for per-app rules
    private static volatile String sActiveForegroundPkg;
    private static volatile int sLastAppliedEffectiveRateId = -999;
    private static volatile boolean sLastAppliedStrong = false;
    private static volatile boolean sLastAppliedWantAntiDrop = false;

    // Touched fallback tracking (mirrored in Prefs so returning to Auto cleans up even after process kill)
    private static volatile boolean sUsedNearFlash = false;
    private static volatile boolean sUsedFodKeepHigh = false;
    private static volatile boolean sUsedMgrReflect = false;
    private static volatile boolean sUsedShizukuLock = false;
    private static volatile boolean sUsedSysSettings = false;

    // Live diagnostics & verification state
    private static volatile String sActiveLockPath = PATH_AUTO;
    private static volatile String sLastApplyTrace = "idle";
    private static volatile String sLastLockError = "";
    private static volatile boolean sLastVerifyMismatch = false;
    private static volatile int sLastVerifyLiveHz = 0;
    private static volatile int sLastVerifyTargetHz = 0;

    private RefreshController() {}

    private static final class BinderEndpoint {
        final IBinder binder;
        final String serviceName;
        final String descriptor;
        final String liveInterfaceDescriptor;
        final boolean isLegacyOppo;
        final String probeSource;
        final int txPsWithToken;
        final int txPsLegacy;
        final int txNormalWithToken;
        final int txNormalLegacy;
        final int txMemcRate;
        final int txNearFlashWithToken;
        final int txKeepHighRate;
        final boolean hasPsWithToken;
        final boolean hasPsLegacy;
        final boolean hasNormalWithToken;
        final boolean hasMemcRate;
        final boolean hasNearFlash;
        final boolean hasKeepHighRate;

        BinderEndpoint(IBinder binder, String serviceName, String descriptor,
                       String liveInterfaceDescriptor, boolean isLegacyOppo,
                       String probeSource,
                       int txPsWithToken, boolean hasPsWithToken,
                       int txPsLegacy, boolean hasPsLegacy,
                       int txNormalWithToken, boolean hasNormalWithToken, int txNormalLegacy,
                       int txMemcRate, boolean hasMemcRate,
                       int txNearFlashWithToken, boolean hasNearFlash,
                       int txKeepHighRate, boolean hasKeepHighRate) {
            this.binder = binder;
            this.serviceName = serviceName;
            this.descriptor = descriptor;
            this.liveInterfaceDescriptor = liveInterfaceDescriptor;
            this.isLegacyOppo = isLegacyOppo;
            this.probeSource = probeSource;
            this.txPsWithToken = txPsWithToken;
            this.hasPsWithToken = hasPsWithToken;
            this.txPsLegacy = txPsLegacy;
            this.hasPsLegacy = hasPsLegacy;
            this.txNormalWithToken = txNormalWithToken;
            this.hasNormalWithToken = hasNormalWithToken;
            this.txNormalLegacy = txNormalLegacy;
            this.txMemcRate = txMemcRate;
            this.hasMemcRate = hasMemcRate;
            this.txNearFlashWithToken = txNearFlashWithToken;
            this.hasNearFlash = hasNearFlash;
            this.txKeepHighRate = txKeepHighRate;
            this.hasKeepHighRate = hasKeepHighRate;
        }
    }

    public static final class ApplyResult {
        public final boolean ok;
        public final boolean adfrUpdated;
        public final boolean adfrPermissionMissing;
        public final boolean pausedByPowerSave;
        public final String activePath;
        public final String message;

        public ApplyResult(boolean ok, boolean adfrUpdated, boolean adfrPermissionMissing,
                           boolean pausedByPowerSave, String message) {
            this(ok, adfrUpdated, adfrPermissionMissing, pausedByPowerSave, sActiveLockPath, message);
        }

        public ApplyResult(boolean ok, boolean adfrUpdated, boolean adfrPermissionMissing,
                           boolean pausedByPowerSave, String activePath, String message) {
            this.ok = ok;
            this.adfrUpdated = adfrUpdated;
            this.adfrPermissionMissing = adfrPermissionMissing;
            this.pausedByPowerSave = pausedByPowerSave;
            this.activePath = activePath;
            this.message = message;
        }
    }

    public static final class VerifyResult {
        public final boolean verified;
        public final boolean escalated;
        public final boolean systemCapped60;
        public final boolean systemCappedBelowTarget;
        public final boolean displayUnsupported;
        public final int liveHz;
        public final int targetHz;
        public final int displayMaxHz;
        public final String pathId;
        public final String pathLabel;

        VerifyResult(boolean verified, boolean escalated, boolean systemCapped60,
                     int liveHz, int targetHz, String pathId) {
            this(verified, escalated, systemCapped60, systemCapped60, false, liveHz, targetHz, 0, pathId);
        }

        VerifyResult(boolean verified, boolean escalated, boolean systemCapped60,
                     boolean systemCappedBelowTarget, boolean displayUnsupported,
                     int liveHz, int targetHz, int displayMaxHz, String pathId) {
            this.verified = verified;
            this.escalated = escalated;
            this.systemCapped60 = systemCapped60;
            this.systemCappedBelowTarget = systemCappedBelowTarget;
            this.displayUnsupported = displayUnsupported;
            this.liveHz = liveHz;
            this.targetHz = targetHz;
            this.displayMaxHz = displayMaxHz;
            this.pathId = pathId;
            this.pathLabel = describeLockPath(pathId);
        }
    }

    public interface VerifyCallback {
        void onVerified(VerifyResult result);
    }

    public static boolean hasSecureSettingsPermission(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasWriteSettingsPermission(Context ctx) {
        try {
            return Settings.System.canWrite(ctx);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static int getCurrentAdfrShutdownState(Context ctx) {
        try {
            return Settings.Secure.getInt(ctx.getContentResolver(), SECURE_SHUTDOWN_ADFR_OTI, 0);
        } catch (Throwable t) {
            return -1;
        }
    }

    public static int getCurrentAdfrFactoryMode(Context ctx) {
        try {
            return Settings.System.getInt(ctx.getContentResolver(), SYSTEM_ADFR_FACTORY_MODE, 0);
        } catch (Throwable t) {
            return -1;
        }
    }

    public static int getSystemRefreshSettingMode(Context ctx) {
        try {
            return Settings.Secure.getInt(ctx.getContentResolver(), SECURE_OPLUS_REFRESH_RATE, -1);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    public static float getSystemPeakRefreshRate(Context ctx) {
        try {
            return Settings.System.getFloat(ctx.getContentResolver(), "peak_refresh_rate", -1f);
        } catch (Throwable ignored) {
            return -1f;
        }
    }

    public static float getSystemMinRefreshRate(Context ctx) {
        try {
            return Settings.System.getFloat(ctx.getContentResolver(), "min_refresh_rate", -1f);
        } catch (Throwable ignored) {
            return -1f;
        }
    }

    private static int getIntSettingSafe(Context ctx, boolean secure, String key, int defVal) {
        try {
            if (secure) {
                return Settings.Secure.getInt(ctx.getContentResolver(), key, defVal);
            }
            return Settings.System.getInt(ctx.getContentResolver(), key, defVal);
        } catch (Throwable ignored) {
            return defVal;
        }
    }

    public static int getDisplayPwmSwitch(Context ctx) {
        int v = getIntSettingSafe(ctx, true, KEY_DISPLAY_PWM_SWITCH, -1);
        if (v == -1) {
            v = getIntSettingSafe(ctx, false, KEY_DISPLAY_PWM_SWITCH, -1);
        }
        return v;
    }

    public static int getDisplaySinglePulseSwitch(Context ctx) {
        int v = getIntSettingSafe(ctx, true, KEY_DISPLAY_SINGLE_PULSE_SWITCH, -1);
        if (v == -1) {
            v = getIntSettingSafe(ctx, false, KEY_DISPLAY_SINGLE_PULSE_SWITCH, -1);
        }
        return v;
    }

    /**
     * Returns true when ColorOS single-pulse DC dimming is enabled (which caps some 144Hz OLEDs to 120Hz).
     */
    public static boolean isSinglePulseDcDimmingActive(Context ctx) {
        if (getDisplaySinglePulseSwitch(ctx) == 1) {
            return true;
        }
        int dc = getIntSettingSafe(ctx, true, KEY_DISPLAY_DC_SWITCH, -1);
        if (dc == -1) {
            dc = getIntSettingSafe(ctx, false, KEY_DISPLAY_DC_SWITCH, -1);
        }
        return dc == 1;
    }

    /**
     * Returns true when ColorOS system Display Settings is explicitly set to Standard 60 Hz
     * (oplus_customize_screen_refresh_rate == 2) or peak_refresh_rate is capped around 60 Hz.
     */
    public static boolean isSystemCappedAt60Hz(Context ctx) {
        int mode = getSystemRefreshSettingMode(ctx);
        if (mode == 2) {
            return true;
        }
        float peak = getSystemPeakRefreshRate(ctx);
        return peak > 50f && peak <= 61f;
    }

    /**
     * Returns the detected system ceiling Hz (60, 90, or 120) if system Display Settings or
     * single-pulse DC dimming caps the panel below targetHz, or 0 if no system cap is detected.
     */
    public static int getSystemCeilingHz(Context ctx, float targetHz) {
        if (targetHz <= 61f) {
            return 0;
        }
        if (isSystemCappedAt60Hz(ctx)) {
            return 60;
        }
        int mode = getSystemRefreshSettingMode(ctx);
        float peak = getSystemPeakRefreshRate(ctx);
        if (targetHz > 92f) {
            if (mode == 1 || (peak > 61f && peak <= 92f)) {
                return 90;
            }
        }
        if (targetHz > 122f) {
            if (mode == 3 || (peak > 92f && peak <= 122f) || isSinglePulseDcDimmingActive(ctx)) {
                return 120;
            }
        }
        return 0;
    }

    /**
     * Returns true when system Display Settings (60/90/120Hz) or single-pulse DC dimming
     * imposes a ceiling below targetHz.
     */
    public static boolean isSystemCappedBelowTarget(Context ctx, float targetHz) {
        return getSystemCeilingHz(ctx, targetHz) > 0;
    }

    public static boolean isZeroDropActive(Context ctx) {
        return getCurrentAdfrShutdownState(ctx) == 3 || getCurrentAdfrFactoryMode(ctx) == 1;
    }

    public static boolean isLastVerifyMismatch() {
        return sLastVerifyMismatch;
    }

    public static int getLastVerifyLiveHz() {
        return sLastVerifyLiveHz;
    }

    public static int getLastVerifyTargetHz() {
        return sLastVerifyTargetHz;
    }

    public static String getActiveLockPath() {
        return sActiveLockPath;
    }

    public static String describeLockPath(String path) {
        if (path == null) return "默认通道";
        switch (path) {
            case PATH_PS140_NULL:
                return "140 级持久强锁";
            case PATH_PS140_TOKEN:
                return "140 级会话强锁";
            case PATH_PS140_LEGACY:
                return "ColorOS 11 强锁";
            case PATH_MGR_PS140:
                return "DisplayModeManager 强锁";
            case PATH_NEARFLASH_150:
                return "150 级高优强锁";
            case PATH_NORM70_NULL:
                return "70 级温控友好";
            case PATH_MEMC70:
                return "70 级插帧直通";
            case PATH_NORM70_TOKEN:
                return "70 级会话锁定";
            case PATH_NORM70_LEGACY:
                return "70 级传统通道";
            case PATH_FOD130:
                return "130 级极速高刷";
            case PATH_SHIZUKU_SIM:
                return "Shizuku 系统级通道";
            case PATH_SYS_SETTINGS:
                return "系统配置回退";
            case PATH_AUTO:
                return "系统自动";
            default:
                return path;
        }
    }

    public static boolean hasVrrService() {
        Boolean cached = sHasVrrService;
        if (cached != null) return cached;
        boolean found = getSystemServiceBinder(SERVICE_VRR) != null;
        sHasVrrService = found;
        return found;
    }

    public static boolean isPowerSaveActive(Context ctx) {
        try {
            PowerManager pm = (PowerManager) ctx.getApplicationContext().getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isPowerSaveMode()) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            if (Settings.Global.getInt(ctx.getContentResolver(), PowerSaveWatcherJobService.KEY_LOW_POWER, 0) != 0) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            if (Settings.System.getInt(ctx.getContentResolver(), PowerSaveWatcherJobService.KEY_SUPER_POWER_SAVE, 0) != 0) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            if (Settings.Global.getInt(ctx.getContentResolver(), PowerSaveWatcherJobService.KEY_OPLUS_POWER_SAVE, 0) != 0) {
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static int resolveEffectiveTargetRateId(Context ctx) {
        if (Prefs.isAppRulesEnabled(ctx) && AppRuleAccessibilityService.isRunning()) {
            String fg = sActiveForegroundPkg;
            if (fg != null && !fg.isEmpty()) {
                int rule = Prefs.getAppRule(ctx, fg);
                if (rule != Prefs.RULE_FOLLOW_GLOBAL) {
                    return rule;
                }
            }
        }
        return Prefs.getTargetRateId(ctx);
    }

    public static String getActiveForegroundPackage() {
        return sActiveForegroundPkg;
    }

    public static int getActiveAppRuleOverride(Context ctx) {
        if (!Prefs.isAppRulesEnabled(ctx) || !AppRuleAccessibilityService.isRunning()) {
            return Prefs.RULE_FOLLOW_GLOBAL;
        }
        String fg = sActiveForegroundPkg;
        if (fg == null || fg.isEmpty()) return Prefs.RULE_FOLLOW_GLOBAL;
        return Prefs.getAppRule(ctx, fg);
    }

    public static boolean isPausedByPowerSave(Context ctx) {
        return Prefs.isDisableOnPowerSave(ctx)
                && Prefs.isHighRefreshRate(resolveEffectiveTargetRateId(ctx))
                && isPowerSaveActive(ctx);
    }

    public static void resetAppliedCache() {
        sLastAppliedEffectiveRateId = -999;
    }

    public static void cancelPendingVerification() {
        sVerifyGen.incrementAndGet();
    }

    public static void onForegroundAppChanged(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        sActiveForegroundPkg = pkg;
        if (!Prefs.isAppRulesEnabled(ctx)) return;

        int desiredRateId = resolveEffectiveTargetRateId(ctx);
        boolean strongLock = Prefs.isStrongLock(ctx);
        boolean disableAdfr = Prefs.isDisableAdfr(ctx);
        boolean paused = Prefs.isDisableOnPowerSave(ctx)
                && Prefs.isHighRefreshRate(desiredRateId)
                && isPowerSaveActive(ctx);
        int effectiveRateId = paused ? Prefs.RATE_AUTO : desiredRateId;
        boolean wantAntiDrop = (effectiveRateId != Prefs.RATE_AUTO && disableAdfr);

        // Deduplicate so staying inside the same app or same effective tier causes zero Binder/Shizuku work
        if (effectiveRateId == sLastAppliedEffectiveRateId
                && strongLock == sLastAppliedStrong
                && wantAntiDrop == sLastAppliedWantAntiDrop) {
            return;
        }
        ApplyResult r = apply(ctx, desiredRateId, strongLock, disableAdfr);
        if (r.ok && !r.pausedByPowerSave && effectiveRateId != Prefs.RATE_AUTO) {
            verifyAndEscalateAsync(ctx, DeviceProfile.getDefaultDisplaySafe(ctx), effectiveRateId, strongLock, null);
        }
    }

    public static void clearForegroundAppAndRestore(Context ctx) {
        sActiveForegroundPkg = null;
        resetAppliedCache();
        try {
            applyCurrent(ctx);
        } catch (Throwable ignored) {}
    }

    private static IBinder getSystemServiceBinder(String name) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method getSvc = sm.getMethod("getService", String.class);
            Object b = getSvc.invoke(null, name);
            if (b instanceof IBinder) {
                return (IBinder) b;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static BinderEndpoint resolveEndpoint() {
        BinderEndpoint cached = sCachedEndpoint;
        if (cached != null && cached.binder.isBinderAlive()) {
            return cached;
        }

        // 1. Modern Oplus unified service (ColorOS 12-17 / OxygenOS 12-17 / realme UI 3-8)
        IBinder oplus = getSystemServiceBinder(SERVICE_OPLUS);
        if (oplus != null) {
            sCachedEndpoint = buildEndpoint(oplus, SERVICE_OPLUS, DESCRIPTOR_OPLUS);
            return sCachedEndpoint;
        }

        // 2. Legacy ColorOS 11 / realme UI 2 service (often exposes IOplusScreenMode under opposcreenmode)
        IBinder oppo = getSystemServiceBinder(SERVICE_OPPO_LEGACY);
        if (oppo != null) {
            sCachedEndpoint = buildEndpoint(oppo, SERVICE_OPPO_LEGACY, DESCRIPTOR_OPPO_LEGACY);
            return sCachedEndpoint;
        }

        return null;
    }

    /**
     * Queries binder.getInterfaceDescriptor() live and dynamically probes Stub transaction IDs
     * across ColorOS 11-17 via both getDefaultTransactionName(int) and static TRANSACTION_*
     * fields so ColorOS 11 (opposcreenmode -> IOplusScreenMode) and shifted AIDL ordinals on
     * ColorOS 16/16.1/17 are resolved accurately.
     */
    private static BinderEndpoint buildEndpoint(IBinder binder, String serviceName,
                                                String fallbackDescriptor) {
        String liveDesc = null;
        try {
            liveDesc = binder.getInterfaceDescriptor();
        } catch (Throwable ignored) {}
        boolean liveProbed = (liveDesc != null && !liveDesc.trim().isEmpty());
        String descriptor = liveProbed ? liveDesc.trim() : fallbackDescriptor;
        String liveDescriptorLabel = liveProbed ? descriptor : ("fallback:" + descriptor);
        String stubClassName = descriptor + "$Stub";
        boolean isLegacyOppo = !DESCRIPTOR_OPLUS.equals(descriptor);

        int txPsWithToken = DEFAULT_TX_ENTER_PS_ON_RATE_WITH_TOKEN;
        int txPsLegacy = DEFAULT_TX_ENTER_PS_ON_RATE;
        int txNormalWithToken = DEFAULT_TX_REQUEST_RATE_WITH_TOKEN;
        int txNormalLegacy = DEFAULT_TX_REQUEST_RATE;
        int txMemcRate = DEFAULT_TX_REQUEST_MEMC_RATE;
        int txNearFlashWithToken = DEFAULT_TX_REQUEST_NEAR_FLASH_WITH_TOKEN;
        int txKeepHighRate = DEFAULT_TX_KEEP_HIGH_REFRESH_RATE;

        String probeSource = "defaults";
        boolean probedAny = false;
        boolean foundPsWithToken = false;
        boolean foundPsLegacy = false;
        boolean foundNormalWithToken = false;
        boolean foundMemcRate = false;
        boolean foundNearFlash = false;
        boolean foundKeepHighRate = false;

        // 1. Try Stub.getDefaultTransactionName(code)
        try {
            Class<?> stub = Class.forName(stubClassName);
            Method getName = stub.getMethod("getDefaultTransactionName", int.class);
            for (int code = 1; code <= 64; code++) {
                Object nameObj = getName.invoke(null, code);
                if (!(nameObj instanceof String)) continue;
                probedAny = true;
                probeSource = "txName";
                String name = (String) nameObj;
                if ("enterPSModeOnRateWithToken".equals(name)) {
                    txPsWithToken = code;
                    foundPsWithToken = true;
                } else if ("enterPSModeOnRate".equals(name)) {
                    txPsLegacy = code;
                    foundPsLegacy = true;
                } else if ("requestRefreshRateWithToken".equals(name)) {
                    txNormalWithToken = code;
                    foundNormalWithToken = true;
                } else if ("requestRefreshRate".equals(name)) {
                    txNormalLegacy = code;
                } else if ("requestMemcRefreshRate".equals(name)) {
                    txMemcRate = code;
                    foundMemcRate = true;
                } else if ("requestNearFlashWithToken".equals(name)) {
                    txNearFlashWithToken = code;
                    foundNearFlash = true;
                } else if ("keepHighRefreshRate".equals(name)) {
                    txKeepHighRate = code;
                    foundKeepHighRate = true;
                }
            }
        } catch (Throwable ignored) {}

        // 2. Fallback: reflect static TRANSACTION_* int fields on Stub if method probe yielded nothing
        if (!probedAny) {
            try {
                Class<?> stub = Class.forName(stubClassName);
                for (Field f : stub.getDeclaredFields()) {
                    String fn = f.getName();
                    if (!fn.startsWith("TRANSACTION_")) continue;
                    f.setAccessible(true);
                    Object val = f.get(null);
                    if (!(val instanceof Integer)) continue;
                    int code = (Integer) val;
                    probedAny = true;
                    probeSource = "txFields";
                    String name = fn.substring("TRANSACTION_".length());
                    if ("enterPSModeOnRateWithToken".equals(name)) {
                        txPsWithToken = code;
                        foundPsWithToken = true;
                    } else if ("enterPSModeOnRate".equals(name)) {
                        txPsLegacy = code;
                        foundPsLegacy = true;
                    } else if ("requestRefreshRateWithToken".equals(name)) {
                        txNormalWithToken = code;
                        foundNormalWithToken = true;
                    } else if ("requestRefreshRate".equals(name)) {
                        txNormalLegacy = code;
                    } else if ("requestMemcRefreshRate".equals(name)) {
                        txMemcRate = code;
                        foundMemcRate = true;
                    } else if ("requestNearFlashWithToken".equals(name)) {
                        txNearFlashWithToken = code;
                        foundNearFlash = true;
                    } else if ("keepHighRefreshRate".equals(name)) {
                        txKeepHighRate = code;
                        foundKeepHighRate = true;
                    }
                }
            } catch (Throwable ignored) {}
        }

        boolean isModernOplus = !isLegacyOppo;
        int sdk = Build.VERSION.SDK_INT;
        boolean hasPsWithToken = probedAny ? foundPsWithToken : isModernOplus;
        boolean hasPsLegacy = probedAny ? foundPsLegacy : (isLegacyOppo || sdk <= 30);
        boolean hasNormalWithToken = probedAny ? foundNormalWithToken : isModernOplus;
        // Gate unprobed high-TX defaults conservatively so older ColorOS versions never hit wrong ordinals
        boolean hasMemcRate = probedAny ? foundMemcRate : (isModernOplus && sdk >= 33);
        boolean hasKeepHighRate = probedAny ? foundKeepHighRate : (isModernOplus && sdk >= 33);
        boolean hasNearFlash = probedAny ? foundNearFlash : (isModernOplus && sdk >= 34);

        return new BinderEndpoint(
                binder, serviceName, descriptor, liveDescriptorLabel, isLegacyOppo, probeSource,
                txPsWithToken, hasPsWithToken, txPsLegacy, hasPsLegacy,
                txNormalWithToken, hasNormalWithToken, txNormalLegacy,
                txMemcRate, hasMemcRate,
                txNearFlashWithToken, hasNearFlash,
                txKeepHighRate, hasKeepHighRate);
    }

    public static boolean isServiceAvailable() {
        return resolveEndpoint() != null;
    }

    public static String getEngineLabel(Context ctx) {
        BinderEndpoint ep = resolveEndpoint();
        if (ep != null) {
            return ep.serviceName + " 就绪";
        }
        if (hasWriteSettingsPermission(ctx) || hasSecureSettingsPermission(ctx)
                || ShizukuBridge.isPermissionGranted()) {
            return "系统设置回退模式";
        }
        return "未找到 Oplus 服务";
    }

    // ---- Low-level Binder & Reflection Primitives ----

    private static boolean transactBoolIntToken(IBinder binder, String descriptor, int txCode,
                                                boolean open, int rateId, IBinder token,
                                                boolean readBoolReply) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            data.writeInt(open ? 1 : 0);
            data.writeInt(rateId);
            data.writeStrongBinder(token);
            binder.transact(txCode, data, reply, 0);
            reply.readException();
            return readBoolReply && reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean transactBoolInt(IBinder binder, String descriptor, int txCode,
                                           boolean open, int rateId,
                                           boolean readBoolReply) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            data.writeInt(open ? 1 : 0);
            data.writeInt(rateId);
            binder.transact(txCode, data, reply, 0);
            reply.readException();
            return readBoolReply && reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void transactIntOneway(IBinder binder, String descriptor, int txCode, int arg) throws Exception {
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            data.writeInt(arg);
            binder.transact(txCode, data, null, IBinder.FLAG_ONEWAY);
        } finally {
            data.recycle();
        }
    }

    private static void callOplusDisplayModeManagerReflect(boolean open, int rateId) throws Exception {
        Class<?> mgrCls = Class.forName(MGR_OPLUS);
        Method getInst = mgrCls.getMethod("getInstance");
        Object inst = getInst.invoke(null);
        if (inst == null) {
            throw new IllegalStateException("OplusDisplayModeManager.getInstance() returned null");
        }
        Method enter = mgrCls.getMethod("enterPSModeOnRate", boolean.class, int.class);
        enter.invoke(inst, open, rateId);
    }

    // ---- Persistent dirty-flag helpers ----

    private static boolean isNearFlashDirty(Context ctx) {
        return sUsedNearFlash || (ctx != null && Prefs.isDirtyNearFlash(ctx));
    }

    private static void markNearFlashDirty(Context ctx, boolean dirty) {
        sUsedNearFlash = dirty;
        if (ctx != null) Prefs.setDirtyNearFlash(ctx, dirty);
    }

    private static boolean isFodDirty(Context ctx) {
        return sUsedFodKeepHigh || (ctx != null && Prefs.isDirtyFod130(ctx));
    }

    private static void markFodDirty(Context ctx, boolean dirty) {
        sUsedFodKeepHigh = dirty;
        if (ctx != null) Prefs.setDirtyFod130(ctx, dirty);
    }

    private static boolean isShizukuDirty(Context ctx) {
        return sUsedShizukuLock || (ctx != null && Prefs.isDirtyShizukuSim(ctx));
    }

    private static void markShizukuDirty(Context ctx, boolean dirty) {
        sUsedShizukuLock = dirty;
        if (ctx != null) Prefs.setDirtyShizukuSim(ctx, dirty);
    }

    private static boolean isSysSettingsDirty(Context ctx) {
        return sUsedSysSettings || (ctx != null && Prefs.isDirtySysSettings(ctx));
    }

    private static void markSysSettingsDirty(Context ctx, boolean dirty) {
        sUsedSysSettings = dirty;
        if (ctx != null) Prefs.setDirtySysSettings(ctx, dirty);
    }

    private static String buildShizukuServiceCallCmd(BinderEndpoint ep, boolean open, int rateId) {
        String svc = (ep != null) ? ep.serviceName : SERVICE_OPLUS;
        int openInt = open ? 1 : 0;
        if (ep != null && ep.isLegacyOppo && !ep.hasPsWithToken) {
            return "service call " + svc + " " + ep.txPsLegacy
                    + " i32 " + openInt + " i32 " + rateId;
        }
        int tx = (ep != null && ep.hasPsWithToken) ? ep.txPsWithToken : DEFAULT_TX_ENTER_PS_ON_RATE_WITH_TOKEN;
        // Literal "null" writes a null strong binder (writeStrongBinder(nullptr)), NOT "i32 0"
        return "service call " + svc + " " + tx
                + " i32 " + openInt + " i32 " + rateId + " null";
    }

    private static String buildShizukuCombinedCmd(BinderEndpoint ep, boolean open, int rateId, boolean silenceServiceCall) {
        String svc = (ep != null) ? ep.serviceName : SERVICE_OPLUS;
        int openInt = open ? 1 : 0;
        // Redirect BOTH stdout and stderr on dumpsys so DevOpts-OFF full table dumps never fill pipes
        String svcCall = buildShizukuServiceCallCmd(ep, open, rateId);
        if (silenceServiceCall) {
            return "dumpsys " + svc + " simulate_ratingmode " + openInt + " " + rateId
                    + " >/dev/null 2>&1; " + svcCall + " >/dev/null 2>&1";
        }
        return "dumpsys " + svc + " simulate_ratingmode " + openInt + " " + rateId
                + " >/dev/null 2>&1 && echo __DS_OK__; " + svcCall;
    }

    private static boolean callShizukuLockSync(BinderEndpoint ep, boolean open, int rateId) {
        if (!ShizukuBridge.isPermissionGranted()) return false;
        String cmd = buildShizukuCombinedCmd(ep, open, rateId, false);
        ShizukuBridge.ShellResult res = ShizukuBridge.runShellCommandWithOutputSync(cmd);
        boolean dsOk = res.stdout.contains("__DS_OK__");
        boolean svcOk = res.ok && res.stdout.contains("Parcel(00000000");
        if (!svcOk) {
            String cleanedOut = res.stdout.replace("__DS_OK__", "").trim();
            String detail = !cleanedOut.isEmpty() ? cleanedOut : res.stderr.trim();
            if (!detail.isEmpty()) {
                sLastLockError = PATH_SHIZUKU_SIM + ":" + truncate(detail.replace('\n', ' '), 48);
            }
            Log.w(TAG, "Shizuku service call rejected (dsOk=" + dsOk + "): exit="
                    + res.exitCode + " out=" + truncate(detail, 120));
        }
        // Return true if either service call OR dumpsys succeeded so markShizukuDirty is set
        // and verifyAndEscalateAsync validates real live Hz (cleaning up if Hz didn't change)
        return svcOk || dsOk;
    }

    private static void releaseShizukuVoteAsync(Context ctx, BinderEndpoint ep) {
        if (ShizukuBridge.isPermissionGranted()) {
            String cmd = buildShizukuCombinedCmd(ep, false, 0, true);
            ShizukuBridge.runShellCommandAsync(cmd, null);
            markShizukuDirty(ctx, false);
        }
    }

    private static boolean isFod130Eligible(Context ctx, Display display, int rateId) {
        if (!Prefs.isHighRefreshRate(rateId)) return false;
        float targetHz = Prefs.getHzForRateId(rateId);
        float maxHz = DeviceProfile.getDisplayMaxHz(display);
        if (maxHz < 60f) {
            maxHz = Prefs.getHzForRateId(DeviceProfile.getMaxSupportedRateId(ctx));
        }
        if (maxHz < 60f) return false;
        // ColorOS keepHighRefreshRate(1) enforces getMaxRateIdInLimit144() -> min(maxHz, 120Hz)
        float fodExpectedHz = Math.min(maxHz, 120f);
        return Math.abs(targetHz - fodExpectedHz) <= HZ_MATCH_TOLERANCE;
    }

    private static boolean trySinglePath(Context ctx, BinderEndpoint ep, String path,
                                         int rateId, StringBuilder trace) {
        try {
            switch (path) {
                case PATH_PS140_NULL:
                    if (ep == null || !ep.hasPsWithToken) return false;
                    transactBoolIntToken(ep.binder, ep.descriptor, ep.txPsWithToken, true, rateId, null, false);
                    appendTrace(trace, path + ":ok");
                    return true;
                case PATH_PS140_TOKEN:
                    if (ep == null || !ep.hasPsWithToken) return false;
                    transactBoolIntToken(ep.binder, ep.descriptor, ep.txPsWithToken, true, rateId, sSessionToken, false);
                    appendTrace(trace, path + ":ok");
                    return true;
                case PATH_PS140_LEGACY:
                    if (ep == null || (!ep.isLegacyOppo && (ep.hasPsWithToken || !ep.hasPsLegacy))) return false;
                    transactBoolInt(ep.binder, ep.descriptor, ep.txPsLegacy, true, rateId, false);
                    appendTrace(trace, path + ":ok");
                    return true;
                case PATH_MGR_PS140:
                    callOplusDisplayModeManagerReflect(true, rateId);
                    sUsedMgrReflect = true;
                    appendTrace(trace, path + ":ok");
                    return true;
                case PATH_NEARFLASH_150:
                    if (ep == null || !ep.hasNearFlash) return false;
                    boolean nfOk = transactBoolIntToken(
                            ep.binder, ep.descriptor, ep.txNearFlashWithToken, true, rateId, null, true);
                    if (nfOk) {
                        markNearFlashDirty(ctx, true);
                    }
                    appendTrace(trace, path + ":" + (nfOk ? "ok" : "false"));
                    return nfOk;
                case PATH_NORM70_NULL:
                    if (ep == null || !ep.hasNormalWithToken) return false;
                    boolean nOk = transactBoolIntToken(
                            ep.binder, ep.descriptor, ep.txNormalWithToken, true, rateId, null, true);
                    appendTrace(trace, path + ":" + (nOk ? "ok" : "false"));
                    return nOk;
                case PATH_MEMC70:
                    if (ep == null || !ep.hasMemcRate) return false;
                    boolean mOk = transactBoolInt(
                            ep.binder, ep.descriptor, ep.txMemcRate, true, rateId, true);
                    appendTrace(trace, path + ":" + (mOk ? "ok" : "false"));
                    return mOk;
                case PATH_NORM70_TOKEN:
                    if (ep == null || !ep.hasNormalWithToken) return false;
                    boolean ntOk = transactBoolIntToken(
                            ep.binder, ep.descriptor, ep.txNormalWithToken, true, rateId, sSessionToken, true);
                    appendTrace(trace, path + ":" + (ntOk ? "ok" : "false"));
                    return ntOk;
                case PATH_NORM70_LEGACY:
                    if (ep == null) return false;
                    boolean nlOk = transactBoolInt(
                            ep.binder, ep.descriptor, ep.txNormalLegacy, true, rateId, true);
                    appendTrace(trace, path + ":" + (nlOk ? "ok" : "false"));
                    return nlOk;
                case PATH_FOD130:
                    if (ep == null || !ep.hasKeepHighRate) return false;
                    transactIntOneway(ep.binder, ep.descriptor, ep.txKeepHighRate, 1);
                    markFodDirty(ctx, true);
                    appendTrace(trace, path + ":ok");
                    return true;
                case PATH_SHIZUKU_SIM:
                    if (!ShizukuBridge.isPermissionGranted()) {
                        appendTrace(trace, path + ":skip");
                        return false;
                    }
                    // Never block the Main Thread with synchronous Shizuku shell IPC
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        markShizukuDirty(ctx, true);
                        final Context appCtx = ctx.getApplicationContext();
                        String asyncCmd = buildShizukuCombinedCmd(ep, true, rateId, true);
                        ShizukuBridge.runShellCommandAsync(asyncCmd, () -> requestTileUpdate(appCtx));
                        appendTrace(trace, path + ":async");
                        return true;
                    }
                    boolean sOk = callShizukuLockSync(ep, true, rateId);
                    if (sOk) {
                        markShizukuDirty(ctx, true);
                    }
                    appendTrace(trace, path + ":" + (sOk ? "ok" : "fail"));
                    return sOk;
                case PATH_SYS_SETTINGS:
                    boolean sysOk = applySettingsFallback(ctx, rateId);
                    appendTrace(trace, path + ":" + (sysOk ? "ok" : "skip"));
                    return sysOk;
                default:
                    return false;
            }
        } catch (Throwable t) {
            String err = t.getClass().getSimpleName()
                    + (t.getMessage() != null ? "(" + truncate(t.getMessage(), 48) + ")" : "");
            sLastLockError = path + ":" + err;
            appendTrace(trace, path + ":ERR[" + err + "]");
            Log.w(TAG, "Lock path " + path + " failed", t);
            return false;
        }
    }

    private static void releaseNormalVotes(BinderEndpoint ep) {
        if (ep == null) return;
        if (ep.hasNormalWithToken) {
            try {
                transactBoolIntToken(ep.binder, ep.descriptor, ep.txNormalWithToken, false, 0, null, true);
            } catch (Throwable ignored) {}
            try {
                transactBoolIntToken(ep.binder, ep.descriptor, ep.txNormalWithToken, false, 0, sSessionToken, true);
            } catch (Throwable ignored) {}
        }
        if (ep.hasMemcRate) {
            try {
                transactBoolInt(ep.binder, ep.descriptor, ep.txMemcRate, false, 0, true);
            } catch (Throwable ignored) {}
        }
        try {
            transactBoolInt(ep.binder, ep.descriptor, ep.txNormalLegacy, false, 0, true);
        } catch (Throwable ignored) {}
    }

    private static void releaseHighVotes(Context ctx, BinderEndpoint ep) {
        if (ep != null) {
            if (ep.isLegacyOppo || (!ep.hasPsWithToken && ep.hasPsLegacy)) {
                try {
                    transactBoolInt(ep.binder, ep.descriptor, ep.txPsLegacy, false, 0, false);
                } catch (Throwable ignored) {}
            }
            if (ep.hasPsWithToken) {
                try {
                    transactBoolIntToken(ep.binder, ep.descriptor, ep.txPsWithToken, false, 0, null, false);
                } catch (Throwable ignored) {}
                try {
                    transactBoolIntToken(ep.binder, ep.descriptor, ep.txPsWithToken, false, 0, sSessionToken, false);
                } catch (Throwable ignored) {}
            }
            if (isNearFlashDirty(ctx) && ep.hasNearFlash) {
                try {
                    transactBoolIntToken(ep.binder, ep.descriptor, ep.txNearFlashWithToken, false, 0, null, true);
                } catch (Throwable ignored) {}
                markNearFlashDirty(ctx, false);
            }
            if (isFodDirty(ctx) && ep.hasKeepHighRate) {
                try {
                    transactIntOneway(ep.binder, ep.descriptor, ep.txKeepHighRate, 0);
                } catch (Throwable ignored) {}
                markFodDirty(ctx, false);
            }
        }
        // Always release reflection and Shizuku votes even when ep == null or after process restart
        if (sUsedMgrReflect) {
            try {
                callOplusDisplayModeManagerReflect(false, 0);
            } catch (Throwable ignored) {}
            sUsedMgrReflect = false;
        }
        if (isShizukuDirty(ctx)) {
            releaseShizukuVoteAsync(ctx, ep);
        }
    }

    private static void releaseSysSettingsIfDirty(Context ctx) {
        if (!isSysSettingsDirty(ctx)) return;
        boolean resetOk = applySettingsFallback(ctx, Prefs.RATE_AUTO);
        if (resetOk) {
            markSysSettingsDirty(ctx, false);
        }
    }

    private static boolean applySettingsFallback(Context ctx, int effectiveRateId) {
        boolean canWriteSys = hasWriteSettingsPermission(ctx);
        boolean canWriteSec = hasSecureSettingsPermission(ctx);
        boolean shizukuReady = ShizukuBridge.isPermissionGranted();
        boolean anyWritten = false;

        float hz = Prefs.getHzForRateId(effectiveRateId);
        float maxHz = Prefs.getHzForRateId(DeviceProfile.getMaxSupportedRateId(ctx));
        if (maxHz < 60f) maxHz = 60f;

        // 1. Settings.System min_refresh_rate / peak_refresh_rate strictly requires WRITE_SETTINGS (or Shizuku)
        if (canWriteSys) {
            try {
                if (effectiveRateId == Prefs.RATE_AUTO) {
                    Settings.System.putFloat(ctx.getContentResolver(), "min_refresh_rate", 0f);
                    Settings.System.putFloat(ctx.getContentResolver(), "peak_refresh_rate", maxHz);
                } else {
                    Settings.System.putFloat(ctx.getContentResolver(), "peak_refresh_rate", hz);
                    Settings.System.putFloat(ctx.getContentResolver(), "min_refresh_rate", hz);
                }
                anyWritten = true;
            } catch (Throwable t) {
                Log.w(TAG, "Settings.System fallback failed", t);
            }
        } else if (shizukuReady) {
            String cmd;
            if (effectiveRateId == Prefs.RATE_AUTO) {
                cmd = "settings put system min_refresh_rate 0; settings put system peak_refresh_rate "
                        + Math.round(maxHz);
            } else {
                int hzInt = Math.round(hz);
                cmd = "settings put system peak_refresh_rate " + hzInt
                        + "; settings put system min_refresh_rate " + hzInt;
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                ShizukuBridge.runShellCommandAsync(cmd, null);
                anyWritten = true;
            } else {
                anyWritten = ShizukuBridge.runShellCommandSync(cmd);
            }
        }

        // 2. Separately support Oplus Settings.Secure rate mode when WRITE_SECURE_SETTINGS is granted
        if (canWriteSec
                && effectiveRateId >= Prefs.RATE_AUTO && effectiveRateId <= Prefs.RATE_144
                && (resolveEndpoint() != null || DeviceProfile.isLikelyOplusDevice())) {
            try {
                Settings.Secure.putInt(ctx.getContentResolver(), SECURE_OPLUS_REFRESH_RATE, effectiveRateId);
                anyWritten = true;
            } catch (Throwable t) {
                Log.w(TAG, "Settings.Secure oplus_customize_screen_refresh_rate write failed", t);
            }
        }

        if (anyWritten) {
            markSysSettingsDirty(ctx, effectiveRateId != Prefs.RATE_AUTO);
        }
        return anyWritten;
    }

    public static ApplyResult applyCurrent(Context ctx) {
        int rateId = resolveEffectiveTargetRateId(ctx);
        boolean strongLock = Prefs.isStrongLock(ctx);
        boolean disableAdfr = Prefs.isDisableAdfr(ctx);
        return apply(ctx, rateId, strongLock, disableAdfr);
    }

    public static ApplyResult apply(Context ctx, int rateId, boolean strongLock, boolean disableAdfr) {
        sVerifyGen.incrementAndGet();
        sLastVerifyMismatch = false;
        PowerSaveWatcherJobService.syncSchedule(ctx);

        boolean pausedByPowerSave = Prefs.isDisableOnPowerSave(ctx)
                && Prefs.isHighRefreshRate(rateId)
                && isPowerSaveActive(ctx);
        int effectiveRateId = pausedByPowerSave ? Prefs.RATE_AUTO : rateId;

        BinderEndpoint ep = resolveEndpoint();
        StringBuilder trace = new StringBuilder();
        sLastLockError = "";
        boolean normalModeNotAccepted = false;
        String usedPath = PATH_AUTO;

        try {
            if (effectiveRateId == Prefs.RATE_AUTO) {
                // Returning to Auto or pausing for power-save ALWAYS releases all dirty votes & sys settings
                releaseHighVotes(ctx, ep);
                releaseNormalVotes(ep);
                if (ep == null) {
                    if (isSysSettingsDirty(ctx)) {
                        releaseSysSettingsIfDirty(ctx);
                    } else if (hasWriteSettingsPermission(ctx) || hasSecureSettingsPermission(ctx)
                            || ShizukuBridge.isPermissionGranted()) {
                        applySettingsFallback(ctx, Prefs.RATE_AUTO);
                    }
                } else {
                    releaseSysSettingsIfDirty(ctx);
                }
                usedPath = PATH_AUTO;
                appendTrace(trace, "auto:released");
            } else if (ep != null) {
                if (strongLock) {
                    releaseNormalVotes(ep);
                    String savedCompat = Prefs.getPreferredCompatPath(ctx);
                    // Clean up previous extra/stale escalation votes before re-applying
                    if (isNearFlashDirty(ctx) && ep.hasNearFlash) {
                        try {
                            transactBoolIntToken(ep.binder, ep.descriptor, ep.txNearFlashWithToken, false, 0, null, true);
                        } catch (Throwable ignored) {}
                        markNearFlashDirty(ctx, false);
                    }
                    if (isFodDirty(ctx) && ep.hasKeepHighRate) {
                        try {
                            transactIntOneway(ep.binder, ep.descriptor, ep.txKeepHighRate, 0);
                        } catch (Throwable ignored) {}
                        markFodDirty(ctx, false);
                    }
                    if (sUsedMgrReflect && !PATH_MGR_PS140.equals(savedCompat)) {
                        try {
                            callOplusDisplayModeManagerReflect(false, 0);
                        } catch (Throwable ignored) {}
                        sUsedMgrReflect = false;
                    }
                    if (isShizukuDirty(ctx) && !PATH_SHIZUKU_SIM.equals(savedCompat)) {
                        releaseShizukuVoteAsync(ctx, ep);
                    }
                    if (isSysSettingsDirty(ctx) && !PATH_SYS_SETTINGS.equals(savedCompat)) {
                        releaseSysSettingsIfDirty(ctx);
                    }

                    usedPath = applyStrongPrimary(ctx, ep, effectiveRateId, trace);
                    if (usedPath == null) {
                        throw new IllegalStateException(
                                sLastLockError.isEmpty() ? "所有强锁通道均未接受请求" : sLastLockError);
                    }
                } else {
                    releaseHighVotes(ctx, ep);
                    releaseSysSettingsIfDirty(ctx);
                    usedPath = applyNormalPrimary(ctx, ep, effectiveRateId, trace);
                    if (usedPath == null) {
                        normalModeNotAccepted = true;
                        usedPath = PATH_NORM70_NULL;
                    }
                }
            } else {
                boolean fallbackOk = applySettingsFallback(ctx, effectiveRateId);
                if (!fallbackOk) {
                    throw new IllegalStateException("未检测到 Oplus 刷新率服务，且未授予系统修改权限");
                }
                usedPath = PATH_SYS_SETTINGS;
                appendTrace(trace, "sys_settings:ok");
            }

            sActiveLockPath = usedPath;
            sLastApplyTrace = trace.toString();

            boolean adfrUpdated = false;
            boolean permMissing = false;
            boolean wantAntiDrop = (effectiveRateId != Prefs.RATE_AUTO && disableAdfr);
            // Only write ADFR/VRR settings when oplus_vrr_service actually exists on this device
            if (hasVrrService()) {
                boolean shizukuReady = ShizukuBridge.isPermissionGranted();
                int targetAdfrVal = wantAntiDrop ? 3 : 0;
                int targetFactoryVal = wantAntiDrop ? 1 : 0;
                boolean secureWritten = false;
                if (hasSecureSettingsPermission(ctx)) {
                    try {
                        Settings.Secure.putInt(ctx.getContentResolver(), SECURE_SHUTDOWN_ADFR_OTI, targetAdfrVal);
                        adfrUpdated = true;
                        secureWritten = true;
                    } catch (SecurityException se) {
                        permMissing = true;
                        Log.w(TAG, "WRITE_SECURE_SETTINGS rejected", se);
                    }
                } else if (!shizukuReady) {
                    permMissing = true;
                }
                if (shizukuReady) {
                    String cmd = secureWritten
                            ? ("settings put system " + SYSTEM_ADFR_FACTORY_MODE + " " + targetFactoryVal)
                            : ("settings put system " + SYSTEM_ADFR_FACTORY_MODE + " " + targetFactoryVal
                                + "; settings put secure " + SECURE_SHUTDOWN_ADFR_OTI + " " + targetAdfrVal);
                    ShizukuBridge.runShellCommandAsync(cmd, () -> requestTileUpdate(ctx));
                    adfrUpdated = true;
                    permMissing = false;
                }
            }

            sLastAppliedEffectiveRateId = effectiveRateId;
            sLastAppliedStrong = strongLock;
            sLastAppliedWantAntiDrop = wantAntiDrop;

            requestTileUpdate(ctx);
            String msg;
            if (pausedByPowerSave) {
                msg = "省电模式已暂停高刷，退出省电后将自动恢复 " + Prefs.rateLabel(rateId);
            } else if (effectiveRateId == Prefs.RATE_AUTO) {
                msg = "已恢复系统自动刷新率";
            } else if (normalModeNotAccepted) {
                msg = "该机型 70 级接口受插帧芯片限制，请开启「强锁模式」锁定 " + Prefs.rateLabel(effectiveRateId);
            } else if (ep == null) {
                msg = "已通过系统配置回退锁定 " + Prefs.rateLabel(effectiveRateId);
            } else if (!PATH_PS140_NULL.equals(usedPath) && !PATH_PS140_LEGACY.equals(usedPath)
                    && !PATH_NORM70_NULL.equals(usedPath) && !PATH_NORM70_LEGACY.equals(usedPath)) {
                msg = "已锁定 " + Prefs.rateLabel(effectiveRateId) + "（" + describeLockPath(usedPath) + "）";
            } else {
                msg = "已锁定 " + Prefs.rateLabel(effectiveRateId) + (strongLock ? "（强锁）" : "（温控友好）");
            }
            return new ApplyResult(true, adfrUpdated, permMissing, pausedByPowerSave, usedPath, msg);
        } catch (Throwable t) {
            sLastApplyTrace = trace.toString();
            Log.e(TAG, "apply failed", t);
            requestTileUpdate(ctx);
            return new ApplyResult(false, false, false, pausedByPowerSave, usedPath, "执行失败：" + t.getMessage());
        }
    }

    private static String applyStrongPrimary(Context ctx, BinderEndpoint ep, int rateId, StringBuilder trace) {
        // Legacy Oppo / ColorOS 11 endpoint without enterPSModeOnRateWithToken
        if (ep.isLegacyOppo && !ep.hasPsWithToken) {
            String savedCompat = Prefs.getPreferredCompatPath(ctx);
            if ((PATH_SHIZUKU_SIM.equals(savedCompat) || PATH_SYS_SETTINGS.equals(savedCompat))
                    && trySinglePath(ctx, ep, savedCompat, rateId, trace)) {
                return savedCompat;
            }
            if (trySinglePath(ctx, ep, PATH_PS140_LEGACY, rateId, trace)) {
                return PATH_PS140_LEGACY;
            }
            if (trySinglePath(ctx, ep, PATH_NORM70_LEGACY, rateId, trace)) {
                return PATH_NORM70_LEGACY;
            }
            if (trySinglePath(ctx, ep, PATH_SYS_SETTINGS, rateId, trace)) {
                return PATH_SYS_SETTINGS;
            }
            return null;
        }

        // If a ColorOS 16 compatibility path was previously verified on this device, hit it first
        String savedCompat = Prefs.getPreferredCompatPath(ctx);
        if (savedCompat != null && !savedCompat.isEmpty() && !PATH_PS140_NULL.equals(savedCompat)) {
            boolean allowSaved = true;
            if (PATH_FOD130.equals(savedCompat)) {
                allowSaved = isFod130Eligible(ctx, DeviceProfile.getDefaultDisplaySafe(ctx), rateId);
            }
            if (allowSaved && trySinglePath(ctx, ep, savedCompat, rateId, trace)) {
                return savedCompat;
            }
        }

        // Standard ColorOS 12-17 persistent 140-level lock (survives app kill)
        if (trySinglePath(ctx, ep, PATH_PS140_NULL, rateId, trace)) {
            return PATH_PS140_NULL;
        }

        // ColorOS 11 IOplusScreenMode without WithToken falls back cleanly to txPsLegacy
        if (!ep.hasPsWithToken && ep.hasPsLegacy && trySinglePath(ctx, ep, PATH_PS140_LEGACY, rateId, trace)) {
            return PATH_PS140_LEGACY;
        }

        // NEVER fall back to no-op tx=11 on modern oplusscreenmode; cascade through real working paths!
        String[] syncFallbacks = {
                PATH_PS140_TOKEN,
                PATH_MGR_PS140,
                PATH_NEARFLASH_150,
                PATH_MEMC70,
                PATH_NORM70_NULL,
                PATH_NORM70_TOKEN,
                PATH_NORM70_LEGACY,
                PATH_SYS_SETTINGS
        };
        for (String p : syncFallbacks) {
            if (trySinglePath(ctx, ep, p, rateId, trace)) {
                return p;
            }
        }
        return null;
    }

    private static String applyNormalPrimary(Context ctx, BinderEndpoint ep, int rateId, StringBuilder trace) {
        // Hit persisted 70-level compatibility path first (e.g. PATH_MEMC70 on MEMC-chip models)
        String savedNormal = Prefs.getPreferredNormalCompatPath(ctx);
        if (savedNormal != null && !savedNormal.isEmpty() && !PATH_NORM70_NULL.equals(savedNormal)) {
            if (trySinglePath(ctx, ep, savedNormal, rateId, trace)) {
                return savedNormal;
            }
        }
        // 1. Standard 70-level requestRefreshRateWithToken(null)
        if (trySinglePath(ctx, ep, PATH_NORM70_NULL, rateId, trace)) {
            return PATH_NORM70_NULL;
        }
        // 2. MEMC-chip direct 70-level bypass (Find X8 Ultra / OnePlus 13 / Ace 5 Pro)
        if (trySinglePath(ctx, ep, PATH_MEMC70, rateId, trace)) {
            return PATH_MEMC70;
        }
        // 3. Token-bound 70-level
        if (trySinglePath(ctx, ep, PATH_NORM70_TOKEN, rateId, trace)) {
            return PATH_NORM70_TOKEN;
        }
        // 4. Legacy 70-level requestRefreshRate
        if (trySinglePath(ctx, ep, PATH_NORM70_LEGACY, rateId, trace)) {
            return PATH_NORM70_LEGACY;
        }
        return null;
    }

    /**
     * Verifies live Display.getMode().getRefreshRate() shortly after locking.
     * Checks physical display support BEFORE escalating so 60Hz foldable cover screens never
     * trigger escalation storms or wipe savedCompat. Cleans up every failed candidate vote.
     */
    public static void verifyAndEscalateAsync(Context ctx, Display display, int effectiveRateId,
                                              boolean strongLock, VerifyCallback callback) {
        if (effectiveRateId == Prefs.RATE_AUTO) {
            sLastVerifyMismatch = false;
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        final Display targetDisplay = (display != null) ? display : DeviceProfile.getDefaultDisplaySafe(appCtx);
        if (targetDisplay == null) {
            sLastVerifyMismatch = false;
            return;
        }
        final float targetHz = Prefs.getHzForRateId(effectiveRateId);
        if (targetHz <= 0f) return;

        // Guard BEFORE escalating: if the active panel physically cannot reach targetHz (e.g. 60Hz cover screen)
        if (!DeviceProfile.isTargetHzSupportedOnDisplay(targetDisplay, targetHz)) {
            float liveHz = readDisplayHz(appCtx, targetDisplay);
            float dispMaxHz = DeviceProfile.getDisplayMaxHz(targetDisplay);
            sLastVerifyMismatch = false;
            sLastVerifyLiveHz = Math.round(liveHz);
            sLastVerifyTargetHz = Math.round(targetHz);
            postVerify(callback, new VerifyResult(
                    true, false, false, false, true,
                    Math.round(liveHz), Math.round(targetHz), Math.round(dispMaxHz), sActiveLockPath));
            return;
        }

        final int gen = sVerifyGen.get();
        final int initialDelay = PATH_SHIZUKU_SIM.equals(sActiveLockPath) ? 500 : INITIAL_VERIFY_DELAY_MS;
        VERIFY_EXEC.execute(() -> {
            if (!sleepInterruptibly(initialDelay)) return;
            if (gen != sVerifyGen.get()) return;
            if (isPausedByPowerSave(appCtx)) return;

            // Re-check physical support after sleep in case foldable state switched mid-delay
            if (!DeviceProfile.isTargetHzSupportedOnDisplay(targetDisplay, targetHz)) {
                float liveHz = readDisplayHz(appCtx, targetDisplay);
                float dispMaxHz = DeviceProfile.getDisplayMaxHz(targetDisplay);
                sLastVerifyMismatch = false;
                sLastVerifyLiveHz = Math.round(liveHz);
                sLastVerifyTargetHz = Math.round(targetHz);
                postVerify(callback, new VerifyResult(
                        true, false, false, false, true,
                        Math.round(liveHz), Math.round(targetHz), Math.round(dispMaxHz), sActiveLockPath));
                return;
            }

            float liveHz = readDisplayHz(appCtx, targetDisplay);
            int dispMaxHz = Math.round(DeviceProfile.getDisplayMaxHz(targetDisplay));
            if (isHzMatching(liveHz, targetHz)) {
                sLastVerifyMismatch = false;
                sLastVerifyLiveHz = Math.round(liveHz);
                sLastVerifyTargetHz = Math.round(targetHz);
                postVerify(callback, new VerifyResult(
                        true, false, false, false, false,
                        Math.round(liveHz), Math.round(targetHz), dispMaxHz, sActiveLockPath));
                return;
            }

            // Live Hz did NOT reach target — run ColorOS 16/16.1 self-healing escalation
            BinderEndpoint ep = resolveEndpoint();
            StringBuilder trace = new StringBuilder(sLastApplyTrace);
            appendTrace(trace, "verify(" + Math.round(liveHz) + "!=" + Math.round(targetHz) + ")");

            List<String> candidates = buildEscalationCandidates(appCtx, ep, effectiveRateId, strongLock);
            String currentPath = sActiveLockPath;
            // Release a failed dirty/token fallback BEFORE trying recovery candidates so it
            // neither conflicts with candidates nor leaks if escalation transitions or exhausts
            if (isFallbackCleanupPath(currentPath)) {
                cleanupFailedCandidate(appCtx, ep, currentPath);
            }

            for (String path : candidates) {
                if (gen != sVerifyGen.get()) return;
                if (path.equals(currentPath)) continue;
                if (PATH_FOD130.equals(path) && !isFod130Eligible(appCtx, targetDisplay, effectiveRateId)) {
                    continue;
                }

                boolean called = trySinglePath(appCtx, ep, path, effectiveRateId, trace);
                if (!called) continue;

                if (!sleepInterruptibly(STEP_VERIFY_DELAY_MS)) return;
                if (gen != sVerifyGen.get()) return;

                liveHz = readDisplayHz(appCtx, targetDisplay);
                if (isHzMatching(liveHz, targetHz)) {
                    appendTrace(trace, "HIT[" + path + "=" + Math.round(liveHz) + "Hz]");
                    sActiveLockPath = path;
                    sLastApplyTrace = trace.toString();
                    sLastVerifyMismatch = false;
                    sLastVerifyLiveHz = Math.round(liveHz);
                    sLastVerifyTargetHz = Math.round(targetHz);
                    if (strongLock) {
                        Prefs.setPreferredCompatPath(appCtx, PATH_PS140_NULL.equals(path) ? "" : path);
                    } else {
                        Prefs.setPreferredNormalCompatPath(appCtx, PATH_NORM70_NULL.equals(path) ? "" : path);
                    }
                    requestTileUpdate(appCtx);
                    postVerify(callback, new VerifyResult(
                            true, true, false, false, false,
                            Math.round(liveHz), Math.round(targetHz), dispMaxHz, path));
                    return;
                } else {
                    appendTrace(trace, path + ":no_change(" + Math.round(liveHz) + "Hz)");
                    cleanupFailedCandidate(appCtx, ep, path);
                }
            }

            // All escalation paths exhausted and live Hz still does not match
            if (gen != sVerifyGen.get()) return;
            liveHz = readDisplayHz(appCtx, targetDisplay);
            boolean capped60 = (targetHz > 61f) && isSystemCappedAt60Hz(appCtx);
            boolean cappedBelow = isSystemCappedBelowTarget(appCtx, targetHz);
            // Do not wipe a working saved compat path when failure is due to a temporary system ceiling
            if (!capped60 && !cappedBelow) {
                if (strongLock) {
                    if (!Prefs.getPreferredCompatPath(appCtx).isEmpty()) {
                        Prefs.setPreferredCompatPath(appCtx, "");
                    }
                } else {
                    if (!Prefs.getPreferredNormalCompatPath(appCtx).isEmpty()) {
                        Prefs.setPreferredNormalCompatPath(appCtx, "");
                    }
                }
            }
            sLastApplyTrace = trace.toString();
            sLastVerifyMismatch = !isHzMatching(liveHz, targetHz);
            sLastVerifyLiveHz = Math.round(liveHz);
            sLastVerifyTargetHz = Math.round(targetHz);
            postVerify(callback, new VerifyResult(
                    !sLastVerifyMismatch, false, capped60, cappedBelow, false,
                    Math.round(liveHz), Math.round(targetHz), dispMaxHz, sActiveLockPath));
        });
    }

    private static boolean isFallbackCleanupPath(String path) {
        if (path == null) return false;
        switch (path) {
            case PATH_PS140_TOKEN:
            case PATH_MGR_PS140:
            case PATH_NEARFLASH_150:
            case PATH_FOD130:
            case PATH_NORM70_NULL:
            case PATH_NORM70_TOKEN:
            case PATH_MEMC70:
            case PATH_NORM70_LEGACY:
            case PATH_SHIZUKU_SIM:
            case PATH_SYS_SETTINGS:
                return true;
            default:
                return false;
        }
    }

    private static void cleanupFailedCandidate(Context ctx, BinderEndpoint ep, String path) {
        try {
            switch (path) {
                case PATH_PS140_TOKEN:
                    if (ep != null && ep.hasPsWithToken) {
                        transactBoolIntToken(ep.binder, ep.descriptor, ep.txPsWithToken, false, 0, sSessionToken, false);
                    }
                    break;
                case PATH_MGR_PS140:
                    callOplusDisplayModeManagerReflect(false, 0);
                    sUsedMgrReflect = false;
                    break;
                case PATH_NEARFLASH_150:
                    if (ep != null && ep.hasNearFlash) {
                        transactBoolIntToken(ep.binder, ep.descriptor, ep.txNearFlashWithToken, false, 0, null, true);
                    }
                    markNearFlashDirty(ctx, false);
                    break;
                case PATH_FOD130:
                    if (ep != null && ep.hasKeepHighRate) {
                        transactIntOneway(ep.binder, ep.descriptor, ep.txKeepHighRate, 0);
                    }
                    markFodDirty(ctx, false);
                    break;
                case PATH_NORM70_NULL:
                    if (ep != null && ep.hasNormalWithToken) {
                        transactBoolIntToken(ep.binder, ep.descriptor, ep.txNormalWithToken, false, 0, null, true);
                    }
                    break;
                case PATH_NORM70_TOKEN:
                    if (ep != null && ep.hasNormalWithToken) {
                        transactBoolIntToken(ep.binder, ep.descriptor, ep.txNormalWithToken, false, 0, sSessionToken, true);
                    }
                    break;
                case PATH_MEMC70:
                    if (ep != null && ep.hasMemcRate) {
                        transactBoolInt(ep.binder, ep.descriptor, ep.txMemcRate, false, 0, true);
                    }
                    break;
                case PATH_NORM70_LEGACY:
                    if (ep != null) {
                        transactBoolInt(ep.binder, ep.descriptor, ep.txNormalLegacy, false, 0, true);
                    }
                    break;
                case PATH_SHIZUKU_SIM:
                    if (ShizukuBridge.isPermissionGranted()) {
                        String cmd = buildShizukuCombinedCmd(ep, false, 0, true);
                        ShizukuBridge.runShellCommandSync(cmd);
                    }
                    markShizukuDirty(ctx, false);
                    break;
                case PATH_SYS_SETTINGS:
                    releaseSysSettingsIfDirty(ctx);
                    break;
                default:
                    break;
            }
        } catch (Throwable ignored) {}
    }

    private static List<String> buildEscalationCandidates(Context ctx, BinderEndpoint ep,
                                                          int rateId, boolean strongLock) {
        List<String> list = new ArrayList<>();
        if (ep != null) {
            if (!ep.isLegacyOppo && ep.hasPsWithToken) {
                if (strongLock) {
                    // Include primary null-token path so a failing savedCompat can recover back to it
                    list.add(PATH_PS140_NULL);
                    list.add(PATH_PS140_TOKEN);
                    list.add(PATH_MGR_PS140);
                    list.add(PATH_NEARFLASH_150);
                    list.add(PATH_MEMC70);
                    list.add(PATH_NORM70_NULL);
                    list.add(PATH_NORM70_TOKEN);
                    list.add(PATH_FOD130);
                } else {
                    list.add(PATH_NORM70_NULL);
                    list.add(PATH_MEMC70);
                    list.add(PATH_NORM70_TOKEN);
                    list.add(PATH_NORM70_LEGACY);
                }
            } else {
                // Legacy Oppo / ColorOS 11 endpoint without WithToken
                if (strongLock && (ep.isLegacyOppo || ep.hasPsLegacy)) {
                    list.add(PATH_PS140_LEGACY);
                }
                list.add(PATH_NORM70_LEGACY);
            }
        }
        if (ShizukuBridge.isPermissionGranted()) {
            list.add(PATH_SHIZUKU_SIM);
        }
        if (hasWriteSettingsPermission(ctx) || hasSecureSettingsPermission(ctx)
                || ShizukuBridge.isPermissionGranted()) {
            list.add(PATH_SYS_SETTINGS);
        }
        return list;
    }

    private static float readDisplayHz(Context ctx, Display fallbackDisplay) {
        try {
            if (fallbackDisplay != null) {
                Display.Mode m = fallbackDisplay.getMode();
                if (m != null) return m.getRefreshRate();
            }
        } catch (Throwable ignored) {}
        try {
            Display d = DeviceProfile.getDefaultDisplaySafe(ctx);
            if (d != null) {
                Display.Mode m = d.getMode();
                if (m != null) return m.getRefreshRate();
            }
        } catch (Throwable ignored) {}
        return 0f;
    }

    private static boolean isHzMatching(float liveHz, float targetHz) {
        return liveHz > 1f && Math.abs(liveHz - targetHz) <= HZ_MATCH_TOLERANCE;
    }

    private static boolean sleepInterruptibly(int ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void postVerify(VerifyCallback callback, VerifyResult res) {
        if (callback != null) {
            MAIN.post(() -> callback.onVerified(res));
        }
    }

    /**
     * Builds a concise, zero-PII diagnostic snippet for ColorOS 16 / model compatibility feedback.
     */
    public static String buildDiagnosticReport(Context ctx, Display display) {
        String ver = "1.4.4";
        try {
            ver = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Throwable ignored) {}

        StringBuilder sb = new StringBuilder();
        sb.append("[SmoothNya v").append(ver).append(" 诊断报告]\n");
        sb.append("Device: ").append(DeviceProfile.getDeviceDisplayName())
                .append(" (").append(Build.MODEL).append(") | ROM: ").append(DeviceProfile.getRomLabel())
                .append(" | API: ").append(Build.VERSION.SDK_INT)
                .append(" (Android ").append(Build.VERSION.RELEASE).append(")\n");
        sb.append("RomProps: oplusrom=").append(nonEmptyOrDash(DeviceProfile.getSystemProperty("ro.build.version.oplusrom")))
                .append(" realmeui=").append(nonEmptyOrDash(DeviceProfile.getSystemProperty("ro.build.version.realmeui")))
                .append(" oxygen=").append(nonEmptyOrDash(DeviceProfile.getSystemProperty("ro.oxygen.version")))
                .append(" region=").append(nonEmptyOrDash(DeviceProfile.getSystemProperty("ro.vendor.oplus.regionmark")))
                .append("\n");

        Display d = (display != null) ? display : DeviceProfile.getDefaultDisplaySafe(ctx);
        if (d != null) {
            try {
                Display.Mode cur = d.getMode();
                if (cur != null) {
                    sb.append("Display: ").append(cur.getPhysicalWidth()).append("x").append(cur.getPhysicalHeight())
                            .append(" cur=").append(Math.round(cur.getRefreshRate())).append("Hz (#").append(cur.getModeId())
                            .append(") | Modes: [");
                } else {
                    sb.append("Display: cur=null | Modes: [");
                }
                Display.Mode[] modes = d.getSupportedModes();
                if (modes != null) {
                    for (int i = 0; i < modes.length; i++) {
                        if (modes[i] == null) continue;
                        if (i > 0) sb.append(", ");
                        sb.append(Math.round(modes[i].getRefreshRate())).append("Hz#").append(modes[i].getModeId());
                    }
                }
                sb.append("]\n");
            } catch (Throwable ignored) {}
        }

        int devEnabled = -1;
        try {
            devEnabled = Settings.Global.getInt(ctx.getContentResolver(), "development_settings_enabled", -1);
        } catch (Throwable ignored) {}
        sb.append("SysSettings: oplus_rr=").append(getSystemRefreshSettingMode(ctx))
                .append(" peak=").append(String.format(Locale.US, "%.1f", getSystemPeakRefreshRate(ctx)))
                .append(" min=").append(String.format(Locale.US, "%.1f", getSystemMinRefreshRate(ctx)))
                .append(" adfr_oti=").append(getCurrentAdfrShutdownState(ctx))
                .append(" adfr_fac=").append(getCurrentAdfrFactoryMode(ctx))
                .append(" pwm=").append(getDisplayPwmSwitch(ctx))
                .append(" single_pulse=").append(getDisplaySinglePulseSwitch(ctx))
                .append(" dev=").append(devEnabled)
                .append(" pwrSave=").append(isPowerSaveActive(ctx)).append("\n");

        BinderEndpoint ep = resolveEndpoint();
        if (ep != null) {
            sb.append("Service: ").append(ep.serviceName)
                    .append(" | desc=").append(ep.liveInterfaceDescriptor)
                    .append(" | legacy=").append(ep.isLegacyOppo)
                    .append(" | probe=").append(ep.probeSource)
                    .append(" | tx(ps140=").append(ep.txPsWithToken)
                    .append(",psLeg=").append(ep.txPsLegacy)
                    .append(",n70=").append(ep.txNormalWithToken)
                    .append(",nLeg=").append(ep.txNormalLegacy)
                    .append(",memc=").append(ep.txMemcRate)
                    .append(",nf150=").append(ep.txNearFlashWithToken)
                    .append(",fod130=").append(ep.txKeepHighRate)
                    .append(") | vrr=").append(hasVrrService()).append("\n");
        } else {
            sb.append("Service: NONE | vrr=").append(hasVrrService()).append("\n");
        }

        int targetId = resolveEffectiveTargetRateId(ctx);
        String savedStrong = Prefs.getPreferredCompatPath(ctx);
        String savedNorm = Prefs.getPreferredNormalCompatPath(ctx);
        sb.append("Lock: target=").append(Prefs.rateLabel(targetId)).append("(id=").append(targetId).append(")")
                .append(" strong=").append(Prefs.isStrongLock(ctx))
                .append(" activePath=").append(sActiveLockPath)
                .append(" savedCompat=").append(savedStrong.isEmpty() ? "none" : savedStrong)
                .append(" savedNorm=").append(savedNorm.isEmpty() ? "none" : savedNorm)
                .append(" dirty(nf=").append(isNearFlashDirty(ctx))
                .append(",fod=").append(isFodDirty(ctx))
                .append(",shz=").append(isShizukuDirty(ctx))
                .append(",sys=").append(isSysSettingsDirty(ctx)).append(")")
                .append(" shizuku=").append(ShizukuBridge.isPermissionGranted())
                .append(" writeSec=").append(hasSecureSettingsPermission(ctx))
                .append(" writeSys=").append(hasWriteSettingsPermission(ctx)).append("\n");

        sb.append("Trace: ").append(sLastApplyTrace);
        if (!sLastLockError.isEmpty()) {
            sb.append(" | LastErr: ").append(sLastLockError);
        }
        return sb.toString();
    }

    private static String nonEmptyOrDash(String s) {
        return (s != null && !s.isEmpty()) ? s : "-";
    }

    private static void appendTrace(StringBuilder sb, String entry) {
        if (sb.length() > 0) sb.append(" -> ");
        sb.append(entry);
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    public static void requestTileUpdate(Context ctx) {
        try {
            TileService.requestListeningState(ctx.getApplicationContext(),
                    new ComponentName(ctx.getApplicationContext(), RefreshTileService.class));
        } catch (Throwable ignored) {}
    }
}
