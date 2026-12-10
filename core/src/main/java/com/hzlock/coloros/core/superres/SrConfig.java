package com.hzlock.coloros.core.superres;

import java.util.Objects;

/**
 * Immutable configuration for a {@link SuperResolutionEngine} session.
 */
public final class SrConfig {

    public static final double DEFAULT_FRAME_TIME_BUDGET_MS = 16.67;
    public static final float DEFAULT_SHARPNESS = 0.5f;
    public static final int DEFAULT_OUTPUT_WIDTH = 1920;
    public static final int DEFAULT_OUTPUT_HEIGHT = 1080;

    private final SrAlgorithm algorithm;
    private final SrQualityPreset preset;
    private final float sharpness;
    private final int inputWidth;
    private final int inputHeight;
    private final int outputWidth;
    private final int outputHeight;
    private final SrPresentationMode presentationMode;
    private final boolean autoPerformanceAdjust;
    private final double targetFrameTimeBudgetMs;
    private final boolean preferSingleAppCaptureApi34;
    private final boolean enableNeuralBenchmarkGate;
    private final int captureDisplayId;
    private final int presentDisplayId;
    private final boolean allowSystemResolutionScaleFallback;

    private SrConfig(Builder builder) {
        this.algorithm = Objects.requireNonNull(builder.algorithm, "algorithm");
        this.preset = Objects.requireNonNull(builder.preset, "preset");
        this.sharpness = clampSharpness(builder.sharpness);
        this.outputWidth = Math.max(2, builder.outputWidth);
        this.outputHeight = Math.max(2, builder.outputHeight);
        this.inputWidth = builder.inputWidth > 0
                ? Math.min(builder.inputWidth, this.outputWidth)
                : this.preset.computeInputDimension(this.outputWidth);
        this.inputHeight = builder.inputHeight > 0
                ? Math.min(builder.inputHeight, this.outputHeight)
                : this.preset.computeInputDimension(this.outputHeight);
        this.presentationMode = Objects.requireNonNull(builder.presentationMode, "presentationMode");
        this.autoPerformanceAdjust = builder.autoPerformanceAdjust;
        this.targetFrameTimeBudgetMs =
                (Double.isFinite(builder.targetFrameTimeBudgetMs) && builder.targetFrameTimeBudgetMs > 0.0)
                        ? builder.targetFrameTimeBudgetMs
                        : DEFAULT_FRAME_TIME_BUDGET_MS;
        this.preferSingleAppCaptureApi34 = builder.preferSingleAppCaptureApi34;
        this.enableNeuralBenchmarkGate = builder.enableNeuralBenchmarkGate;
        this.captureDisplayId = Math.max(0, builder.captureDisplayId);
        this.presentDisplayId = Math.max(0, builder.presentDisplayId);
        this.allowSystemResolutionScaleFallback = builder.allowSystemResolutionScaleFallback;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder()
                .algorithm(algorithm)
                .preset(preset)
                .sharpness(sharpness)
                .inputSize(inputWidth, inputHeight)
                .outputSize(outputWidth, outputHeight)
                .presentationMode(presentationMode)
                .autoPerformanceAdjust(autoPerformanceAdjust)
                .targetFrameTimeBudgetMs(targetFrameTimeBudgetMs)
                .preferSingleAppCaptureApi34(preferSingleAppCaptureApi34)
                .enableNeuralBenchmarkGate(enableNeuralBenchmarkGate)
                .captureDisplayId(captureDisplayId)
                .presentDisplayId(presentDisplayId)
                .allowSystemResolutionScaleFallback(allowSystemResolutionScaleFallback);
    }

    public SrAlgorithm getAlgorithm() {
        return algorithm;
    }

    public SrQualityPreset getPreset() {
        return preset;
    }

    /**
     * Normalized sharpening strength strictly clamped in {@code [0.0f, 1.0f]}.
     */
    public float getSharpness() {
        return sharpness;
    }

    public int getInputWidth() {
        return inputWidth;
    }

    public int getInputHeight() {
        return inputHeight;
    }

    public int getOutputWidth() {
        return outputWidth;
    }

    public int getOutputHeight() {
        return outputHeight;
    }

    public SrPresentationMode getPresentationMode() {
        return presentationMode;
    }

    public boolean isAutoPerformanceAdjust() {
        return autoPerformanceAdjust;
    }

    public double getTargetFrameTimeBudgetMs() {
        return targetFrameTimeBudgetMs;
    }

    public boolean isPreferSingleAppCaptureApi34() {
        return preferSingleAppCaptureApi34;
    }

    public boolean isEnableNeuralBenchmarkGate() {
        return enableNeuralBenchmarkGate;
    }

    public int getCaptureDisplayId() {
        return captureDisplayId;
    }

    public int getPresentDisplayId() {
        return presentDisplayId;
    }

    public boolean isAllowSystemResolutionScaleFallback() {
        return allowSystemResolutionScaleFallback;
    }

