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
        String realmeUi = getSystemProperty("ro.build.version.realmeui");
        String oxygen = getSystemProperty("ro.oxygen.version");
        String oplusRom = getSystemProperty("ro.build.version.oplusrom");
        if (TextUtils.isEmpty(oplusRom)) {
            oplusRom = getSystemProperty("ro.build.version.opporom");
        }
        String brand = Build.BRAND != null ? Build.BRAND.toLowerCase(Locale.US) : "";
        String region = getSystemProperty("ro.vendor.oplus.regionmark").toUpperCase(Locale.US);

        // 1. realme devices: read ro.build.version.realmeui first, then map Oplus base (-9)
        if (brand.contains("realme")) {
            if (!TextUtils.isEmpty(realmeUi)) {
                String trimmed = realmeUi.trim();
                if (trimmed.toLowerCase(Locale.US).contains("realme")) {
                    return trimmed;
                }
                if (startsWithVersionDigit(trimmed)) {
                    return "realme UI " + cleanRomVersion(trimmed);
                }
                return "realme UI " + trimmed;
            }
            if (!TextUtils.isEmpty(oplusRom)) {
                return "realme UI " + deriveRealmeUiVersion(oplusRom);
            }
            // realme UI Go / S / T / R Edition (no Oplus ROM props) — do NOT mislabel as ColorOS
            return "realme (Android " + Build.VERSION.RELEASE + ")";
        }

        // 2. Explicit OxygenOS version prop
        if (!TextUtils.isEmpty(oxygen)) {
            return "OxygenOS " + cleanRomVersion(oxygen);
        }

        // 3. Unified Oplus ROM prop (ColorOS / OxygenOS)
        if (!TextUtils.isEmpty(oplusRom)) {
            String ver = cleanRomVersion(oplusRom);
            if (brand.contains("oneplus") && !TextUtils.isEmpty(region) && !"CN".equals(region)) {
                return "OxygenOS " + ver;
            }
            return "ColorOS " + ver;
        }

        // 4. Fallbacks when no Oplus ROM properties are present
        if (brand.contains("oneplus")) {
            if (Build.VERSION.SDK_INT <= 30) {
                return "OxygenOS (Android " + Build.VERSION.RELEASE + ")";
            }
            return "ColorOS / OxygenOS (Android " + Build.VERSION.RELEASE + ")";
        }
        if (brand.contains("oppo")) {
            return "ColorOS (Android " + Build.VERSION.RELEASE + ")";
        }
        return "Android " + Build.VERSION.RELEASE;
    }

    private static boolean startsWithVersionDigit(String raw) {
        if (TextUtils.isEmpty(raw)) return false;
        char c0 = raw.charAt(0);
        if (c0 >= '0' && c0 <= '9') return true;
        return (c0 == 'V' || c0 == 'v') && raw.length() > 1 && raw.charAt(1) >= '0' && raw.charAt(1) <= '9';
    }

    private static String deriveRealmeUiVersion(String rawOplusRom) {
        String cleaned = cleanRomVersion(rawOplusRom);
        String[] parts = cleaned.split("\\.");
        if (parts.length > 0) {
            try {
                int major = Integer.parseInt(parts[0]);
                // ColorOS 11=rUI 2, 12=rUI 3, 13=rUI 4, 14=rUI 5, 15=rUI 6, 16=rUI 7, 17=rUI 8
                if (major >= 11) {
                    int ruiMajor = major - 9;
                    if (parts.length >= 2 && !"0".equals(parts[1])) {
                        return ruiMajor + "." + parts[1];
                    }
                    return String.valueOf(ruiMajor);
                }
            } catch (NumberFormatException ignored) {}
        }
        return cleaned;
    }

    private static String cleanRomVersion(String raw) {
        String s = raw.trim();
        if (s.startsWith("V") || s.startsWith("v")) {
            s = s.substring(1);
        }
        // Trim any non-numeric trailing metadata like "(CN01)" or build tags
        int cut = 0;
        while (cut < s.length()) {
            char c = s.charAt(cut);
            if ((c >= '0' && c <= '9') || c == '.') {
                cut++;
            } else {
                break;
            }
        }
        if (cut > 0) {
            s = s.substring(0, cut);
        }
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        String[] parts = s.split("\\.");
        if (parts.length >= 3 && !TextUtils.isEmpty(parts[2])
                && !"0".equals(parts[2]) && parts[2].length() <= 2) {
            return parts[0] + "." + parts[1] + "." + parts[2];
        }
        if (parts.length >= 2 && !TextUtils.isEmpty(parts[1])) {
            if ("0".equals(parts[1])) {
                return parts[0];
            }
            return parts[0] + "." + parts[1];
        }
        return parts.length > 0 && !TextUtils.isEmpty(parts[0]) ? parts[0] : raw.trim();
    }

    public static boolean isLikelyOplusDevice() {
        String combined = (Build.BRAND + " " + Build.MANUFACTURER).toLowerCase(Locale.US);
        if (combined.contains("oppo") || combined.contains("oneplus") || combined.contains("realme")) {
            return true;
        }
        return !TextUtils.isEmpty(getSystemProperty("ro.build.version.oplusrom"))
                || !TextUtils.isEmpty(getSystemProperty("ro.build.version.opporom"))
                || !TextUtils.isEmpty(getSystemProperty("ro.build.version.realmeui"));
    }

    public static Display getDefaultDisplaySafe(Context ctx) {
        if (ctx == null) return null;
        try {
            DisplayManager dm = (DisplayManager) ctx.getApplicationContext().getSystemService(Context.DISPLAY_SERVICE);
            if (dm != null) {
                return dm.getDisplay(Display.DEFAULT_DISPLAY);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Returns the maximum physical refresh rate (Hz) reported by the given display, or 0f if unavailable.
     */
    public static float getDisplayMaxHz(Display d) {
        if (d == null) return 0f;
        float maxHz = 0f;
        try {
            Display.Mode[] modes = d.getSupportedModes();
            if (modes != null) {
                for (Display.Mode m : modes) {
                    if (m != null) {
                        maxHz = Math.max(maxHz, m.getRefreshRate());
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            Display.Mode cur = d.getMode();
            if (cur != null) {
                maxHz = Math.max(maxHz, cur.getRefreshRate());
            }
        } catch (Throwable ignored) {}
        return maxHz;
    }

    /**
     * Returns true if the given display physically supports targetHz (within ±3.5 Hz tolerance).
     * Null-safe: returns true if display is null or targetHz <= 0 (Auto) so callers never falsely fail.
     */
    public static boolean isTargetHzSupportedOnDisplay(Display d, float targetHz) {
        if (targetHz <= 0f || d == null) return true;
        try {
            Display.Mode[] modes = d.getSupportedModes();
            if (modes != null && modes.length > 0) {
                for (Display.Mode m : modes) {
                    if (m != null && Math.abs(m.getRefreshRate() - targetHz) <= 3.5f) {
                        return true;
                    }
                }
                return false;
            }
        } catch (Throwable ignored) {}
        try {
            Display.Mode cur = d.getMode();
            if (cur != null && cur.getRefreshRate() > 1f) {
                float hz = cur.getRefreshRate();
                return Math.abs(hz - targetHz) <= 3.5f || hz >= targetHz - 3.5f;
            }
        } catch (Throwable ignored) {}
        return true;
    }

    /**
     * Identifies internal built-in displays while excluding HDMI, Cast/Miracast, scrcpy,
     * and virtual/presentation displays so rate cards and form-factor detection stay accurate.
     */
    private static boolean isInternalDisplay(Display d) {
        if (d == null) return false;
        if (d.getDisplayId() == Display.DEFAULT_DISPLAY) return true;
        // Try hidden Display.getType(): TYPE_INTERNAL == 1
        try {
            Method getType = Display.class.getMethod("getType");
            Object val = getType.invoke(d);
            if (val instanceof Integer) {
                return ((Integer) val) == 1;
            }
        } catch (Throwable ignored) {}

        int flags = d.getFlags();
        if ((flags & (Display.FLAG_PRESENTATION | Display.FLAG_PRIVATE)) != 0) {
            return false;
        }
        String name = d.getName();
        if (name != null) {
            String low = name.toLowerCase(Locale.US);
            if (low.contains("built-in") || low.contains("internal") || low.contains("内置")) {
                return true;
            }
            if (low.contains("hdmi") || low.contains("virtual") || low.contains("scrcpy")
                    || low.contains("cast") || low.contains("wireless") || low.contains("wifi")
                    || low.contains("overlay") || low.contains("external") || low.contains("screenrecorder")) {
                return false;
            }
        }
        return isLikelyFoldable();
    }

    /**
     * Queries internal built-in displays (including secondary foldable panels even when currently OFF)
     * to build the exact list of lockable Oplus rate IDs supported by this hardware.
     * Excludes external HDMI/Cast/virtual displays and never fabricates unsupported high rates.
     * Always begins with RATE_AUTO, followed by supported >=60Hz rates in descending order.
     */
    public static int[] getSelectableRateIds(Context ctx, Display activeDisplay) {
        LinkedHashSet<Integer> rateSet = new LinkedHashSet<>();

        DisplayManager dm = (DisplayManager) ctx.getApplicationContext().getSystemService(Context.DISPLAY_SERVICE);
        if (activeDisplay != null && isInternalDisplay(activeDisplay)) {
            collectRatesFromDisplay(activeDisplay, rateSet);
        }
        Display def = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
        if (def != null) {
            collectRatesFromDisplay(def, rateSet);
        }

        // Also inspect secondary built-in displays on foldables (even if currently STATE_OFF)
        if (dm != null) {
            try {
                for (Display d : dm.getDisplays()) {
                    if (d != null && d.getDisplayId() != Display.DEFAULT_DISPLAY && isInternalDisplay(d)) {
                        collectRatesFromDisplay(d, rateSet);
                    }
                }
            } catch (Throwable ignored) {}
        }

        // Conservative fallback only if Display.getSupportedModes() returned nothing usable
        if (rateSet.isEmpty()) {
            Display ref = (activeDisplay != null && isInternalDisplay(activeDisplay)) ? activeDisplay : def;
            if (ref != null) {
                try {
                    Display.Mode cur = ref.getMode();
                    if (cur != null) {
                        int id = Prefs.getRateIdForHz(cur.getRefreshRate());
                        if (id != Prefs.RATE_AUTO) {
                            rateSet.add(id);
                        }
                    }
                } catch (Throwable ignored) {}
            }
            if (rateSet.isEmpty()) {
                rateSet.add(Prefs.RATE_60);
            }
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
                if (m == null) continue;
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
        return Prefs.RATE_60;
    }

    public static boolean isRateSupported(Context ctx, int rateId) {
        if (rateId == Prefs.RATE_AUTO) return true;
        int[] ids = getSelectableRateIds(ctx, null);
        for (int id : ids) {
            if (id == rateId) return true;
        }
        return false;
    }

    public static boolean isLikelyFlipFoldable() {
        String name = (getDeviceDisplayName() + " " + Build.MODEL + " " + Build.DEVICE).toLowerCase(Locale.US);
        return name.contains("flip");
    }

    public static boolean isLikelyFoldable() {
        String name = (getDeviceDisplayName() + " " + Build.MODEL + " " + Build.DEVICE).toLowerCase(Locale.US);
        if (name.contains("find n")
                || name.contains("oneplus open")
                || name.contains("cph2551")
                || name.contains("fold")
                || name.contains("flip")) {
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
        if (display.getDisplayId() != Display.DEFAULT_DISPLAY && !isInternalDisplay(display)) {
            return "外接屏幕";
        }
        Display.Mode mode = null;
        try {
            mode = display.getMode();
        } catch (Throwable ignored) {}
        if (mode == null) return "主屏";

        int w = mode.getPhysicalWidth();
        int h = mode.getPhysicalHeight();
        int minPx = Math.min(w, h);
        int maxPx = Math.max(w, h);
        float ratio = maxPx > 0 ? (minPx / (float) maxPx) : 0.5f;
        int swDp = ctx.getResources().getConfiguration().smallestScreenWidthDp;

        // 1. Clamshell / Flip foldables (e.g. Find N2/N3 Flip: 1080x2520 inner vs 382x720 tiny cover)
        if (isLikelyFlipFoldable()) {
            if (minPx < 900 || maxPx < 1600) {
                return "折叠屏外屏";
            }
            return "折叠屏内屏";
        }

        // 2. Book-style foldables (Find N / N2 / N3 / N5 / N6 / OnePlus Open)
        if (isLikelyFoldable()) {
            if ((ratio >= 0.72f && minPx >= 1500) || swDp >= 600) {
                return "折叠屏内屏";
            }
            return "折叠屏外屏";
        }

        // 3. Tablets (including 7:5 OPPO Pad 2/3 Pro/4 Pro & OnePlus Pad 2 with ratio ~0.70-0.72)
        if (swDp >= 600 || (ratio >= 0.68f && minPx >= 1400)) {
            return "平板大屏";
        }
        return "主屏";
    }
}
