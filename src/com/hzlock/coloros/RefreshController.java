package com.hzlock.coloros;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Parcel;
import android.os.PowerManager;
import android.provider.Settings;
import android.service.quicksettings.TileService;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * Universal refresh-rate controller supporting OPPO, OnePlus, and realme devices
 * across ColorOS 11-17, OxygenOS 12-17, and realme UI 3-7 without root.
 */
public final class RefreshController {
    private static final String TAG = "SmoothNya";

    private static final String SERVICE_OPLUS = "oplusscreenmode";
    private static final String DESCRIPTOR_OPLUS = "com.oplus.screenmode.IOplusScreenMode";
    private static final String STUB_OPLUS = "com.oplus.screenmode.IOplusScreenMode$Stub";

    private static final String SERVICE_OPPO_LEGACY = "opposcreenmode";
    private static final String DESCRIPTOR_OPPO_LEGACY = "com.oppo.screenmode.IOppoScreenMode";
    private static final String STUB_OPPO_LEGACY = "com.oppo.screenmode.IOppoScreenMode$Stub";

    private static final String SERVICE_VRR = "oplus_vrr_service";

    // Verified default transaction codes on ColorOS 12-17 / OxygenOS 12-17
    private static final int DEFAULT_TX_REQUEST_RATE = 4;
    private static final int DEFAULT_TX_ENTER_PS_ON_RATE = 11;
    private static final int DEFAULT_TX_REQUEST_RATE_WITH_TOKEN = 13;
    private static final int DEFAULT_TX_ENTER_PS_ON_RATE_WITH_TOKEN = 16;

    private static final String SECURE_SHUTDOWN_ADFR_OTI = "settings_shutdown_adfr_oti";
    private static final String SYSTEM_ADFR_FACTORY_MODE = "adfr_factory_mode";

    private static volatile BinderEndpoint sCachedEndpoint;
    private static volatile Boolean sHasVrrService;

    // Runtime foreground app tracking & deduplication cache for per-app rules
    private static volatile String sActiveForegroundPkg;
    private static volatile int sLastAppliedEffectiveRateId = -999;
    private static volatile boolean sLastAppliedStrong = false;
    private static volatile boolean sLastAppliedWantAntiDrop = false;

    private RefreshController() {}

    private static final class BinderEndpoint {
        final IBinder binder;
        final String serviceName;
        final String descriptor;
        final int txPsWithToken;
        final int txPsLegacy;
        final int txNormalWithToken;
        final int txNormalLegacy;
        final boolean hasPsWithToken;
        final boolean hasNormalWithToken;

        BinderEndpoint(IBinder binder, String serviceName, String descriptor,
                       int txPsWithToken, boolean hasPsWithToken, int txPsLegacy,
                       int txNormalWithToken, boolean hasNormalWithToken, int txNormalLegacy) {
            this.binder = binder;
            this.serviceName = serviceName;
            this.descriptor = descriptor;
            this.txPsWithToken = txPsWithToken;
            this.hasPsWithToken = hasPsWithToken;
            this.txPsLegacy = txPsLegacy;
            this.txNormalWithToken = txNormalWithToken;
            this.hasNormalWithToken = hasNormalWithToken;
            this.txNormalLegacy = txNormalLegacy;
        }
    }

    public static final class ApplyResult {
        public final boolean ok;
        public final boolean adfrUpdated;
        public final boolean adfrPermissionMissing;
        public final boolean pausedByPowerSave;
        public final String message;

        public ApplyResult(boolean ok, boolean adfrUpdated, boolean adfrPermissionMissing,
                           boolean pausedByPowerSave, String message) {
            this.ok = ok;
            this.adfrUpdated = adfrUpdated;
            this.adfrPermissionMissing = adfrPermissionMissing;
            this.pausedByPowerSave = pausedByPowerSave;
            this.message = message;
        }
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

