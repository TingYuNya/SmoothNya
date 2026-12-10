package com.hzlock.coloros.core.governor;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable snapshot of all 16 SmoothNya runtime performance and hardware telemetry metrics.
 *
 * <p>Truthfulness invariant: every unreadable, unmeasured, or SELinux-denied metric is stored as
 * {@link #UNAVAILABLE} ({@link Float#NaN}) or {@link #INT_UNAVAILABLE} ({@code -1}) and formatted
 * strictly as {@value #NA}. No placeholder or simulated values are ever fabricated.
 */
public final class TelemetrySnapshot {

    /**
     * Sentinel for unavailable floating-point metrics.
     */
    public static final float UNAVAILABLE = Float.NaN;

    /**
     * Sentinel for unavailable integer metrics.
     */
    public static final int INT_UNAVAILABLE = -1;

    /**
     * Standard string displayed whenever a hardware or software metric cannot be read.
     */
    public static final String NA = "N/A";

    private static final float MIN_VALID_TEMP_C = -50.0f;
    private static final float MAX_VALID_TEMP_C = 150.0f;

    private final float appRealFps;
    private final float outputFps;
    private final float frameTimeMs;
    private final float p95FrameTimeMs;
    private final float onePercentLowFps;
    private final float gpuProcessMs;
    private final float captureLatencyMs;
    private final float presentLatencyMs;
    private final float gpuTempC;
    private final float cpuTempC;
    private final float batteryTempC;
    private final int androidThermalStatus;
    private final float memoryUsedMb;
    private final float powerWatts;
    private final float droppedFrameRate;
    private final int bufferQueueDepth;
    private final long timestampMs;

    private TelemetrySnapshot(Builder builder) {
        this.appRealFps = sanitizeNonNegative(builder.appRealFps);
        this.outputFps = sanitizeNonNegative(builder.outputFps);
        this.frameTimeMs = sanitizePositiveOrZero(builder.frameTimeMs);
        this.p95FrameTimeMs = sanitizePositiveOrZero(builder.p95FrameTimeMs);
        this.onePercentLowFps = sanitizeNonNegative(builder.onePercentLowFps);
        this.gpuProcessMs = sanitizeNonNegative(builder.gpuProcessMs);
        this.captureLatencyMs = sanitizeNonNegative(builder.captureLatencyMs);
        this.presentLatencyMs = sanitizeNonNegative(builder.presentLatencyMs);
        this.gpuTempC = sanitizeTemperature(builder.gpuTempC);
        this.cpuTempC = sanitizeTemperature(builder.cpuTempC);
        this.batteryTempC = sanitizeTemperature(builder.batteryTempC);
        this.androidThermalStatus = sanitizeNonNegativeInt(builder.androidThermalStatus);
        this.memoryUsedMb = sanitizeNonNegative(builder.memoryUsedMb);
        this.powerWatts = sanitizeNonNegative(builder.powerWatts);
        this.droppedFrameRate = sanitizeRatio(builder.droppedFrameRate);
        this.bufferQueueDepth = sanitizeNonNegativeInt(builder.bufferQueueDepth);
        this.timestampMs = builder.timestampMs;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns an immutable snapshot with all 16 metrics explicitly marked unavailable.
     */
    public static TelemetrySnapshot empty(long timestampMs) {
        return builder().timestampMs(timestampMs).build();
    }

    public static boolean isAvailable(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    public static boolean isAvailable(int value) {
        return value != INT_UNAVAILABLE && value >= 0;
    }

    /**
     * Formats a floating-point metric with its unit, returning {@value #NA} whenever unreadable.
     */
    public static String formatMetric(float val, String unit) {
        if (!isAvailable(val)) {
            return NA;
        }
        if (unit == null || unit.isEmpty()) {
            return String.format(Locale.US, "%.1f", val);
        }
        if (unit.startsWith("%") || unit.startsWith("°")) {
            return String.format(Locale.US, "%.1f%s", val, unit);
        }
        return String.format(Locale.US, "%.1f %s", val, unit);
    }

    /**
     * Formats an integer metric with its unit, returning {@value #NA} whenever unreadable.
     */
    public static String formatIntMetric(int val, String unit) {
        if (!isAvailable(val)) {
            return NA;
        }
        if (unit == null || unit.isEmpty()) {
            return Integer.toString(val);
        }
        return val + " " + unit;
    }

    /**
     * Formats a ratio in {@code [0.0, 1.0]} as a percentage, returning {@value #NA} if unavailable.
     */
    public static String formatPercentMetric(float ratio) {
        if (!isAvailable(ratio)) {
            return NA;
        }
        return formatMetric(ratio * 100.0f, "%");
    }

    /**
     * Formats an Android {@code PowerManager.THERMAL_STATUS_*} integer, returning {@value #NA}
     * whenever unavailable.
     */
    public static String formatThermalStatus(int status) {
        if (!isAvailable(status)) {
            return NA;
        }
        return switch (status) {
            case 0 -> "NONE";
            case 1 -> "LIGHT";
            case 2 -> "MODERATE";
            case 3 -> "SEVERE";
            case 4 -> "CRITICAL";
            case 5 -> "EMERGENCY";
            case 6 -> "SHUTDOWN";
            default -> "UNKNOWN(" + status + ")";
        };
    }

    public float getAppRealFps() {
        return appRealFps;
    }

    public float getOutputFps() {
        return outputFps;
    }

    public float getFrameTimeMs() {
        return frameTimeMs;
    }

    public float getP95FrameTimeMs() {
        return p95FrameTimeMs;
    }

    public float getOnePercentLowFps() {
        return onePercentLowFps;
    }

    public float getGpuProcessMs() {
        return gpuProcessMs;
    }

    public float getCaptureLatencyMs() {
        return captureLatencyMs;
    }

    public float getPresentLatencyMs() {
        return presentLatencyMs;
    }

    public float getGpuTempC() {
        return gpuTempC;
    }

    public float getCpuTempC() {
        return cpuTempC;
    }

    public float getBatteryTempC() {
        return batteryTempC;
    }

    public int getAndroidThermalStatus() {
        return androidThermalStatus;
    }

    public float getMemoryUsedMb() {
        return memoryUsedMb;
    }

    public float getPowerWatts() {
        return powerWatts;
    }

    public float getDroppedFrameRate() {
        return droppedFrameRate;
    }

    public int getBufferQueueDepth() {
        return bufferQueueDepth;
    }

    public long getTimestampMs() {
        return timestampMs;
    }

    /**
     * Returns {@code true} if at least one metric relevant to governor decisions is readable.
     */
    public boolean hasAnyGovernorSignal() {
        return isAvailable(androidThermalStatus)
                || isAvailable(batteryTempC)
                || isAvailable(cpuTempC)
                || isAvailable(gpuTempC)
                || isAvailable(p95FrameTimeMs)
                || isAvailable(frameTimeMs)
                || isAvailable(droppedFrameRate);
    }

    /**
     * Returns an ordered, unmodifiable map of all 16 metrics formatted for UI or diagnostic export,
     * with {@value #NA} for every unreadable field.
     */
    public Map<String, String> toFormattedMap() {
        Map<String, String> map = new LinkedHashMap<>(16);
        map.put("appRealFps", formatMetric(appRealFps, "FPS"));
        map.put("outputFps", formatMetric(outputFps, "FPS"));
        map.put("frameTimeMs", formatMetric(frameTimeMs, "ms"));
        map.put("p95FrameTimeMs", formatMetric(p95FrameTimeMs, "ms"));
        map.put("onePercentLowFps", formatMetric(onePercentLowFps, "FPS"));
        map.put("gpuProcessMs", formatMetric(gpuProcessMs, "ms"));
        map.put("captureLatencyMs", formatMetric(captureLatencyMs, "ms"));
        map.put("presentLatencyMs", formatMetric(presentLatencyMs, "ms"));
        map.put("gpuTempC", formatMetric(gpuTempC, "°C"));
        map.put("cpuTempC", formatMetric(cpuTempC, "°C"));
        map.put("batteryTempC", formatMetric(batteryTempC, "°C"));
        map.put("androidThermalStatus", formatThermalStatus(androidThermalStatus));
        map.put("memoryUsedMb", formatMetric(memoryUsedMb, "MB"));
        map.put("powerWatts", formatMetric(powerWatts, "W"));
        map.put("droppedFrameRate", formatPercentMetric(droppedFrameRate));
        map.put("bufferQueueDepth", formatIntMetric(bufferQueueDepth, "frames"));
        return Collections.unmodifiableMap(map);
    }

    public Builder toBuilder() {
        return builder()
                .appRealFps(appRealFps)
                .outputFps(outputFps)
                .frameTimeMs(frameTimeMs)
                .p95FrameTimeMs(p95FrameTimeMs)
                .onePercentLowFps(onePercentLowFps)
                .gpuProcessMs(gpuProcessMs)
                .captureLatencyMs(captureLatencyMs)
                .presentLatencyMs(presentLatencyMs)
                .gpuTempC(gpuTempC)
                .cpuTempC(cpuTempC)
                .batteryTempC(batteryTempC)
                .androidThermalStatus(androidThermalStatus)
                .memoryUsedMb(memoryUsedMb)
                .powerWatts(powerWatts)
                .droppedFrameRate(droppedFrameRate)
                .bufferQueueDepth(bufferQueueDepth)
                .timestampMs(timestampMs);
    }

    private static float sanitizeNonNegative(float value) {
        if (!isAvailable(value) || value < 0.0f) {
            return UNAVAILABLE;
        }
        return value;
    }

    private static float sanitizePositiveOrZero(float value) {
        if (!isAvailable(value) || value < 0.0f) {
            return UNAVAILABLE;
        }
        return value;
    }

    private static float sanitizeTemperature(float value) {
        if (!isAvailable(value) || value < MIN_VALID_TEMP_C || value > MAX_VALID_TEMP_C) {
            return UNAVAILABLE;
        }
        return value;
    }

    private static float sanitizeRatio(float value) {
        if (!isAvailable(value) || value < 0.0f) {
            return UNAVAILABLE;
        }
        return Math.min(1.0f, value);
    }

    private static int sanitizeNonNegativeInt(int value) {
        return value < 0 ? INT_UNAVAILABLE : value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TelemetrySnapshot that)) return false;
        return Float.compare(that.appRealFps, appRealFps) == 0
                && Float.compare(that.outputFps, outputFps) == 0
                && Float.compare(that.frameTimeMs, frameTimeMs) == 0
                && Float.compare(that.p95FrameTimeMs, p95FrameTimeMs) == 0
                && Float.compare(that.onePercentLowFps, onePercentLowFps) == 0
                && Float.compare(that.gpuProcessMs, gpuProcessMs) == 0
                && Float.compare(that.captureLatencyMs, captureLatencyMs) == 0
                && Float.compare(that.presentLatencyMs, presentLatencyMs) == 0
                && Float.compare(that.gpuTempC, gpuTempC) == 0
                && Float.compare(that.cpuTempC, cpuTempC) == 0
                && Float.compare(that.batteryTempC, batteryTempC) == 0
                && androidThermalStatus == that.androidThermalStatus
                && Float.compare(that.memoryUsedMb, memoryUsedMb) == 0
                && Float.compare(that.powerWatts, powerWatts) == 0
                && Float.compare(that.droppedFrameRate, droppedFrameRate) == 0
                && bufferQueueDepth == that.bufferQueueDepth
                && timestampMs == that.timestampMs;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                appRealFps,
                outputFps,
                frameTimeMs,
                p95FrameTimeMs,
                onePercentLowFps,
                gpuProcessMs,
                captureLatencyMs,
                presentLatencyMs,
                gpuTempC,
                cpuTempC,
                batteryTempC,
                androidThermalStatus,
                memoryUsedMb,
                powerWatts,
                droppedFrameRate,
                bufferQueueDepth,
                timestampMs);
    }

    @Override
    public String toString() {
        return "TelemetrySnapshot{" + toFormattedMap() + ", timestampMs=" + timestampMs + '}';
    }

    public static final class Builder {
        private float appRealFps = UNAVAILABLE;
        private float outputFps = UNAVAILABLE;
        private float frameTimeMs = UNAVAILABLE;
        private float p95FrameTimeMs = UNAVAILABLE;
        private float onePercentLowFps = UNAVAILABLE;
        private float gpuProcessMs = UNAVAILABLE;
        private float captureLatencyMs = UNAVAILABLE;
        private float presentLatencyMs = UNAVAILABLE;
        private float gpuTempC = UNAVAILABLE;
        private float cpuTempC = UNAVAILABLE;
        private float batteryTempC = UNAVAILABLE;
        private int androidThermalStatus = INT_UNAVAILABLE;
        private float memoryUsedMb = UNAVAILABLE;
        private float powerWatts = UNAVAILABLE;
        private float droppedFrameRate = UNAVAILABLE;
        private int bufferQueueDepth = INT_UNAVAILABLE;
        private long timestampMs = 0L;

        public Builder appRealFps(float appRealFps) {
            this.appRealFps = appRealFps;
            return this;
        }

        public Builder outputFps(float outputFps) {
            this.outputFps = outputFps;
            return this;
        }

        public Builder frameTimeMs(float frameTimeMs) {
            this.frameTimeMs = frameTimeMs;
            return this;
        }

        public Builder p95FrameTimeMs(float p95FrameTimeMs) {
            this.p95FrameTimeMs = p95FrameTimeMs;
            return this;
        }

        public Builder onePercentLowFps(float onePercentLowFps) {
            this.onePercentLowFps = onePercentLowFps;
            return this;
        }

        public Builder gpuProcessMs(float gpuProcessMs) {
            this.gpuProcessMs = gpuProcessMs;
            return this;
        }

        public Builder captureLatencyMs(float captureLatencyMs) {
            this.captureLatencyMs = captureLatencyMs;
            return this;
        }

        public Builder presentLatencyMs(float presentLatencyMs) {
            this.presentLatencyMs = presentLatencyMs;
            return this;
        }

        public Builder gpuTempC(float gpuTempC) {
            this.gpuTempC = gpuTempC;
            return this;
        }

        public Builder cpuTempC(float cpuTempC) {
            this.cpuTempC = cpuTempC;
            return this;
        }

        public Builder batteryTempC(float batteryTempC) {
            this.batteryTempC = batteryTempC;
            return this;
        }

        public Builder androidThermalStatus(int androidThermalStatus) {
            this.androidThermalStatus = androidThermalStatus;
            return this;
        }

        public Builder memoryUsedMb(float memoryUsedMb) {
            this.memoryUsedMb = memoryUsedMb;
            return this;
        }

        public Builder powerWatts(float powerWatts) {
            this.powerWatts = powerWatts;
            return this;
        }

        public Builder droppedFrameRate(float droppedFrameRate) {
            this.droppedFrameRate = droppedFrameRate;
            return this;
        }

        public Builder bufferQueueDepth(int bufferQueueDepth) {
            this.bufferQueueDepth = bufferQueueDepth;
            return this;
        }

        public Builder timestampMs(long timestampMs) {
            this.timestampMs = timestampMs;
            return this;
        }

        public TelemetrySnapshot build() {
            return new TelemetrySnapshot(this);
        }
    }
}
