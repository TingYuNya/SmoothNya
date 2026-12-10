package com.hzlock.coloros.core.governor;

import java.util.Arrays;

/**
 * Thread-safe ring-buffer sliding window computing real frame timing statistics from actual
 * frame timestamps or measured frame durations.
 *
 * <p>All statistical getters return {@link TelemetrySnapshot#UNAVAILABLE} ({@link Float#NaN})
 * whenever fewer than {@code minSamples} real frame intervals have been observed.
 */
public final class FrameTimeWindow {

    public static final int DEFAULT_CAPACITY = 120;
    public static final int DEFAULT_MIN_SAMPLES = 5;
    public static final float DEFAULT_FRAME_BUDGET_MS = 1000.0f / 60.0f;
    public static final float DEFAULT_DROPPED_MULTIPLIER = 1.5f;

    private final float[] buffer;
    private final int minSamples;
    private final float droppedMultiplier;

    private float frameBudgetMs;
    private int writeIndex;
    private int count;
    private long lastTimestampNs;
    private boolean hasLastTimestamp;

    public FrameTimeWindow() {
        this(DEFAULT_CAPACITY, DEFAULT_MIN_SAMPLES, DEFAULT_FRAME_BUDGET_MS, DEFAULT_DROPPED_MULTIPLIER);
    }

    public FrameTimeWindow(int capacity) {
        this(capacity, Math.min(DEFAULT_MIN_SAMPLES, capacity), DEFAULT_FRAME_BUDGET_MS, DEFAULT_DROPPED_MULTIPLIER);
    }

    public FrameTimeWindow(int capacity, float frameBudgetMs) {
        this(capacity, Math.min(DEFAULT_MIN_SAMPLES, capacity), frameBudgetMs, DEFAULT_DROPPED_MULTIPLIER);
    }

    public FrameTimeWindow(int capacity, int minSamples, float frameBudgetMs) {
        this(capacity, minSamples, frameBudgetMs, DEFAULT_DROPPED_MULTIPLIER);
    }

