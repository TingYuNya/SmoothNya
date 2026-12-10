package com.hzlock.coloros.core.superres;

/**
 * Ordered super-resolution execution paths (Tier A through Tier G) governing automatic selection
 * and graceful degradation.
 *
 * <p>Truthfulness invariant: {@link #SYSTEM_RESOLUTION_SCALE} (Tier F, e.g. {@code wm size} or
 * {@code cmd game --downscale}) is strictly distinguished from GPU / neural super-resolution and
 * must NEVER be labeled as FSR or AI Super-Resolution.
 */
public enum SrExecutionPath {

    VENDOR_HARDWARE_SR(
            "A",
            0,
            false,
            true,
            false,
            "Vendor Hardware Super-Resolution"),
    MEDIAPROJECTION_AHB_VULKAN(
            "B",
            1,
            true,
            true,
            false,
            "MediaProjection Zero-Copy AHB + Vulkan Compute"),
    MEDIAPROJECTION_GLES(
            "C",
            2,
            true,
            true,
            false,
            "MediaProjection + OpenGL ES Fallback"),
    LIGHTWEIGHT_NEURAL_SR(
            "D",
            3,
            true,
            true,
            false,
            "Benchmark-Gated Lightweight Neural SR (NCNN/Vulkan FP16)"),
    BASIC_GPU_SCALE_SHARPEN(
            "E",
            4,
            true,
            true,
            false,
            "Basic GPU Spatial Scale & Sharpen"),
    SYSTEM_RESOLUTION_SCALE(
            "F",
            5,
            false,
            false,
            true,
            "System Resolution Scaling (Not FSR / Not AI Super-Resolution)"),
    NATIVE_BYPASS(
            "G",
            6,
            false,
            false,
            false,
            "Native Bypass (Direct Pass-Through)");

    private final String tierCode;
    private final int priorityOrder;
    private final boolean requiresMediaProjection;
    private final boolean realSuperResolution;
    private final boolean systemResolutionScaling;
    private final String honestLabel;

    SrExecutionPath(
            String tierCode,
            int priorityOrder,
            boolean requiresMediaProjection,
            boolean realSuperResolution,
            boolean systemResolutionScaling,
            String honestLabel) {
        this.tierCode = tierCode;
        this.priorityOrder = priorityOrder;
        this.requiresMediaProjection = requiresMediaProjection;
        this.realSuperResolution = realSuperResolution;
        this.systemResolutionScaling = systemResolutionScaling;
        this.honestLabel = honestLabel;
    }

    public String getTierCode() {
        return tierCode;
    }

    public int getPriorityOrder() {
        return priorityOrder;
    }

    public boolean requiresMediaProjection() {
        return requiresMediaProjection;
    }

    /**
     * Returns {@code true} only for paths that execute actual hardware, GPU shader, or neural
     * super-resolution/sharpening. Always {@code false} for {@link #SYSTEM_RESOLUTION_SCALE} and
     * {@link #NATIVE_BYPASS}.
     */
    public boolean isRealSuperResolution() {
        return realSuperResolution;
    }

    /**
     * Returns {@code true} only for {@link #SYSTEM_RESOLUTION_SCALE} ({@code wm size} /
     * {@code cmd game --downscale}), which must never be presented to users as FSR or AI SR.
     */
    public boolean isSystemResolutionScaling() {
        return systemResolutionScaling;
    }

    public String getHonestLabel() {
        return honestLabel;
    }
}
