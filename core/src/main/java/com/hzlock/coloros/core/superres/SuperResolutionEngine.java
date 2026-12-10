package com.hzlock.coloros.core.superres;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Rootless, Shizuku-free real-time super-resolution pipeline orchestrator decoupling:
 * {@link FrameCaptureSource} -> {@link GpuProcessingBackend} -> {@link PresentationSink}.
 *
 * <p>Core architectural invariants:
 * <ul>
 *   <li><strong>Path Cascade (A -> G)</strong>: {@code VENDOR_HARDWARE_SR ->
 *       MEDIAPROJECTION_AHB_VULKAN -> MEDIAPROJECTION_GLES -> LIGHTWEIGHT_NEURAL_SR (benchmark-gated)
 *       -> BASIC_GPU_SCALE_SHARPEN -> SYSTEM_RESOLUTION_SCALE (honestly labeled, optional) ->
 *       NATIVE_BYPASS}.</li>
 *   <li><strong>Truthfulness</strong>: {@link #isTrueFsr2Or3Supported()} is strictly {@code false};
 *       {@link SrExecutionPath#SYSTEM_RESOLUTION_SCALE} is never labeled as FSR or AI SR.</li>
 *   <li><strong>Platform Security</strong>: Never bypasses {@code FLAG_SECURE}/DRM (pauses to
 *       {@link SrState#PAUSED_SECURE_CONTENT}) and never disables Android 12+ untrusted touch
 *       protection or SELinux.</li>
 *   <li><strong>Self-Capture Safety</strong>: Uses {@link SelfCaptureLoopDetector} to detect both
 *       same-display full-overlay collisions and 8x8 FNV-1a perceptual recursion loops, auto-pausing
 *       to {@link SrState#PAUSED_FEEDBACK_LOOP} and switching to a safe fallback presentation mode.</li>
 *   <li><strong>Performance Protection</strong>: Automatically steps down algorithm complexity on
 *       sustained frame-time budget overruns ({@code ANIME4K -> AMD_FSR1 -> AMD_CAS -> BILINEAR ->
 *       NATIVE_BYPASS}).</li>
 * </ul>
 */
public final class SuperResolutionEngine {

    public static final int DEFAULT_BUDGET_OVERRUN_WINDOW_FRAMES = 3;
    public static final int DEFAULT_SECURE_FRAME_PAUSE_THRESHOLD = 3;

    public interface StateListener {
        void onStateChanged(SrState previousState, SrState newState, SrTelemetry telemetry);
    }

    private final FrameCaptureSource captureSource;
    private final PresentationSink presentationSink;
    private final GpuProcessingBackend vendorHardwareBackend;
    private final GpuProcessingBackend vulkanBackend;
    private final GpuProcessingBackend glesBackend;
    private final GpuProcessingBackend neuralBackend;
    private final GpuProcessingBackend systemScaleBackend;
    private final SelfCaptureLoopDetector loopDetector;
    private final int budgetOverrunWindowFrames;
    private final int secureFramePauseThreshold;
    private final LongSupplier nanoClock;
    private final StateListener stateListener;

    private final Object lock = new Object();

    private SrConfig activeConfig;
    private SrState state = SrState.IDLE;
    private SrExecutionPath activePath = SrExecutionPath.NATIVE_BYPASS;
    private SrAlgorithm activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
    private SrPresentationMode activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
    private GpuProcessingBackend activeGpuBackend;
    private String activeBackendName = "none";

    private final EnumSet<GpuProcessingBackend.BackendType> brokenBackends =
            EnumSet.noneOf(GpuProcessingBackend.BackendType.class);

    private boolean singleAppCaptureActive = false;
    private boolean feedbackLoopDetected = false;
    private boolean secureContentBlocked = false;
    private int downgradeCount = 0;
    private long droppedFrames = 0L;
    private double captureFps = 0.0;
    private double processTimeMs = 0.0;
    private double presentFps = 0.0;
    private long lastCaptureTimestampNs = 0L;
    private long lastPresentTimestampNs = 0L;
    private int consecutiveOverBudgetFrames = 0;
    private int consecutiveZeroSecureFrames = 0;
    private String lastStatusReason = "idle";

    private SuperResolutionEngine(Builder builder) {
        this.captureSource = builder.captureSource;
        this.presentationSink = builder.presentationSink != null
                ? builder.presentationSink
                : new NoOpBypassPresentationSink();
        this.vendorHardwareBackend = builder.vendorHardwareBackend;
        this.vulkanBackend = builder.vulkanBackend;
        this.glesBackend = builder.glesBackend;
        this.neuralBackend = builder.neuralBackend;
        this.systemScaleBackend = builder.systemScaleBackend;
        this.loopDetector = builder.loopDetector != null
                ? builder.loopDetector
                : new SelfCaptureLoopDetector();
        this.budgetOverrunWindowFrames = Math.max(1, builder.budgetOverrunWindowFrames);
        this.secureFramePauseThreshold = Math.max(1, builder.secureFramePauseThreshold);
        this.nanoClock = builder.nanoClock != null ? builder.nanoClock : System::nanoTime;
        this.stateListener = builder.stateListener;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Strictly truthful capability guard: ALWAYS {@code false}.
     *
     * <p>External Android screen capture does not receive game-engine depth buffers, per-pixel
     * motion vectors, or camera jitter required by AMD FSR 2 / FSR 3.
     */
    public boolean isTrueFsr2Or3Supported() {
        return false;
    }

    /**
     * Strictly truthful guard: system-level resolution scaling ({@code wm size} /
     * {@code cmd game --downscale}) is NEVER considered or labeled as FSR or AI super-resolution.
     */
    public static boolean isSystemResolutionScaleConsideredSuperResolution() {
        return false;
    }

    public String getHonestCapabilitySummary() {
        return "Spatial GPU super-resolution (FSR 1.0 EASU+RCAS, CAS, Anime4K) and optional "
                + "benchmark-gated lightweight neural SR (NCNN). FSR 2/3 temporal upscaling is "
                + "NOT supported (no game depth/motion vectors). FLAG_SECURE/DRM is never bypassed, "
                + "Android 12+ untrusted touch protection is strictly enforced, and system resolution "
                + "scaling is never labeled as FSR or AI SR.";
    }

    public SrState getState() {
        synchronized (lock) {
            return state;
        }
    }

    public SrTelemetry getTelemetry() {
        synchronized (lock) {
            return buildTelemetryLocked();
        }
    }

    public SrConfig getActiveConfig() {
        synchronized (lock) {
            return activeConfig;
        }
    }

    /**
     * Starts a super-resolution session with automatic path selection and fallback cascade.
     */
    public SrTelemetry start(SrConfig config) {
        Objects.requireNonNull(config, "config");

        boolean shouldStartCapture = false;
        FrameCaptureSource.CaptureSessionConfig captureConfig = null;
        FrameCaptureSource.CaptureListener captureListener = null;

        synchronized (lock) {
            teardownResourcesLocked(true);
            resetSessionCountersLocked();
            this.activeConfig = config;
            this.activePresentationMode = config.getPresentationMode();
            this.loopDetector.reset();

            // Explicit native bypass request
            if (config.getAlgorithm() == SrAlgorithm.NATIVE_BYPASS
                    || config.getPresentationMode() == SrPresentationMode.NATIVE_BYPASS) {
                this.activePath = SrExecutionPath.NATIVE_BYPASS;
                this.activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
                this.activeBackendName = "none";
                this.activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
                this.lastStatusReason = "native_bypass_requested";
                transitionStateLocked(SrState.RUNNING);
                return buildTelemetryLocked();
            }

            // Select and initialize best path along A -> B -> C -> D -> E -> F -> G
            BackendSelection selection = selectAndInitializeBackendLocked(
                    config, config.getAlgorithm(), brokenBackends);
            applySelectionLocked(selection);

            // Non-MediaProjection paths (Vendor Hardware, System Resolution Scale, Native Bypass)
            if (!activePath.requiresMediaProjection()) {
                if (activePath == SrExecutionPath.NATIVE_BYPASS) {
                    this.activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
                    transitionStateLocked(SrState.DEGRADED);
                } else if (activePath == SrExecutionPath.SYSTEM_RESOLUTION_SCALE) {
                    this.activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
                    transitionStateLocked(SrState.DEGRADED);
                } else {
                    transitionStateLocked(downgradeCount > 0 ? SrState.DEGRADED : SrState.RUNNING);
                }
                return buildTelemetryLocked();
            }

            // Capture-backed paths (B, C, D, E) require an available FrameCaptureSource
            if (captureSource == null || !captureSource.isAvailable()) {
                releaseActiveGpuBackendLocked();
                fallbackAfterCaptureUnavailableLocked("capture_source_unavailable");
                return buildTelemetryLocked();
            }

            // Enter AWAITING_CONSENT before launching capture consent flow
            this.lastStatusReason = "awaiting_mediaprojection_consent";
            transitionStateLocked(SrState.AWAITING_CONSENT);
            shouldStartCapture = true;
            captureConfig = FrameCaptureSource.CaptureSessionConfig.fromSrConfig(config);
            captureListener = new EngineCaptureListener();
        }

        if (shouldStartCapture) {
            captureSource.startCapture(captureConfig, captureListener);
        }

        synchronized (lock) {
            return buildTelemetryLocked();
        }
    }

    /**
     * Processes a single captured frame through:
     * <ol>
     *   <li>{@code FLAG_SECURE} / DRM all-zero frame guard</li>
     *   <li>{@link SelfCaptureLoopDetector} perceptual oscillation / Droste recursion guard</li>
     *   <li>Active {@link GpuProcessingBackend} execution (with automatic runtime fallback on
     *       shader compile failure or GPU device loss)</li>
     *   <li>Automatic algorithm complexity step-down on sustained frame-time budget overrun</li>
     *   <li>{@link PresentationSink} presentation</li>
     * </ol>
     * Always releases {@code frame} in a {@code finally} block.
     */
    public SrTelemetry processFrame(FrameCaptureSource.CaptureFrame frame) {
        Objects.requireNonNull(frame, "frame");
        try {
            synchronized (lock) {
                if (activeConfig == null || state == SrState.IDLE
                        || state == SrState.STOPPED || state == SrState.ERROR
                        || state == SrState.AWAITING_CONSENT) {
                    droppedFrames++;
                    return buildTelemetryLocked();
                }

                if (state == SrState.PAUSED_FEEDBACK_LOOP) {
                    droppedFrames++;
                    return buildTelemetryLocked();
                }

                long nowNs = frame.getTimestampNs() > 0L ? frame.getTimestampNs() : nanoClock.getAsLong();
                updateCaptureFpsLocked(nowNs);

                // 1. Strict FLAG_SECURE / DRM blank-frame detection
                if (checkAndHandleSecureFrameLocked(frame)) {
                    droppedFrames++;
                    return buildTelemetryLocked();
                }

                // If we were paused for secure content and received a genuine non-black frame, resume!
                if (state == SrState.PAUSED_SECURE_CONTENT) {
                    secureContentBlocked = false;
                    lastStatusReason = "secure_content_cleared_resuming";
                    transitionStateLocked(downgradeCount > 0 ? SrState.DEGRADED : SrState.RUNNING);
                }

                // Native bypass or non-GPU path needs no GPU shader work
                if (activePath == SrExecutionPath.NATIVE_BYPASS
                        || activeAlgorithm == SrAlgorithm.NATIVE_BYPASS
                        || activeGpuBackend == null) {
                    return buildTelemetryLocked();
                }

                // 2. Self-capture perceptual feedback loop check (8x8 luma FNV-1a)
                if (checkAndHandlePerceptualLoopLocked(frame)) {
                    droppedFrames++;
                    return buildTelemetryLocked();
                }

                // 3. Execute active GPU / neural processing backend
                GpuProcessingBackend.ProcessResult gpuResult = executeWithRuntimeFallbackLocked(frame);
                if (gpuResult == null || !gpuResult.isSuccess()) {
                    droppedFrames++;
                    return buildTelemetryLocked();
                }

                // Record real measured GPU processing time
                double measuredMs = gpuResult.getProcessTimeMs();
                processTimeMs = processTimeMs <= 0.0
                        ? measuredMs
                        : (0.35 * measuredMs + 0.65 * processTimeMs);

                // 4. Present processed output frame
                PresentationSink.PresentationResult presentResult = presentationSink.presentFrame(
                        gpuResult.getOutputFrameHandle(),
                        gpuResult.getOutputWidth() > 0 ? gpuResult.getOutputWidth() : activeConfig.getOutputWidth(),
                        gpuResult.getOutputHeight() > 0 ? gpuResult.getOutputHeight() : activeConfig.getOutputHeight(),
                        nowNs);
                if (presentResult != null && presentResult.isPresented()) {
                    updatePresentFpsLocked(nowNs);
                } else {
                    droppedFrames++;
                    lastStatusReason = "present_failed: "
                            + (presentResult != null ? presentResult.getErrorReason() : "null_result");
                }

                // 5. Evaluate frame-time budget & perform automatic algorithm complexity step-down
                if (activeConfig.isAutoPerformanceAdjust()) {
                    evaluatePerformanceBudgetLocked(measuredMs);
                }

                return buildTelemetryLocked();
            }
        } finally {
            frame.release();
        }
    }

    /**
     * Resumes from {@link SrState#PAUSED_FEEDBACK_LOOP} after switching to a safe non-colliding
     * presentation mode (e.g. {@link SrPresentationMode#FLOATING_PREVIEW} or
     * {@link SrPresentationMode#EXTERNAL_DISPLAY}).
     */
    public SrTelemetry resumeWithSafePresentationMode(
            SrPresentationMode safeMode,
            int targetDisplayId) {
        Objects.requireNonNull(safeMode, "safeMode");
        synchronized (lock) {
            if (state != SrState.PAUSED_FEEDBACK_LOOP || activeConfig == null) {
                return buildTelemetryLocked();
            }

            boolean opaqueFull = (safeMode == SrPresentationMode.NON_INTERACTIVE_VIDEO);
            SelfCaptureLoopDetector.LoopDetectionResult check = loopDetector.checkDisplayCollision(
                    activeConfig.getCaptureDisplayId(),
                    targetDisplayId,
                    safeMode,
                    singleAppCaptureActive,
                    presentationSink.isOverlayExcludedFromCapture(),
                    opaqueFull,
                    presentationSink.hasExternalDisplay());
            if (check.isLoopDetected()) {
                lastStatusReason = "unsafe_resume_rejected: " + check.getDiagnosticReason();
                return buildTelemetryLocked();
            }

            if (safeMode == SrPresentationMode.NATIVE_BYPASS) {
                presentationSink.hideAndRelease();
                releaseActiveGpuBackendLocked();
                activePath = SrExecutionPath.NATIVE_BYPASS;
                activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
                activeBackendName = "none";
                activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
                feedbackLoopDetected = false;
                loopDetector.reset();
                lastStatusReason = "resumed_in_native_bypass";
                transitionStateLocked(SrState.DEGRADED);
                return buildTelemetryLocked();
            }

            presentationSink.switchMode(safeMode, targetDisplayId);
            activeConfig = activeConfig.toBuilder()
                    .presentationMode(safeMode)
                    .presentDisplayId(targetDisplayId)
                    .build();
            activePresentationMode = safeMode;
            feedbackLoopDetected = false;
            loopDetector.reset();
            lastStatusReason = "resumed_safe_mode:" + safeMode;
            transitionStateLocked(downgradeCount > 0 ? SrState.DEGRADED : SrState.RUNNING);
            return buildTelemetryLocked();
        }
    }

    /**
     * Cleanly stops capture, GPU processing, and presentation, releasing all resources.
     */
    public SrTelemetry stop() {
        synchronized (lock) {
            teardownResourcesLocked(true);
            activeConfig = null;
            activePath = SrExecutionPath.NATIVE_BYPASS;
            activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
            activeBackendName = "none";
            activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
            lastStatusReason = "stopped";
            transitionStateLocked(SrState.STOPPED);
            return buildTelemetryLocked();
        }
    }

    private BackendSelection selectAndInitializeBackendLocked(
            SrConfig config,
            SrAlgorithm requestedAlg,
            EnumSet<GpuProcessingBackend.BackendType> excludedTypes) {

        SrAlgorithm workingAlg = requestedAlg;

        // Tier A: Vendor Hardware SR (when available, not neural-specific)
        if (vendorHardwareBackend != null
                && !excludedTypes.contains(GpuProcessingBackend.BackendType.VENDOR_HARDWARE)
                && !workingAlg.requiresNeuralRuntime()) {
            GpuProcessingBackend.BackendCapabilities caps = vendorHardwareBackend.probeCapabilities();
            if (caps != null && caps.isAvailable() && caps.supportsAlgorithm(workingAlg)) {
                GpuProcessingBackend.InitResult init = vendorHardwareBackend.initialize(config, workingAlg);
                if (init != null && init.isSuccess()) {
                    return new BackendSelection(
                            SrExecutionPath.VENDOR_HARDWARE_SR,
                            workingAlg,
                            vendorHardwareBackend,
                            init.getActiveBackendName(),
                            "vendor_hardware_sr_active");
                }
                downgradeCount++;
                lastStatusReason = "vendor_hw_init_failed: "
                        + (init != null ? init.getErrorReason() : "null_result");
                if (init == null || !init.isShaderCompileFailure()) {
                    excludedTypes.add(GpuProcessingBackend.BackendType.VENDOR_HARDWARE);
                }
            }
        }

        // Tier D: Benchmark-Gated Lightweight Neural SR (only when a neural algorithm is requested)
        if (workingAlg.requiresNeuralRuntime()) {
            BackendSelection neuralSelection = tryInitializeNeuralBackendLocked(config, workingAlg, excludedTypes);
            if (neuralSelection != null) {
                return neuralSelection;
            }
            // Neural rejected by benchmark gate or unavailable -> step down to spatial Anime4K on Vulkan/GLES
            workingAlg = SrAlgorithm.ANIME4K;
        }

        // Tier B: MediaProjection Zero-Copy AHB + Vulkan Compute
        if (vulkanBackend != null
                && !excludedTypes.contains(GpuProcessingBackend.BackendType.VULKAN_COMPUTE)) {
            GpuProcessingBackend.BackendCapabilities caps = vulkanBackend.probeCapabilities();
            if (caps != null && caps.isAvailable() && caps.supportsAlgorithm(workingAlg)) {
                GpuProcessingBackend.InitResult init = vulkanBackend.initialize(config, workingAlg);
                if (init != null && init.isSuccess()) {
                    SrExecutionPath path = (downgradeCount > 0
                            && workingAlg.isBasicScaleOrSharpen()
                            && workingAlg != config.getAlgorithm())
                            ? SrExecutionPath.BASIC_GPU_SCALE_SHARPEN
                            : SrExecutionPath.MEDIAPROJECTION_AHB_VULKAN;
                    return new BackendSelection(
                            path,
                            workingAlg,
                            vulkanBackend,
                            init.getActiveBackendName(),
                            (path == SrExecutionPath.BASIC_GPU_SCALE_SHARPEN
                                    ? "basic_gpu_scale_sharpen_fallback:"
                                    : "vulkan_ahb_sr_active:") + workingAlg);
                }
                downgradeCount++;
                lastStatusReason = "vulkan_init_failed(" + workingAlg + "): "
                        + (init != null ? init.getErrorReason() : "null_result");
                if (init == null || !init.isShaderCompileFailure()) {
                    excludedTypes.add(GpuProcessingBackend.BackendType.VULKAN_COMPUTE);
                }
            } else if (caps != null && !caps.isAvailable()) {
                excludedTypes.add(GpuProcessingBackend.BackendType.VULKAN_COMPUTE);
                downgradeCount++;
                lastStatusReason = "vulkan_unavailable_falling_back_to_gles";
            }
        }

        // Tier C: MediaProjection + OpenGL ES Fallback
        if (glesBackend != null
                && !excludedTypes.contains(GpuProcessingBackend.BackendType.OPENGLES)) {
            GpuProcessingBackend.BackendCapabilities caps = glesBackend.probeCapabilities();
            if (caps != null && caps.isAvailable() && caps.supportsAlgorithm(workingAlg)) {
                GpuProcessingBackend.InitResult init = glesBackend.initialize(config, workingAlg);
                if (init != null && init.isSuccess()) {
                    SrExecutionPath path = (downgradeCount > 0
                            && workingAlg.isBasicScaleOrSharpen()
                            && workingAlg != config.getAlgorithm())
                            ? SrExecutionPath.BASIC_GPU_SCALE_SHARPEN
                            : SrExecutionPath.MEDIAPROJECTION_GLES;
                    return new BackendSelection(
                            path,
                            workingAlg,
                            glesBackend,
                            init.getActiveBackendName(),
                            (path == SrExecutionPath.BASIC_GPU_SCALE_SHARPEN
                                    ? "basic_gpu_scale_sharpen_fallback:"
                                    : "gles_fallback_active:") + workingAlg);
                }
                downgradeCount++;
                lastStatusReason = "gles_init_failed(" + workingAlg + "): "
                        + (init != null ? init.getErrorReason() : "null_result");
                if (init == null || !init.isShaderCompileFailure()) {
                    excludedTypes.add(GpuProcessingBackend.BackendType.OPENGLES);
                }
            } else if (caps != null && !caps.isAvailable()) {
                excludedTypes.add(GpuProcessingBackend.BackendType.OPENGLES);
            }
        }

        // Tier E: Basic GPU Scale & Sharpen (AMD_CAS -> BILINEAR) across surviving GPU backends
        SrAlgorithm[] basicCandidates = (workingAlg == SrAlgorithm.BILINEAR)
                ? new SrAlgorithm[]{SrAlgorithm.BILINEAR}
                : new SrAlgorithm[]{SrAlgorithm.AMD_CAS, SrAlgorithm.BILINEAR};
        GpuProcessingBackend[] gpuCandidates = new GpuProcessingBackend[]{vulkanBackend, glesBackend};
        GpuProcessingBackend.BackendType[] gpuTypes = new GpuProcessingBackend.BackendType[]{
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                GpuProcessingBackend.BackendType.OPENGLES
        };

        for (SrAlgorithm basicAlg : basicCandidates) {
            for (int i = 0; i < gpuCandidates.length; i++) {
                GpuProcessingBackend candidate = gpuCandidates[i];
                if (candidate == null || excludedTypes.contains(gpuTypes[i])) {
                    continue;
                }
                GpuProcessingBackend.BackendCapabilities caps = candidate.probeCapabilities();
                if (caps == null || !caps.isAvailable() || !caps.supportsAlgorithm(basicAlg)) {
                    continue;
                }
                GpuProcessingBackend.InitResult init = candidate.initialize(config, basicAlg);
                if (init != null && init.isSuccess()) {
                    return new BackendSelection(
                            SrExecutionPath.BASIC_GPU_SCALE_SHARPEN,
                            basicAlg,
                            candidate,
                            init.getActiveBackendName(),
                            "basic_gpu_scale_sharpen_fallback:" + basicAlg);
                }
                downgradeCount++;
                lastStatusReason = "basic_gpu_init_failed(" + basicAlg + "): "
                        + (init != null ? init.getErrorReason() : "null_result");
            }
        }

        // Tier F: Optional System Resolution Scaling — NEVER labeled as FSR or AI SR!
        if (config.isAllowSystemResolutionScaleFallback()
                && systemScaleBackend != null
                && !excludedTypes.contains(GpuProcessingBackend.BackendType.SYSTEM_RESOLUTION_SCALE)) {
            GpuProcessingBackend.BackendCapabilities caps = systemScaleBackend.probeCapabilities();
            if (caps != null && caps.isAvailable()) {
                GpuProcessingBackend.InitResult init =
                        systemScaleBackend.initialize(config, SrAlgorithm.NATIVE_BYPASS);
                if (init != null && init.isSuccess()) {
                    downgradeCount++;
                    return new BackendSelection(
                            SrExecutionPath.SYSTEM_RESOLUTION_SCALE,
                            SrAlgorithm.NATIVE_BYPASS,
                            systemScaleBackend,
                            init.getActiveBackendName(),
                            "system_resolution_scale_fallback_not_fsr_not_ai_sr");
                }
            }
        }

        // Tier G: Safe Native Bypass
        downgradeCount++;
        return new BackendSelection(
                SrExecutionPath.NATIVE_BYPASS,
                SrAlgorithm.NATIVE_BYPASS,
                null,
                "none",
                "fallback_to_native_bypass: " + lastStatusReason);
    }

    private BackendSelection tryInitializeNeuralBackendLocked(
            SrConfig config,
            SrAlgorithm neuralAlg,
            EnumSet<GpuProcessingBackend.BackendType> excludedTypes) {
        if (neuralBackend == null
                || excludedTypes.contains(GpuProcessingBackend.BackendType.NEURAL_NCNN)) {
            downgradeCount++;
            lastStatusReason = "neural_runtime_unavailable:" + neuralAlg;
            return null;
        }
        GpuProcessingBackend.BackendCapabilities caps = neuralBackend.probeCapabilities();
        if (caps == null || !caps.isAvailable() || !caps.supportsNeuralRuntime()
                || !caps.supportsAlgorithm(neuralAlg)) {
            downgradeCount++;
            lastStatusReason = "neural_backend_unsupported:" + neuralAlg;
            return null;
        }

        // Strict benchmark gate: refuse neural SR if device benchmark exceeds frame budget!
        if (config.isEnableNeuralBenchmarkGate()) {
            double benchMs = neuralBackend.benchmarkAlgorithmMs(
                    neuralAlg,
                    config.getInputWidth(),
                    config.getInputHeight(),
                    config.getOutputWidth(),
                    config.getOutputHeight());
            if (!Double.isFinite(benchMs)
                    || benchMs <= 0.0
                    || benchMs > config.getTargetFrameTimeBudgetMs()) {
                downgradeCount++;
                lastStatusReason = String.format(
                        Locale.US,
                        "neural_benchmark_gate_rejected:%s measured=%.2fms budget=%.2fms",
                        neuralAlg,
                        Double.isFinite(benchMs) ? benchMs : -1.0,
                        config.getTargetFrameTimeBudgetMs());
                return null;
            }
        }

        GpuProcessingBackend.InitResult init = neuralBackend.initialize(config, neuralAlg);
        if (init != null && init.isSuccess()) {
            return new BackendSelection(
                    SrExecutionPath.LIGHTWEIGHT_NEURAL_SR,
                    neuralAlg,
                    neuralBackend,
                    init.getActiveBackendName(),
                    "neural_sr_benchmark_approved:" + neuralAlg);
        }

        downgradeCount++;
        lastStatusReason = "neural_init_failed(" + neuralAlg + "): "
                + (init != null ? init.getErrorReason() : "null_result");
        excludedTypes.add(GpuProcessingBackend.BackendType.NEURAL_NCNN);
        return null;
    }

    private GpuProcessingBackend.ProcessResult executeWithRuntimeFallbackLocked(
            FrameCaptureSource.CaptureFrame frame) {
        int maxCascadeAttempts = 5;
        for (int attempt = 0; attempt < maxCascadeAttempts; attempt++) {
            if (activeGpuBackend == null || activePath == SrExecutionPath.NATIVE_BYPASS) {
                return null;
            }
            GpuProcessingBackend.ProcessResult result =
                    activeGpuBackend.processFrame(frame, activeConfig, activeAlgorithm);
            if (result != null && result.isSuccess()) {
                return result;
            }

            // Runtime GPU/shader failure -> release failing backend and cascade cleanly!
            String err = result != null ? result.getErrorReason() : "null_process_result";
            boolean shaderErr = result != null && result.isShaderError();
            GpuProcessingBackend.BackendCapabilities failedCaps = activeGpuBackend.probeCapabilities();
            GpuProcessingBackend.BackendType failedType = failedCaps != null
                    ? failedCaps.getBackendType()
                    : GpuProcessingBackend.BackendType.NONE;

            releaseActiveGpuBackendLocked();
            downgradeCount++;

            if (!shaderErr) {
                // Device lost or fatal backend failure -> mark this backend type broken
                brokenBackends.add(failedType);
            }

            SrAlgorithm nextAlg = activeAlgorithm;
            if (shaderErr) {
                // If Vulkan shader failed, first try GLES with the same algorithm before stepping down
                if (failedType == GpuProcessingBackend.BackendType.VULKAN_COMPUTE
                        && glesBackend != null
                        && !brokenBackends.contains(GpuProcessingBackend.BackendType.OPENGLES)) {
                    EnumSet<GpuProcessingBackend.BackendType> skipVulkanOnce =
                            EnumSet.copyOf(brokenBackends);
                    skipVulkanOnce.add(GpuProcessingBackend.BackendType.VULKAN_COMPUTE);
                    BackendSelection glesFallback = selectAndInitializeBackendLocked(
                            activeConfig, activeAlgorithm, skipVulkanOnce);
                    applySelectionLocked(glesFallback);
                    lastStatusReason = "runtime_shader_fallback(" + err + ")->" + activePath + ":" + activeAlgorithm;
                    transitionStateLocked(SrState.DEGRADED);
                    continue;
                }
                // Otherwise step down algorithm complexity and re-select
                nextAlg = activeAlgorithm.stepDown(false);
            }

            if (nextAlg == SrAlgorithm.NATIVE_BYPASS) {
                enterNativeBypassDegradedLocked("runtime_failure_exhausted:" + err);
                return null;
            }

            BackendSelection fallback = selectAndInitializeBackendLocked(
                    activeConfig, nextAlg, brokenBackends);
            applySelectionLocked(fallback);
            lastStatusReason = "runtime_gpu_fallback(" + err + ")->" + activePath + ":" + activeAlgorithm;
            transitionStateLocked(SrState.DEGRADED);

            if (activePath == SrExecutionPath.NATIVE_BYPASS
                    || activePath == SrExecutionPath.SYSTEM_RESOLUTION_SCALE) {
                return null;
            }
        }

        enterNativeBypassDegradedLocked("runtime_fallback_limit_reached");
        return null;
    }

    private void evaluatePerformanceBudgetLocked(double frameProcessMs) {
        if (activeConfig == null || activeAlgorithm == SrAlgorithm.NATIVE_BYPASS) {
            return;
        }
        double budgetMs = activeConfig.getTargetFrameTimeBudgetMs();
        if (frameProcessMs > budgetMs) {
            consecutiveOverBudgetFrames++;
            if (consecutiveOverBudgetFrames >= budgetOverrunWindowFrames) {
                consecutiveOverBudgetFrames = 0;
                stepDownAlgorithmComplexityLocked(frameProcessMs, budgetMs);
            }
        } else {
            consecutiveOverBudgetFrames = 0;
        }
    }

    private void stepDownAlgorithmComplexityLocked(double measuredMs, double budgetMs) {
        SrAlgorithm previous = activeAlgorithm;
        SrAlgorithm next = previous.stepDown(true);
        if (next == previous) {
            return;
        }

        downgradeCount++;
        if (next == SrAlgorithm.NATIVE_BYPASS) {
            enterNativeBypassDegradedLocked(String.format(
                    Locale.US,
                    "budget_overrun_stepdown:%s->NATIVE_BYPASS (%.2fms > %.2fms)",
                    previous, measuredMs, budgetMs));
            return;
        }

        // Stepping from neural -> spatial requires switching off neural backend to Vulkan/GLES
        if (previous.requiresNeuralRuntime() && !next.requiresNeuralRuntime()) {
            releaseActiveGpuBackendLocked();
            BackendSelection spatial = selectAndInitializeBackendLocked(
                    activeConfig, next, brokenBackends);
            applySelectionLocked(spatial);
            lastStatusReason = String.format(
                    Locale.US,
                    "budget_overrun_stepdown:%s->%s (%.2fms > %.2fms)",
                    previous, activeAlgorithm, measuredMs, budgetMs);
            transitionStateLocked(SrState.DEGRADED);
            return;
        }

        // Try in-place reconfigure on current backend first
        if (activeGpuBackend != null) {
            GpuProcessingBackend.InitResult reconf =
                    activeGpuBackend.reconfigureAlgorithm(next, activeConfig.getSharpness());
            if (reconf != null && reconf.isSuccess()) {
                activeAlgorithm = next;
                if (next.isBasicScaleOrSharpen() && activePath != SrExecutionPath.VENDOR_HARDWARE_SR) {
                    activePath = SrExecutionPath.BASIC_GPU_SCALE_SHARPEN;
                }
                lastStatusReason = String.format(
                        Locale.US,
                        "budget_overrun_stepdown:%s->%s (%.2fms > %.2fms)",
                        previous, next, measuredMs, budgetMs);
                transitionStateLocked(SrState.DEGRADED);
                return;
            }
        }

        // Fallback to full backend re-selection for the stepped-down algorithm
        releaseActiveGpuBackendLocked();
        BackendSelection fallback = selectAndInitializeBackendLocked(
                activeConfig, next, brokenBackends);
        applySelectionLocked(fallback);
        lastStatusReason = String.format(
                Locale.US,
                "budget_overrun_reselect:%s->%s (%.2fms > %.2fms)",
                previous, activeAlgorithm, measuredMs, budgetMs);
        transitionStateLocked(SrState.DEGRADED);
    }

    private boolean checkAndHandleSecureFrameLocked(FrameCaptureSource.CaptureFrame frame) {
        boolean isZero = frame.isSecureBlackFrame();
        if (!isZero && frame.getRgbaSampleBytes() != null) {
            isZero = MediaProjectionCaptureController.isAllZeroSecureFrame(
                    frame.getRgbaSampleBytes(),
                    frame.getWidth(),
                    frame.getHeight(),
                    frame.getRowStride(),
                    frame.getPixelStride());
        } else if (!isZero && frame.getLumaGrid64() != null) {
            isZero = MediaProjectionCaptureController.isAllZeroSecureFrame(frame.getLumaGrid64());
        }

        if (isZero) {
            consecutiveZeroSecureFrames++;
            if (frame.isSecureBlackFrame() || consecutiveZeroSecureFrames >= secureFramePauseThreshold) {
                secureContentBlocked = true;
                lastStatusReason = "flag_secure_drm_zero_frame_detected: pausing presentation";
                transitionStateLocked(SrState.PAUSED_SECURE_CONTENT);
                return true;
            }
            return true;
        }

        consecutiveZeroSecureFrames = 0;
        return false;
    }

    private boolean checkAndHandlePerceptualLoopLocked(FrameCaptureSource.CaptureFrame frame) {
        SelfCaptureLoopDetector.LoopDetectionResult result = null;
        if (frame.getLumaGrid64() != null) {
            result = loopDetector.analyzeLumaGrid(
                    frame.getLumaGrid64(),
                    activePresentationMode,
                    presentationSink.hasExternalDisplay());
        } else if (frame.getRgbaSampleBytes() != null) {
            result = loopDetector.analyzeRgbaFrame(
                    frame.getRgbaSampleBytes(),
                    frame.getWidth(),
                    frame.getHeight(),
                    frame.getRowStride(),
                    frame.getPixelStride(),
                    activePresentationMode,
                    presentationSink.hasExternalDisplay());
        }

        if (result != null && result.isLoopDetected()) {
            triggerFeedbackLoopPauseLocked(result);
            return true;
        }
        return false;
    }

    private void triggerFeedbackLoopPauseLocked(SelfCaptureLoopDetector.LoopDetectionResult result) {
        feedbackLoopDetected = true;
        SrPresentationMode fallbackMode = result.getRecommendedFallbackMode();
        if (fallbackMode == SrPresentationMode.NATIVE_BYPASS) {
            presentationSink.hideAndRelease();
        } else {
            int fallbackDisplayId = (fallbackMode == SrPresentationMode.EXTERNAL_DISPLAY)
                    ? Math.max(1, presentationSink.getActiveDisplayId())
                    : activeConfig != null ? activeConfig.getPresentDisplayId() : 0;
            presentationSink.switchMode(fallbackMode, fallbackDisplayId);
        }
        activePresentationMode = fallbackMode;
        lastStatusReason = "feedback_loop_paused(" + result.getCause() + "): " + result.getDiagnosticReason();
        transitionStateLocked(SrState.PAUSED_FEEDBACK_LOOP);
    }

    private void fallbackAfterCaptureUnavailableLocked(String reason) {
        downgradeCount++;
        if (activeConfig != null
                && activeConfig.isAllowSystemResolutionScaleFallback()
                && systemScaleBackend != null
                && systemScaleBackend.probeCapabilities().isAvailable()) {
            GpuProcessingBackend.InitResult init =
                    systemScaleBackend.initialize(activeConfig, SrAlgorithm.NATIVE_BYPASS);
            if (init != null && init.isSuccess()) {
                activeGpuBackend = systemScaleBackend;
                activePath = SrExecutionPath.SYSTEM_RESOLUTION_SCALE;
                activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
                activeBackendName = init.getActiveBackendName();
                activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
                lastStatusReason = reason + " -> system_resolution_scale (not FSR/AI SR)";
                transitionStateLocked(SrState.DEGRADED);
                return;
            }
        }
        enterNativeBypassDegradedLocked(reason);
    }

    private void enterNativeBypassDegradedLocked(String reason) {
        releaseActiveGpuBackendLocked();
        presentationSink.hideAndRelease();
        activePath = SrExecutionPath.NATIVE_BYPASS;
        activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
        activeBackendName = "none";
        activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
        lastStatusReason = reason;
        transitionStateLocked(SrState.DEGRADED);
    }

    private void applySelectionLocked(BackendSelection selection) {
        this.activePath = selection.path;
        this.activeAlgorithm = selection.algorithm;
        this.activeGpuBackend = selection.backend;
        this.activeBackendName = selection.backendName;
        if (selection.reason != null && !selection.reason.isEmpty()) {
            this.lastStatusReason = selection.reason;
        }
    }

    private void releaseActiveGpuBackendLocked() {
        if (activeGpuBackend != null) {
            try {
                activeGpuBackend.release();
            } catch (Throwable ignored) {
                // Best-effort cleanup.
            }
            activeGpuBackend = null;
        }
    }

    private void teardownResourcesLocked(boolean stopCaptureSource) {
        if (stopCaptureSource && captureSource != null && captureSource.isCapturing()) {
            try {
                captureSource.stopCapture();
            } catch (Throwable ignored) {
                // Best-effort cleanup.
            }
        }
        releaseActiveGpuBackendLocked();
        try {
            presentationSink.hideAndRelease();
        } catch (Throwable ignored) {
            // Best-effort cleanup.
        }
        singleAppCaptureActive = false;
    }

    private void resetSessionCountersLocked() {
        brokenBackends.clear();
        singleAppCaptureActive = false;
        feedbackLoopDetected = false;
        secureContentBlocked = false;
        downgradeCount = 0;
        droppedFrames = 0L;
        captureFps = 0.0;
        processTimeMs = 0.0;
        presentFps = 0.0;
        lastCaptureTimestampNs = 0L;
        lastPresentTimestampNs = 0L;
        consecutiveOverBudgetFrames = 0;
        consecutiveZeroSecureFrames = 0;
    }

    private void updateCaptureFpsLocked(long timestampNs) {
        if (lastCaptureTimestampNs > 0L && timestampNs > lastCaptureTimestampNs) {
            double deltaSec = (timestampNs - lastCaptureTimestampNs) / 1_000_000_000.0;
            if (deltaSec > 0.0) {
                double instFps = 1.0 / deltaSec;
                captureFps = captureFps <= 0.0 ? instFps : (0.25 * instFps + 0.75 * captureFps);
            }
        }
        lastCaptureTimestampNs = timestampNs;
    }

    private void updatePresentFpsLocked(long timestampNs) {
        if (lastPresentTimestampNs > 0L && timestampNs > lastPresentTimestampNs) {
            double deltaSec = (timestampNs - lastPresentTimestampNs) / 1_000_000_000.0;
            if (deltaSec > 0.0) {
                double instFps = 1.0 / deltaSec;
                presentFps = presentFps <= 0.0 ? instFps : (0.25 * instFps + 0.75 * presentFps);
            }
        }
        lastPresentTimestampNs = timestampNs;
    }

    private void transitionStateLocked(SrState newState) {
        SrState previous = this.state;
        this.state = newState;
        if (stateListener != null && previous != newState) {
            stateListener.onStateChanged(previous, newState, buildTelemetryLocked());
        }
    }

    private SrTelemetry buildTelemetryLocked() {
        return SrTelemetry.builder()
                .state(state)
                .activePath(activePath)
                .activeAlgorithm(activeAlgorithm)
                .activeBackend(activeBackendName)
                .activePresentationMode(activePresentationMode)
                .captureFps(captureFps)
                .processTimeMs(processTimeMs)
                .presentFps(presentFps)
                .droppedFrames(droppedFrames)
                .feedbackLoopDetected(feedbackLoopDetected)
                .secureContentBlocked(secureContentBlocked)
                .downgradeCount(downgradeCount)
                .lastStatusReason(lastStatusReason)
                .build();
    }

    private final class EngineCaptureListener implements FrameCaptureSource.CaptureListener {
        @Override
        public void onConsentRequired(Object consentIntent) {
            synchronized (lock) {
                lastStatusReason = "mediaprojection_consent_dialog_pending";
                transitionStateLocked(SrState.AWAITING_CONSENT);
            }
        }

        @Override
        public void onConsentDenied(String reason) {
            synchronized (lock) {
                teardownResourcesLocked(false);
                activePath = SrExecutionPath.NATIVE_BYPASS;
                activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
                activeBackendName = "none";
                activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
                lastStatusReason = "consent_denied: " + (reason != null ? reason : "user_cancelled");
                transitionStateLocked(SrState.STOPPED);
            }
        }

        @Override
        public void onCaptureStarted(boolean singleAppCapture, int width, int height) {
            synchronized (lock) {
                if (activeConfig == null || state != SrState.AWAITING_CONSENT) {
                    return;
                }
                singleAppCaptureActive = singleAppCapture;
                loopDetector.reset();

                // Check static display-ID & full-screen overlay collision BEFORE presenting!
                int captureDisplayId = captureSource != null
                        ? captureSource.getCapturedDisplayId()
                        : activeConfig.getCaptureDisplayId();
                int presentDisplayId = activeConfig.getPresentDisplayId();
                boolean opaqueFull = (activeConfig.getPresentationMode() == SrPresentationMode.NON_INTERACTIVE_VIDEO)
                        || presentationSink.isOpaqueFullScreenActive();

                SelfCaptureLoopDetector.LoopDetectionResult collision =
                        loopDetector.checkDisplayCollision(
                                captureDisplayId,
                                presentDisplayId,
                                activeConfig.getPresentationMode(),
                                singleAppCapture,
                                presentationSink.isOverlayExcludedFromCapture(),
                                opaqueFull,
                                presentationSink.hasExternalDisplay());

                if (collision.isLoopDetected()) {
                    triggerFeedbackLoopPauseLocked(collision);
                    return;
                }

                // Open presentation sink cleanly now that consent & loop checks passed
                PresentationSink.PresentationConfig pConfig =
                        PresentationSink.PresentationConfig.fromSrConfig(activeConfig);
                boolean opened = presentationSink.open(pConfig);
                if (!opened) {
                    teardownResourcesLocked(true);
                    activePath = SrExecutionPath.NATIVE_BYPASS;
                    activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
                    activeBackendName = "none";
                    activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
                    lastStatusReason = "presentation_sink_open_failed";
                    transitionStateLocked(SrState.ERROR);
                    return;
                }

                activePresentationMode = activeConfig.getPresentationMode();
                lastStatusReason = "capture_active:" + activePath + ":" + activeAlgorithm
                        + (singleAppCapture ? ":single_app" : ":display");
                transitionStateLocked(downgradeCount > 0 ? SrState.DEGRADED : SrState.RUNNING);
            }
        }

        @Override
        public void onFrameAvailable(FrameCaptureSource.CaptureFrame frame) {
            processFrame(frame);
        }

        @Override
        public void onSecureContentDetected(String reason) {
            synchronized (lock) {
                secureContentBlocked = true;
                lastStatusReason = "flag_secure_drm_blocked: " + (reason != null ? reason : "secure_content");
                transitionStateLocked(SrState.PAUSED_SECURE_CONTENT);
            }
        }

        @Override
        public void onCapturedContentResized(int width, int height) {
            synchronized (lock) {
                if (activeConfig == null || width < 2 || height < 2) {
                    return;
                }
                loopDetector.reset();
                activeConfig = activeConfig.toBuilder()
                        .inputSize(width, height)
                        .build();
                lastStatusReason = "captured_content_resized:" + width + "x" + height;
            }
        }

        @Override
        public void onCapturedContentVisibilityChanged(boolean visible) {
            synchronized (lock) {
                lastStatusReason = visible
                        ? "captured_content_visible"
                        : "captured_content_obscured_or_hidden";
            }
        }

        @Override
        public void onCaptureStopped(String reason) {
            synchronized (lock) {
                teardownResourcesLocked(false);
                activePath = SrExecutionPath.NATIVE_BYPASS;
                activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
                activeBackendName = "none";
                activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
                lastStatusReason = "capture_stopped: " + (reason != null ? reason : "revoked");
                transitionStateLocked(SrState.STOPPED);
            }
        }

        @Override
        public void onCaptureError(String reason, Throwable cause) {
            synchronized (lock) {
                teardownResourcesLocked(false);
                activePath = SrExecutionPath.NATIVE_BYPASS;
                activeAlgorithm = SrAlgorithm.NATIVE_BYPASS;
                activeBackendName = "none";
                activePresentationMode = SrPresentationMode.NATIVE_BYPASS;
                lastStatusReason = "capture_error: " + (reason != null ? reason : "unknown");
                transitionStateLocked(SrState.ERROR);
            }
        }
    }

    private static final class BackendSelection {
        final SrExecutionPath path;
        final SrAlgorithm algorithm;
        final GpuProcessingBackend backend;
        final String backendName;
        final String reason;

        BackendSelection(
                SrExecutionPath path,
                SrAlgorithm algorithm,
                GpuProcessingBackend backend,
                String backendName,
                String reason) {
            this.path = path;
            this.algorithm = algorithm;
            this.backend = backend;
            this.backendName = backendName != null ? backendName : "none";
            this.reason = reason;
        }
    }

    private static final class NoOpBypassPresentationSink implements PresentationSink {
        @Override
        public boolean supportsMode(SrPresentationMode mode) {
            return mode == SrPresentationMode.NATIVE_BYPASS;
        }

        @Override
        public boolean hasExternalDisplay() {
            return false;
        }

        @Override
        public int getActiveDisplayId() {
            return 0;
        }

        @Override
        public boolean isOverlayExcludedFromCapture() {
            return false;
        }

        @Override
        public boolean isOpaqueFullScreenActive() {
            return false;
        }

        @Override
        public boolean open(PresentationConfig config) {
            return true;
        }

        @Override
        public PresentationResult presentFrame(Object outputFrameHandle, int width, int height, long timestampNs) {
            return PresentationResult.ok(0.0);
        }

        @Override
        public boolean switchMode(SrPresentationMode newMode, int targetDisplayId) {
            return true;
        }

        @Override
        public void hideAndRelease() {
            // No-op.
        }
    }

    public static final class Builder {
        private FrameCaptureSource captureSource;
        private PresentationSink presentationSink;
        private GpuProcessingBackend vendorHardwareBackend;
        private GpuProcessingBackend vulkanBackend;
        private GpuProcessingBackend glesBackend;
        private GpuProcessingBackend neuralBackend;
        private GpuProcessingBackend systemScaleBackend;
        private SelfCaptureLoopDetector loopDetector;
        private int budgetOverrunWindowFrames = DEFAULT_BUDGET_OVERRUN_WINDOW_FRAMES;
        private int secureFramePauseThreshold = DEFAULT_SECURE_FRAME_PAUSE_THRESHOLD;
        private LongSupplier nanoClock;
        private StateListener stateListener;

        public Builder captureSource(FrameCaptureSource captureSource) {
            this.captureSource = captureSource;
            return this;
        }

        public Builder presentationSink(PresentationSink presentationSink) {
            this.presentationSink = presentationSink;
            return this;
        }

        public Builder vendorHardwareBackend(GpuProcessingBackend vendorHardwareBackend) {
            this.vendorHardwareBackend = vendorHardwareBackend;
            return this;
        }

        public Builder vulkanBackend(GpuProcessingBackend vulkanBackend) {
            this.vulkanBackend = vulkanBackend;
            return this;
        }

        public Builder glesBackend(GpuProcessingBackend glesBackend) {
            this.glesBackend = glesBackend;
            return this;
        }

        public Builder neuralBackend(GpuProcessingBackend neuralBackend) {
            this.neuralBackend = neuralBackend;
            return this;
        }

        public Builder systemScaleBackend(GpuProcessingBackend systemScaleBackend) {
            this.systemScaleBackend = systemScaleBackend;
            return this;
        }

        public Builder loopDetector(SelfCaptureLoopDetector loopDetector) {
            this.loopDetector = loopDetector;
            return this;
        }

        public Builder budgetOverrunWindowFrames(int frames) {
            this.budgetOverrunWindowFrames = frames;
            return this;
        }

        public Builder secureFramePauseThreshold(int frames) {
            this.secureFramePauseThreshold = frames;
            return this;
        }

        public Builder nanoClock(LongSupplier nanoClock) {
            this.nanoClock = nanoClock;
            return this;
        }

        public Builder stateListener(StateListener stateListener) {
            this.stateListener = stateListener;
            return this;
        }

        public SuperResolutionEngine build() {
            return new SuperResolutionEngine(this);
        }
    }
}
