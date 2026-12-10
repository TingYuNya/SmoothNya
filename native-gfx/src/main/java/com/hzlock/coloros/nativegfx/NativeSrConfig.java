package com.hzlock.coloros.nativegfx;

/**
 * Immutable configuration and pure-Java math utilities for SmoothNya native GPU super-resolution.
 */
public final class NativeSrConfig {

    public static final int MIN_DIMENSION = 16;
    public static final int MAX_DIMENSION = 8192;
    public static final float FSR_RCAS_LIMIT = 0.1875f;
    public static final float FSR_RCAS_MIN_STOPS = 0.0f;
    public static final float FSR_RCAS_MAX_STOPS = 2.0f;
    public static final float CAS_AREA_LIMIT = 4.0f;

    public enum Algorithm {
        BILINEAR(0),
        BICUBIC(1),
        LANCZOS2(2),
        CAS(3),
        FSR1(4),
        ANIME4K(5);

        public final int id;

        Algorithm(int id) {
            this.id = id;
        }

        public static Algorithm fromId(int id) {
            for (Algorithm algo : values()) {
                if (algo.id == id) {
                    return algo;
                }
            }
            return FSR1;
        }
    }

    public enum BackendPreference {
        AUTO_VULKAN_WITH_GLES_FALLBACK(0),
        FORCE_VULKAN(1),
        FORCE_GLES(2);

        public final int id;

        BackendPreference(int id) {
            this.id = id;
        }
    }

    /**
     * Standard AMD FSR 1.0 spatial scale factors (display / render ratio).
     */
    public enum QualityPreset {
        NATIVE_SHARPEN(1.0f),
        ULTRA_QUALITY(1.3f),
        QUALITY(1.5f),
        BALANCED(1.7f),
        PERFORMANCE(2.0f);

        public final float scaleFactor;

        QualityPreset(float scaleFactor) {
            this.scaleFactor = scaleFactor;
        }
    }

    public final Algorithm algorithm;
    public final BackendPreference backendPreference;
    public final int srcWidth;
    public final int srcHeight;
    public final int dstWidth;
    public final int dstHeight;
    public final float sharpness;
    public final boolean denoise;
    public final boolean enableFp16;

    public NativeSrConfig(
            Algorithm algorithm,
            BackendPreference backendPreference,
            int srcWidth,
            int srcHeight,
            int dstWidth,
            int dstHeight,
            float sharpness,
            boolean denoise,
            boolean enableFp16) {
        this.algorithm = algorithm != null ? algorithm : Algorithm.FSR1;
        this.backendPreference = backendPreference != null
                ? backendPreference
                : BackendPreference.AUTO_VULKAN_WITH_GLES_FALLBACK;
        this.srcWidth = clampDimension(srcWidth);
        this.srcHeight = clampDimension(srcHeight);
        this.dstWidth = clampDimension(dstWidth);
        this.dstHeight = clampDimension(dstHeight);
        this.sharpness = clamp01(sharpness);
        this.denoise = denoise;
        this.enableFp16 = enableFp16;
    }

    public static int clampDimension(int dim) {
        if (dim < MIN_DIMENSION) {
            return MIN_DIMENSION;
        }
        return Math.min(dim, MAX_DIMENSION);
    }