    private static float clampSharpness(float value) {
        if (Float.isNaN(value)) {
            return DEFAULT_SHARPNESS;
        }
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SrConfig)) return false;
        SrConfig srConfig = (SrConfig) o;
        return Float.compare(srConfig.sharpness, sharpness) == 0
                && inputWidth == srConfig.inputWidth
                && inputHeight == srConfig.inputHeight
                && outputWidth == srConfig.outputWidth
                && outputHeight == srConfig.outputHeight
                && autoPerformanceAdjust == srConfig.autoPerformanceAdjust
                && Double.compare(srConfig.targetFrameTimeBudgetMs, targetFrameTimeBudgetMs) == 0
                && preferSingleAppCaptureApi34 == srConfig.preferSingleAppCaptureApi34
                && enableNeuralBenchmarkGate == srConfig.enableNeuralBenchmarkGate
                && captureDisplayId == srConfig.captureDisplayId
                && presentDisplayId == srConfig.presentDisplayId
                && allowSystemResolutionScaleFallback == srConfig.allowSystemResolutionScaleFallback
                && algorithm == srConfig.algorithm
                && preset == srConfig.preset
                && presentationMode == srConfig.presentationMode;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                algorithm,
                preset,
                sharpness,
                inputWidth,
                inputHeight,
                outputWidth,
                outputHeight,
                presentationMode,
                autoPerformanceAdjust,
                targetFrameTimeBudgetMs,
                preferSingleAppCaptureApi34,
                enableNeuralBenchmarkGate,
                captureDisplayId,
                presentDisplayId,
                allowSystemResolutionScaleFallback);
    }

    @Override
    public String toString() {
        return "SrConfig{algorithm=" + algorithm
                + ", preset=" + preset
                + ", sharpness=" + sharpness
                + ", input=" + inputWidth + "x" + inputHeight
                + ", output=" + outputWidth + "x" + outputHeight
                + ", presentationMode=" + presentationMode
                + ", autoPerformanceAdjust=" + autoPerformanceAdjust
                + ", targetFrameTimeBudgetMs=" + targetFrameTimeBudgetMs
                + ", preferSingleAppCaptureApi34=" + preferSingleAppCaptureApi34
                + ", enableNeuralBenchmarkGate=" + enableNeuralBenchmarkGate
                + '}';
    }

    public static final class Builder {
        private SrAlgorithm algorithm = SrAlgorithm.AMD_FSR1;
        private SrQualityPreset preset = SrQualityPreset.QUALITY;
        private float sharpness = DEFAULT_SHARPNESS;
        private int inputWidth = 0;
        private int inputHeight = 0;
        private int outputWidth = DEFAULT_OUTPUT_WIDTH;
        private int outputHeight = DEFAULT_OUTPUT_HEIGHT;
        private SrPresentationMode presentationMode = SrPresentationMode.FLOATING_PREVIEW;
        private boolean autoPerformanceAdjust = true;
        private double targetFrameTimeBudgetMs = DEFAULT_FRAME_TIME_BUDGET_MS;
        private boolean preferSingleAppCaptureApi34 = true;
        private boolean enableNeuralBenchmarkGate = true;
        private int captureDisplayId = 0;
        private int presentDisplayId = 0;
        private boolean allowSystemResolutionScaleFallback = false;

        public Builder algorithm(SrAlgorithm algorithm) {
            this.algorithm = Objects.requireNonNull(algorithm, "algorithm");
            return this;
        }

        public Builder preset(SrQualityPreset preset) {
            this.preset = Objects.requireNonNull(preset, "preset");
            return this;
        }

        public Builder sharpness(float sharpness) {
            this.sharpness = sharpness;
            return this;
        }

        public Builder inputWidth(int inputWidth) {
            this.inputWidth = inputWidth;
            return this;
        }

        public Builder inputHeight(int inputHeight) {
            this.inputHeight = inputHeight;
            return this;
        }

        public Builder inputSize(int inputWidth, int inputHeight) {
            this.inputWidth = inputWidth;
            this.inputHeight = inputHeight;
            return this;
        }

        public Builder outputWidth(int outputWidth) {
            this.outputWidth = outputWidth;
            return this;
        }

        public Builder outputHeight(int outputHeight) {
            this.outputHeight = outputHeight;
            return this;
        }

        public Builder outputSize(int outputWidth, int outputHeight) {
            this.outputWidth = outputWidth;
            this.outputHeight = outputHeight;
            return this;
        }

        public Builder presentationMode(SrPresentationMode presentationMode) {
            this.presentationMode = Objects.requireNonNull(presentationMode, "presentationMode");
            return this;
        }

        public Builder autoPerformanceAdjust(boolean autoPerformanceAdjust) {
            this.autoPerformanceAdjust = autoPerformanceAdjust;
            return this;
        }

        public Builder targetFrameTimeBudgetMs(double targetFrameTimeBudgetMs) {
            this.targetFrameTimeBudgetMs = targetFrameTimeBudgetMs;
            return this;
        }

        public Builder preferSingleAppCaptureApi34(boolean preferSingleAppCaptureApi34) {
            this.preferSingleAppCaptureApi34 = preferSingleAppCaptureApi34;
            return this;
        }

        public Builder enableNeuralBenchmarkGate(boolean enableNeuralBenchmarkGate) {
            this.enableNeuralBenchmarkGate = enableNeuralBenchmarkGate;
            return this;
        }

        public Builder captureDisplayId(int captureDisplayId) {
            this.captureDisplayId = captureDisplayId;
            return this;
        }

        public Builder presentDisplayId(int presentDisplayId) {
            this.presentDisplayId = presentDisplayId;
            return this;
        }

        public Builder allowSystemResolutionScaleFallback(boolean allow) {
            this.allowSystemResolutionScaleFallback = allow;
            return this;
        }

        public SrConfig build() {
            return new SrConfig(this);
        }
    }
}
