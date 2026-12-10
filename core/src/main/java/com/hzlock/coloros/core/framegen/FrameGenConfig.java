package com.hzlock.coloros.core.framegen;

/**
 * Immutable configuration for SmoothNya's experimental, opt-in optical-flow
 * {@link FrameGenerationEngine}.
 *
 * <p>Disabled by default ({@code enabled == false}). All safety thresholds are strictly clamped
 * to sane positive bounds so invalid user input cannot disable kill-switches.
 */
public final class FrameGenConfig {

    /** Mirrors Android {@code PowerManager.THERMAL_STATUS_*} constants without framework coupling. */
    public static final int THERMAL_STATUS_NONE = 0;
    public static final int THERMAL_STATUS_LIGHT = 1;
    public static final int THERMAL_STATUS_MODERATE = 2;
    public static final int THERMAL_STATUS_SEVERE = 3;
    public static final int THERMAL_STATUS_CRITICAL = 4;
    public static final int THERMAL_STATUS_EMERGENCY = 5;
    public static final int THERMAL_STATUS_SHUTDOWN = 6;

    public static final int DEFAULT_TARGET_MULTIPLIER = 2;
    public static final double DEFAULT_MAX_ADDED_LATENCY_MS = 35.0;
    public static final double DEFAULT_MAX_PACING_JITTER_MS = 6.0;
    public static final int DEFAULT_MAX_JITTER_BREACHES = 3;
    public static final int DEFAULT_MAX_THERMAL_STATUS = THERMAL_STATUS_SEVERE;
    public static final int DEFAULT_MAX_CONSECUTIVE_FLOW_FAILURES = 3;
    public static final float DEFAULT_SCENE_CUT_THRESHOLD = 0.35f;
    public static final float DEFAULT_DUPLICATE_DIFF_THRESHOLD = 0.004f;
    public static final float DEFAULT_OCCLUSION_THRESHOLD = 1.5f;

    private final boolean enabled;
    private final int targetMultiplier;
    private final double maxAddedLatencyMs;
    private final double maxPacingJitterMs;
    private final int maxJitterBreaches;
    private final int maxThermalStatus;
    private final int maxConsecutiveFlowFailures;
    private final float sceneCutThreshold;
    private final float duplicateDiffThreshold;
    private final float occlusionThreshold;

