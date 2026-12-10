package com.hzlock.coloros.core.refresh;

/**
 * Refresh-rate operating mode requested through {@link RefreshRateEngine}.
 */
public enum RefreshModeType {
    /**
     * Pin the display to a fixed target refresh rate (e.g., 60, 90, 120, or 144 Hz).
     */
    FIXED,

    /**
     * Request a dynamic/adaptive refresh-rate ceiling up to {@code targetHz} while allowing
     * lower rates during idle/static scenes.
     */
    DYNAMIC,

    /**
     * Release active overrides and return refresh-rate scheduling to the operating system.
     */
    AUTO_SYSTEM
}
