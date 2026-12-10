package com.hzlock.coloros.core.governor;

/**
 * Ordered performance governance tiers from highest visual enhancement down to the safest
 * native bypass state.
 *
 * <p>Under sustained thermal or frame-budget stress, {@link PerformanceGovernor} steps strictly
 * downward in enum order ({@code FULL_ENHANCED -> FRAMEGEN_PAUSED -> SR_REDUCED -> NATIVE_BYPASS}),
 * or jumps immediately to {@link #NATIVE_BYPASS} on critical/emergency thermal conditions.
 */
public enum GovernorTier {

    /**
     * Full enhancement active: refresh control, configured Super-Resolution, and Frame Generation
     * are all permitted.
     */
    FULL_ENHANCED(0, "Full Enhanced", false, false, false),

    /**
     * Frame Generation is paused to shed GPU/latency overhead while Super-Resolution and refresh
     * control remain active.
     */
    FRAMEGEN_PAUSED(1, "Frame Generation Paused", true, false, false),

    /**
     * Frame Generation remains paused and Super-Resolution is reduced to a lighter preset/scale.
     */
    SR_REDUCED(2, "Super-Resolution Reduced", true, true, false),

    /**
     * Safest bypass state: Frame Generation and Super-Resolution processing are disabled so the
     * system renders natively with minimal thermal and latency overhead.
     */
    NATIVE_BYPASS(3, "Native Bypass", true, true, true);

    private final int degradationRank;
    private final String displayName;
    private final boolean frameGenPaused;
    private final boolean superResReduced;
    private final boolean nativeBypass;

    GovernorTier(
            int degradationRank,
            String displayName,
            boolean frameGenPaused,
            boolean superResReduced,
            boolean nativeBypass) {
        this.degradationRank = degradationRank;
        this.displayName = displayName;
        this.frameGenPaused = frameGenPaused;
        this.superResReduced = superResReduced;
        this.nativeBypass = nativeBypass;
    }

    /**
     * Monotonic rank from {@code 0} ({@link #FULL_ENHANCED}) to {@code 3} ({@link #NATIVE_BYPASS}).
     */
    public int getDegradationRank() {
        return degradationRank;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isFrameGenPaused() {
        return frameGenPaused;
    }

    public boolean isSuperResReduced() {
        return superResReduced;
    }

    public boolean isNativeBypass() {
        return nativeBypass;
    }

    /**
     * Returns the next safer (more degraded) tier, saturating at {@link #NATIVE_BYPASS}.
     */
    public GovernorTier stepDown() {
        return switch (this) {
            case FULL_ENHANCED -> FRAMEGEN_PAUSED;
            case FRAMEGEN_PAUSED -> SR_REDUCED;
            case SR_REDUCED, NATIVE_BYPASS -> NATIVE_BYPASS;
        };
    }

    /**
     * Returns the next higher-quality tier, saturating at {@link #FULL_ENHANCED}.
     */
    public GovernorTier stepUp() {
        return switch (this) {
            case NATIVE_BYPASS -> SR_REDUCED;
            case SR_REDUCED -> FRAMEGEN_PAUSED;
            case FRAMEGEN_PAUSED, FULL_ENHANCED -> FULL_ENHANCED;
        };
    }

    public boolean isMoreDegradedThan(GovernorTier other) {
        return other != null && this.degradationRank > other.degradationRank;
    }
}
