package com.hzlock.coloros.core.permission;

/**
 * Canonical identifiers for SmoothNya's tiered permission backends.
 */
public enum BackendId {
    NORMAL_SDK(10, "normal_sdk"),
    WRITE_SETTINGS(20, "write_settings"),
    SECURE_SETTINGS(30, "secure_settings"),
    WIRELESS_ADB(40, "wireless_adb"),
    SHIZUKU(50, "shizuku"),
    DHIZUKU(60, "dhizuku"),
    ROOT(70, "root"),
    READ_ONLY(100, "read_only");

    private final int defaultPriority;
    private final String wireKey;

    BackendId(int defaultPriority, String wireKey) {
        this.defaultPriority = defaultPriority;
        this.wireKey = wireKey;
    }

    public int getDefaultPriority() {
        return defaultPriority;
    }

    public String getWireKey() {
        return wireKey;
    }

    public static BackendId fromWireKey(String key) {
        if (key == null) {
            return null;
        }
        for (BackendId id : values()) {
            if (id.wireKey.equalsIgnoreCase(key) || id.name().equalsIgnoreCase(key)) {
                return id;
            }
        }
        return null;
    }
}
