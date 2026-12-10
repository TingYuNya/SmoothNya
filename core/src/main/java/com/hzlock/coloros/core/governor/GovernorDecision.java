package com.hzlock.coloros.core.governor;

import java.util.Objects;

/**
 * Immutable output of a {@link PerformanceGovernor} evaluation cycle describing any tier
 * transition and the resulting action flags for downstream graphics pipelines.
 */
public final class GovernorDecision {

    private final GovernorTier previousTier;
    private final GovernorTier newTier;
    private final boolean changed;
    private final String reason;
    private final boolean pauseFrameGen;
    private final boolean reduceSuperRes;
    private final boolean forceNativeBypass;
    private final long timestampMs;

    public GovernorDecision(
            GovernorTier previousTier,
            GovernorTier newTier,
            String reason,
            long timestampMs) {
        this.previousTier = Objects.requireNonNull(previousTier, "previousTier");
        this.newTier = Objects.requireNonNull(newTier, "newTier");
        this.changed = previousTier != newTier;
        this.reason = reason != null ? reason : "";
        this.pauseFrameGen = newTier.isFrameGenPaused();
        this.reduceSuperRes = newTier.isSuperResReduced();
        this.forceNativeBypass = newTier.isNativeBypass();
        this.timestampMs = timestampMs;
    }

    public GovernorDecision(
            GovernorTier previousTier,
            GovernorTier newTier,
            boolean changed,
            String reason,
            boolean pauseFrameGen,
            boolean reduceSuperRes,
            boolean forceNativeBypass,
            long timestampMs) {
        this.previousTier = Objects.requireNonNull(previousTier, "previousTier");
        this.newTier = Objects.requireNonNull(newTier, "newTier");
        this.changed = changed;
        this.reason = reason != null ? reason : "";
        this.pauseFrameGen = pauseFrameGen;
        this.reduceSuperRes = reduceSuperRes;
        this.forceNativeBypass = forceNativeBypass;
        this.timestampMs = timestampMs;
    }

    public GovernorTier getPreviousTier() {
        return previousTier;
    }

    public GovernorTier getNewTier() {
        return newTier;
    }

    public boolean isChanged() {
        return changed;
    }

    public String getReason() {
        return reason;
    }

    public boolean isPauseFrameGen() {
        return pauseFrameGen;
    }

    public boolean isReduceSuperRes() {
        return reduceSuperRes;
    }

    public boolean isForceNativeBypass() {
        return forceNativeBypass;
    }

    public long getTimestampMs() {
        return timestampMs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GovernorDecision that)) return false;
        return changed == that.changed
                && pauseFrameGen == that.pauseFrameGen
                && reduceSuperRes == that.reduceSuperRes
                && forceNativeBypass == that.forceNativeBypass
                && timestampMs == that.timestampMs
                && previousTier == that.previousTier
                && newTier == that.newTier
                && Objects.equals(reason, that.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                previousTier,
                newTier,
                changed,
                reason,
                pauseFrameGen,
                reduceSuperRes,
                forceNativeBypass,
                timestampMs);
    }

    @Override
    public String toString() {
        return "GovernorDecision{"
                + previousTier + " -> " + newTier
                + ", changed=" + changed
                + ", pauseFG=" + pauseFrameGen
                + ", reduceSR=" + reduceSuperRes
                + ", nativeBypass=" + forceNativeBypass
                + ", reason='" + reason + '\''
                + ", ts=" + timestampMs
                + '}';
    }
}
