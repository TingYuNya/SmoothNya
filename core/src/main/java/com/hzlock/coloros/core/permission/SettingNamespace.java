package com.hzlock.coloros.core.permission;

/**
 * Android Settings provider tables supported by SmoothNya permission backends.
 */
public enum SettingNamespace {
    SYSTEM("system"),
    SECURE("secure"),
    GLOBAL("global");

    private final String cliName;

    SettingNamespace(String cliName) {
        this.cliName = cliName;
    }

    public String getCliName() {
        return cliName;
    }
}