    public static float clamp01(float value) {
        if (!Float.isFinite(value)) {
            return 0.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    public static float clampRcasStops(float stops) {
        if (!Float.isFinite(stops)) {
            return 0.2f;
        }
        return Math.max(FSR_RCAS_MIN_STOPS, Math.min(FSR_RCAS_MAX_STOPS, stops));
    }

    public static float uiSharpnessToRcasStops(float uiSharpness) {
        return FSR_RCAS_MAX_STOPS * (1.0f - clamp01(uiSharpness));
    }

    public static float computeFsr1RcasLinearSharpness(float sharpnessStops) {
        float clamped = clampRcasStops(sharpnessStops);
        return (float) Math.pow(2.0, -clamped);
    }

    public static float computeCasPeak(float sharpness) {
        float s = clamp01(sharpness);
        float denom = 8.0f + (5.0f - 8.0f) * s;
        return -1.0f / denom;
    }

    /**
     * Computes even-pixel-aligned render dimensions for a display target and FSR 1.0 preset.
     */
    public static int[] computeRenderDimensions(int displayWidth, int displayHeight, QualityPreset preset) {
        int dw = clampDimension(displayWidth);
        int dh = clampDimension(displayHeight);
        float factor = (preset != null && preset.scaleFactor > 0.0f) ? preset.scaleFactor : 1.0f;
        int rw = roundEven(Math.round(dw / factor));
        int rh = roundEven(Math.round(dh / factor));
        return new int[]{clampDimension(rw), clampDimension(rh)};
    }

    public static float[] computeFsr1ConstantsFallback(
            int inViewportW,
            int inViewportH,
            int inTextureW,
            int inTextureH,
            int outW,
            int outH,
            float sharpnessStops) {
        float vpW = Math.max(1.0f, (float) inViewportW);
        float vpH = Math.max(1.0f, (float) inViewportH);
        float texW = Math.max(1.0f, (float) inTextureW);
        float texH = Math.max(1.0f, (float) inTextureH);
        float ow = Math.max(1.0f, (float) outW);
        float oh = Math.max(1.0f, (float) outH);

        float clampedStops = clampRcasStops(sharpnessStops);
        float linearSharp = computeFsr1RcasLinearSharpness(clampedStops);

        return new float[]{
                vpW / ow, vpH / oh, 0.5f * vpW / ow - 0.5f, 0.5f * vpH / oh - 0.5f,
                1.0f / texW, 1.0f / texH, 1.0f / texW, -1.0f / texH,
                -1.0f / texW, 2.0f / texH, 1.0f / texW, 2.0f / texH,
                0.0f, 4.0f / texH, 0.0f, 0.0f,
                linearSharp, FSR_RCAS_LIMIT, clampedStops, 0.0f
        };
    }

    public static float[] computeCasConstantsFallback(
            int inW, int inH, int outW, int outH, float sharpness) {
        float iw = Math.max(1.0f, (float) inW);
        float ih = Math.max(1.0f, (float) inH);
        float ow = Math.max(1.0f, (float) outW);
        float oh = Math.max(1.0f, (float) outH);
        float scaleX = iw / ow;
        float scaleY = ih / oh;
        float peak = computeCasPeak(sharpness);

        return new float[]{
                scaleX, scaleY, 0.5f * scaleX - 0.5f, 0.5f * scaleY - 0.5f,
                peak, 8.0f * scaleX, 1.0f / iw, 1.0f / ih
        };
    }

    public float getEffectiveRcasStops() {
        return uiSharpnessToRcasStops(sharpness);
    }

    public float getAreaScaleRatio() {
        return ((float) dstWidth * (float) dstHeight) / ((float) srcWidth * (float) srcHeight);
    }

    private static int roundEven(int value) {
        int clamped = Math.max(MIN_DIMENSION, value);
        return (clamped & 1) == 0 ? clamped : (clamped + 1);
    }

    public static final class Builder {
        private Algorithm algorithm = Algorithm.FSR1;
        private BackendPreference backendPreference = BackendPreference.AUTO_VULKAN_WITH_GLES_FALLBACK;
        private int srcWidth = 1280;
        private int srcHeight = 720;
        private int dstWidth = 1920;
        private int dstHeight = 1080;
        private float sharpness = 0.8f;
        private boolean denoise = true;
        private boolean enableFp16 = true;

        public Builder setAlgorithm(Algorithm algorithm) {
            this.algorithm = algorithm;
            return this;
        }

        public Builder setBackendPreference(BackendPreference backendPreference) {
            this.backendPreference = backendPreference;
            return this;
        }

        public Builder setSourceSize(int width, int height) {
            this.srcWidth = width;
            this.srcHeight = height;
            return this;
        }

        public Builder setTargetSize(int width, int height) {
            this.dstWidth = width;
            this.dstHeight = height;
            return this;
        }

        public Builder applyPreset(int displayWidth, int displayHeight, QualityPreset preset) {
            this.dstWidth = displayWidth;
            this.dstHeight = displayHeight;
            int[] render = computeRenderDimensions(displayWidth, displayHeight, preset);
            this.srcWidth = render[0];
            this.srcHeight = render[1];
            return this;
        }

        public Builder setSharpness(float sharpness) {
            this.sharpness = sharpness;
            return this;
        }

        public Builder setDenoise(boolean denoise) {
            this.denoise = denoise;
            return this;
        }

        public Builder setEnableFp16(boolean enableFp16) {
            this.enableFp16 = enableFp16;
            return this;
        }

        public NativeSrConfig build() {
            return new NativeSrConfig(
                    algorithm, backendPreference, srcWidth, srcHeight,
                    dstWidth, dstHeight, sharpness, denoise, enableFp16);
        }
    }
}