    public static boolean isZeroDropActive(Context ctx) {
        return getCurrentAdfrShutdownState(ctx) == 3 || getCurrentAdfrFactoryMode(ctx) == 1;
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
            if (Settings.Global.getInt(ctx.getContentResolver(), "oplus_power_save_mode", 0) != 0) {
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
        apply(ctx, desiredRateId, strongLock, disableAdfr);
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

        // 1. Modern Oplus unified service (ColorOS 12-17 / OxygenOS 12-17 / realme UI 3-7)
        IBinder oplus = getSystemServiceBinder(SERVICE_OPLUS);
        if (oplus != null) {
            sCachedEndpoint = buildEndpoint(oplus, SERVICE_OPLUS, DESCRIPTOR_OPLUS, STUB_OPLUS);
            return sCachedEndpoint;
        }

        // 2. Legacy ColorOS 11 / OPPO Android 11 service
        IBinder oppo = getSystemServiceBinder(SERVICE_OPPO_LEGACY);
        if (oppo != null) {
            sCachedEndpoint = buildEndpoint(oppo, SERVICE_OPPO_LEGACY, DESCRIPTOR_OPPO_LEGACY, STUB_OPPO_LEGACY);
            return sCachedEndpoint;
        }

        return null;
    }

    /**
     * Dynamically probes Stub.getDefaultTransactionName(code) so transaction IDs stay
     * accurate across ColorOS 11-17 and OxygenOS 12-17, falling back cleanly to verified defaults.
     */
    private static BinderEndpoint buildEndpoint(IBinder binder, String serviceName,
                                                String descriptor, String stubClassName) {
        int txPsWithToken = DEFAULT_TX_ENTER_PS_ON_RATE_WITH_TOKEN;
        int txPsLegacy = DEFAULT_TX_ENTER_PS_ON_RATE;
        int txNormalWithToken = DEFAULT_TX_REQUEST_RATE_WITH_TOKEN;
        int txNormalLegacy = DEFAULT_TX_REQUEST_RATE;
        boolean probedAny = false;
        boolean foundPsWithToken = false;
        boolean foundNormalWithToken = false;

        try {
            Class<?> stub = Class.forName(stubClassName);
            Method getName = stub.getMethod("getDefaultTransactionName", int.class);
            for (int code = 1; code <= 48; code++) {
                Object nameObj = getName.invoke(null, code);
                if (!(nameObj instanceof String)) continue;
                probedAny = true;
                String name = (String) nameObj;
                if ("enterPSModeOnRateWithToken".equals(name)) {
                    txPsWithToken = code;
                    foundPsWithToken = true;
                } else if ("enterPSModeOnRate".equals(name)) {
                    txPsLegacy = code;
                } else if ("requestRefreshRateWithToken".equals(name)) {
                    txNormalWithToken = code;
                    foundNormalWithToken = true;
                } else if ("requestRefreshRate".equals(name)) {
                    txNormalLegacy = code;
                }
            }
        } catch (Throwable ignored) {}

        boolean hasPsWithToken = probedAny ? foundPsWithToken : SERVICE_OPLUS.equals(serviceName);
        boolean hasNormalWithToken = probedAny ? foundNormalWithToken : SERVICE_OPLUS.equals(serviceName);

        return new BinderEndpoint(
                binder, serviceName, descriptor,
                txPsWithToken, hasPsWithToken, txPsLegacy,
                txNormalWithToken, hasNormalWithToken, txNormalLegacy);
    }

    public static boolean isServiceAvailable() {
        return resolveEndpoint() != null;
    }

    public static String getEngineLabel(Context ctx) {
        BinderEndpoint ep = resolveEndpoint();
        if (ep != null) {
            return ep.serviceName + " 就绪";
        }
        if (hasWriteSettingsPermission(ctx) || hasSecureSettingsPermission(ctx)) {
            return "系统设置回退模式";
        }
        return "未找到 Oplus 服务";
    }

    private static void callPsMode(BinderEndpoint ep, boolean open, int rateId) throws Exception {
        if (ep.hasPsWithToken) {
            try {
                transactBoolIntToken(ep.binder, ep.descriptor, ep.txPsWithToken, open, rateId, false);
                return;
            } catch (Throwable t) {
                Log.w(TAG, "enterPSModeOnRateWithToken failed, trying legacy enterPSModeOnRate", t);
            }
        }
        transactBoolInt(ep.binder, ep.descriptor, ep.txPsLegacy, open, rateId, false);
    }

    private static boolean callNormalMode(BinderEndpoint ep, boolean open, int rateId) throws Exception {
        if (ep.hasNormalWithToken) {
            try {
                return transactBoolIntToken(ep.binder, ep.descriptor, ep.txNormalWithToken, open, rateId, true);
            } catch (Throwable t) {
                Log.w(TAG, "requestRefreshRateWithToken failed, trying legacy requestRefreshRate", t);
            }
        }
        return transactBoolInt(ep.binder, ep.descriptor, ep.txNormalLegacy, open, rateId, true);
    }

    private static boolean transactBoolIntToken(IBinder binder, String descriptor, int txCode,
                                                boolean open, int rateId, boolean readBoolReply) throws Exception {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            data.writeInt(open ? 1 : 0);
            data.writeInt(rateId);
            data.writeStrongBinder(null);
            binder.transact(txCode, data, reply, 0);
            reply.readException();
            return readBoolReply && reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean transactBoolInt(IBinder binder, String descriptor, int txCode,
                                           boolean open, int rateId, boolean readBoolReply) throws Exception {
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

    private static boolean applySettingsFallback(Context ctx, int effectiveRateId) {
        if (!hasWriteSettingsPermission(ctx) && !hasSecureSettingsPermission(ctx)) {
            return false;
        }
        try {
            float hz = Prefs.getHzForRateId(effectiveRateId);
            if (effectiveRateId == Prefs.RATE_AUTO) {
                float maxHz = Prefs.getHzForRateId(DeviceProfile.getMaxSupportedRateId(ctx));
                Settings.System.putFloat(ctx.getContentResolver(), "min_refresh_rate", 0f);
                Settings.System.putFloat(ctx.getContentResolver(), "peak_refresh_rate", maxHz);
            } else {
                Settings.System.putFloat(ctx.getContentResolver(), "peak_refresh_rate", hz);
                Settings.System.putFloat(ctx.getContentResolver(), "min_refresh_rate", hz);
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Settings fallback failed", t);
            return false;
        }
    }

    public static ApplyResult applyCurrent(Context ctx) {
        int rateId = resolveEffectiveTargetRateId(ctx);
        boolean strongLock = Prefs.isStrongLock(ctx);
        boolean disableAdfr = Prefs.isDisableAdfr(ctx);
        return apply(ctx, rateId, strongLock, disableAdfr);
    }

    public static ApplyResult apply(Context ctx, int rateId, boolean strongLock, boolean disableAdfr) {
        PowerSaveWatcherJobService.syncSchedule(ctx);

        boolean pausedByPowerSave = Prefs.isDisableOnPowerSave(ctx)
                && Prefs.isHighRefreshRate(rateId)
                && isPowerSaveActive(ctx);
        int effectiveRateId = pausedByPowerSave ? Prefs.RATE_AUTO : rateId;

        BinderEndpoint ep = resolveEndpoint();
        boolean normalModeNotAccepted = false;

        try {
            if (ep != null) {
                if (effectiveRateId == Prefs.RATE_AUTO) {
                    try {
                        callPsMode(ep, false, 0);
                    } catch (Throwable ignored) {}
                    try {
                        callNormalMode(ep, false, 0);
                    } catch (Throwable ignored) {}
                } else if (strongLock) {
                    try {
                        callNormalMode(ep, false, 0);
                    } catch (Throwable ignored) {}
                    callPsMode(ep, true, effectiveRateId);
                } else {
                    try {
                        callPsMode(ep, false, 0);
                    } catch (Throwable ignored) {}
                    boolean ok70 = callNormalMode(ep, true, effectiveRateId);
                    if (!ok70) {
                        normalModeNotAccepted = true;
                    }
                }
            } else {
                boolean fallbackOk = applySettingsFallback(ctx, effectiveRateId);
                if (!fallbackOk) {
                    throw new IllegalStateException("未检测到 Oplus 刷新率服务，且未授予系统修改权限");
                }
            }

            boolean adfrUpdated = false;
            boolean permMissing = false;
            boolean shizukuReady = ShizukuBridge.isPermissionGranted();
            boolean wantAntiDrop = (effectiveRateId != Prefs.RATE_AUTO && disableAdfr);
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
            } else {
                msg = "已锁定 " + Prefs.rateLabel(effectiveRateId) + (strongLock ? "（强锁）" : "（温控友好）");
            }
            return new ApplyResult(true, adfrUpdated, permMissing, pausedByPowerSave, msg);
        } catch (Throwable t) {
            Log.e(TAG, "apply failed", t);
            requestTileUpdate(ctx);
            return new ApplyResult(false, false, false, pausedByPowerSave, "执行失败：" + t.getMessage());
        }
    }

    public static void requestTileUpdate(Context ctx) {
        try {
            TileService.requestListeningState(ctx.getApplicationContext(),
                    new ComponentName(ctx.getApplicationContext(), RefreshTileService.class));
        } catch (Throwable ignored) {}
    }
}
