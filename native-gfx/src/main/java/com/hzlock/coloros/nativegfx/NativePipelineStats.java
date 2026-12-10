package com.hzlock.coloros.nativegfx;

/**
 * Immutable runtime telemetry snapshot returned from the native Vulkan / OpenGL ES pipeline.
 */
public final class NativePipelineStats {

    public final GpuCapabilities.Backend activeBackend;
    public final boolean degradedToGles;
    public final long framesProcessed;
    public final long framesDropped;
    public final double lastFrameTimeMs;
    public final double avgFrameTimeMs;
    public final long ahbCacheHits;
    public final long ahbCacheMisses;
    public final int ahbCacheSize;
    public final boolean pipelineCacheLoaded;
    public final boolean glesShaderCompileOk;
    public final String lastError;

    public NativePipelineStats(
            GpuCapabilities.Backend activeBackend,
            boolean degradedToGles,
            long framesProcessed,
            long framesDropped,
            double lastFrameTimeMs,
            double avgFrameTimeMs,
            long ahbCacheHits,
            long ahbCacheMisses,
            int ahbCacheSize,
            boolean pipelineCacheLoaded,
            boolean glesShaderCompileOk,
            String lastError) {
        this.activeBackend = activeBackend != null ? activeBackend : GpuCapabilities.Backend.UNAVAILABLE;
        this.degradedToGles = degradedToGles;
        this.framesProcessed = Math.max(0L, framesProcessed);
        this.framesDropped = Math.max(0L, framesDropped);
        this.lastFrameTimeMs = Double.isFinite(lastFrameTimeMs) ? Math.max(0.0, lastFrameTimeMs) : 0.0;
        this.avgFrameTimeMs = Double.isFinite(avgFrameTimeMs) ? Math.max(0.0, avgFrameTimeMs) : 0.0;
        this.ahbCacheHits = Math.max(0L, ahbCacheHits);
        this.ahbCacheMisses = Math.max(0L, ahbCacheMisses);
        this.ahbCacheSize = Math.max(0, ahbCacheSize);
        this.pipelineCacheLoaded = pipelineCacheLoaded;
        this.glesShaderCompileOk = glesShaderCompileOk;
        this.lastError = lastError != null ? lastError : "";
    }

    public static NativePipelineStats unavailable(String reason) {
        return new NativePipelineStats(
                GpuCapabilities.Backend.UNAVAILABLE,
                false,
                0L,
                0L,
                0.0,
                0.0,
                0L,
                0L,
                0,
                false,
                false,
                reason != null ? reason : "");
    }

    public static NativePipelineStats fromNativeArrays(
            int[] ints, long[] longs, double[] doubles, boolean[] flags, String lastError) {
        if (ints == null || ints.length < 2 || longs == null || longs.length < 4
                || doubles == null || doubles.length < 2 || flags == null || flags.length < 3) {
            return unavailable("Malformed native stats payload");
        }
        return new NativePipelineStats(
                GpuCapabilities.Backend.fromCode(ints[0]),
                flags[0],
                longs[0],
                longs[1],
                doubles[0],
                doubles[1],
                longs[2],
                longs[3],
                ints[1],
                flags[1],
                flags[2],
                lastError);
    }

    public double getAhbCacheHitRate() {
        long total = ahbCacheHits + ahbCacheMisses;
        return total > 0L ? ((double) ahbCacheHits / (double) total) : 0.0;
    }
}