    public FrameTimeWindow(int capacity, int minSamples, float frameBudgetMs, float droppedMultiplier) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be >= 1, got " + capacity);
        }
        if (minSamples < 1 || minSamples > capacity) {
            throw new IllegalArgumentException(
                    "minSamples must be in [1, capacity], got " + minSamples + " (capacity=" + capacity + ")");
        }
        if (!TelemetrySnapshot.isAvailable(frameBudgetMs) || frameBudgetMs <= 0.0f) {
            throw new IllegalArgumentException("frameBudgetMs must be > 0, got " + frameBudgetMs);
        }
        if (!TelemetrySnapshot.isAvailable(droppedMultiplier) || droppedMultiplier <= 1.0f) {
            throw new IllegalArgumentException("droppedMultiplier must be > 1.0, got " + droppedMultiplier);
        }
        this.buffer = new float[capacity];
        this.minSamples = minSamples;
        this.frameBudgetMs = frameBudgetMs;
        this.droppedMultiplier = droppedMultiplier;
    }

    /**
     * Records a real monotonic frame timestamp in nanoseconds. The first timestamp establishes the
     * baseline; each subsequent strictly increasing timestamp records one frame interval.
     *
     * @return {@code true} if a frame interval sample was added to the ring buffer.
     */
    public synchronized boolean recordFrameTimestampNs(long timestampNs) {
        if (timestampNs < 0L) {
            return false;
        }
        if (!hasLastTimestamp) {
            lastTimestampNs = timestampNs;
            hasLastTimestamp = true;
            return false;
        }
        long deltaNs = timestampNs - lastTimestampNs;
        if (deltaNs <= 0L) {
            return false;
        }
        lastTimestampNs = timestampNs;
        float deltaMs = (float) (deltaNs / 1_000_000.0);
        return appendSampleLocked(deltaMs);
    }

    /**
     * Records a real monotonic frame timestamp in milliseconds.
     */
    public synchronized boolean recordFrameTimestampMs(long timestampMs) {
        if (timestampMs < 0L) {
            return false;
        }
        return recordFrameTimestampNs(timestampMs * 1_000_000L);
    }

    /**
     * Records an already-measured frame duration in milliseconds. Non-finite or non-positive
     * values are ignored.
     */
    public synchronized boolean recordFrameDurationMs(float frameDurationMs) {
        if (!TelemetrySnapshot.isAvailable(frameDurationMs) || frameDurationMs <= 0.0f) {
            return false;
        }
        return appendSampleLocked(frameDurationMs);
    }

    private boolean appendSampleLocked(float durationMs) {
        if (!TelemetrySnapshot.isAvailable(durationMs) || durationMs <= 0.0f) {
            return false;
        }
        buffer[writeIndex] = durationMs;
        writeIndex = (writeIndex + 1) % buffer.length;
        if (count < buffer.length) {
            count++;
        }
        return true;
    }

    public synchronized void setFrameBudgetMs(float frameBudgetMs) {
        if (!TelemetrySnapshot.isAvailable(frameBudgetMs) || frameBudgetMs <= 0.0f) {
            throw new IllegalArgumentException("frameBudgetMs must be > 0, got " + frameBudgetMs);
        }
        this.frameBudgetMs = frameBudgetMs;
    }

    public synchronized void setTargetFps(float targetFps) {
        if (!TelemetrySnapshot.isAvailable(targetFps) || targetFps <= 0.0f) {
            throw new IllegalArgumentException("targetFps must be > 0, got " + targetFps);
        }
        this.frameBudgetMs = 1000.0f / targetFps;
    }

    public synchronized float getFrameBudgetMs() {
        return frameBudgetMs;
    }

    public int getCapacity() {
        return buffer.length;
    }

    public int getMinSamples() {
        return minSamples;
    }

    public synchronized int getSampleCount() {
        return count;
    }

    public synchronized boolean hasSufficientSamples() {
        return count >= minSamples;
    }

    public synchronized void reset() {
        Arrays.fill(buffer, 0.0f);
        writeIndex = 0;
        count = 0;
        lastTimestampNs = 0L;
        hasLastTimestamp = false;
    }

    public synchronized float getAvgFrameTimeMs() {
        if (count < minSamples) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        double sum = 0.0;
        for (int i = 0; i < count; i++) {
            sum += buffer[i];
        }
        return (float) (sum / count);
    }

    public synchronized float getRealFps() {
        float avgMs = getAvgFrameTimeMs();
        if (!TelemetrySnapshot.isAvailable(avgMs) || avgMs <= 0.0f) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        return 1000.0f / avgMs;
    }

    /**
     * Computes the 95th percentile frame time in milliseconds using nearest-rank
     * ({@code sorted[ceil(0.95 * n) - 1]}), matching Android {@code gfxinfo}.
     */
    public synchronized float getP95FrameTimeMs() {
        return getPercentileFrameTimeMs(95.0);
    }

    /**
     * Computes the 99th percentile frame time in milliseconds using nearest-rank.
     */
    public synchronized float getP99FrameTimeMs() {
        return getPercentileFrameTimeMs(99.0);
    }

    public synchronized float getPercentileFrameTimeMs(double percentile) {
        if (percentile <= 0.0 || percentile > 100.0) {
            throw new IllegalArgumentException("percentile must be in (0, 100], got " + percentile);
        }
        if (count < minSamples) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        float[] sorted = copySortedLocked();
        return nearestRankPercentile(sorted, percentile);
    }

    /**
     * Computes 1% Low FPS as {@code 1000.0 / mean(slowest 1% of frames)}, where the slowest subset
     * size is {@code max(1, ceil(n * 0.01))}.
     */
    public synchronized float getOnePercentLowFps() {
        if (count < minSamples) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        float[] sorted = copySortedLocked();
        return computeOnePercentLowFps(sorted);
    }

    /**
     * Computes the dropped frame ratio in {@code [0.0, 1.0]} relative to
     * {@code frameBudgetMs * droppedMultiplier}.
     */
    public synchronized float getDroppedFrameRate() {
        return getDroppedFrameRate(frameBudgetMs * droppedMultiplier);
    }

    /**
     * Computes the dropped frame ratio in {@code [0.0, 1.0]} for frames strictly exceeding
     * {@code droppedThresholdMs}.
     */
    public synchronized float getDroppedFrameRate(float droppedThresholdMs) {
        if (!TelemetrySnapshot.isAvailable(droppedThresholdMs) || droppedThresholdMs <= 0.0f) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        if (count < minSamples) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        int dropped = 0;
        for (int i = 0; i < count; i++) {
            if (buffer[i] > droppedThresholdMs) {
                dropped++;
            }
        }
        return dropped / (float) count;
    }

    /**
     * Computes a mutually consistent snapshot of all window statistics under a single lock.
     */
    public synchronized Stats snapshot() {
        if (count < minSamples) {
            return Stats.unavailable(count);
        }
        float[] sorted = copySortedLocked();
        double sum = 0.0;
        float droppedThresholdMs = frameBudgetMs * droppedMultiplier;
        int dropped = 0;
        for (float sample : sorted) {
            sum += sample;
            if (sample > droppedThresholdMs) {
                dropped++;
            }
        }
        float avgMs = (float) (sum / sorted.length);
        float realFps = avgMs > 0.0f ? (1000.0f / avgMs) : TelemetrySnapshot.UNAVAILABLE;
        float p95Ms = nearestRankPercentile(sorted, 95.0);
        float p99Ms = nearestRankPercentile(sorted, 99.0);
        float onePercentLow = computeOnePercentLowFps(sorted);
        float droppedRate = dropped / (float) sorted.length;
        return new Stats(sorted.length, avgMs, p95Ms, p99Ms, onePercentLow, realFps, droppedRate);
    }

    private float[] copySortedLocked() {
        float[] copy = Arrays.copyOf(buffer, count);
        Arrays.sort(copy);
        return copy;
    }

    private static float nearestRankPercentile(float[] sorted, double percentile) {
        int n = sorted.length;
        int index = (int) Math.ceil((percentile / 100.0) * n) - 1;
        if (index < 0) {
            index = 0;
        } else if (index >= n) {
            index = n - 1;
        }
        return sorted[index];
    }

    private static float computeOnePercentLowFps(float[] sorted) {
        int n = sorted.length;
        int slowestCount = Math.max(1, (int) Math.ceil(n * 0.01));
        double sumSlowest = 0.0;
        for (int i = n - slowestCount; i < n; i++) {
            sumSlowest += sorted[i];
        }
        double avgSlowestMs = sumSlowest / slowestCount;
        if (avgSlowestMs <= 0.0) {
            return TelemetrySnapshot.UNAVAILABLE;
        }
        return (float) (1000.0 / avgSlowestMs);
    }

    /**
     * Immutable atomic readout of {@link FrameTimeWindow} metrics.
     */
    public static final class Stats {
        private final int sampleCount;
        private final float avgFrameTimeMs;
        private final float p95FrameTimeMs;
        private final float p99FrameTimeMs;
        private final float onePercentLowFps;
        private final float realFps;
        private final float droppedFrameRate;

        public Stats(
                int sampleCount,
                float avgFrameTimeMs,
                float p95FrameTimeMs,
                float p99FrameTimeMs,
                float onePercentLowFps,
                float realFps,
                float droppedFrameRate) {
            this.sampleCount = sampleCount;
            this.avgFrameTimeMs = avgFrameTimeMs;
            this.p95FrameTimeMs = p95FrameTimeMs;
            this.p99FrameTimeMs = p99FrameTimeMs;
            this.onePercentLowFps = onePercentLowFps;
            this.realFps = realFps;
            this.droppedFrameRate = droppedFrameRate;
        }

        public static Stats unavailable(int sampleCount) {
            return new Stats(
                    sampleCount,
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE,
                    TelemetrySnapshot.UNAVAILABLE);
        }

        public int getSampleCount() {
            return sampleCount;
        }

        public float getAvgFrameTimeMs() {
            return avgFrameTimeMs;
        }

        public float getP95FrameTimeMs() {
            return p95FrameTimeMs;
        }

        public float getP99FrameTimeMs() {
            return p99FrameTimeMs;
        }

        public float getOnePercentLowFps() {
            return onePercentLowFps;
        }

        public float getRealFps() {
            return realFps;
        }

        public float getDroppedFrameRate() {
            return droppedFrameRate;
        }
    }
}