    private FrameGenConfig(Builder builder) {
        this.enabled = builder.enabled;
        this.targetMultiplier = clampMultiplier(builder.targetMultiplier);
        this.maxAddedLatencyMs = clampDouble(builder.maxAddedLatencyMs, 1.0, 250.0, DEFAULT_MAX_ADDED_LATENCY_MS);
        this.maxPacingJitterMs = clampDouble(builder.maxPacingJitterMs, 0.25, 100.0, DEFAULT_MAX_PACING_JITTER_MS);
        this.maxJitterBreaches = Math.max(1, Math.min(30, builder.maxJitterBreaches));
        this.maxThermalStatus = Math.max(THERMAL_STATUS_LIGHT, Math.min(THERMAL_STATUS_SHUTDOWN, builder.maxThermalStatus));
        this.maxConsecutiveFlowFailures = Math.max(1, Math.min(20, builder.maxConsecutiveFlowFailures));
        this.sceneCutThreshold = clampFloat(builder.sceneCutThreshold, 0.05f, 1.0f, DEFAULT_SCENE_CUT_THRESHOLD);
        this.duplicateDiffThreshold = clampFloat(builder.duplicateDiffThreshold, 0.0f, 0.1f, DEFAULT_DUPLICATE_DIFF_THRESHOLD);
        this.occlusionThreshold = clampFloat(builder.occlusionThreshold, 0.25f, 8.0f, DEFAULT_OCCLUSION_THRESHOLD);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static FrameGenConfig defaultExperimentalDisabled() {
        return builder().build();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int getTargetMultiplier() {
        return targetMultiplier;
    }

    public double getMaxAddedLatencyMs() {
        return maxAddedLatencyMs;
    }

    public double getMaxPacingJitterMs() {
        return maxPacingJitterMs;
    }

    public int getMaxJitterBreaches() {
        return maxJitterBreaches;
    }

    public int getMaxThermalStatus() {
        return maxThermalStatus;
    }

    public int getMaxConsecutiveFlowFailures() {
        return maxConsecutiveFlowFailures;
    }

    public float getSceneCutThreshold() {
        return sceneCutThreshold;
    }

    public float getDuplicateDiffThreshold() {
        return duplicateDiffThreshold;
    }

    public float getOcclusionThreshold() {
        return occlusionThreshold;
    }

    public Builder toBuilder() {
        return new Builder()
                .enabled(enabled)
                .targetMultiplier(targetMultiplier)
                .maxAddedLatencyMs(maxAddedLatencyMs)
                .maxPacingJitterMs(maxPacingJitterMs)
                .maxJitterBreaches(maxJitterBreaches)
                .maxThermalStatus(maxThermalStatus)
                .maxConsecutiveFlowFailures(maxConsecutiveFlowFailures)
                .sceneCutThreshold(sceneCutThreshold)
                .duplicateDiffThreshold(duplicateDiffThreshold)
                .occlusionThreshold(occlusionThreshold);
    }

    private static int clampMultiplier(int multiplier) {
        // Only 2x optical-flow single-intermediate synthesis is supported honestly.
        return DEFAULT_TARGET_MULTIPLIER;
    }

    private static double clampDouble(double value, double min, double max, double fallback) {
        if (!Double.isFinite(value)) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static float clampFloat(float value, float min, float max, float fallback) {
        if (!Float.isFinite(value)) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }

    public static final class Builder {
        private boolean enabled = false;
        private int targetMultiplier = DEFAULT_TARGET_MULTIPLIER;
        private double maxAddedLatencyMs = DEFAULT_MAX_ADDED_LATENCY_MS;
        private double maxPacingJitterMs = DEFAULT_MAX_PACING_JITTER_MS;
        private int maxJitterBreaches = DEFAULT_MAX_JITTER_BREACHES;
        private int maxThermalStatus = DEFAULT_MAX_THERMAL_STATUS;
        private int maxConsecutiveFlowFailures = DEFAULT_MAX_CONSECUTIVE_FLOW_FAILURES;
        private float sceneCutThreshold = DEFAULT_SCENE_CUT_THRESHOLD;
        private float duplicateDiffThreshold = DEFAULT_DUPLICATE_DIFF_THRESHOLD;
        private float occlusionThreshold = DEFAULT_OCCLUSION_THRESHOLD;

        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public Builder targetMultiplier(int targetMultiplier) {
            this.targetMultiplier = targetMultiplier;
            return this;
        }

        public Builder maxAddedLatencyMs(double maxAddedLatencyMs) {
            this.maxAddedLatencyMs = maxAddedLatencyMs;
            return this;
        }

        public Builder maxPacingJitterMs(double maxPacingJitterMs) {
            this.maxPacingJitterMs = maxPacingJitterMs;
            return this;
        }

        public Builder maxJitterBreaches(int maxJitterBreaches) {
            this.maxJitterBreaches = maxJitterBreaches;
            return this;
        }

        public Builder maxThermalStatus(int maxThermalStatus) {
            this.maxThermalStatus = maxThermalStatus;
            return this;
        }

        public Builder maxConsecutiveFlowFailures(int maxConsecutiveFlowFailures) {
            this.maxConsecutiveFlowFailures = maxConsecutiveFlowFailures;
            return this;
        }

        public Builder sceneCutThreshold(float sceneCutThreshold) {
            this.sceneCutThreshold = sceneCutThreshold;
            return this;
        }

        public Builder duplicateDiffThreshold(float duplicateDiffThreshold) {
            this.duplicateDiffThreshold = duplicateDiffThreshold;
            return this;
        }

        public Builder occlusionThreshold(float occlusionThreshold) {
            this.occlusionThreshold = occlusionThreshold;
            return this;
        }

        public FrameGenConfig build() {
            return new FrameGenConfig(this);
        }
    }
}
