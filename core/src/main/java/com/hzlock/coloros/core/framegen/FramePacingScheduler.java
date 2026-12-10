package com.hzlock.coloros.core.framegen;

import java.util.Arrays;

/**
 * Half-interval frame pacing scheduler and cadence jitter monitor for 2x optical-flow frame
 * generation.
 *
 * <p>Given unique source frames arriving with EMA-smoothed period {@code T}, schedules:
 * <ul>
 *   <li>Synthesized intermediate frame ({@code alpha = 0.5}) at {@code basePresentNs + T / 2}</li>
 *   <li>Original captured frame at {@code basePresentNs + T}</li>
 * </ul>
 * Tracks per-frame arrival/presentation interval deviation and flags unstable pacing jitter
 * exceeding {@code maxJitterMs} so {@link FrameGenerationEngine} can auto-disable cleanly.
 */
public final class FramePacingScheduler {

    public static final int DEFAULT_JITTER_WINDOW_SIZE = 16;
    private static final long MIN_PERIOD_NS = 4_000_000L;    // 250 FPS cap
    private static final long MAX_PERIOD_NS = 200_000_000L;  // 5 FPS floor

    public static final class PacingPlan {
        private final long intermediatePresentNs;
        private final long originalPresentNs;
        private final double estimatedSourcePeriodMs;
        private final double scheduledHalfIntervalMs;
        private final double lastJitterMs;
        private final double p95JitterMs;
        private final double pacingDelayMs;
        private final boolean jitterExceeded;

        public PacingPlan(
                long intermediatePresentNs,
                long originalPresentNs,
                double estimatedSourcePeriodMs,
                double scheduledHalfIntervalMs,
                double lastJitterMs,
                double p95JitterMs,
                double pacingDelayMs,
                boolean jitterExceeded) {
            this.intermediatePresentNs = intermediatePresentNs;
            this.originalPresentNs = originalPresentNs;
            this.estimatedSourcePeriodMs = estimatedSourcePeriodMs;
            this.scheduledHalfIntervalMs = scheduledHalfIntervalMs;
            this.lastJitterMs = lastJitterMs;
            this.p95JitterMs = p95JitterMs;
            this.pacingDelayMs = pacingDelayMs;
            this.jitterExceeded = jitterExceeded;
        }

        public long getIntermediatePresentNs() {
            return intermediatePresentNs;
        }

        public long getOriginalPresentNs() {
            return originalPresentNs;
        }

        public double getEstimatedSourcePeriodMs() {
            return estimatedSourcePeriodMs;
        }

        public double getScheduledHalfIntervalMs() {
            return scheduledHalfIntervalMs;
        }

        public double getLastJitterMs() {
            return lastJitterMs;
        }

        public double getP95JitterMs() {
            return p95JitterMs;
        }

        public double getPacingDelayMs() {
            return pacingDelayMs;
        }

        public boolean isJitterExceeded() {
            return jitterExceeded;
        }
    }

    private final double[] jitterRing;
    private int jitterCount = 0;
    private int jitterCursor = 0;
    private long lastSourceTimestampNs = 0L;
    private double emaSourcePeriodNs = 0.0;
    private double lastJitterMs = 0.0;
    private int consecutiveJitterBreaches = 0;
    private long lastScheduledOriginalNs = 0L;

    public FramePacingScheduler() {
        this(DEFAULT_JITTER_WINDOW_SIZE);
    }

    public FramePacingScheduler(int windowSize) {
        this.jitterRing = new double[Math.max(4, Math.min(64, windowSize))];
    }

    /**
     * Anchors the scheduler on the first captured frame of a stream without introducing an
     * artificial bootstrap delay or jitter penalty.
     */
    public void anchorInitialFrame(long sourceTimestampNs) {
        if (sourceTimestampNs <= 0L) {
            return;
        }
        this.lastSourceTimestampNs = sourceTimestampNs;
        this.lastScheduledOriginalNs = sourceTimestampNs;
    }

