package com.hzlock.coloros.core.superres;

import java.util.Locale;
import java.util.Objects;

/**
 * Immutable snapshot of truthful runtime telemetry reported by {@link SuperResolutionEngine}.
 *
 * <p>Never fabricates FPS or processing times, never claims AMD FSR 2 / FSR 3 temporal upscaling,
 * and never labels {@link SrExecutionPath#SYSTEM_RESOLUTION_SCALE} as FSR or AI super-resolution.
 */
public final class SrTelemetry {

    private final SrState state;
    private final SrExecutionPath activePath;
    private final SrAlgorithm activeAlgorithm;
    private final String activeBackend;
    private final SrPresentationMode activePresentationMode;
    private final double captureFps;
    private final double processTimeMs;
    private final double presentFps;
    private final long droppedFrames;
    private final boolean feedbackLoopDetected;
    private final boolean secureContentBlocked;
    private final int downgradeCount;
    private final String lastStatusReason;

    private SrTelemetry(Builder builder) {
        this.state = Objects.requireNonNull(builder.state, "state");
        this.activePath = Objects.requireNonNull(builder.activePath, "activePath");
        this.activeAlgorithm = Objects.requireNonNull(builder.activeAlgorithm, "activeAlgorithm");
        this.activeBackend = builder.activeBackend != null ? builder.activeBackend : "none";
        this.activePresentationMode = Objects.requireNonNull(
                builder.activePresentationMode, "activePresentationMode");
        this.captureFps = sanitizeNonNegative(builder.captureFps);
        this.processTimeMs = sanitizeNonNegative(builder.processTimeMs);
        this.presentFps = sanitizeNonNegative(builder.presentFps);
        this.droppedFrames = Math.max(0L, builder.droppedFrames);
        this.feedbackLoopDetected = builder.feedbackLoopDetected;
        this.secureContentBlocked = builder.secureContentBlocked;
        this.downgradeCount = Math.max(0, builder.downgradeCount);
        this.lastStatusReason = builder.lastStatusReason != null ? builder.lastStatusReason : "";
    }

    public static Builder builder() {
        return new Builder();
    }

    public static SrTelemetry idle() {
        return builder()
                .state(SrState.IDLE)
                .activePath(SrExecutionPath.NATIVE_BYPASS)
                .activeAlgorithm(SrAlgorithm.NATIVE_BYPASS)
                .activeBackend("none")
                .activePresentationMode(SrPresentationMode.NATIVE_BYPASS)
                .lastStatusReason("idle")
                .build();
    }

    public SrState getState() {
        return state;
    }

    public SrExecutionPath getActivePath() {
        return activePath;
    }

    public SrAlgorithm getActiveAlgorithm() {
        return activeAlgorithm;
    }

    public String getActiveBackend() {
        return activeBackend;
    }

    public SrPresentationMode getActivePresentationMode() {
        return activePresentationMode;
    }

    public double getCaptureFps() {
        return captureFps;
    }

    public double getProcessTimeMs() {
        return processTimeMs;
    }

    public double getPresentFps() {
        return presentFps;
    }

    public long getDroppedFrames() {
        return droppedFrames;
    }

    public boolean isFeedbackLoopDetected() {
        return feedbackLoopDetected;
    }

    public boolean isSecureContentBlocked() {
        return secureContentBlocked;
    }

    public int getDowngradeCount() {
        return downgradeCount;
    }

    public String getLastStatusReason() {
        return lastStatusReason;
    }

    /**
     * Strictly truthful guard: always {@code false}.
     */
    public boolean isTrueFsr2Or3() {
        return false;
    }

    /**
     * Returns an honest human-readable label that never mislabels system resolution scaling as
     * FSR or AI super-resolution, and never claims FSR 2 / FSR 3.
     */
    public String getHonestPipelineLabel() {
        if (activePath == SrExecutionPath.SYSTEM_RESOLUTION_SCALE) {
            return activePath.getHonestLabel();
        }
        if (activePath == SrExecutionPath.NATIVE_BYPASS || activeAlgorithm == SrAlgorithm.NATIVE_BYPASS) {
            return "Native Bypass (Super-Resolution Off)";
        }
        return activePath.getHonestLabel() + " | " + activeAlgorithm.getDisplayName();
    }

    private static double sanitizeNonNegative(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value) || value < 0.0) {
            return 0.0;
        }
        return value;
    }

    @Override
    public String toString() {
        return String.format(
                Locale.US,
                "SrTelemetry{state=%s, path=%s(%s), alg=%s, backend=%s, mode=%s, "
                        + "capFps=%.1f, procMs=%.2f, presFps=%.1f, dropped=%d, "
                        + "loop=%s, secure=%s, downgrades=%d, reason='%s'}",
                state,
                activePath,
                activePath.getTierCode(),
                activeAlgorithm,
                activeBackend,
                activePresentationMode,
                captureFps,
                processTimeMs,
                presentFps,
                droppedFrames,
                feedbackLoopDetected,
                secureContentBlocked,
                downgradeCount,
                lastStatusReason);
    }

    public static final class Builder {
        private SrState state = SrState.IDLE;
        private SrExecutionPath activePath = SrExecutionPath.NATIVE_BYPASS;
        private SrAlgorithm activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
        private String activeBackend = "none";
        private SrPresentationMode activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
        private double captureFps = 0.0;
        private double processTimeMs = 0.0;
        private double presentFps = 0.0;
        private long droppedFrames = 0L;
        private boolean feedbackLoopDetected = false;
        private boolean secureContentBlocked = false;
        private int downgradeCount = 0;
        private String lastStatusReason = "";

        public Builder state(SrState state) {
            this.state = Objects.requireNonNull(state, "state");
            return this;
        }

        public Builder activePath(SrExecutionPath activePath) {
            this.activePath = Objects.requireNonNull(activePath, "activePath");
            return this;
        }

        public Builder activeAlgorithm(SrAlgorithm activeAlgorithm) {
            this.activeAlgorithm = Objects.requireNonNull(activeAlgorithm, "activeAlgorithm");
            return this;
        }

        public Builder activeBackend(String activeBackend) {
            this.activeBackend = activeBackend;
            return this;
        }

        public Builder activePresentationMode(SrPresentationMode activePresentationMode) {
            this.activePresentationMode = Objects.requireNonNull(
                    activePresentationMode, "activePresentationMode");
            return this;
        }

        public Builder captureFps(double captureFps) {
            this.captureFps = captureFps;
            return this;
        }

        public Builder processTimeMs(double processTimeMs) {
            this.processTimeMs = processTimeMs;
            return this;
        }

        public Builder presentFps(double presentFps) {
            this.presentFps = presentFps;
            return this;
        }

        public Builder droppedFrames(long droppedFrames) {
            this.droppedFrames = droppedFrames;
            return this;
        }

        public Builder feedbackLoopDetected(boolean feedbackLoopDetected) {
            this.feedbackLoopDetected = feedbackLoopDetected;
            return this;
        }

        public Builder secureContentBlocked(boolean secureContentBlocked) {
            this.secureContentBlocked = secureContentBlocked;
            return this;
        }

        public Builder downgradeCount(int downgradeCount) {
            this.downgradeCount = downgradeCount;
            return this;
        }

        public Builder lastStatusReason(String lastStatusReason) {
            this.lastStatusReason = lastStatusReason;
            return this;
        }

        public SrTelemetry build() {
            return new SrTelemetry(this);
        }
    }
}
