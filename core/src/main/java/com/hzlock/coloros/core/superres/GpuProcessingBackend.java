package com.hzlock.coloros.core.superres;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/**
 * Decoupled GPU / hardware / neural processing backend contract.
 *
 * <p>Allows {@code :app} to bind {@code :native-gfx} (Vulkan Compute FSR 1.0/CAS/Anime4K, OpenGL ES
 * fallback, benchmark-gated NCNN neural SR) cleanly into {@link SuperResolutionEngine} without
 * introducing a Gradle dependency from {@code :core} onto {@code :native-gfx}.
 */
public interface GpuProcessingBackend {

    enum BackendType {
        VENDOR_HARDWARE,
        VULKAN_COMPUTE,
        OPENGLES,
        NEURAL_NCNN,
        SYSTEM_RESOLUTION_SCALE,
        NONE
    }

    final class BackendCapabilities {
        private final BackendType backendType;
        private final String backendName;
        private final boolean available;
        private final boolean supportsAhbZeroCopy;
        private final boolean supportsFp16;
        private final boolean supportsNeuralRuntime;
        private final Set<SrAlgorithm> supportedAlgorithms;
        private final double benchmarkedNeuralFrameMs;

        private BackendCapabilities(Builder builder) {
            this.backendType = Objects.requireNonNull(builder.backendType, "backendType");
            this.backendName = builder.backendName != null ? builder.backendName : backendType.name();
            this.available = builder.available;
            this.supportsAhbZeroCopy = builder.supportsAhbZeroCopy;
            this.supportsFp16 = builder.supportsFp16;
            this.supportsNeuralRuntime = builder.supportsNeuralRuntime;
            this.supportedAlgorithms = builder.supportedAlgorithms.isEmpty()
                    ? Collections.emptySet()
                    : Collections.unmodifiableSet(EnumSet.copyOf(builder.supportedAlgorithms));
            this.benchmarkedNeuralFrameMs = builder.benchmarkedNeuralFrameMs;
        }

        public static Builder builder(BackendType backendType, String backendName) {
            return new Builder(backendType, backendName);
        }

        public BackendType getBackendType() {
            return backendType;
        }

        public String getBackendName() {
            return backendName;
        }

        public boolean isAvailable() {
            return available;
        }

        public boolean supportsAhbZeroCopy() {
            return supportsAhbZeroCopy;
        }

        public boolean supportsFp16() {
            return supportsFp16;
        }

        public boolean supportsNeuralRuntime() {
            return supportsNeuralRuntime;
        }

        public Set<SrAlgorithm> getSupportedAlgorithms() {
            return supportedAlgorithms;
        }

        public boolean supportsAlgorithm(SrAlgorithm algorithm) {
            return algorithm != null && supportedAlgorithms.contains(algorithm);
        }

        public double getBenchmarkedNeuralFrameMs() {
            return benchmarkedNeuralFrameMs;
        }

        public static final class Builder {
            private final BackendType backendType;
            private final String backendName;
            private boolean available = true;
            private boolean supportsAhbZeroCopy = false;
            private boolean supportsFp16 = false;
            private boolean supportsNeuralRuntime = false;
            private final EnumSet<SrAlgorithm> supportedAlgorithms = EnumSet.noneOf(SrAlgorithm.class);
            private double benchmarkedNeuralFrameMs = Double.POSITIVE_INFINITY;

            private Builder(BackendType backendType, String backendName) {
                this.backendType = Objects.requireNonNull(backendType, "backendType");
                this.backendName = backendName;
            }

            public Builder available(boolean available) {
                this.available = available;
                return this;
            }

            public Builder supportsAhbZeroCopy(boolean supportsAhbZeroCopy) {
                this.supportsAhbZeroCopy = supportsAhbZeroCopy;
                return this;
            }

            public Builder supportsFp16(boolean supportsFp16) {
                this.supportsFp16 = supportsFp16;
                return this;
            }

            public Builder supportsNeuralRuntime(boolean supportsNeuralRuntime) {
                this.supportsNeuralRuntime = supportsNeuralRuntime;
                return this;
            }

            public Builder addAlgorithm(SrAlgorithm algorithm) {
                if (algorithm != null) {
                    this.supportedAlgorithms.add(algorithm);
                }
                return this;
            }

            public Builder algorithms(SrAlgorithm... algorithms) {
                if (algorithms != null) {
                    for (SrAlgorithm alg : algorithms) {
                        if (alg != null) {
                            this.supportedAlgorithms.add(alg);
                        }
                    }
                }
                return this;
            }

            public Builder benchmarkedNeuralFrameMs(double ms) {
                this.benchmarkedNeuralFrameMs = ms;
                return this;
            }

