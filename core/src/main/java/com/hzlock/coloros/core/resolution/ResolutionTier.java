package com.hzlock.coloros.core.resolution;

/**
 * 7-tier resolution scaling strategy hierarchy ordered strictly by minimal blast radius:
 * prefer per-app and public mechanisms before ever touching global display logical sizing.
 */
public enum ResolutionTier {
    /**
     * Tier 1: App's own public render-scale or configuration interface (zero OS state mutation).
     */
    APP_PUBLIC_CONFIG(1, true, false, false),

    /**
     * Tier 2: Verified OEM per-app scaling API.
     */
    VENDOR_APP_SCALE(2, true, false, false),

    /**
     * Tier 3: Standard AOSP Android 13+ {@code cmd game set --downscale} per-app scaling
     * (applies to {@code CATEGORY_GAME} packages on next app launch).
     */
    ANDROID_GAME_MODE_DOWNSCALE(3, true, false, false),

    /**
     * Tier 4: Signed CompatDB verified per-app compatibility scaling recipe.
     */
    VERIFIED_COMPAT_SCALE(4, true, false, false),

    /**
     * Tier 5: Capability-verified vendor private display/app scaling interface.
     */
    VENDOR_PRIVATE_SCALE(5, true, false, false),

    /**
     * Tier 6: Global {@code wm size} / {@code wm density} ({@code IWindowManager}) logical display
     * override. High blast radius (affects entire display, logical-only, persists across reboots);
     * MANDATES pre-mutation snapshot + visible 15-second countdown confirmation & auto-rollback.
     */
    GLOBAL_WM_LOGICAL_SIZE(6, false, true, true),

    /**
     * Tier 7: Native hardware panel passthrough (no scaling override applied).
     */
    NATIVE_PASSTHROUGH(7, false, false, false);

    private final int blastRadiusRank;
    private final boolean perAppScoped;
    private final boolean logicalOnly;
    private final boolean requiresCountdownConfirmation;

    ResolutionTier(
            int blastRadiusRank,
            boolean perAppScoped,
            boolean logicalOnly,
            boolean requiresCountdownConfirmation) {
        this.blastRadiusRank = blastRadiusRank;
        this.perAppScoped = perAppScoped;
        this.logicalOnly = logicalOnly;
        this.requiresCountdownConfirmation = requiresCountdownConfirmation;
    }

    public int getBlastRadiusRank() {
        return blastRadiusRank;
    }

    public boolean isPerAppScoped() {
        return perAppScoped;
    }

    public boolean isLogicalOnly() {
        return logicalOnly;
    }

    public boolean requiresCountdownConfirmation() {
        return requiresCountdownConfirmation;
    }
}
