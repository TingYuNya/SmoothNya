package com.hzlock.coloros;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.text.TextUtils;
import android.view.Display;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Hardware and ROM detection across OPPO, OnePlus, and Realme (ColorOS / OxygenOS / Realme UI).
 */
public final class DeviceProfile {
    private DeviceProfile() {}

    public static String getSystemProperty(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class, String.class);
            Object v = get.invoke(null, key, "");
            return v != null ? v.toString().trim() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String getDeviceDisplayName() {
        String[] keys = {
                "ro.vendor.oplus.market.name",
                "ro.oplus.market.name",
                "ro.product.marketname",
                "ro.oppo.market.name"
        };
        for (String k : keys) {
            String val = getSystemProperty(k);
            if (!TextUtils.isEmpty(val)) {
                return val;
            }
        }
        String brand = Build.BRAND != null ? Build.BRAND.trim() : "";
        String model = Build.MODEL != null ? Build.MODEL.trim() : "";
        if (!TextUtils.isEmpty(brand) && !model.toLowerCase(Locale.US).startsWith(brand.toLowerCase(Locale.US))) {
            return brand + " " + model;
        }
        return !TextUtils.isEmpty(model) ? model : "Oplus 设备";
    }

    public static String getRomLabel() {
        String oxygen = getSystemProperty("ro.oxygen.version");
        String oplusRom = getSystemProperty("ro.build.version.oplusrom");
        if (TextUtils.isEmpty(oplusRom)) {
            oplusRom = getSystemProperty("ro.build.version.opporom");
        }
        String brand = Build.BRAND != null ? Build.BRAND.toLowerCase(Locale.US) : "";
        String region = getSystemProperty("ro.vendor.oplus.regionmark").toUpperCase(Locale.US);

        if (!TextUtils.isEmpty(oxygen)) {
            return "OxygenOS " + cleanRomVersion(oxygen);
        }
        if (!TextUtils.isEmpty(oplusRom)) {
            String ver = cleanRomVersion(oplusRom);
            if (brand.contains("oneplus") && !TextUtils.isEmpty(region) && !"CN".equals(region)) {
                return "OxygenOS " + ver;
            }
            if (brand.contains("realme")) {
                return "realme UI " + ver;
            }
            return "ColorOS " + ver;
        }
        if (brand.contains("oneplus")) {
            return "ColorOS / OxygenOS (Android " + Build.VERSION.RELEASE + ")";
        }
        return "ColorOS (Android " + Build.VERSION.RELEASE + ")";
    }

    private static String cleanRomVersion(String raw) {
        String s = raw.trim();
        if (s.startsWith("V") || s.startsWith("v")) {
            s = s.substring(1);
        }
        // Keep concise major.minor or major version (e.g. 17.0.1 -> 17.0, 15.0 -> 15)
        String[] parts = s.split("\\.");
        if (parts.length >= 2) {
            if ("0".equals(parts[1])) {
                return parts[0];
            }
            return parts[0] + "." + parts[1];
        }
        return s;
    }

    public static boolean isLikelyOplusDevice() {
        String combined = (Build.BRAND + " " + Build.MANUFACTURER).toLowerCase(Locale.US);
        if (combined.contains("oppo") || combined.contains("oneplus") || combined.contains("realme")) {
            return true;
        }
        return !TextUtils.isEmpty(getSystemProperty("ro.build.version.oplusrom"))
                || !TextUtils.isEmpty(getSystemProperty("ro.build.version.opporom"));
    }

