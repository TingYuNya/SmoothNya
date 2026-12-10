package com.hzlock.coloros.core.superres;

/**
 * Spatial super-resolution, sharpening, and lightweight neural upscaling algorithms supported by
 * SmoothNya's rootless real-time pipeline.
 *
 * <p>Truthfulness invariant: every entry strictly reports {@link #isTrueFsr2Or3()} as
 * {@code false}. External Android screen capture lacks game-engine depth buffers, per-pixel motion
 * vectors, and subpixel Halton camera jitter required by AMD FSR 2 / FSR 3 temporal upscaling.
 * System-level resolution scaling ({@code wm size} / {@code cmd game --downscale}) is never
 * represented as a GPU super-resolution algorithm.
 */
public enum SrAlgorithm {

    BILINEAR(
            "Bilinear Upscale",
            1,
            false,
            true,
            "Single-pass hardware linear texture interpolation."),
    BICUBIC(
            "Bicubic Upscale",
            2,
            false,
            true,
            "16-tap bicubic spatial resampling shader."),
    LANCZOS(
            "Lanczos Resample",
            3,
            false,
            true,
            "Windowed sinc spatial resampling shader."),
    AMD_CAS(
            "AMD FidelityFX CAS",
            4,
            false,
            true,
            "Single-pass Contrast Adaptive Sharpening & scaling up to 4x area (MIT)."),
    AMD_FSR1(
            "AMD FidelityFX FSR 1.0 (Spatial)",
            5,
            false,
            true,
            "Two-pass spatial EASU (12-tap directional Lanczos2) + RCAS sharpening (MIT); no motion vectors."),
    ANIME4K(
            "Anime4K Spatial CNN",
            6,
            false,
            true,
            "Compact multi-pass GLSL spatial CNN with RGBA16F signed intermediates (MIT)."),
    FSRCNN(
            "FSRCNN (Lightweight Neural SR)",
            7,
            true,
            true,
            "Benchmark-gated lightweight single-frame neural upscaler via NCNN Vulkan FP16."),
    ESPCN(
            "ESPCN (Sub-Pixel Neural SR)",
            8,
            true,
            true,
            "Benchmark-gated sub-pixel convolutional neural upscaler via NCNN Vulkan FP16."),
    FSRCNNX(
            "FSRCNNX (Enhanced Neural SR)",
            9,
            true,
            true,
            "Benchmark-gated enhanced neural spatial upscaler via NCNN Vulkan FP16."),
    NATIVE_BYPASS(
            "Native Bypass (Off)",
            0,
            false,
            false,
            "Direct native pass-through with zero capture or GPU upscaling overhead.");

    private final String displayName;
    private final int complexityTier;
    private final boolean requiresNeuralRuntime;
    private final boolean spatialUpscaler;
    private final String truthfulDescription;
    private final boolean isTrueFsr2Or3 = false;

    SrAlgorithm(
            String displayName,
            int complexityTier,
            boolean requiresNeuralRuntime,
            boolean spatialUpscaler,
            String truthfulDescription) {
        this.displayName = displayName;
        this.complexityTier = complexityTier;
        this.requiresNeuralRuntime = requiresNeuralRuntime;
        this.spatialUpscaler = spatialUpscaler;
        this.truthfulDescription = truthfulDescription;
    }

    public String getDisplayName() {
        return displayName;
    }

    /**
     * Relative GPU cost tier: {@code 0} for {@link #NATIVE_BYPASS}, ascending to {@code 9} for
     * {@link #FSRCNNX}.
     */
    public int getComplexityTier() {
        return complexityTier;
    }

    /**
     * Returns {@code true} only for benchmark-gated neural models ({@link #FSRCNN}, {@link #ESPCN},
     * {@link #FSRCNNX}) that require a neural inference runtime (e.g. NCNN Vulkan FP16).
     */
    public boolean requiresNeuralRuntime() {
        return requiresNeuralRuntime;
    }

    /**
     * Strictly truthful guard: ALWAYS {@code false}. SmoothNya never claims FSR 2 or FSR 3 temporal
     * super-resolution over external Android screen capture.
     */
    public boolean isTrueFsr2Or3() {
        return isTrueFsr2Or3;
    }

    public boolean isSpatialUpscaler() {
        return spatialUpscaler;
    }

    public boolean isBasicScaleOrSharpen() {
        return this == BILINEAR || this == BICUBIC || this == LANCZOS || this == AMD_CAS;
    }

    public String getTruthfulDescription() {
        return truthfulDescription;
    }

    /**
     * Returns the next lower-complexity algorithm in the deterministic performance step-down ladder:
     * {@code FSRCNNX -> ESPCN -> FSRCNN -> ANIME4K -> AMD_FSR1 -> AMD_CAS -> BILINEAR -> NATIVE_BYPASS}
     * (and {@code LANCZOS -> BICUBIC -> BILINEAR -> NATIVE_BYPASS}).
     */
    public SrAlgorithm stepDown() {
        return stepDown(true);
    }

    /**
     * Returns the next lower-complexity algorithm, optionally skipping remaining neural algorithms
     * when the neural runtime is unavailable or rejected by the benchmark gate.
     */
    public SrAlgorithm stepDown(boolean allowNeuralStep) {
        switch (this) {
            case FSRCNNX:
                return allowNeuralStep ? ESPCN : ANIME4K;
            case ESPCN:
                return allowNeuralStep ? FSRCNN : ANIME4K;
            case FSRCNN:
                return ANIME4K;
            case ANIME4K:
                return AMD_FSR1;
            case AMD_FSR1:
                return AMD_CAS;
            case AMD_CAS:
                return BILINEAR;
            case LANCZOS:
                return BICUBIC;
            case BICUBIC:
                return BILINEAR;
            case BILINEAR:
            case NATIVE_BYPASS:
            default:
                return NATIVE_BYPASS;
        }
    }
}
