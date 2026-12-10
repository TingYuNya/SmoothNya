package com.hzlock.coloros.core.vendor;

import java.util.Locale;

/**
 * Canonical identifiers for all 29 SmoothNya vendor/ROM display adapters.
 */
public enum VendorId {
    AOSP("AOSP", "aosp"),
    GOOGLE_PIXEL("Google Pixel", "aosp_pixel"),
    OPPO_COLOROS("OPPO ColorOS", "coloros"),
    ONEPLUS_COLOROS("OnePlus ColorOS", "coloros"),
    ONEPLUS_OXYGENOS("OnePlus OxygenOS", "oxygenos"),
    REALME_UI("realme UI", "realmeui"),
    XIAOMI_MIUI("Xiaomi MIUI", "miui"),
    XIAOMI_HYPEROS("Xiaomi HyperOS", "hyperos"),
    REDMI("Redmi", "hyperos"),
    POCO("POCO", "hyperos"),
    SAMSUNG_ONE_UI("Samsung One UI", "oneui"),
    VIVO_ORIGINOS("vivo OriginOS", "originos"),
    VIVO_FUNTOUCH_OS("vivo Funtouch OS", "funtouchos"),
    IQOO("iQOO", "originos"),
    HONOR_MAGIC_OS("HONOR MagicOS", "magicos"),
    HUAWEI_EMUI("Huawei EMUI", "emui"),
    HARMONYOS_APK_LEGACY("HarmonyOS (Legacy APK)", "harmonyos"),
    NUBIA_MYOS("nubia MyOS", "myos"),
    REDMAGIC_OS("REDMAGIC OS", "redmagicos"),
    MOTOROLA("Motorola MyUX / Hello UI", "motorola"),
    LENOVO_ZUI("Lenovo ZUI", "zui"),
    SONY_XPERIA("Sony Xperia", "xperia"),
    ASUS_ZENUI("ASUS ZenUI", "zenui"),
    ASUS_ROG_UI("ASUS ROG UI", "rogui"),
    NOTHING_OS("Nothing OS", "nothingos"),
    TECNO_HIOS("TECNO HiOS", "hios"),
    INFINIX_XOS("Infinix XOS", "xos"),
    LINEAGE_OS("LineageOS", "lineageos"),
    GENERIC_ANDROID("Generic Android", "aosp");

    private final String displayName;
    private final String romFamilyKey;

    VendorId(String displayName, String romFamilyKey) {
        this.displayName = displayName;
        this.romFamilyKey = romFamilyKey;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getRomFamilyKey() {
        return romFamilyKey;
    }

    public static VendorId fromName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.US);
        for (VendorId id : values()) {
            if (id.name().equals(normalized) || id.displayName.equalsIgnoreCase(raw.trim())) {
                return id;
            }
        }
        return null;
    }
}