    /**
     * Queries the active display (and secondary built-in displays on foldables) to build
     * the exact list of lockable Oplus rate IDs supported by this hardware.
     * Always begins with RATE_AUTO, followed by supported >=60Hz rates in descending order.
     */
    public static int[] getSelectableRateIds(Context ctx, Display activeDisplay) {
        LinkedHashSet<Integer> rateSet = new LinkedHashSet<>();

        DisplayManager dm = (DisplayManager) ctx.getApplicationContext().getSystemService(Context.DISPLAY_SERVICE);
        if (activeDisplay != null) {
            collectRatesFromDisplay(activeDisplay, rateSet);
        } else if (dm != null) {
            Display def = dm.getDisplay(Display.DEFAULT_DISPLAY);
            if (def != null) {
                collectRatesFromDisplay(def, rateSet);
            }
        }

        // Also inspect secondary built-in display on foldables so rates are never missed
        if (dm != null) {
            try {
                for (Display d : dm.getDisplays()) {
                    if (d != null && d.getDisplayId() != Display.DEFAULT_DISPLAY && d.getState() != Display.STATE_OFF) {
                        collectRatesFromDisplay(d, rateSet);
                    }
                }
            } catch (Throwable ignored) {}
        }

        // Safe fallback if system returned empty/single mode
        if (rateSet.isEmpty()) {
            rateSet.add(Prefs.RATE_120);
            rateSet.add(Prefs.RATE_90);
            rateSet.add(Prefs.RATE_60);
        }

        List<Integer> sorted = new ArrayList<>(rateSet);
        Collections.sort(sorted, (a, b) -> Float.compare(Prefs.getHzForRateId(b), Prefs.getHzForRateId(a)));

        int[] result = new int[sorted.size() + 1];
        result[0] = Prefs.RATE_AUTO;
        for (int i = 0; i < sorted.size(); i++) {
            result[i + 1] = sorted.get(i);
        }
        return result;
    }

    private static void collectRatesFromDisplay(Display display, LinkedHashSet<Integer> out) {
        try {
            Display.Mode[] modes = display.getSupportedModes();
            if (modes == null) return;
            for (Display.Mode m : modes) {
                float hz = m.getRefreshRate();
                if (hz < 55f) continue; // Skip <60Hz special modes from manual lock cards
                int rateId = Prefs.getRateIdForHz(hz);
                if (rateId != Prefs.RATE_AUTO) {
                    out.add(rateId);
                }
            }
        } catch (Throwable ignored) {}
    }

    public static int getMaxSupportedRateId(Context ctx) {
        int[] ids = getSelectableRateIds(ctx, null);
        if (ids.length > 1) {
            return ids[1]; // First non-AUTO rate is highest Hz
        }
        return Prefs.RATE_120;
    }

    public static boolean isRateSupported(Context ctx, int rateId) {
        if (rateId == Prefs.RATE_AUTO) return true;
        int[] ids = getSelectableRateIds(ctx, null);
        for (int id : ids) {
            if (id == rateId) return true;
        }
        return false;
    }

    public static boolean isLikelyFoldable() {
        String name = (getDeviceDisplayName() + " " + Build.MODEL + " " + Build.DEVICE).toLowerCase(Locale.US);
        if (name.contains("find n") || name.contains("open") || name.contains("fold") || name.contains("flip")) {
            return true;
        }
        String prop = getSystemProperty("ro.oplus.display.foldable");
        return "1".equals(prop) || "true".equalsIgnoreCase(prop);
    }

    public static String describeScreenFormFactor(Context ctx, Display display) {
        return describeScreenFormFactor(ctx, display, false);
    }

    public static String describeScreenFormFactor(Context ctx, Display display, boolean inMultiWindow) {
        if (inMultiWindow) return "分屏 / 小窗";
        if (display == null) return "主屏";
        Display.Mode mode = display.getMode();
        int w = mode.getPhysicalWidth();
        int h = mode.getPhysicalHeight();
        int minPx = Math.min(w, h);
        int maxPx = Math.max(w, h);
        float ratio = maxPx > 0 ? (minPx / (float) maxPx) : 0.5f;
        int swDp = ctx.getResources().getConfiguration().smallestScreenWidthDp;

        boolean multiDisplay = false;
        try {
            DisplayManager dm = (DisplayManager) ctx.getApplicationContext().getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                multiDisplay = dm.getDisplays().length > 1;
            }
        } catch (Throwable ignored) {}
        boolean foldable = multiDisplay || isLikelyFoldable();

        if (ratio >= 0.72f && minPx >= 1700) {
            return foldable ? "折叠屏内屏" : "平板大屏";
        }
        if (foldable) {
            return "折叠屏外屏";
        }
        if (swDp >= 600) {
            return "平板大屏";
        }
        return "主屏";
    }
}
