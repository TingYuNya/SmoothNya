package com.hzlock.coloros.nativegfx;

/**
 * Null-safe, crash-safe JNI bridge for SmoothNya's independent clean-room optical-flow frame
 * generation native engine (3-level Gaussian luma pyramid + SAD block-matching + Lucas-Kanade
 * sub-pixel refinement + forward-backward occlusion + 256-bin histogram SCD + 8x8 FNV-1a dedup).
 *
 * <p>Strictly GPL-3.0 clean-room (zero {@code Lossless.dll} or proprietary shaders) and never
 * labels simple linear alpha-blending as motion-compensated frame generation.
 */
public final class NativeFrameGenBridge {

    public static final int MIN_FRAME_DIM = 8;
    public static final int MAX_FRAME_DIM = 4096;
    public static final int MIN_BLOCK_SIZE = 2;
    public static final int MAX_BLOCK_SIZE = 16;
    public static final int MIN_SEARCH_RADIUS = 1;
    public static final int MAX_SEARCH_RADIUS = 16;
    public static final float MIN_ALPHA = 0.05f;
    public static final float MAX_ALPHA = 0.95f;

    public static final int STATUS_OK = 0;
    public static final int STATUS_ERR_INVALID_ARGS = -1;
    public static final int STATUS_ERR_EXEC_FAILED = -4;
    public static final int STATUS_ERR_NATIVE_UNAVAILABLE = -5;

    private static final long FNV_OFFSET_BASIS_64 = 0xcbf29ce484222325L;
    private static final long FNV_PRIME_64 = 0x100000001b3L;

    public static final class SynthesisReport {
        public final boolean nativeExecuted;
        public final int statusCode;
        public final boolean synthesized;
        public final boolean sceneCutDetected;
        public final boolean duplicateFrameDetected;
        public final double occlusionRatio;
        public final double histogramDistance;
        public final double meanFrameDiff;
        public final double meanFlowMagnitude;
        public final double elapsedMs;
        public final boolean isSimpleLinearBlend;
        public final String reason;

        public SynthesisReport(
                boolean nativeExecuted,
                int statusCode,
                boolean synthesized,
                boolean sceneCutDetected,
                boolean duplicateFrameDetected,
                double occlusionRatio,
                double histogramDistance,
                double meanFrameDiff,
                double meanFlowMagnitude,
                double elapsedMs,
                String reason) {
            this.nativeExecuted = nativeExecuted;
            this.statusCode = statusCode;
            this.synthesized = synthesized;
            this.sceneCutDetected = sceneCutDetected;
            this.duplicateFrameDetected = duplicateFrameDetected;
            this.occlusionRatio = clamp01Double(occlusionRatio);
            this.histogramDistance = clamp01Double(histogramDistance);
            this.meanFrameDiff = clamp01Double(meanFrameDiff);
            this.meanFlowMagnitude = Math.max(0.0, Double.isFinite(meanFlowMagnitude) ? meanFlowMagnitude : 0.0);
            this.elapsedMs = Math.max(0.0, Double.isFinite(elapsedMs) ? elapsedMs : 0.0);
            this.isSimpleLinearBlend = false;
            this.reason = reason != null ? reason : "";
        }

        public static SynthesisReport unavailable(int statusCode, String reason) {
            return new SynthesisReport(
                    false, statusCode, false, false, false,
                    0.0, 0.0, 0.0, 0.0, 0.0, reason);
        }
    }

    public static final class OpticalFlowGpuDescriptorMetadata {
        public final boolean subgroupSizeAgnostic;
        public final boolean maliWave16Safe;
        public final boolean requiresVulkanMemoryModel;
        public final int workgroupSizeX;
        public final int workgroupSizeY;
        public final int maxSubgroupsPerWorkgroup;
        public final String nativeDescriptorSummary;

        public OpticalFlowGpuDescriptorMetadata(String nativeDescriptorSummary) {
            this.subgroupSizeAgnostic = true;
            this.maliWave16Safe = true;
            this.requiresVulkanMemoryModel = false;
            this.workgroupSizeX = 8;
            this.workgroupSizeY = 8;
            this.maxSubgroupsPerWorkgroup = 8;
            this.nativeDescriptorSummary = nativeDescriptorSummary != null
                    ? nativeDescriptorSummary
                    : "subgroupSizeAgnostic=true;maliWave16Safe=true;requiresVulkanMemoryModel=false;wg=8x8;maxWaves=8";
        }
    }

