package com.hzlock.coloros.core.framegen;

import java.util.Arrays;
import java.util.Locale;

/**
 * Isolated, opt-in EXPERIMENTAL optical-flow frame generation engine.
 *
 * <p><strong>Architectural Isolation Guarantee</strong>:
 * <ul>
 *   <li>Completely decoupled from {@code RefreshRateEngine} and {@code SuperResolutionEngine}
 *       (zero references or shared mutable state).</li>
 *   <li>Every public entrypoint and callback invocation catches {@link Throwable} internally so a
 *       FrameGen exception or backend crash NEVER propagates to refresh-rate or super-resolution
 *       subsystems.</li>
 *   <li>Disabled by default ({@link FrameGenConfig#isEnabled()} == {@code false}).</li>
 *   <li>Enforces automatic safety kill-switches on excessive added latency, unstable pacing
 *       jitter, consecutive motion-estimation failures, and thermal limits.</li>
 *   <li>Strictly separates all 5 FPS/Hz metrics ({@code sourceFps}, {@code captureFps},
 *       {@code generatedFps}, {@code presentedFps}, {@code displayHz}) and refuses to label
 *       simple linear alpha-blending as motion-compensated FrameGen.</li>
 * </ul>
 */
public final class FrameGenerationEngine {

    public static final class PresentedFrame {
        private final byte[] rgbaBytes;
        private final int width;
        private final int height;
        private final long targetPresentNs;
        private final boolean synthesized;
        private final float alpha;
        private final boolean sceneCutBypass;
        private final boolean duplicateBypass;

        public PresentedFrame(
                byte[] rgbaBytes,
                int width,
                int height,
                long targetPresentNs,
                boolean synthesized,
                float alpha,
                boolean sceneCutBypass,
                boolean duplicateBypass) {
            this.rgbaBytes = rgbaBytes;
            this.width = width;
            this.height = height;
            this.targetPresentNs = targetPresentNs;
            this.synthesized = synthesized;
            this.alpha = alpha;
            this.sceneCutBypass = sceneCutBypass;
            this.duplicateBypass = duplicateBypass;
        }

        public byte[] getRgbaBytes() {
            return rgbaBytes;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public long getTargetPresentNs() {
            return targetPresentNs;
        }

        public boolean isSynthesized() {
            return synthesized;
        }

        public float getAlpha() {
            return alpha;
        }

        public boolean isSceneCutBypass() {
            return sceneCutBypass;
        }

        public boolean isDuplicateBypass() {
            return duplicateBypass;
        }
    }

    public interface FramePresentationSink {
        void onFrameReady(PresentedFrame frame);
    }

    public interface StateListener {
        void onStateChanged(FrameGenState previous, FrameGenState current, FrameGenTelemetry telemetry);
    }

    private static final class RateTracker {
        private static final int CAPACITY = 16;
        private final long[] timestamps = new long[CAPACITY];
        private int count = 0;
        private int cursor = 0;
        private long lastTs = Long.MIN_VALUE;

        void record(long timestampNs) {
            if (timestampNs <= 0L) {
                return;
            }
            if (count > 0 && timestampNs <= lastTs) {
                return;
            }
            lastTs = timestampNs;
            timestamps[cursor] = timestampNs;
            cursor = (cursor + 1) % CAPACITY;
            if (count < CAPACITY) {
                count++;
            }
        }

        double getFps() {
            if (count < 2) {
                return 0.0;
            }
            int oldestIdx = (count == CAPACITY) ? cursor : 0;
            int newestIdx = (cursor - 1 + CAPACITY) % CAPACITY;
            long spanNs = timestamps[newestIdx] - timestamps[oldestIdx];
            if (spanNs <= 0L) {
                return 0.0;
            }
            return ((count - 1) * 1_000_000_000.0) / spanNs;
        }

        void reset() {
            Arrays.fill(timestamps, 0L);
            count = 0;
            cursor = 0;
            lastTs = Long.MIN_VALUE;
        }
    }

    private final Object lock = new Object();
    private final FrameSynthesisBackend synthesisBackend;
    private final FramePacingScheduler pacingScheduler;
    private final FramePresentationSink presentationSink;
    private final StateListener stateListener;

