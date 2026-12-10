package com.hzlock.coloros.core.display;

/**
 * Physical posture or panel role of a tracked Android display.
 *
 * <p>Used as part of {@link DisplayProfileKey} so foldable cover screens, half-opened tabletop
 * states, unfolded inner screens, flat slabs, and external monitors never share or overwrite
 * one another's refresh-rate, resolution, or DPI configurations.
 */
public enum FoldPosture {

    UNKNOWN("Unknown"),
    FLAT_SLAB("Flat Slab"),
    CLOSED_COVER("Closed Cover"),
    HALF_OPENED("Half Opened"),
    OPENED_INNER("Opened Inner"),
    EXTERNAL_MONITOR("External Monitor");

    private final String displayName;

    FoldPosture(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isFoldableInternal() {
        return this == CLOSED_COVER || this == HALF_OPENED || this == OPENED_INNER;
    }

    public boolean isExternal() {
        return this == EXTERNAL_MONITOR;
    }
}