    private NativeFrameGenBridge() {}

    public static boolean isNativeLoaded() {
        return NativeGfxBridge.isNativeLoaded();
    }

    public static int clampDimension(int dim) {
        if (dim < MIN_FRAME_DIM) {
            return MIN_FRAME_DIM;
        }
        return Math.min(dim, MAX_FRAME_DIM);
    }

    public static int clampBlockSize(int blockSize) {
        return Math.max(MIN_BLOCK_SIZE, Math.min(MAX_BLOCK_SIZE, blockSize));
    }

    public static int clampSearchRadius(int searchRadius) {
        return Math.max(MIN_SEARCH_RADIUS, Math.min(MAX_SEARCH_RADIUS, searchRadius));
    }

    public static float clampAlpha(float alpha) {
        if (!Float.isFinite(alpha)) {
            return 0.5f;
        }
        return Math.max(MIN_ALPHA, Math.min(MAX_ALPHA, alpha));
    }

    public static float clampSceneCutThreshold(float threshold) {
        if (!Float.isFinite(threshold)) {
            return 0.35f;
        }
        return Math.max(0.05f, Math.min(1.0f, threshold));
    }

    public static float clampDuplicateDiffThreshold(float threshold) {
        if (!Float.isFinite(threshold)) {
            return 0.004f;
        }
        return Math.max(0.0f, Math.min(0.1f, threshold));
    }

    public static float clampOcclusionThreshold(float threshold) {
        if (!Float.isFinite(threshold)) {
            return 1.5f;
        }
        return Math.max(0.25f, Math.min(8.0f, threshold));
    }

    public static long createSession(
            int width,
            int height,
            int blockSize,
            int searchRadius,
            float sceneCutThreshold,
            float duplicateDiffThreshold,
            float occlusionThreshold) {
        if (!isNativeLoaded()) {
            return 0L;
        }
        try {
            return nativeCreateSession(
                    clampDimension(width),
                    clampDimension(height),
                    clampBlockSize(blockSize),
                    clampSearchRadius(searchRadius),
                    clampSceneCutThreshold(sceneCutThreshold),
                    clampDuplicateDiffThreshold(duplicateDiffThreshold),
                    clampOcclusionThreshold(occlusionThreshold));
        } catch (Throwable t) {
            return 0L;
        }
    }

    public static SynthesisReport synthesizeIntermediateRgba8(
            long handle,
            byte[] prevRgba,
            byte[] currRgba,
            byte[] outRgba,
            int width,
            int height,
            float alpha) {
        if (!isNativeLoaded()) {
            return SynthesisReport.unavailable(
                    STATUS_ERR_NATIVE_UNAVAILABLE, "native_library_unavailable");
        }
        if (handle == 0L || prevRgba == null || currRgba == null || outRgba == null
                || width < MIN_FRAME_DIM || height < MIN_FRAME_DIM
                || width > MAX_FRAME_DIM || height > MAX_FRAME_DIM) {
            return SynthesisReport.unavailable(STATUS_ERR_INVALID_ARGS, "invalid_arguments");
        }
        long expectedBytes = (long) width * (long) height * 4L;
        if (prevRgba.length < expectedBytes
                || currRgba.length < expectedBytes
                || outRgba.length < expectedBytes) {
            return SynthesisReport.unavailable(STATUS_ERR_INVALID_ARGS, "buffer_too_small");
        }

        try {
            double[] raw = nativeSynthesizeIntermediateRgba8(
                    handle, prevRgba, currRgba, outRgba, width, height, clampAlpha(alpha));
            if (raw == null || raw.length < 10) {
                return SynthesisReport.unavailable(STATUS_ERR_EXEC_FAILED, "native_synthesis_null");
            }
            int code = (int) Math.round(raw[0]);
            boolean synthesized = raw[1] >= 0.5;
            boolean scd = raw[2] >= 0.5;
            boolean dup = raw[3] >= 0.5;
            // Enforce anti-linear-blend invariant unconditionally.
            boolean linearBlendFlag = raw[9] >= 0.5;
            if (linearBlendFlag) {
                return SynthesisReport.unavailable(
                        STATUS_ERR_EXEC_FAILED, "rejected_simple_linear_blend");
            }
            String reason;
            if (code != STATUS_OK) {
                reason = "native_synthesis_failed";
            } else if (scd) {
                reason = "scene_cut_bypass";
            } else if (dup) {
                reason = "duplicate_frame_bypass";
            } else if (synthesized) {
                reason = "motion_compensated_synthesized";
            } else {
                reason = "bypass";
            }
            return new SynthesisReport(
                    true,
                    code,
                    synthesized,
                    scd,
                    dup,
                    raw[4],
                    raw[5],
                    raw[6],
                    raw[7],
                    raw[8],
                    reason);
        } catch (Throwable t) {
            return SynthesisReport.unavailable(
                    STATUS_ERR_EXEC_FAILED, "synthesis_exception:" + t.getMessage());
        }
    }