            public BackendCapabilities build() {
                return new BackendCapabilities(this);
            }
        }
    }

    final class InitResult {
        private final boolean success;
        private final String activeBackendName;
        private final boolean shaderCompileFailure;
        private final String errorReason;

        private InitResult(
                boolean success,
                String activeBackendName,
                boolean shaderCompileFailure,
                String errorReason) {
            this.success = success;
            this.activeBackendName = activeBackendName != null ? activeBackendName : "none";
            this.shaderCompileFailure = shaderCompileFailure;
            this.errorReason = errorReason != null ? errorReason : "";
        }

        public static InitResult ok(String activeBackendName) {
            return new InitResult(true, activeBackendName, false, "");
        }

        public static InitResult failed(String activeBackendName, String errorReason) {
            return new InitResult(false, activeBackendName, false, errorReason);
        }

        public static InitResult shaderCompileFailed(String activeBackendName, String errorReason) {
            return new InitResult(false, activeBackendName, true, errorReason);
        }

        public boolean isSuccess() {
            return success;
        }

        public String getActiveBackendName() {
            return activeBackendName;
        }

        public boolean isShaderCompileFailure() {
            return shaderCompileFailure;
        }

        public String getErrorReason() {
            return errorReason;
        }
    }

    final class ProcessResult {
        private final boolean success;
        private final boolean shaderError;
        private final boolean deviceLost;
        private final double processTimeMs;
        private final Object outputFrameHandle;
        private final int outputWidth;
        private final int outputHeight;
        private final String errorReason;

        private ProcessResult(
                boolean success,
                boolean shaderError,
                boolean deviceLost,
                double processTimeMs,
                Object outputFrameHandle,
                int outputWidth,
                int outputHeight,
                String errorReason) {
            this.success = success;
            this.shaderError = shaderError;
            this.deviceLost = deviceLost;
            this.processTimeMs = Math.max(0.0, Double.isFinite(processTimeMs) ? processTimeMs : 0.0);
            this.outputFrameHandle = outputFrameHandle;
            this.outputWidth = Math.max(0, outputWidth);
            this.outputHeight = Math.max(0, outputHeight);
            this.errorReason = errorReason != null ? errorReason : "";
        }

        public static ProcessResult ok(
                Object outputFrameHandle,
                int outputWidth,
                int outputHeight,
                double processTimeMs) {
            return new ProcessResult(
                    true, false, false, processTimeMs, outputFrameHandle, outputWidth, outputHeight, "");
        }

        public static ProcessResult shaderFailed(String errorReason) {
            return new ProcessResult(false, true, false, 0.0, null, 0, 0, errorReason);
        }

        public static ProcessResult deviceLost(String errorReason) {
            return new ProcessResult(false, false, true, 0.0, null, 0, 0, errorReason);
        }

        public static ProcessResult failed(String errorReason) {
            return new ProcessResult(false, false, false, 0.0, null, 0, 0, errorReason);
        }

        public boolean isSuccess() {
            return success;
        }

        public boolean isShaderError() {
            return shaderError;
        }

        public boolean isDeviceLost() {
            return deviceLost;
        }

        public double getProcessTimeMs() {
            return processTimeMs;
        }

        public Object getOutputFrameHandle() {
            return outputFrameHandle;
        }

        public int getOutputWidth() {
            return outputWidth;
        }

        public int getOutputHeight() {
            return outputHeight;
        }

        public String getErrorReason() {
            return errorReason;
        }
    }

    BackendCapabilities probeCapabilities();

    InitResult initialize(SrConfig config, SrAlgorithm activeAlgorithm);

    default InitResult reconfigureAlgorithm(SrAlgorithm algorithm, float sharpness) {
        BackendCapabilities caps = probeCapabilities();
        if (caps.supportsAlgorithm(algorithm)) {
            return InitResult.ok(caps.getBackendName());
        }
        return InitResult.shaderCompileFailed(
                caps.getBackendName(), "Algorithm unsupported during reconfigure: " + algorithm);
    }

    /**
     * Benchmarks or returns the measured per-frame inference latency in milliseconds for a neural
     * algorithm before the engine permits enabling {@link SrExecutionPath#LIGHTWEIGHT_NEURAL_SR}.
     */
    default double benchmarkAlgorithmMs(
            SrAlgorithm algorithm,
            int inputWidth,
            int inputHeight,
            int outputWidth,
            int outputHeight) {
        return probeCapabilities().getBenchmarkedNeuralFrameMs();
    }

    ProcessResult processFrame(
            FrameCaptureSource.CaptureFrame inputFrame,
            SrConfig config,
            SrAlgorithm activeAlgorithm);

    void release();
}
