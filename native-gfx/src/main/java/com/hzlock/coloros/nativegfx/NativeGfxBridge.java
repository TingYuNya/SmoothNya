package com.hzlock.coloros.nativegfx;

import android.hardware.HardwareBuffer;

/**
 * Null-safe, crash-safe JNI bridge for SmoothNya's native Vulkan 1.1 Compute + OpenGL ES 3.2
 * fallback graphics pipeline. Safely degrades when libsmoothnya_gfx.so is unavailable (for example
 * on host JVM unit tests or unsupported ABIs).
 */
public final class NativeGfxBridge {

    public static final int PROCESS_OK_VULKAN = 0;
    public static final int PROCESS_OK_GLES_FALLBACK = 1;
    public static final int PROCESS_ERR_INVALID_ARGS = -1;
    public static final int PROCESS_ERR_NOT_INITIALIZED = -2;
    public static final int PROCESS_ERR_AHB_EXTRACT_FAILED = -3;
    public static final int PROCESS_ERR_PIPELINE_FAILED = -4;
    public static final int PROCESS_ERR_NATIVE_UNAVAILABLE = -5;

    private static final boolean LOADED;
    private static final String LOAD_ERROR;

    static {
        boolean ok = false;
        String err = "";
        try {
            System.loadLibrary("smoothnya_gfx");
            ok = true;
        } catch (Throwable t) {
            err = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        LOADED = ok;
        LOAD_ERROR = err;
    }

    private NativeGfxBridge() {}

    public static final class BenchmarkReport {
        public final boolean nativeExecuted;
        public final double elapsedMs;
        public final boolean validOutput;
        public final int nanInfCount;
        public final float minChannel;
        public final float maxChannel;
        public final float meanLuma;
        public final float edgeContrastDelta;

        public BenchmarkReport(
                boolean nativeExecuted,
                double elapsedMs,
                boolean validOutput,
                int nanInfCount,
                float minChannel,
                float maxChannel,
                float meanLuma,
                float edgeContrastDelta) {
            this.nativeExecuted = nativeExecuted;
            this.elapsedMs = elapsedMs;
            this.validOutput = validOutput;
            this.nanInfCount = nanInfCount;
            this.minChannel = minChannel;
            this.maxChannel = maxChannel;
            this.meanLuma = meanLuma;
            this.edgeContrastDelta = edgeContrastDelta;
        }

        public static BenchmarkReport unavailable() {
            return new BenchmarkReport(false, 0.0, false, 0, 0.0f, 0.0f, 0.0f, 0.0f);
        }
    }

    public static boolean isNativeLoaded() {
        return LOADED;
    }

    public static String getLoadError() {
        return LOAD_ERROR;
    }

    public static String getVersion() {
        if (!LOADED) {
            return "unavailable";
        }
        try {
            String ver = nativeGetVersion();
            return ver != null ? ver : "unavailable";
        } catch (Throwable t) {
            return "unavailable";
        }
    }

    public static boolean isVulkanLoaderPresent() {
        if (!LOADED) {
            return false;
        }
        try {
            return nativeIsVulkanLoaderPresent();
        } catch (Throwable t) {
            return false;
        }
    }

    public static GpuCapabilities probeGpuCapabilities() {
        if (!LOADED) {
            return GpuCapabilities.unavailable("Native library not loaded: " + LOAD_ERROR);
        }
        try {
            GpuCapabilities caps = nativeProbeGpuCapabilities();
            return caps != null ? caps : GpuCapabilities.unavailable("Native GPU probe returned null");
        } catch (Throwable t) {
            return GpuCapabilities.unavailable("GPU probe failed: " + t.getMessage());
        }
    }

    public static float[] computeFsr1Constants(
            int inViewportW,
            int inViewportH,
            int inTextureW,
            int inTextureH,
            int outW,
            int outH,
            float sharpnessStops) {
        if (LOADED) {
            try {
                float[] nativeOut = nativeComputeFsr1Constants(
                        inViewportW, inViewportH, inTextureW, inTextureH, outW, outH, sharpnessStops);
                if (nativeOut != null && nativeOut.length >= 20) {
                    return nativeOut;
                }
            } catch (Throwable ignored) {
                // Fall back to identical pure-Java constants below.
            }
        }
        return NativeSrConfig.computeFsr1ConstantsFallback(
                inViewportW, inViewportH, inTextureW, inTextureH, outW, outH, sharpnessStops);
    }

    public static float[] computeCasConstants(
            int inW, int inH, int outW, int outH, float sharpness) {
        if (LOADED) {
            try {
                float[] nativeOut = nativeComputeCasConstants(inW, inH, outW, outH, sharpness);
                if (nativeOut != null && nativeOut.length >= 8) {
                    return nativeOut;
                }
            } catch (Throwable ignored) {
                // Fall back to identical pure-Java constants below.
            }
        }
        return NativeSrConfig.computeCasConstantsFallback(inW, inH, outW, outH, sharpness);
    }

    public static long initPipeline(NativeSrConfig config, String cacheDir) {
        if (!LOADED || config == null) {
            return 0L;
        }
        try {
            return nativeInitPipeline(
                    config.algorithm.id,
                    config.backendPreference.id,
                    config.srcWidth,
                    config.srcHeight,
                    config.dstWidth,
                    config.dstHeight,
                    config.sharpness,
                    config.denoise,
                    config.enableFp16,
                    cacheDir != null ? cacheDir : "");
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static int processHardwareBuffer(
            long handle, HardwareBuffer inputBuffer, HardwareBuffer outputBuffer, long timestampNs) {
        if (!LOADED) {
            return PROCESS_ERR_NATIVE_UNAVAILABLE;
        }
        if (handle == 0L || inputBuffer == null || outputBuffer == null) {
            return PROCESS_ERR_INVALID_ARGS;
        }
        try {
            return nativeProcessHardwareBuffer(handle, inputBuffer, outputBuffer, timestampNs);
        } catch (Throwable t) {
            return PROCESS_ERR_PIPELINE_FAILED;
        }
    }

    public static boolean updateConfig(long handle, NativeSrConfig config) {
        if (!LOADED || handle == 0L || config == null) {
            return false;
        }
        try {
            return nativeUpdateConfig(
                    handle,
                    config.algorithm.id,
                    config.srcWidth,
                    config.srcHeight,
                    config.dstWidth,
                    config.dstHeight,
                    config.sharpness,
                    config.denoise,
                    config.enableFp16);
        } catch (Throwable t) {
            return false;
        }
    }

    public static NativePipelineStats getPipelineStats(long handle) {
        if (!LOADED) {
            return NativePipelineStats.unavailable("Native library not loaded: " + LOAD_ERROR);
        }
        if (handle == 0L) {
            return NativePipelineStats.unavailable("Pipeline handle is zero");
        }
        try {
            NativePipelineStats stats = nativeGetPipelineStats(handle);
            return stats != null ? stats : NativePipelineStats.unavailable("Stats unavailable");
        } catch (Throwable t) {
            return NativePipelineStats.unavailable("Stats query failed: " + t.getMessage());
        }
    }

    public static void releasePipeline(long handle) {
        if (!LOADED || handle == 0L) {
            return;
        }
        try {
            nativeReleasePipeline(handle);
        } catch (Throwable ignored) {
            // Safe teardown on crash/error paths.
        }
    }

    public static BenchmarkReport runReferenceBenchmark(
            NativeSrConfig.Algorithm algorithm,
            int srcW,
            int srcH,
            int dstW,
            int dstH,
            float sharpness) {
        if (!LOADED || algorithm == null) {
            return BenchmarkReport.unavailable();
        }
        try {
            double[] raw = nativeRunReferenceBenchmark(
                    algorithm.id,
                    NativeSrConfig.clampDimension(srcW),
                    NativeSrConfig.clampDimension(srcH),
                    NativeSrConfig.clampDimension(dstW),
                    NativeSrConfig.clampDimension(dstH),
                    NativeSrConfig.clamp01(sharpness));
            if (raw == null || raw.length < 7) {
                return BenchmarkReport.unavailable();
            }
            return new BenchmarkReport(
                    true,
                    raw[0],
                    raw[1] >= 0.5,
                    (int) Math.round(raw[2]),
                    (float) raw[3],
                    (float) raw[4],
                    (float) raw[5],
                    (float) raw[6]);
        } catch (Throwable t) {
            return BenchmarkReport.unavailable();
        }
    }

    private static native String nativeGetVersion();
    private static native boolean nativeIsVulkanLoaderPresent();
    private static native GpuCapabilities nativeProbeGpuCapabilities();
    private static native float[] nativeComputeFsr1Constants(
            int inViewportW, int inViewportH, int inTextureW, int inTextureH,
            int outW, int outH, float sharpnessStops);
    private static native float[] nativeComputeCasConstants(
            int inW, int inH, int outW, int outH, float sharpness);
    private static native long nativeInitPipeline(
            int algorithmId, int backendPreference,
            int srcW, int srcH, int dstW, int dstH,
            float sharpness, boolean denoise, boolean enableFp16, String cacheDir);
    private static native int nativeProcessHardwareBuffer(
            long handle, Object inputBuffer, Object outputBuffer, long timestampNs);
    private static native boolean nativeUpdateConfig(
            long handle, int algorithmId,
            int srcW, int srcH, int dstW, int dstH,
            float sharpness, boolean denoise, boolean enableFp16);
    private static native NativePipelineStats nativeGetPipelineStats(long handle);
    private static native void nativeReleasePipeline(long handle);
    private static native double[] nativeRunReferenceBenchmark(
            int algorithmId, int srcW, int srcH, int dstW, int dstH, float sharpness);
}