    public static long computeLumaSignature(byte[] rgba, int width, int height) {
        if (rgba == null || width <= 0 || height <= 0) {
            return 0L;
        }
        long expected = (long) width * (long) height * 4L;
        if (rgba.length < expected) {
            return 0L;
        }
        if (isNativeLoaded()) {
            try {
                return nativeComputeLumaSignature(rgba, width, height);
            } catch (Throwable ignored) {
                // Fall back to identical pure-Java FNV-1a signature.
            }
        }
        return computeLumaSignatureFallback(rgba, width, height);
    }

    /**
     * Exact pure-Java mirror of native 8x8 quantized luma FNV-1a 64-bit signature for host JVM
     * testing and fallback paths.
     */
    public static long computeLumaSignatureFallback(byte[] rgba, int width, int height) {
        if (rgba == null || width <= 0 || height <= 0
                || rgba.length < (long) width * (long) height * 4L) {
            return 0L;
        }
        long hash = FNV_OFFSET_BASIS_64;
        for (int gy = 0; gy < 8; gy++) {
            int py = Math.max(0, Math.min(height - 1, ((gy * 2 + 1) * height) / 16));
            for (int gx = 0; gx < 8; gx++) {
                int px = Math.max(0, Math.min(width - 1, ((gx * 2 + 1) * width) / 16));
                int idx = (py * width + px) * 4;
                int r = rgba[idx] & 0xFF;
                int g = rgba[idx + 1] & 0xFF;
                int b = rgba[idx + 2] & 0xFF;
                int luma = (77 * r + 150 * g + 29 * b) >>> 10;
                hash ^= (luma & 0x3FL);
                hash *= FNV_PRIME_64;
            }
        }
        return hash;
    }

    public static OpticalFlowGpuDescriptorMetadata getMaliSafeShaderMetadata() {
        if (isNativeLoaded()) {
            try {
                return new OpticalFlowGpuDescriptorMetadata(nativeGetMaliSafeShaderDescriptor());
            } catch (Throwable ignored) {
                // Fall back to static descriptor metadata.
            }
        }
        return new OpticalFlowGpuDescriptorMetadata(null);
    }

    public static void releaseSession(long handle) {
        if (!isNativeLoaded() || handle == 0L) {
            return;
        }
        try {
            nativeReleaseSession(handle);
        } catch (Throwable ignored) {
            // Safe native teardown.
        }
    }

    private static double clamp01Double(double v) {
        if (!Double.isFinite(v) || v < 0.0) {
            return 0.0;
        }
        return Math.min(1.0, v);
    }

    private static native long nativeCreateSession(
            int width,
            int height,
            int blockSize,
            int searchRadius,
            float sceneCutThreshold,
            float duplicateDiffThreshold,
            float occlusionThreshold);
    private static native double[] nativeSynthesizeIntermediateRgba8(
            long handle,
            byte[] prevRgba,
            byte[] currRgba,
            byte[] outRgba,
            int width,
            int height,
            float alpha);
    private static native long nativeComputeLumaSignature(byte[] rgba, int width, int height);
    private static native String nativeGetMaliSafeShaderDescriptor();
    private static native void nativeReleaseSession(long handle);
}
