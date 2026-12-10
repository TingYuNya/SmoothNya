package com.hzlock.coloros.core.display;

import java.util.Locale;
import java.util.Objects;

/**
 * Immutable display enhancement configuration bound strictly to a single {@link DisplayProfileKey}.
 */
public final class PerDisplayConfig {

    public static final float TARGET_HZ_AUTO = 0.0f;
    public static final float MIN_RESOLUTION_SCALE = 0.25f;
    public static final float MAX_RESOLUTION_SCALE = 2.0f;
    public static final int DPI_SYSTEM_DEFAULT = 0;

    private static final PerDisplayConfig SYSTEM_DEFAULT = builder().build();

    private final float targetRefreshHz;
    private final String refreshModeName;
    private final float resolutionScale;
    private final int customDpi;
    private final String srPresetName;
    private final boolean allowFrameGen;

    private PerDisplayConfig(Builder builder) {
        if (Float.isNaN(builder.targetRefreshHz) || Float.isInfinite(builder.targetRefreshHz)
                || builder.targetRefreshHz < 0.0f) {
            throw new IllegalArgumentException("targetRefreshHz must be >= 0, got " + builder.targetRefreshHz);
        }
        if (Float.isNaN(builder.resolutionScale) || Float.isInfinite(builder.resolutionScale)
                || builder.resolutionScale < MIN_RESOLUTION_SCALE
                || builder.resolutionScale > MAX_RESOLUTION_SCALE) {
            throw new IllegalArgumentException(
                    "resolutionScale must be in [" + MIN_RESOLUTION_SCALE + ", " + MAX_RESOLUTION_SCALE
                            + "], got " + builder.resolutionScale);
        }
        if (builder.customDpi < 0) {
            throw new IllegalArgumentException("customDpi must be >= 0, got " + builder.customDpi);
        }
        this.targetRefreshHz = builder.targetRefreshHz;
        String mode = builder.refreshModeName != null ? builder.refreshModeName.trim() : "";
        this.refreshModeName = mode.isEmpty() ? "AUTO" : mode;
        this.resolutionScale = builder.resolutionScale;
        this.customDpi = builder.customDpi;
        String sr = builder.srPresetName != null ? builder.srPresetName.trim() : "";
        this.srPresetName = sr.isEmpty() ? "OFF" : sr;
        this.allowFrameGen = builder.allowFrameGen;
    }

    public static PerDisplayConfig systemDefault() {
        return SYSTEM_DEFAULT;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return builder()
                .targetRefreshHz(targetRefreshHz)
                .refreshModeName(refreshModeName)
                .resolutionScale(resolutionScale)
                .customDpi(customDpi)
                .srPresetName(srPresetName)
                .allowFrameGen(allowFrameGen);
    }

    public float getTargetRefreshHz() {
        return targetRefreshHz;
    }

    public String getRefreshModeName() {
        return refreshModeName;
    }

    public float getResolutionScale() {
        return resolutionScale;
    }

    public int getCustomDpi() {
        return customDpi;
    }

    public String getSrPresetName() {
        return srPresetName;
    }

    public boolean isAllowFrameGen() {
        return allowFrameGen;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PerDisplayConfig that)) return false;
        return Float.compare(that.targetRefreshHz, targetRefreshHz) == 0
                && Float.compare(that.resolutionScale, resolutionScale) == 0
                && customDpi == that.customDpi
                && allowFrameGen == that.allowFrameGen
                && refreshModeName.equals(that.refreshModeName)
                && srPresetName.equals(that.srPresetName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                targetRefreshHz,
                refreshModeName,
                resolutionScale,
                customDpi,
                srPresetName,
                allowFrameGen);
    }

    @Override
    public String toString() {
        return String.format(
                Locale.US,
                "PerDisplayConfig{targetHz=%.1f, mode=%s, scale=%.2f, dpi=%d, sr=%s, fg=%s}",
                targetRefreshHz,
                refreshModeName,
                resolutionScale,
                customDpi,
                srPresetName,
                allowFrameGen);
    }

    public static final class Builder {
        private float targetRefreshHz = TARGET_HZ_AUTO;
        private String refreshModeName = "AUTO";
        private float resolutionScale = 1.0f;
        private int customDpi = DPI_SYSTEM_DEFAULT;
        private String srPresetName = "OFF";
        private boolean allowFrameGen = false;

        public Builder targetRefreshHz(float targetRefreshHz) {
            this.targetRefreshHz = targetRefreshHz;
            return this;
        }

        public Builder refreshModeName(String refreshModeName) {
            this.refreshModeName = refreshModeName;
            return this;
        }

        public Builder resolutionScale(float resolutionScale) {
            this.resolutionScale = resolutionScale;
            return this;
        }

        public Builder customDpi(int customDpi) {
            this.customDpi = customDpi;
            return this;
        }

        public Builder srPresetName(String srPresetName) {
            this.srPresetName = srPresetName;
            return this;
        }

        public Builder allowFrameGen(boolean allowFrameGen) {
            this.allowFrameGen = allowFrameGen;
            return this;
        }

        public PerDisplayConfig build() {
            return new PerDisplayConfig(this);
        }
    }
}
