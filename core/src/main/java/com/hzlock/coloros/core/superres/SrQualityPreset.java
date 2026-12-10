package com.hzlock.coloros.core.superres;

/**
 * Super-resolution input-to-output render scale presets following standard spatial upscaling ratios.
 */
public enum SrQualityPreset {

    ULTRA_QUALITY(0.77f, "Ultra Quality (77% / 1.3x)"),
    QUALITY(0.67f, "Quality (67% / 1.5x)"),
    BALANCED(0.59f, "Balanced (59% / 1.7x)"),
    PERFORMANCE(0.50f, "Performance (50% / 2.0x)"),
    ULTRA_PERFORMANCE(0.33f, "Ultra Performance (33% / 3.0x)"),
    CUSTOM(0.75f, "Custom (75% default)");

    private final float scaleFactor;
    private final String displayName;

    SrQualityPreset(float scaleFactor, String displayName) {
        this.scaleFactor = scaleFactor;
        this.displayName = displayName;
    }

    /**
     * Per-axis input scale ratio relative to target output dimensions (e.g. {@code 0.67f}).
     */
    public float getScaleFactor() {
        return scaleFactor;
    }

    public String getDisplayName() {
        return displayName;
    }

    /**
     * Linear upscale factor ({@code 1.0f / scaleFactor}).
     */
    public float getUpscaleMultiplier() {
        return 1.0f / scaleFactor;
    }

    /**
     * Computes an even-pixel-aligned input dimension from a target output dimension.
     */
    public int computeInputDimension(int outputDimension) {
        if (outputDimension <= 2) {
            return Math.max(1, outputDimension);
        }
        int scaled = Math.round(outputDimension * scaleFactor);
        int even = scaled & ~1;
        if (even < 2) {
            even = 2;
        }
        return Math.min(even, outputDimension);
    }
}