    /**
     * Records an incoming unique source frame timestamp and computes the steady half-interval
     * presentation schedule for both the synthesized intermediate frame and the original frame.
     *
     * @param sourceTimestampNs monotonic capture timestamp in nanoseconds
     * @param synthesisTimeMs   measured optical-flow synthesis latency in milliseconds
     * @param maxJitterMs       threshold above which pacing jitter is flagged
     */
    public PacingPlan schedulePair(long sourceTimestampNs, double synthesisTimeMs, double maxJitterMs) {
        double safeSynthMs = (Double.isFinite(synthesisTimeMs) && synthesisTimeMs >= 0.0)
                ? synthesisTimeMs
                : 0.0;
        double safeThresholdMs = (Double.isFinite(maxJitterMs) && maxJitterMs > 0.0)
                ? maxJitterMs
                : FrameGenConfig.DEFAULT_MAX_PACING_JITTER_MS;

        if (lastSourceTimestampNs <= 0L || sourceTimestampNs <= lastSourceTimestampNs) {
            lastSourceTimestampNs = sourceTimestampNs;
            if (emaSourcePeriodNs <= 0.0) {
                emaSourcePeriodNs = 33_333_333.0;  // Initial 30 FPS conservative default until 2nd frame
            }
            long halfNs = Math.round(emaSourcePeriodNs * 0.5);
            long synthNs = Math.round(safeSynthMs * 1_000_000.0);
            long interNs = sourceTimestampNs + synthNs;
            long origNs = interNs + halfNs;
            lastScheduledOriginalNs = origNs;
            return new PacingPlan(
                    interNs,
                    origNs,
                    emaSourcePeriodNs / 1_000_000.0,
                    halfNs / 1_000_000.0,
                    0.0,
                    getP95JitterMs(),
                    halfNs / 1_000_000.0,
                    false);
        }

        long rawDeltaNs = sourceTimestampNs - lastSourceTimestampNs;
        lastSourceTimestampNs = sourceTimestampNs;
        long clampedDeltaNs = Math.max(MIN_PERIOD_NS, Math.min(MAX_PERIOD_NS, rawDeltaNs));

        double observedJitterMs;
        if (emaSourcePeriodNs <= 0.0) {
            // Establish real source cadence on the first measured frame interval.
            emaSourcePeriodNs = clampedDeltaNs;
            observedJitterMs = 0.0;
        } else {
            observedJitterMs = Math.abs(rawDeltaNs - emaSourcePeriodNs) / 1_000_000.0;
            // Smooth EMA period update (0.85 history + 0.15 new sample) clamped to prevent drift spikes
            double clampedUpdate = Math.max(
                    emaSourcePeriodNs * 0.5, Math.min(emaSourcePeriodNs * 1.5, clampedDeltaNs));
            emaSourcePeriodNs = 0.85 * emaSourcePeriodNs + 0.15 * clampedUpdate;
        }

        recordJitterSample(observedJitterMs);
        lastJitterMs = observedJitterMs;

        long halfPeriodNs = Math.round(emaSourcePeriodNs * 0.5);
        long synthNs = Math.round(safeSynthMs * 1_000_000.0);

        // Anchor intermediate frame at steady half-interval cadence without falling behind arrival+synth
        long earliestInterNs = sourceTimestampNs + synthNs;
        long targetInterNs = (lastScheduledOriginalNs > 0L)
                ? Math.max(earliestInterNs, lastScheduledOriginalNs + halfPeriodNs)
                : earliestInterNs;
        long targetOrigNs = targetInterNs + halfPeriodNs;
        lastScheduledOriginalNs = targetOrigNs;

        double p95 = getP95JitterMs();
        boolean exceeded = (observedJitterMs > safeThresholdMs) || (p95 > safeThresholdMs);
        if (exceeded) {
            consecutiveJitterBreaches++;
        } else {
            consecutiveJitterBreaches = 0;
        }

        double pacingDelayMs = Math.max(0.0, (targetOrigNs - sourceTimestampNs) / 1_000_000.0);
        return new PacingPlan(
                targetInterNs,
                targetOrigNs,
                emaSourcePeriodNs / 1_000_000.0,
                halfPeriodNs / 1_000_000.0,
                observedJitterMs,
                p95,
                pacingDelayMs,
                exceeded);
    }

    /**
     * Records a direct measured presentation jitter sample (for example when actual SurfaceFlinger
     * or Choreographer presentation time deviates from scheduled time).
     */
    public boolean recordActualPresentationJitter(double actualJitterMs, double maxJitterMs) {
        double safe = (Double.isFinite(actualJitterMs) && actualJitterMs >= 0.0) ? actualJitterMs : 0.0;
        double thr = (Double.isFinite(maxJitterMs) && maxJitterMs > 0.0)
                ? maxJitterMs
                : FrameGenConfig.DEFAULT_MAX_PACING_JITTER_MS;
        recordJitterSample(safe);
        lastJitterMs = safe;
        boolean exceeded = safe > thr || getP95JitterMs() > thr;
        if (exceeded) {
            consecutiveJitterBreaches++;
        } else {
            consecutiveJitterBreaches = 0;
        }
        return exceeded;
    }

    public double getEstimatedSourcePeriodMs() {
        return emaSourcePeriodNs / 1_000_000.0;
    }

    public double getScheduledHalfIntervalMs() {
        return (emaSourcePeriodNs * 0.5) / 1_000_000.0;
    }

    public double getLastJitterMs() {
        return lastJitterMs;
    }

    public double getP95JitterMs() {
        if (jitterCount == 0) {
            return 0.0;
        }
        double[] copy = Arrays.copyOf(jitterRing, jitterCount);
        Arrays.sort(copy);
        int idx = (int) Math.ceil(0.95 * copy.length) - 1;
        idx = Math.max(0, Math.min(copy.length - 1, idx));
        return copy[idx];
    }

    public int getConsecutiveJitterBreaches() {
        return consecutiveJitterBreaches;
    }

    public void reset() {
        Arrays.fill(jitterRing, 0.0);
        jitterCount = 0;
        jitterCursor = 0;
        lastSourceTimestampNs = 0L;
        emaSourcePeriodNs = 0.0;
        lastJitterMs = 0.0;
        consecutiveJitterBreaches = 0;
        lastScheduledOriginalNs = 0L;
    }

    private void recordJitterSample(double sampleMs) {
        jitterRing[jitterCursor] = sampleMs;
        jitterCursor = (jitterCursor + 1) % jitterRing.length;
        if (jitterCount < jitterRing.length) {
            jitterCount++;
        }
    }
}