    private FrameGenConfig config = FrameGenConfig.defaultExperimentalDisabled();
    private FrameGenState state = FrameGenState.IDLE;

    private byte[] previousFrameRgba;
    private int previousWidth = 0;
    private int previousHeight = 0;

    private final RateTracker sourceRate = new RateTracker();
    private final RateTracker captureRate = new RateTracker();
    private final RateTracker generatedRate = new RateTracker();
    private final RateTracker presentedRate = new RateTracker();

    private double displayHz = 60.0;
    private double addedLatencyMs = 0.0;
    private double pacingJitterMs = 0.0;
    private long sceneCutCount = 0L;
    private long duplicateFrameCount = 0L;
    private long flowFailureCount = 0L;
    private int consecutiveFlowFailures = 0;
    private double lastOcclusionRatio = 0.0;
    private int currentThermalStatus = FrameGenConfig.THERMAL_STATUS_NONE;
    private String lastDisableReason = "disabled_default_experimental";

    private FrameGenerationEngine(Builder builder) {
        this.synthesisBackend = builder.synthesisBackend != null
                ? builder.synthesisBackend
                : new PyramidalOpticalFlowSynthesizer();
        this.pacingScheduler = builder.pacingScheduler != null
                ? builder.pacingScheduler
                : new FramePacingScheduler();
        this.presentationSink = builder.presentationSink;
        this.stateListener = builder.stateListener;
        if (builder.initialDisplayHz > 0.0 && Double.isFinite(builder.initialDisplayHz)) {
            this.displayHz = builder.initialDisplayHz;
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public FrameGenState getState() {
        synchronized (lock) {
            return state;
        }
    }

    public FrameGenTelemetry getTelemetry() {
        synchronized (lock) {
            return buildTelemetryLocked();
        }
    }

    public FrameGenConfig getConfig() {
        synchronized (lock) {
            return config;
        }
    }

    /**
     * Starts or reconfigures the experimental FrameGenerationEngine. Never throws.
     */
    public FrameGenTelemetry start(FrameGenConfig newConfig) {
        try {
            synchronized (lock) {
                resetSessionLocked();
                this.config = newConfig != null
                        ? newConfig
                        : FrameGenConfig.defaultExperimentalDisabled();

                if (!this.config.isEnabled()) {
                    this.lastDisableReason = "opt_in_experimental_disabled";
                    transitionStateLocked(FrameGenState.IDLE);
                    return buildTelemetryLocked();
                }

                if (currentThermalStatus >= this.config.getMaxThermalStatus()) {
                    this.lastDisableReason = String.format(
                            Locale.US,
                            "thermal_limit_reached: status=%d >= max=%d",
                            currentThermalStatus,
                            this.config.getMaxThermalStatus());
                    transitionStateLocked(FrameGenState.AUTO_DISABLED_THERMAL);
                    return buildTelemetryLocked();
                }

                this.lastDisableReason = "";
                transitionStateLocked(FrameGenState.RUNNING);
                return buildTelemetryLocked();
            }
        } catch (Throwable t) {
            return handleUnexpectedInternalError("start_failed", t);
        }
    }

    /**
     * Reports the active physical panel refresh rate (Hz). Strictly tracked separately from
     * source, capture, generated, and presented FPS. Never throws.
     */
    public FrameGenTelemetry reportDisplayHz(double hz) {
        try {
            synchronized (lock) {
                if (Double.isFinite(hz) && hz > 0.0 && hz <= 1000.0) {
                    this.displayHz = hz;
                }
                return buildTelemetryLocked();
            }
        } catch (Throwable t) {
            return handleUnexpectedInternalError("report_display_hz_failed", t);
        }
    }

    /**
     * Reports current device thermal status (matching Android {@code PowerManager.THERMAL_STATUS_*}).
     * Immediately triggers {@link FrameGenState#AUTO_DISABLED_THERMAL} if status >= configured max.
     * Never throws.
     */
    public FrameGenTelemetry reportThermalStatus(int thermalStatus) {
        try {
            synchronized (lock) {
                this.currentThermalStatus = Math.max(0, thermalStatus);
                if (state.isActiveSynthesisSession()
                        && this.currentThermalStatus >= config.getMaxThermalStatus()) {
                    this.lastDisableReason = String.format(
                            Locale.US,
                            "thermal_limit_reached: status=%d >= max=%d",
                            this.currentThermalStatus,
                            config.getMaxThermalStatus());
                    transitionStateLocked(FrameGenState.AUTO_DISABLED_THERMAL);
                }
                return buildTelemetryLocked();
            }
        } catch (Throwable t) {
            return handleUnexpectedInternalError("report_thermal_failed", t);
        }
    }

    /**
     * Reports observed presentation jitter directly from a display pacing observer. Triggers
     * {@link FrameGenState#AUTO_DISABLED_JITTER} when breaches exceed configured tolerance.
     * Never throws.
     */
    public FrameGenTelemetry recordPresentationJitter(double actualJitterMs) {
        try {
            synchronized (lock) {
                boolean exceeded = pacingScheduler.recordActualPresentationJitter(
                        actualJitterMs, config.getMaxPacingJitterMs());
                this.pacingJitterMs = Math.max(
                        pacingScheduler.getLastJitterMs(), pacingScheduler.getP95JitterMs());
                if (state.isActiveSynthesisSession()
                        && exceeded
                        && pacingScheduler.getConsecutiveJitterBreaches() >= config.getMaxJitterBreaches()) {
                    this.lastDisableReason = String.format(
                            Locale.US,
                            "pacing_jitter_exceeded: jitter=%.2fms > max=%.2fms (%d breaches)",
                            this.pacingJitterMs,
                            config.getMaxPacingJitterMs(),
                            pacingScheduler.getConsecutiveJitterBreaches());
                    transitionStateLocked(FrameGenState.AUTO_DISABLED_JITTER);
                }
                return buildTelemetryLocked();
            }
        } catch (Throwable t) {
            return handleUnexpectedInternalError("record_jitter_failed", t);
        }
    }

    /**
     * Submits a captured RGBA8 frame to the isolated frame generation pipeline.
     *
     * <p>Never throws any exception to callers. On disabled/auto-disabled/error/bypass states,
     * passes through the original frame cleanly without synthesizing or fabricating generated FPS.
     */
    public FrameGenTelemetry submitFrame(byte[] rgbaBytes, int width, int height, long captureTimestampNs) {
        try {
            synchronized (lock) {
                if (rgbaBytes == null || width < 8 || height < 8
                        || rgbaBytes.length < (long) width * (long) height * 4L) {
                    recordFlowFailureLocked("invalid_input_frame");
                    return buildTelemetryLocked();
                }

                long tsNs = captureTimestampNs > 0L ? captureTimestampNs : System.nanoTime();
                captureRate.record(tsNs);

                // If FrameGen is disabled or has tripped a kill-switch, pass through untouched.
                if (!config.isEnabled() || !state.isActiveSynthesisSession()) {
                    sourceRate.record(tsNs);
                    presentedRate.record(tsNs);
                    deliverFrameSafely(new PresentedFrame(
                            rgbaBytes, width, height, tsNs, false, 1.0f, false, false));
                    return buildTelemetryLocked();
                }

                // Re-check thermal guard before allocating optical-flow work
                if (currentThermalStatus >= config.getMaxThermalStatus()) {
                    this.lastDisableReason = String.format(
                            Locale.US,
                            "thermal_limit_reached: status=%d >= max=%d",
                            currentThermalStatus,
                            config.getMaxThermalStatus());
                    transitionStateLocked(FrameGenState.AUTO_DISABLED_THERMAL);
                    sourceRate.record(tsNs);
                    presentedRate.record(tsNs);
                    deliverFrameSafely(new PresentedFrame(
                            rgbaBytes, width, height, tsNs, false, 1.0f, false, false));
                    return buildTelemetryLocked();
                }

                // First frame or resolution change: anchor history and present original cleanly.
                if (previousFrameRgba == null || previousWidth != width || previousHeight != height) {
                    previousFrameRgba = Arrays.copyOf(rgbaBytes, width * height * 4);
                    previousWidth = width;
                    previousHeight = height;
                    pacingScheduler.reset();
                    pacingScheduler.anchorInitialFrame(tsNs);
                    sourceRate.record(tsNs);
                    presentedRate.record(tsNs);
                    deliverFrameSafely(new PresentedFrame(
                            rgbaBytes, width, height, tsNs, false, 1.0f, false, false));
                    return buildTelemetryLocked();
                }

                // Execute motion-compensated optical-flow synthesis (strictly isolated in try/catch)
                FrameSynthesisBackend.SynthesisRequest req = new FrameSynthesisBackend.SynthesisRequest(
                        previousFrameRgba,
                        rgbaBytes,
                        width,
                        height,
                        0.5f,
                        config.getSceneCutThreshold(),
                        config.getDuplicateDiffThreshold(),
                        config.getOcclusionThreshold());

                FrameSynthesisBackend.SynthesisOutcome outcome;
                try {
                    outcome = synthesisBackend.synthesizeIntermediate(req);
                } catch (Throwable backendErr) {
                    outcome = FrameSynthesisBackend.SynthesisOutcome.failure(
                            "backend_exception:" + backendErr.getClass().getSimpleName(), 0.0);
                }

                // Strictly reject null, failed, or deceptive simple-linear-blend outcomes!
                if (outcome == null || !outcome.isSuccess() || outcome.isSimpleLinearBlend()) {
                    String failReason = (outcome == null)
                            ? "null_synthesis_outcome"
                            : (outcome.isSimpleLinearBlend()
                                    ? "rejected_simple_linear_blend"
                                    : outcome.getReason());
                    recordFlowFailureLocked(failReason);
                    previousFrameRgba = Arrays.copyOf(rgbaBytes, width * height * 4);
                    sourceRate.record(tsNs);
                    presentedRate.record(tsNs);
                    deliverFrameSafely(new PresentedFrame(
                            rgbaBytes, width, height, tsNs, false, 1.0f, false, false));
                    return buildTelemetryLocked();
                }

                // Duplicate frame: do NOT synthesize, do NOT inflate sourceFps or generatedFps!
                if (outcome.isDuplicateFrameDetected()) {
                    duplicateFrameCount++;
                    consecutiveFlowFailures = 0;
                    addedLatencyMs = outcome.getSynthesisTimeMs();
                    transitionStateLocked(FrameGenState.BYPASS_DUPLICATE);
                    // Emit original frame only if cadence needs refresh; do NOT mark synthesized.
                    deliverFrameSafely(new PresentedFrame(
                            rgbaBytes, width, height, tsNs, false, 1.0f, false, true));
                    return buildTelemetryLocked();
                }

                // Unique source frame confirmed
                sourceRate.record(tsNs);
                previousFrameRgba = Arrays.copyOf(rgbaBytes, width * height * 4);
                previousWidth = width;
                previousHeight = height;

                // Scene cut: immediately bypass interpolation to prevent ghosted blend!
                if (outcome.isSceneCutDetected()) {
                    sceneCutCount++;
                    consecutiveFlowFailures = 0;
                    lastOcclusionRatio = 0.0;
                    addedLatencyMs = outcome.getSynthesisTimeMs();
                    transitionStateLocked(FrameGenState.BYPASS_SCENE_CUT);
                    presentedRate.record(tsNs);
                    byte[] cleanOriginal = outcome.getOutputRgba() != null
                            ? outcome.getOutputRgba()
                            : rgbaBytes;
                    deliverFrameSafely(new PresentedFrame(
                            cleanOriginal, width, height, tsNs, false, 1.0f, true, false));
                    return buildTelemetryLocked();
                }

                // Genuine motion-compensated synthesis succeeded: schedule steady half-interval pair
                consecutiveFlowFailures = 0;
                lastOcclusionRatio = outcome.getOcclusionRatio();

                FramePacingScheduler.PacingPlan plan = pacingScheduler.schedulePair(
                        tsNs, outcome.getSynthesisTimeMs(), config.getMaxPacingJitterMs());
                this.pacingJitterMs = Math.max(plan.getLastJitterMs(), plan.getP95JitterMs());
                // Total added latency = optical-flow synthesis time + half-interval pacing hold
                double totalAddedMs = Math.max(outcome.getSynthesisTimeMs(), plan.getPacingDelayMs());
                this.addedLatencyMs = totalAddedMs;

                // Kill-switch 1: Added latency > configured budget
                if (totalAddedMs > config.getMaxAddedLatencyMs()) {
                    this.lastDisableReason = String.format(
                            Locale.US,
                            "added_latency_exceeded: %.2fms > budget %.2fms",
                            totalAddedMs,
                            config.getMaxAddedLatencyMs());
                    transitionStateLocked(FrameGenState.AUTO_DISABLED_LATENCY);
                    presentedRate.record(tsNs);
                    deliverFrameSafely(new PresentedFrame(
                            rgbaBytes, width, height, tsNs, false, 1.0f, false, false));
                    return buildTelemetryLocked();
                }

                // Kill-switch 2: Unstable pacing jitter > threshold
                if (plan.isJitterExceeded()
                        && pacingScheduler.getConsecutiveJitterBreaches() >= config.getMaxJitterBreaches()) {
                    this.lastDisableReason = String.format(
                            Locale.US,
                            "pacing_jitter_exceeded: jitter=%.2fms > max=%.2fms",
                            this.pacingJitterMs,
                            config.getMaxPacingJitterMs());
                    transitionStateLocked(FrameGenState.AUTO_DISABLED_JITTER);
                    presentedRate.record(tsNs);
                    deliverFrameSafely(new PresentedFrame(
                            rgbaBytes, width, height, tsNs, false, 1.0f, false, false));
                    return buildTelemetryLocked();
                }

                if (state != FrameGenState.RUNNING) {
                    transitionStateLocked(FrameGenState.RUNNING);
                }

                // Emit synthesized intermediate frame at t + half-interval, then original frame
                if (outcome.isSynthesized() && outcome.getOutputRgba() != null) {
                    generatedRate.record(plan.getIntermediatePresentNs());
                    presentedRate.record(plan.getIntermediatePresentNs());
                    deliverFrameSafely(new PresentedFrame(
                            outcome.getOutputRgba(),
                            width,
                            height,
                            plan.getIntermediatePresentNs(),
                            true,
                            0.5f,
                            false,
                            false));
                }

                presentedRate.record(plan.getOriginalPresentNs());
                deliverFrameSafely(new PresentedFrame(
                        rgbaBytes,
                        width,
                        height,
                        plan.getOriginalPresentNs(),
                        false,
                        1.0f,
                        false,
                        false));

                return buildTelemetryLocked();
            }
        } catch (Throwable t) {
            return handleUnexpectedInternalError("submit_frame_exception", t);
        }
    }

    /**
     * Cleanly stops the engine and releases internal buffers without throwing.
     */
    public FrameGenTelemetry stop() {
        try {
            synchronized (lock) {
                resetSessionLocked();
                this.config = this.config.toBuilder().enabled(false).build();
                this.lastDisableReason = "stopped";
                transitionStateLocked(FrameGenState.IDLE);
                return buildTelemetryLocked();
            }
        } catch (Throwable t) {
            return handleUnexpectedInternalError("stop_exception", t);
        }
    }

    /**
     * Releases underlying backend resources cleanly. Never throws.
     */
    public void release() {
        try {
            synchronized (lock) {
                resetSessionLocked();
                try {
                    synthesisBackend.release();
                } catch (Throwable ignored) {
                    // Isolated teardown.
                }
                transitionStateLocked(FrameGenState.IDLE);
            }
        } catch (Throwable ignored) {
            // Fault isolation guarantee.
        }
    }

    private void recordFlowFailureLocked(String reason) {
        flowFailureCount++;
        consecutiveFlowFailures++;
        if (state.isActiveSynthesisSession()
                && consecutiveFlowFailures >= config.getMaxConsecutiveFlowFailures()) {
            lastDisableReason = String.format(
                    Locale.US,
                    "consecutive_flow_failures: %d >= max %d (%s)",
                    consecutiveFlowFailures,
                    config.getMaxConsecutiveFlowFailures(),
                    reason != null ? reason : "unknown");
            transitionStateLocked(FrameGenState.AUTO_DISABLED_FLOW_FAILURE);
        }
    }

    private FrameGenTelemetry handleUnexpectedInternalError(String context, Throwable t) {
        synchronized (lock) {
            flowFailureCount++;
            lastDisableReason = context + ":" + (t != null ? t.getClass().getSimpleName() : "unknown");
            try {
                transitionStateLocked(FrameGenState.ERROR);
            } catch (Throwable ignored) {
                state = FrameGenState.ERROR;
            }
            return buildTelemetryLocked();
        }
    }

    private void deliverFrameSafely(PresentedFrame frame) {
        if (presentationSink == null || frame == null) {
            return;
        }
        try {
            presentationSink.onFrameReady(frame);
        } catch (Throwable ignored) {
            // Sink failures never escape FrameGenerationEngine.
        }
    }

    private void transitionStateLocked(FrameGenState nextState) {
        if (nextState == null || nextState == state) {
            return;
        }
        FrameGenState prev = state;
        state = nextState;
        if (stateListener != null) {
            FrameGenTelemetry snapshot = buildTelemetryLocked();
            try {
                stateListener.onStateChanged(prev, nextState, snapshot);
            } catch (Throwable ignored) {
                // Listener failures never escape FrameGenerationEngine.
            }
        }
    }

    private void resetSessionLocked() {
        previousFrameRgba = null;
        previousWidth = 0;
        previousHeight = 0;
        sourceRate.reset();
        captureRate.reset();
        generatedRate.reset();
        presentedRate.reset();
        pacingScheduler.reset();
        try {
            synthesisBackend.resetTemporalState();
        } catch (Throwable ignored) {
            // Isolated reset.
        }
        addedLatencyMs = 0.0;
        pacingJitterMs = 0.0;
        sceneCutCount = 0L;
        duplicateFrameCount = 0L;
        flowFailureCount = 0L;
        consecutiveFlowFailures = 0;
        lastOcclusionRatio = 0.0;
    }

    private FrameGenTelemetry buildTelemetryLocked() {
        return FrameGenTelemetry.builder()
                .state(state)
                .sourceFps(sourceRate.getFps())
                .captureFps(captureRate.getFps())
                .generatedFps(generatedRate.getFps())
                .presentedFps(presentedRate.getFps())
                .displayHz(displayHz)
                .addedLatencyMs(addedLatencyMs)
                .pacingJitterMs(pacingJitterMs)
                .sceneCutCount(sceneCutCount)
                .duplicateFrameCount(duplicateFrameCount)
                .flowFailureCount(flowFailureCount)
                .occlusionRatio(lastOcclusionRatio)
                .thermalStatus(currentThermalStatus)
                .lastDisableReason(lastDisableReason)
                .build();
    }

    public static final class Builder {
        private FrameSynthesisBackend synthesisBackend;
        private FramePacingScheduler pacingScheduler;
        private FramePresentationSink presentationSink;
        private StateListener stateListener;
        private double initialDisplayHz = 60.0;

        public Builder synthesisBackend(FrameSynthesisBackend synthesisBackend) {
            this.synthesisBackend = synthesisBackend;
            return this;
        }

        public Builder pacingScheduler(FramePacingScheduler pacingScheduler) {
            this.pacingScheduler = pacingScheduler;
            return this;
        }

        public Builder presentationSink(FramePresentationSink presentationSink) {
            this.presentationSink = presentationSink;
            return this;
        }

        public Builder stateListener(StateListener stateListener) {
            this.stateListener = stateListener;
            return this;
        }

        public Builder initialDisplayHz(double initialDisplayHz) {
            this.initialDisplayHz = initialDisplayHz;
            return this;
        }

        public FrameGenerationEngine build() {
            return new FrameGenerationEngine(this);
        }
    }
}
