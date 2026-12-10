package com.hzlock.coloros.core.framegen;

import java.util.Locale;
import java.util.Objects;

/**
 * Immutable truthful telemetry snapshot for {@link FrameGenerationEngine}.
 *
 * <p><strong>5-Metric FPS Truthfulness Standard</strong>: strictly separates:
 * <ol>
 *   <li>{@code sourceFps}: unique non-duplicate source content frames per second.</li>
 *   <li>{@code captureFps}: raw capture pipeline frames arriving per second (including duplicates).</li>
 *   <li>{@code generatedFps}: genuinely motion-compensated synthesized intermediate frames per second
 *       (never counts bypassed, duplicate, or original frames).</li>
 *   <li>{@code presentedFps}: total frames presented to the display sink per second.</li>
 *   <li>{@code displayHz}: active physical display refresh rate in Hz.</li>
 * </ol>
 *
 * <p><strong>Anti-Blend Invariant</strong>: {@link #isSimpleLinearBlend()} is strictly {@code false}.
 * Simple linear alpha-blending is never presented or labeled as motion-compensated frame generation.
 */
public final class FrameGenTelemetry {

    private final FrameGenState state;
    private final double sourceFps;
    private final double captureFps;
    private final double generatedFps;
    private final double presentedFps;
    private final double displayHz;
    private final double addedLatencyMs;
    private final double pacingJitterMs;
    private final long sceneCutCount;
    private final long duplicateFrameCount;
    private final long flowFailureCount;
    private final double occlusionRatio;
    private final int thermalStatus;
    private final String lastDisableReason;
    private final boolean isSimpleLinearBlend;

