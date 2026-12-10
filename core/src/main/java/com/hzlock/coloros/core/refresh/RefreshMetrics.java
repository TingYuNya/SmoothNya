package com.hzlock.coloros.core.refresh;

import java.util.Locale;
import java.util.Objects;

/**
 * Truthful refresh-rate and frame-rate telemetry snapshot strictly separating 5 distinct
 * physical and software measurements so SmoothNya NEVER conflates display mode Hz with app render FPS
 * or reports fabricated numbers when hardware counters are unavailable.
 *
 * <ol>
 *   <li>{@code requestedHz} — Target refresh rate requested by the user/engine.</li>
 *   <li>{@code systemConfiguredHz} — Rate reported by OS Settings / vendor config keys.</li>
 *   <li>{@code nominalModeHz} — Active physical {@code Display.Mode.getRefreshRate()}.</li>
 *   <li>{@code actualPresentCadenceHz} — Measured compositor/panel scanout cadence (e.g., SurfaceFlinger TimeStats / DRM).</li>
 *   <li>{@code appRenderFps} — Measured foreground application rendering frame rate (e.g., gfxinfo / app layer FPS).</li>
 * </ol>
 */
public final class RefreshMetrics {

    /**
     * Explicit sentinel representing an unreadable, unsupported, or unmeasured metric.
     */
    public static final float UNKNOWN = -1f;
    public static final String UNKNOWN_LABEL = "Unknown";

    private final int displayId;
    private final float requestedHz;
    private final float systemConfiguredHz;
    private final float nominalModeHz;
    private final float actualPresentCadenceHz;
    private final float appRenderFps;
    private final long timestampMs;

    public RefreshMetrics(
            float requestedHz,
            float systemConfiguredHz,
            float nominalModeHz,
            float actualPresentCadenceHz,
            float appRenderFps) {
        this(0, requestedHz, systemConfiguredHz, nominalModeHz, actualPresentCadenceHz, appRenderFps,
                System.currentTimeMillis());
    }

    public RefreshMetrics(
            int displayId,
            float requestedHz,
            float systemConfiguredHz,
            float nominalModeHz,
            float actualPresentCadenceHz,
            float appRenderFps,
            long timestampMs) {
        this.displayId = displayId;
        this.requestedHz = normalize(requestedHz);
        this.systemConfiguredHz = normalize(systemConfiguredHz);
        this.nominalModeHz = normalize(nominalModeHz);
        this.actualPresentCadenceHz = normalize(actualPresentCadenceHz);
        this.appRenderFps = normalize(appRenderFps);
        this.timestampMs = timestampMs;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static RefreshMetrics allUnknown(int displayId, long timestampMs) {
        return new RefreshMetrics(displayId, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, timestampMs);
    }

    public static float normalize(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value) || value <= 0f) {
            return UNKNOWN;
        }
        return value;
    }

    public static boolean isKnown(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value) && value > 0f;
    }

    /**
     * Formats a Hz measurement honestly, returning {@code "Unknown"} when the value is
     * {@link #UNKNOWN} (or non-positive / NaN / infinite).
     */
    public static String formatHzOrUnknown(float hz) {
        return formatHzOrUnknown(hz, UNKNOWN_LABEL);
    }

    public static String formatHzOrUnknown(float hz, String unknownLabel) {
        if (!isKnown(hz)) {
            return unknownLabel != null ? unknownLabel : UNKNOWN_LABEL;
        }
        if (Math.abs(hz - Math.round(hz)) < 0.05f) {
            return String.format(Locale.US, "%d Hz", Math.round(hz));
        }
        return String.format(Locale.US, "%.1f Hz", hz);
    }

    public static String formatFpsOrUnknown(float fps) {
        if (!isKnown(fps)) {
            return UNKNOWN_LABEL;
        }
        if (Math.abs(fps - Math.round(fps)) < 0.05f) {
            return String.format(Locale.US, "%d FPS", Math.round(fps));
        }
        return String.format(Locale.US, "%.1f FPS", fps);
    }

    public int getDisplayId() {
        return displayId;
    }

    public float getRequestedHz() {
        return requestedHz;
    }

    public float getSystemConfiguredHz() {
        return systemConfiguredHz;
    }

    public float getNominalModeHz() {
        return nominalModeHz;
    }

    public float getActualPresentCadenceHz() {
        return actualPresentCadenceHz;
    }

    public float getAppRenderFps() {
        return appRenderFps;
    }

    public long getTimestampMs() {
        return timestampMs;
    }

    public boolean isNominalModeWithinTolerance(float targetHz, float toleranceHz) {
        return isKnown(nominalModeHz)
                && isKnown(targetHz)
                && Math.abs(nominalModeHz - targetHz) <= Math.max(0.1f, toleranceHz);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RefreshMetrics that)) return false;
        return displayId == that.displayId
                && Float.compare(that.requestedHz, requestedHz) == 0
                && Float.compare(that.systemConfiguredHz, systemConfiguredHz) == 0
                && Float.compare(that.nominalModeHz, nominalModeHz) == 0
                && Float.compare(that.actualPresentCadenceHz, actualPresentCadenceHz) == 0
                && Float.compare(that.appRenderFps, appRenderFps) == 0
                && timestampMs == that.timestampMs;
    }

    @Override
    public int hashCode() {
        return Objects.hash(displayId, requestedHz, systemConfiguredHz, nominalModeHz,
                actualPresentCadenceHz, appRenderFps, timestampMs);
    }

    @Override
    public String toString() {
        return "RefreshMetrics{"
                + "displayId=" + displayId
                + ", requested=" + formatHzOrUnknown(requestedHz)
                + ", systemConfigured=" + formatHzOrUnknown(systemConfiguredHz)
                + ", nominalMode=" + formatHzOrUnknown(nominalModeHz)
                + ", actualPresentCadence=" + formatHzOrUnknown(actualPresentCadenceHz)
                + ", appRenderFps=" + formatFpsOrUnknown(appRenderFps)
                + '}';
    }

    public static final class Builder {
        private int displayId = 0;
        private float requestedHz = UNKNOWN;
        private float systemConfiguredHz = UNKNOWN;
        private float nominalModeHz = UNKNOWN;
        private float actualPresentCadenceHz = UNKNOWN;
        private float appRenderFps = UNKNOWN;
        private long timestampMs = System.currentTimeMillis();

        public Builder displayId(int displayId) {
            this.displayId = displayId;
            return this;
        }

        public Builder requestedHz(float requestedHz) {
            this.requestedHz = requestedHz;
            return this;
        }

        public Builder systemConfiguredHz(float systemConfiguredHz) {
            this.systemConfiguredHz = systemConfiguredHz;
            return this;
        }

        public Builder nominalModeHz(float nominalModeHz) {
            this.nominalModeHz = nominalModeHz;
            return this;
        }

        public Builder actualPresentCadenceHz(float actualPresentCadenceHz) {
            this.actualPresentCadenceHz = actualPresentCadenceHz;
            return this;
        }

        public Builder appRenderFps(float appRenderFps) {
            this.appRenderFps = appRenderFps;
            return this;
        }

        public Builder timestampMs(long timestampMs) {
            this.timestampMs = timestampMs;
            return this;
        }

        public RefreshMetrics build() {
            return new RefreshMetrics(
                    displayId,
                    requestedHz,
                    systemConfiguredHz,
                    nominalModeHz,
                    actualPresentCadenceHz,
                    appRenderFps,
                    timestampMs);
        }
    }
}
