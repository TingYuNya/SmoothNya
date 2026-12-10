package com.hzlock.coloros;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.Map;

public final class Prefs {
    // Per-app rule sentinel: follow global target rate
    public static final int RULE_FOLLOW_GLOBAL = -1;

    // Unified OplusRefreshRateUtils rate IDs across OPPO / OnePlus / Realme
    public static final int RATE_AUTO = 0;
    public static final int RATE_90 = 1;
    public static final int RATE_60 = 2;
    public static final int RATE_120 = 3;
    public static final int RATE_144 = 4;
    public static final int RATE_72 = 5;
    public static final int RATE_30 = 6;
    public static final int RATE_165 = 7;
    public static final int RATE_185 = 8;

    private static final String NAME = "hzlock_prefs";
    private static final String APP_RULES_NAME = "hzlock_app_rules";
    private static final String KEY_TARGET_RATE = "target_rate_id";
    private static final String KEY_LAST_LOCKED = "last_locked_rate_id";
    private static final String KEY_STRONG_LOCK = "strong_lock";
    private static final String KEY_DISABLE_ADFR = "disable_adfr";
    private static final String KEY_TILE_CYCLE = "tile_cycle_mode";
    private static final String KEY_BOOT_RESTORE = "boot_restore";
    private static final String KEY_DISABLE_ON_POWER_SAVE = "disable_on_power_save";
    private static final String KEY_APP_RULES_ENABLED = "app_rules_enabled";
    private static final String KEY_COMPAT_PATH = "compat_lock_path";
    private static final String KEY_NORMAL_COMPAT_PATH = "normal_compat_lock_path";
    private static final String KEY_DIRTY_NEARFLASH = "dirty_nearflash150";
    private static final String KEY_DIRTY_FOD130 = "dirty_fod130";
    private static final String KEY_DIRTY_SHIZUKU_SIM = "dirty_shizuku_sim";
    private static final String KEY_DIRTY_SYS_SETTINGS = "dirty_sys_settings";
    private static final String KEY_ROOT_AUTH_ENABLED = "root_auth_enabled";
    private static final String KEY_HUD_SHOW_CURVE = "hud_show_curve";
    private static final String KEY_HUD_SHOW_TEMP = "hud_show_temp";
    private static final String KEY_BRIGHTNESS_LOCK_ENABLED = "brightness_lock_enabled";
    private static final String KEY_BRIGHTNESS_TARGET_FLOAT = "brightness_target_float";
    private static final String KEY_BRIGHTNESS_TARGET_RAW_INT = "brightness_target_raw_int";
    private static final String KEY_BRIGHTNESS_SCALE_OVERRIDE = "brightness_scale_override";
    private static final String KEY_BRIGHTNESS_OVERLAY_GUARD = "brightness_overlay_guard";
    private static final String KEY_BRIGHTNESS_DISABLE_EXTRA_DIM = "brightness_disable_extra_dim";
    private static final String KEY_BRIGHTNESS_HW_REINFORCE = "brightness_hw_reinforce";
    private static final String KEY_BRIGHTNESS_SNAP_SAVED = "brightness_snap_saved";
    private static final String KEY_BRIGHTNESS_ORIG_MODE = "brightness_orig_mode";
    private static final String KEY_BRIGHTNESS_ORIG_INT = "brightness_orig_int";
    private static final String KEY_BRIGHTNESS_ORIG_FLOAT = "brightness_orig_float";
    private static final String KEY_BRIGHTNESS_ORIG_EXTRA_DIM = "brightness_orig_extra_dim";

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    private static SharedPreferences rulesSp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(APP_RULES_NAME, Context.MODE_PRIVATE);
    }

    public static int getTargetRateId(Context ctx) {
        return sp(ctx).getInt(KEY_TARGET_RATE, RATE_AUTO);
    }

    public static void setTargetRateId(Context ctx, int rateId) {
        SharedPreferences.Editor ed = sp(ctx).edit().putInt(KEY_TARGET_RATE, rateId);
        if (rateId != RATE_AUTO) {
            ed.putInt(KEY_LAST_LOCKED, rateId);
        }
        ed.apply();
    }

    public static int getLastLockedRateId(Context ctx) {
        int fallback = DeviceProfile.getMaxSupportedRateId(ctx);
        int v = sp(ctx).getInt(KEY_LAST_LOCKED, fallback);
        if (v == RATE_AUTO || !DeviceProfile.isRateSupported(ctx, v)) {
            return fallback;
        }
        return v;
    }

    public static boolean isStrongLock(Context ctx) {
        return sp(ctx).getBoolean(KEY_STRONG_LOCK, true);
    }

    public static void setStrongLock(Context ctx, boolean strong) {
        sp(ctx).edit().putBoolean(KEY_STRONG_LOCK, strong).apply();
    }

    public static boolean isDisableAdfr(Context ctx) {
        return sp(ctx).getBoolean(KEY_DISABLE_ADFR, true);
    }

    public static void setDisableAdfr(Context ctx, boolean disable) {
        sp(ctx).edit().putBoolean(KEY_DISABLE_ADFR, disable).apply();
    }

    public static boolean isTileCycleMode(Context ctx) {
        return sp(ctx).getBoolean(KEY_TILE_CYCLE, false);
    }

    public static void setTileCycleMode(Context ctx, boolean cycle) {
        sp(ctx).edit().putBoolean(KEY_TILE_CYCLE, cycle).apply();
    }

    public static boolean isAutoRestoreOnBoot(Context ctx) {
        return sp(ctx).getBoolean(KEY_BOOT_RESTORE, true);
    }

    public static void setAutoRestoreOnBoot(Context ctx, boolean restore) {
        sp(ctx).edit().putBoolean(KEY_BOOT_RESTORE, restore).apply();
    }

    public static boolean isDisableOnPowerSave(Context ctx) {
        return sp(ctx).getBoolean(KEY_DISABLE_ON_POWER_SAVE, true);
    }

    public static void setDisableOnPowerSave(Context ctx, boolean disable) {
        sp(ctx).edit().putBoolean(KEY_DISABLE_ON_POWER_SAVE, disable).apply();
    }

    public static String getPreferredCompatPath(Context ctx) {
        return sp(ctx).getString(KEY_COMPAT_PATH, "");
    }

    public static void setPreferredCompatPath(Context ctx, String path) {
        sp(ctx).edit().putString(KEY_COMPAT_PATH, path != null ? path : "").apply();
    }

    public static String getPreferredNormalCompatPath(Context ctx) {
        return sp(ctx).getString(KEY_NORMAL_COMPAT_PATH, "");
    }

    public static void setPreferredNormalCompatPath(Context ctx, String path) {
        sp(ctx).edit().putString(KEY_NORMAL_COMPAT_PATH, path != null ? path : "").apply();
    }

    public static boolean isDirtyNearFlash(Context ctx) {
        return sp(ctx).getBoolean(KEY_DIRTY_NEARFLASH, false);
    }

    public static void setDirtyNearFlash(Context ctx, boolean dirty) {
        sp(ctx).edit().putBoolean(KEY_DIRTY_NEARFLASH, dirty).apply();
    }

    public static boolean isDirtyFod130(Context ctx) {
        return sp(ctx).getBoolean(KEY_DIRTY_FOD130, false);
    }

    public static void setDirtyFod130(Context ctx, boolean dirty) {
        sp(ctx).edit().putBoolean(KEY_DIRTY_FOD130, dirty).apply();
    }

    public static boolean isDirtyShizukuSim(Context ctx) {
        return sp(ctx).getBoolean(KEY_DIRTY_SHIZUKU_SIM, false);
    }

    public static void setDirtyShizukuSim(Context ctx, boolean dirty) {
        sp(ctx).edit().putBoolean(KEY_DIRTY_SHIZUKU_SIM, dirty).apply();
    }

    public static boolean isDirtySysSettings(Context ctx) {
        return sp(ctx).getBoolean(KEY_DIRTY_SYS_SETTINGS, false);
    }

    public static void setDirtySysSettings(Context ctx, boolean dirty) {
        sp(ctx).edit().putBoolean(KEY_DIRTY_SYS_SETTINGS, dirty).apply();
    }

    /**
     * Explicit opt-in for persistent Root (su) authorization. Strictly false by default.
     */
    public static boolean isRootAuthEnabled(Context ctx) {
        if (ctx == null) return false;
        return sp(ctx).getBoolean(KEY_ROOT_AUTH_ENABLED, false);
    }

    public static void setRootAuthEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        sp(ctx).edit().putBoolean(KEY_ROOT_AUTH_ENABLED, enabled).apply();
    }

    public static boolean isHudShowCurve(Context ctx) {
        if (ctx == null) return true;
        return sp(ctx).getBoolean(KEY_HUD_SHOW_CURVE, true);
    }

    public static void setHudShowCurve(Context ctx, boolean show) {
        if (ctx == null) return;
        sp(ctx).edit().putBoolean(KEY_HUD_SHOW_CURVE, show).apply();
    }

    public static boolean isHudShowTemp(Context ctx) {
        if (ctx == null) return true;
        return sp(ctx).getBoolean(KEY_HUD_SHOW_TEMP, true);
    }

    public static void setHudShowTemp(Context ctx, boolean show) {
        if (ctx == null) return;
        sp(ctx).edit().putBoolean(KEY_HUD_SHOW_TEMP, show).apply();
    }

    // ---- Brightness Lock & Original Snapshot ----

    public static boolean isBrightnessLockEnabled(Context ctx) {
        if (ctx == null) return false;
        return sp(ctx).getBoolean(KEY_BRIGHTNESS_LOCK_ENABLED, false);
    }

    public static void setBrightnessLockEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        sp(ctx).edit().putBoolean(KEY_BRIGHTNESS_LOCK_ENABLED, enabled).apply();
    }

    public static float getBrightnessTargetFloat(Context ctx) {
        if (ctx == null) return 0.70f;
        float v = sp(ctx).getFloat(KEY_BRIGHTNESS_TARGET_FLOAT, 0.70f);
        if (!Float.isFinite(v)) return 0.70f;
        return Math.max(0.05f, Math.min(1.0f, v));
    }

    public static void setBrightnessTargetFloat(Context ctx, float targetFloat) {
        if (ctx == null) return;
        float clamped = Float.isFinite(targetFloat)
                ? Math.max(0.05f, Math.min(1.0f, targetFloat))
                : 0.70f;
        sp(ctx).edit().putFloat(KEY_BRIGHTNESS_TARGET_FLOAT, clamped).apply();
    }

    /** Optional exact raw integer captured via "Sync Current" (-1 = derive from perceptual slider %). */
    public static int getBrightnessTargetRawInt(Context ctx) {
        if (ctx == null) return -1;
        return sp(ctx).getInt(KEY_BRIGHTNESS_TARGET_RAW_INT, -1);
    }

    public static void setBrightnessTargetRawInt(Context ctx, int rawInt) {
        if (ctx == null) return;
        sp(ctx).edit().putInt(KEY_BRIGHTNESS_TARGET_RAW_INT, rawInt).apply();
    }

    /** 0 = auto-detect panel max (255/4095/8191/16383), >0 = user-selected manual ceiling override. */
    public static int getBrightnessScaleOverride(Context ctx) {
        if (ctx == null) return 0;
        return sp(ctx).getInt(KEY_BRIGHTNESS_SCALE_OVERRIDE, 0);
    }

    public static void setBrightnessScaleOverride(Context ctx, int maxInt) {
        if (ctx == null) return;
        sp(ctx).edit().putInt(KEY_BRIGHTNESS_SCALE_OVERRIDE, Math.max(0, maxInt)).apply();
    }

    /** Optional 1x1 transparent overlay window anchor to counter per-app window dimming (default OFF). */
    public static boolean isBrightnessOverlayGuardEnabled(Context ctx) {
        if (ctx == null) return false;
        return sp(ctx).getBoolean(KEY_BRIGHTNESS_OVERLAY_GUARD, false);
    }

    public static void setBrightnessOverlayGuardEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        sp(ctx).edit().putBoolean(KEY_BRIGHTNESS_OVERLAY_GUARD, enabled).apply();
    }

    /** Disable Extra Dim (reduce_bright_colors_activated) while brightness lock is active. */
    public static boolean isBrightnessDisableExtraDim(Context ctx) {
        if (ctx == null) return true;
        return sp(ctx).getBoolean(KEY_BRIGHTNESS_DISABLE_EXTRA_DIM, true);
    }

    public static void setBrightnessDisableExtraDim(Context ctx, boolean disable) {
        if (ctx == null) return;
        sp(ctx).edit().putBoolean(KEY_BRIGHTNESS_DISABLE_EXTRA_DIM, disable).apply();
    }

    /** Use Shizuku/Root dumpsys display verification + cmd display set-brightness reinforcement. */
    public static boolean isBrightnessHwReinforceEnabled(Context ctx) {
        if (ctx == null) return true;
        return sp(ctx).getBoolean(KEY_BRIGHTNESS_HW_REINFORCE, true);
    }

    public static void setBrightnessHwReinforceEnabled(Context ctx, boolean enabled) {
        if (ctx == null) return;
        sp(ctx).edit().putBoolean(KEY_BRIGHTNESS_HW_REINFORCE, enabled).apply();
    }

    public static boolean hasBrightnessSnapshot(Context ctx) {
        if (ctx == null) return false;
        return sp(ctx).getBoolean(KEY_BRIGHTNESS_SNAP_SAVED, false);
    }

    public static void saveBrightnessSnapshot(
            Context ctx, int origMode, int origInt, float origFloat, int origExtraDim) {
        if (ctx == null) return;
        sp(ctx).edit()
                .putBoolean(KEY_BRIGHTNESS_SNAP_SAVED, true)
                .putInt(KEY_BRIGHTNESS_ORIG_MODE, origMode)
                .putInt(KEY_BRIGHTNESS_ORIG_INT, origInt)
                .putFloat(KEY_BRIGHTNESS_ORIG_FLOAT, origFloat)
                .putInt(KEY_BRIGHTNESS_ORIG_EXTRA_DIM, origExtraDim)
                .apply();
    }

    public static int getBrightnessOrigMode(Context ctx) {
        if (ctx == null) return -1;
        return sp(ctx).getInt(KEY_BRIGHTNESS_ORIG_MODE, -1);
    }

    public static int getBrightnessOrigInt(Context ctx) {
        if (ctx == null) return -1;
        return sp(ctx).getInt(KEY_BRIGHTNESS_ORIG_INT, -1);
    }

    public static float getBrightnessOrigFloat(Context ctx) {
        if (ctx == null) return Float.NaN;
        return sp(ctx).getFloat(KEY_BRIGHTNESS_ORIG_FLOAT, Float.NaN);
    }

    public static int getBrightnessOrigExtraDim(Context ctx) {
        if (ctx == null) return -1;
        return sp(ctx).getInt(KEY_BRIGHTNESS_ORIG_EXTRA_DIM, -1);
    }

    public static void clearBrightnessSnapshot(Context ctx) {
        if (ctx == null) return;
        sp(ctx).edit()
                .putBoolean(KEY_BRIGHTNESS_SNAP_SAVED, false)
                .remove(KEY_BRIGHTNESS_ORIG_MODE)
                .remove(KEY_BRIGHTNESS_ORIG_INT)
                .remove(KEY_BRIGHTNESS_ORIG_FLOAT)
                .remove(KEY_BRIGHTNESS_ORIG_EXTRA_DIM)
                .apply();
    }

    public static void clearAllDirtyFlags(Context ctx) {
        sp(ctx).edit()
                .putBoolean(KEY_DIRTY_NEARFLASH, false)
                .putBoolean(KEY_DIRTY_FOD130, false)
                .putBoolean(KEY_DIRTY_SHIZUKU_SIM, false)
                .putBoolean(KEY_DIRTY_SYS_SETTINGS, false)
                .apply();
    }

    // ---- Per-App Refresh Rate Rules ----

    public static boolean isAppRulesEnabled(Context ctx) {
        return sp(ctx).getBoolean(KEY_APP_RULES_ENABLED, true);
    }

    public static void setAppRulesEnabled(Context ctx, boolean enabled) {
        sp(ctx).edit().putBoolean(KEY_APP_RULES_ENABLED, enabled).apply();
    }

    public static int getAppRule(Context ctx, String packageName) {
        if (packageName == null || packageName.isEmpty()) return RULE_FOLLOW_GLOBAL;
        return rulesSp(ctx).getInt(packageName, RULE_FOLLOW_GLOBAL);
    }

    public static void setAppRule(Context ctx, String packageName, int rateId) {
        if (packageName == null || packageName.isEmpty()) return;
        SharedPreferences.Editor ed = rulesSp(ctx).edit();
        if (rateId == RULE_FOLLOW_GLOBAL) {
            ed.remove(packageName);
        } else {
            ed.putInt(packageName, rateId);
        }
        ed.apply();
    }

    public static Map<String, Integer> getAllAppRules(Context ctx) {
        Map<String, ?> raw = rulesSp(ctx).getAll();
        Map<String, Integer> out = new HashMap<>();
        for (Map.Entry<String, ?> e : raw.entrySet()) {
            if (e.getValue() instanceof Integer) {
                int v = (Integer) e.getValue();
                if (v != RULE_FOLLOW_GLOBAL) {
                    out.put(e.getKey(), v);
                }
            }
        }
        return out;
    }

    public static int getAppRuleCount(Context ctx) {
        return getAllAppRules(ctx).size();
    }

    public static void clearAllAppRules(Context ctx) {
        rulesSp(ctx).edit().clear().apply();
    }

    public static String ruleBadgeLabel(int rateId) {
        if (rateId == RULE_FOLLOW_GLOBAL) return "跟随全局";
        if (rateId == RATE_AUTO) return "自适应";
        return Math.round(getHzForRateId(rateId)) + " Hz";
    }

    public static String ruleOptionLabel(int rateId) {
        if (rateId == RULE_FOLLOW_GLOBAL) return "跟随全局设置（默认）";
        if (rateId == RATE_AUTO) return "系统自适应（恢复默认省电调度）";
        return "锁定 " + Math.round(getHzForRateId(rateId)) + " Hz";
    }

    // ---- Rate helpers ----

    public static float getHzForRateId(int rateId) {
        switch (rateId) {
            case RATE_185:
                return 185f;
            case RATE_165:
                return 165f;
            case RATE_144:
                return 144f;
            case RATE_120:
                return 120f;
            case RATE_90:
                return 90f;
            case RATE_72:
                return 72f;
            case RATE_60:
                return 60f;
            case RATE_30:
                return 30f;
            default:
                return 0f;
        }
    }

    public static int getRateIdForHz(float hz) {
        if (Math.abs(hz - 185f) < 2.0f) return RATE_185;
        if (Math.abs(hz - 165f) < 2.0f) return RATE_165;
        if (Math.abs(hz - 144f) < 2.0f) return RATE_144;
        if (Math.abs(hz - 120f) < 2.0f) return RATE_120;
        if (Math.abs(hz - 90f) < 2.0f) return RATE_90;
        if (Math.abs(hz - 72f) < 2.0f) return RATE_72;
        if (Math.abs(hz - 60f) < 2.0f) return RATE_60;
        if (Math.abs(hz - 30f) < 2.0f) return RATE_30;
        return RATE_AUTO;
    }

    public static boolean isHighRefreshRate(int rateId) {
        return getHzForRateId(rateId) > 61f;
    }

    public static String rateLabel(int rateId) {
        if (rateId == RATE_AUTO) return "系统自动";
        return Math.round(getHzForRateId(rateId)) + " Hz";
    }

    public static String rateCardTitle(int rateId) {
        if (rateId == RATE_AUTO) return "智能自动";
        return Math.round(getHzForRateId(rateId)) + " Hz";
    }

    public static String rateCardDesc(int rateId) {
        switch (rateId) {
            case RATE_AUTO:
                return "系统默认调度";
            case RATE_185:
            case RATE_165:
                return "电竞极限高刷";
            case RATE_144:
                return "超高刷极致顺滑";
            case RATE_120:
                return "全局极致流畅";
            case RATE_90:
                return "流畅续航均衡";
            case RATE_72:
                return "温和护眼均衡";
            case RATE_60:
                return "基础省电模式";
            default:
                return "自定义刷新率";
        }
    }

    public static String shortRateLabel(int rateId) {
        if (rateId == RATE_AUTO) return "自动";
        return Math.round(getHzForRateId(rateId)) + "Hz";
    }

    public static int nextCycleRateId(Context ctx, int currentRateId) {
        int[] ids = DeviceProfile.getSelectableRateIds(ctx, null);
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] == currentRateId) {
                return ids[(i + 1) % ids.length];
            }
        }
        return ids.length > 1 ? ids[1] : RATE_AUTO;
    }
}