    private FrameGenTelemetry(Builder builder) {
        this.state = Objects.requireNonNull(builder.state, "state");
        this.sourceFps = sanitizeNonNegative(builder.sourceFps);
        this.captureFps = sanitizeNonNegative(builder.captureFps);
        this.generatedFps = sanitizeNonNegative(builder.generatedFps);
        this.presentedFps = sanitizeNonNegative(builder.presentedFps);
        this.displayHz = sanitizeNonNegative(builder.displayHz);
        this.addedLatencyMs = sanitizeNonNegative(builder.addedLatencyMs);
        this.pacingJitterMs = sanitizeNonNegative(builder.pacingJitterMs);
        this.sceneCutCount = Math.max(0L, builder.sceneCutCount);
        this.duplicateFrameCount = Math.max(0L, builder.duplicateFrameCount);
        this.flowFailureCount = Math.max(0L, builder.flowFailureCount);
        this.occlusionRatio = clamp01(builder.occlusionRatio);
        this.thermalStatus = Math.max(0, builder.thermalStatus);
        this.lastDisableReason = builder.lastDisableReason != null ? builder.lastDisableReason : "";
        // Invariant: NEVER label simple linear alpha blending as motion-compensated FrameGen.
        this.isSimpleLinearBlend = false;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static FrameGenTelemetry idle(double displayHz) {
        return builder()
                .state(FrameGenState.IDLE)
                .displayHz(displayHz)
                .lastDisableReason("disabled_default_experimental")
                .build();
    }

    public FrameGenState getState() {
        return state;
    }

    public double getSourceFps() {
        return sourceFps;
    }

    public double getCaptureFps() {
        return captureFps;
    }

    public double getGeneratedFps() {
        return generatedFps;
    }

    public double getPresentedFps() {
        return presentedFps;
    }

    public double getDisplayHz() {
        return displayHz;
    }

    public double getAddedLatencyMs() {
        return addedLatencyMs;
    }

    public double getPacingJitterMs() {
        return pacingJitterMs;
    }

    public long getSceneCutCount() {
        return sceneCutCount;
    }

    public long getDuplicateFrameCount() {
        return duplicateFrameCount;
    }

    public long getFlowFailureCount() {
        return flowFailureCount;
    }

    public double getOcclusionRatio() {
        return occlusionRatio;
    }

    public int getThermalStatus() {
        return thermalStatus;
    }

    public String getLastDisableReason() {
        return lastDisableReason;
    }

    /**
     * Strictly {@code false}: motion-compensated pyramidal optical flow only.
     */
    public boolean isSimpleLinearBlend() {
        return isSimpleLinearBlend;
    }

    public boolean isExperimental() {
        return true;
    }

    public String getHonestStatusLabel() {
        return String.format(
                Locale.US,
                "EXPERIMENTAL Optical-Flow FG [%s] | Src=%.1f Cap=%.1f Gen=%.1f Pres=%.1f FPS | Disp=%.1fHz | +Lat=%.1fms Jit=%.1fms Occ=%.0f%%",
                state,
                sourceFps,
                captureFps,
                generatedFps,
                presentedFps,
                displayHz,
                addedLatencyMs,
                pacingJitterMs,
                occlusionRatio * 100.0);
    }

    private static double sanitizeNonNegative(double v) {
        if (!Double.isFinite(v) || v < 0.0) {
            return 0.0;
        }
        return v;
    }

    private static double clamp01(double v) {
        if (!Double.isFinite(v) || v < 0.0) {
            return 0.0;
        }
        return Math.min(1.0, v);
    }

    @Override
    public String toString() {
        return String.format(
                Locale.US,
                "FrameGenTelemetry{state=%s, src=%.1f, cap=%.1f, gen=%.1f, pres=%.1f, hz=%.1f, "
                        + "latMs=%.2f, jitMs=%.2f, scd=%d, dup=%d, fail=%d, occ=%.3f, thermal=%d, "
                        + "linearBlend=%s, disableReason='%s'}",
                state,
                sourceFps,
                captureFps,
                generatedFps,
                presentedFps,
                displayHz,
                addedLatencyMs,
                pacingJitterMs,
                sceneCutCount,
                duplicateFrameCount,
                flowFailureCount,
                occlusionRatio,
                thermalStatus,
                isSimpleLinearBlend,
                lastDisableReason);
    }

    public static final class Builder {
        private FrameGenState state = FrameGenState.IDLE;
        private double sourceFps = 0.0;
        private double captureFps = 0.0;
        private double generatedFps = 0.0;
        private double presentedFps = 0.0;
        private double displayHz = 0.0;
        private double addedLatencyMs = 0.0;
        private double pacingJitterMs = 0.0;
        private long sceneCutCount = 0L;
        private long duplicateFrameCount = 0L;
        private long flowFailureCount = 0L;
        private double occlusionRatio = 0.0;
        private int thermalStatus = FrameGenConfig.THERMAL_STATUS_NONE;
        private String lastDisableReason = "";

        public Builder state(FrameGenState state) {
            this.state = Objects.requireNonNull(state, "state");
            return this;
        }

        public Builder sourceFps(double sourceFps) {
            this.sourceFps = sourceFps;
            return this;
        }

        public Builder captureFps(double captureFps) {
            this.captureFps = captureFps;
            return this;
        }

        public Builder generatedFps(double generatedFps) {
            this.generatedFps = generatedFps;
            return this;
        }

        public Builder presentedFps(double presentedFps) {
            this.presentedFps = presentedFps;
            return this;
        }

        public Builder displayHz(double displayHz) {
            this.displayHz = displayHz;
            return this;
        }

        public Builder addedLatencyMs(double addedLatencyMs) {
            this.addedLatencyMs = addedLatencyMs;
            return this;
        }

        public Builder pacingJitterMs(double pacingJitterMs) {
            this.pacingJitterMs = pacingJitterMs;
            return this;
        }

        public Builder sceneCutCount(long sceneCutCount) {
            this.sceneCutCount = sceneCutCount;
            return this;
        }

        public Builder duplicateFrameCount(long duplicateFrameCount) {
            this.duplicateFrameCount = duplicateFrameCount;
            return this;
        }

        public Builder flowFailureCount(long flowFailureCount) {
            this.flowFailureCount = flowFailureCount;
            return this;
        }

        public Builder occlusionRatio(double occlusionRatio) {
            this.occlusionRatio = occlusionRatio;
            return this;
        }

        public Builder thermalStatus(int thermalStatus) {
            this.thermalStatus = thermalStatus;
            return this;
        }

        public Builder lastDisableReason(String lastDisableReason) {
            this.lastDisableReason = lastDisableReason;
            return this;
        }

        public FrameGenTelemetry build() {
            return new FrameGenTelemetry(this);
        }
    }
}
