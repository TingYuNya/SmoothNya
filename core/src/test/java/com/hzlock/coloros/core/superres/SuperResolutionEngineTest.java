package com.hzlock.coloros.core.superres;

import android.app.Activity;
import android.content.Intent;
import android.hardware.HardwareBuffer;
import android.hardware.display.DisplayManager;
import android.view.Surface;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Unit tests for SmoothNya's rootless, Shizuku-free real-time Super-Resolution pipeline,
 * {@link MediaProjectionCaptureController}, {@link SelfCaptureLoopDetector}, and
 * {@link SuperResolutionEngine}.
 */
public class SuperResolutionEngineTest {

    // -------------------------------------------------------------------------
    // Test Doubles
    // -------------------------------------------------------------------------

    private static final class FakeCaptureSource implements FrameCaptureSource {
        boolean available = true;
        boolean singleAppSupported = true;
        boolean capturing = false;
        int capturedDisplayId = 0;
        boolean singleAppActive = false;
        CaptureListener listener;
        int startCount = 0;
        int stopCount = 0;

        @Override
        public boolean isAvailable() {
            return available;
        }

        @Override
        public boolean isSingleAppCaptureSupported() {
            return singleAppSupported;
        }

        @Override
        public boolean isCapturing() {
            return capturing;
        }

        @Override
        public int getCapturedDisplayId() {
            return capturedDisplayId;
        }

        @Override
        public boolean isSingleAppCaptureActive() {
            return singleAppActive;
        }

        @Override
        public void startCapture(CaptureSessionConfig config, CaptureListener listener) {
            this.startCount++;
            this.capturedDisplayId = config.getCaptureDisplayId();
            this.listener = listener;
            listener.onConsentRequired("fake_consent_intent");
        }

        void grantConsentAndStart(boolean singleApp, int width, int height) {
            this.capturing = true;
            this.singleAppActive = singleApp;
            listener.onCaptureStarted(singleApp, width, height);
        }

        void denyConsent(String reason) {
            this.capturing = false;
            listener.onConsentDenied(reason);
        }

        void emitFrame(CaptureFrame frame) {
            listener.onFrameAvailable(frame);
        }

        void simulateSystemRevoke(String reason) {
            this.capturing = false;
            listener.onCaptureStopped(reason);
        }

        @Override
        public void resizeCapture(int width, int height, int densityDpi) {
            // No-op in fake.
        }

        @Override
        public void stopCapture() {
            this.stopCount++;
            this.capturing = false;
        }
    }

    private static final class FakeGpuBackend implements GpuProcessingBackend {
        final BackendType type;
        final String name;
        boolean available = true;
        boolean supportsAhb = true;
        boolean supportsFp16 = true;
        boolean supportsNeural = false;
        double benchmarkMs = Double.POSITIVE_INFINITY;
        final EnumSet<SrAlgorithm> supportedAlgorithms = EnumSet.noneOf(SrAlgorithm.class);
        final EnumSet<SrAlgorithm> failInitShaderFor = EnumSet.noneOf(SrAlgorithm.class);
        final EnumSet<SrAlgorithm> failProcessShaderFor = EnumSet.noneOf(SrAlgorithm.class);
        boolean failDeviceInit = false;
        boolean failDeviceLostOnProcess = false;
        double simulatedProcessTimeMs = 4.2;

        int initCalls = 0;
        int reconfigureCalls = 0;
        int processCalls = 0;
        int releaseCalls = 0;
        final List<SrAlgorithm> reconfiguredHistory = new ArrayList<>();

        FakeGpuBackend(BackendType type, String name, SrAlgorithm... algs) {
            this.type = type;
            this.name = name;
            this.supportedAlgorithms.addAll(Arrays.asList(algs));
        }

        @Override
        public BackendCapabilities probeCapabilities() {
            BackendCapabilities.Builder b = BackendCapabilities.builder(type, name)
                    .available(available)
                    .supportsAhbZeroCopy(supportsAhb)
                    .supportsFp16(supportsFp16)
                    .supportsNeuralRuntime(supportsNeural)
                    .benchmarkedNeuralFrameMs(benchmarkMs);
            for (SrAlgorithm alg : supportedAlgorithms) {
                b.addAlgorithm(alg);
            }
            return b.build();
        }

        @Override
        public InitResult initialize(SrConfig config, SrAlgorithm activeAlgorithm) {
            initCalls++;
            if (failDeviceInit) {
                return InitResult.failed(name, "device_init_failed");
            }
            if (failInitShaderFor.contains(activeAlgorithm)) {
                return InitResult.shaderCompileFailed(name, "shader_compile_failed:" + activeAlgorithm);
            }
            if (!supportedAlgorithms.contains(activeAlgorithm) && type != BackendType.SYSTEM_RESOLUTION_SCALE) {
                return InitResult.shaderCompileFailed(name, "unsupported:" + activeAlgorithm);
            }
            return InitResult.ok(name);
        }

        @Override
        public InitResult reconfigureAlgorithm(SrAlgorithm algorithm, float sharpness) {
            reconfigureCalls++;
            reconfiguredHistory.add(algorithm);
            if (failInitShaderFor.contains(algorithm) || !supportedAlgorithms.contains(algorithm)) {
                return InitResult.shaderCompileFailed(name, "reconfigure_shader_failed:" + algorithm);
            }
            return InitResult.ok(name);
        }

        @Override
        public double benchmarkAlgorithmMs(
                SrAlgorithm algorithm, int inputWidth, int inputHeight, int outputWidth, int outputHeight) {
            return benchmarkMs;
        }

        @Override
        public ProcessResult processFrame(
                FrameCaptureSource.CaptureFrame inputFrame, SrConfig config, SrAlgorithm activeAlgorithm) {
            processCalls++;
            if (failDeviceLostOnProcess) {
                return ProcessResult.deviceLost("VK_ERROR_DEVICE_LOST");
            }
            if (failProcessShaderFor.contains(activeAlgorithm)) {
                return ProcessResult.shaderFailed("runtime_shader_compile_failed:" + activeAlgorithm);
            }
            return ProcessResult.ok(
                    "gpu_out_" + name + "_" + inputFrame.getFrameId(),
                    config.getOutputWidth(),
                    config.getOutputHeight(),
                    simulatedProcessTimeMs);
        }

        @Override
        public void release() {
            releaseCalls++;
        }
    }

    private static final class FakePresentationSink implements PresentationSink {
        boolean hasExternalDisplay = false;
        int activeDisplayId = 0;
        boolean excludedFromCapture = false;
        boolean opaqueFullScreen = false;
        boolean opened = false;
        int openCount = 0;
        int presentCount = 0;
        int hideAndReleaseCount = 0;
        SrPresentationMode activeMode = SrPresentationMode.NATIVE_BYPASS;
        final List<SrPresentationMode> switchedModes = new ArrayList<>();

        @Override
        public boolean supportsMode(SrPresentationMode mode) {
            return mode != SrPresentationMode.EXTERNAL_DISPLAY || hasExternalDisplay;
        }

        @Override
        public boolean hasExternalDisplay() {
            return hasExternalDisplay;
        }

        @Override
        public int getActiveDisplayId() {
            return activeDisplayId;
        }

        @Override
        public boolean isOverlayExcludedFromCapture() {
            return excludedFromCapture;
        }

        @Override
        public boolean isOpaqueFullScreenActive() {
            return opaqueFullScreen;
        }

        @Override
        public boolean open(PresentationConfig config) {
            openCount++;
            opened = true;
            activeMode = config.getMode();
            activeDisplayId = config.getTargetDisplayId();
            opaqueFullScreen = config.isOpaqueFullScreen();
            return true;
        }

        @Override
        public PresentationResult presentFrame(Object outputFrameHandle, int width, int height, long timestampNs) {
            presentCount++;
            return PresentationResult.ok(0.8);
        }

        @Override
        public boolean switchMode(SrPresentationMode newMode, int targetDisplayId) {
            activeMode = newMode;
            activeDisplayId = targetDisplayId;
            opaqueFullScreen = (newMode == SrPresentationMode.NON_INTERACTIVE_VIDEO);
            switchedModes.add(newMode);
            return true;
        }

        @Override
        public void hideAndRelease() {
            hideAndReleaseCount++;
            opened = false;
            opaqueFullScreen = false;
            activeMode = SrPresentationMode.NATIVE_BYPASS;
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static byte[] createSolidRgbaFrame(int width, int height, int r, int g, int b, int a) {
        byte[] buf = new byte[width * height * 4];
        for (int i = 0; i < buf.length; i += 4) {
            buf[i] = (byte) r;
            buf[i + 1] = (byte) g;
            buf[i + 2] = (byte) b;
            buf[i + 3] = (byte) a;
        }
        return buf;
    }

    private static int[] makePatternLumaGrid(int seed) {
        int[] grid = new int[64];
        for (int i = 0; i < 64; i++) {
            grid[i] = ((i * 7 + seed * 13) & 0x3F);
            if (grid[i] == 0) {
                grid[i] = 5;
            }
        }
        return grid;
    }

    // -------------------------------------------------------------------------
    // 1. Decoupled Lifecycle, Consent Denial & Sudden onStop() Recovery
    // -------------------------------------------------------------------------

    @Test
    public void testDecoupledPipelineLifecycleStartProcessFramesAndStop() {
        FakeCaptureSource capture = new FakeCaptureSource();
        FakeGpuBackend vulkan = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                "vulkan_1.3",
                SrAlgorithm.AMD_FSR1, SrAlgorithm.AMD_CAS, SrAlgorithm.BILINEAR);
        vulkan.simulatedProcessTimeMs = 5.5;
        FakePresentationSink sink = new FakePresentationSink();
        AtomicLong clockNs = new AtomicLong(1_000_000_000L);
        List<SrState> stateTransitions = new ArrayList<>();

        SuperResolutionEngine engine = SuperResolutionEngine.builder()
                .captureSource(capture)
                .vulkanBackend(vulkan)
                .presentationSink(sink)
                .nanoClock(clockNs::get)
                .stateListener((prev, next, tel) -> stateTransitions.add(next))
                .build();

        SrConfig config = SrConfig.builder()
                .algorithm(SrAlgorithm.AMD_FSR1)
                .preset(SrQualityPreset.QUALITY)
                .sharpness(0.6f)
                .outputSize(1920, 1080)
                .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                .targetFrameTimeBudgetMs(16.67)
                .build();

        // Start enters AWAITING_CONSENT without prematurely opening presentation overlay
        SrTelemetry awaiting = engine.start(config);
        assertEquals(SrState.AWAITING_CONSENT, awaiting.getState());
        assertEquals(SrExecutionPath.MEDIAPROJECTION_AHB_VULKAN, awaiting.getActivePath());
        assertEquals(SrAlgorithm.AMD_FSR1, awaiting.getActiveAlgorithm());
        assertEquals(0, sink.openCount);

        // User grants consent -> RUNNING and sink opens
        capture.grantConsentAndStart(true, config.getInputWidth(), config.getInputHeight());
        assertEquals(SrState.RUNNING, engine.getState());
        assertEquals(1, sink.openCount);

        // Pump 3 distinct frames at ~60 FPS (16.666ms apart) and verify frame leases are released
        AtomicInteger releasedFrames = new AtomicInteger(0);
        for (int i = 1; i <= 3; i++) {
            long ts = 1_000_000_000L + i * 16_666_667L;
            FrameCaptureSource.CaptureFrame frame = FrameCaptureSource.CaptureFrame.builder()
                    .frameId(i)
                    .timestampNs(ts)
                    .size(config.getInputWidth(), config.getInputHeight())
                    .singleAppCapture(true)
                    .lumaGrid64(makePatternLumaGrid(i * 11))
                    .releaseAction(releasedFrames::incrementAndGet)
                    .build();
            capture.emitFrame(frame);
            assertTrue("Frame lease must always be released after processing", frame.isReleased());
        }

        SrTelemetry running = engine.getTelemetry();
        assertEquals(SrState.RUNNING, running.getState());
        assertEquals(3, releasedFrames.get());
        assertEquals(3, vulkan.processCalls);
        assertEquals(3, sink.presentCount);
        assertEquals(0L, running.getDroppedFrames());
        assertTrue("Capture FPS should be ~60Hz", running.getCaptureFps() > 55.0 && running.getCaptureFps() < 65.0);
        assertTrue("Present FPS should be ~60Hz", running.getPresentFps() > 55.0 && running.getPresentFps() < 65.0);
        assertEquals(5.5, running.getProcessTimeMs(), 0.01);

        // Stop cleans up capture, GPU backend, and sink
        SrTelemetry stopped = engine.stop();
        assertEquals(SrState.STOPPED, stopped.getState());
        assertEquals(SrExecutionPath.NATIVE_BYPASS, stopped.getActivePath());
        assertEquals(SrAlgorithm.NATIVE_BYPASS, stopped.getActiveAlgorithm());
        assertEquals(1, capture.stopCount);
        assertTrue(vulkan.releaseCalls >= 1);
        assertTrue(sink.hideAndReleaseCount >= 1);
        assertEquals(Arrays.asList(SrState.AWAITING_CONSENT, SrState.RUNNING, SrState.STOPPED), stateTransitions);
    }

    @Test
    public void testMediaProjectionConsentDeniedAndSuddenCaptureOnStopRecovery() {
        FakeCaptureSource capture = new FakeCaptureSource();
        FakeGpuBackend vulkan = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                "vulkan_1.3",
                SrAlgorithm.AMD_FSR1);
        FakePresentationSink sink = new FakePresentationSink();

        SuperResolutionEngine engine = SuperResolutionEngine.builder()
                .captureSource(capture)
                .vulkanBackend(vulkan)
                .presentationSink(sink)
                .build();

        SrConfig config = SrConfig.builder()
                .algorithm(SrAlgorithm.AMD_FSR1)
                .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                .build();

        // 1. User denies consent
        engine.start(config);
        assertEquals(SrState.AWAITING_CONSENT, engine.getState());
        capture.denyConsent("user_clicked_cancel");

        SrTelemetry denied = engine.getTelemetry();
        assertEquals(SrState.STOPPED, denied.getState());
        assertEquals(SrExecutionPath.NATIVE_BYPASS, denied.getActivePath());
        assertEquals(SrAlgorithm.NATIVE_BYPASS, denied.getActiveAlgorithm());
        assertTrue(denied.getLastStatusReason().contains("consent_denied"));
        assertEquals(0, sink.openCount);
        assertTrue(vulkan.releaseCalls >= 1);

        // 2. Restart, grant consent, then simulate sudden system MediaProjection.Callback.onStop()
        int prevRelease = vulkan.releaseCalls;
        int prevSinkHide = sink.hideAndReleaseCount;
        engine.start(config);
        capture.grantConsentAndStart(true, 1280, 720);
        assertEquals(SrState.RUNNING, engine.getState());

        capture.simulateSystemRevoke("revoked_by_status_bar_stop");

        SrTelemetry revoked = engine.getTelemetry();
        assertEquals(SrState.STOPPED, revoked.getState());
        assertEquals(SrExecutionPath.NATIVE_BYPASS, revoked.getActivePath());
        assertEquals("none", revoked.getActiveBackend());
        assertTrue(revoked.getLastStatusReason().contains("capture_stopped"));
        assertTrue("GPU backend must be released on sudden onStop()", vulkan.releaseCalls > prevRelease);
        assertTrue("Presentation sink must hide/release on sudden onStop()", sink.hideAndReleaseCount > prevSinkHide);
    }

    @Test
    public void testMediaProjectionCaptureControllerEnforcesApi34AospLifecycleAndSecurityRules() {
        List<String> callOrder = new ArrayList<>();
        AtomicInteger capturedVdFlags = new AtomicInteger(-1);
        AtomicLong capturedUsageFlags = new AtomicLong(-1L);
        AtomicInteger createVdCount = new AtomicInteger(0);
        AtomicInteger resizeCount = new AtomicInteger(0);
        AtomicInteger setSurfaceCount = new AtomicInteger(0);
        AtomicInteger readerCloseCount = new AtomicInteger(0);
        AtomicBoolean singleAppConfigRequested = new AtomicBoolean(false);
        MediaProjectionCaptureController.ProjectionLifecycleCallback[] registeredCb =
                new MediaProjectionCaptureController.ProjectionLifecycleCallback[1];

        MediaProjectionCaptureController.PlatformBridge bridge =
                new MediaProjectionCaptureController.PlatformBridge() {
                    @Override
                    public Intent createScreenCaptureIntent(int apiLevel, boolean preferSingleAppCaptureApi34) {
                        callOrder.add("createScreenCaptureIntent:api=" + apiLevel);
                        singleAppConfigRequested.set(apiLevel >= 34 && preferSingleAppCaptureApi34);
                        return mock(Intent.class);
                    }

                    @Override
                    public MediaProjectionCaptureController.ProjectionHandle acquireMediaProjection(
                            int resultCode, Intent resultData) {
                        callOrder.add("getMediaProjection");
                        return new MediaProjectionCaptureController.ProjectionHandle() {
                            @Override
                            public void registerCallback(
                                    MediaProjectionCaptureController.ProjectionLifecycleCallback callback) {
                                callOrder.add("registerCallback");
                                registeredCb[0] = callback;
                            }

                            @Override
                            public void unregisterCallback(
                                    MediaProjectionCaptureController.ProjectionLifecycleCallback callback) {
                                callOrder.add("unregisterCallback");
                            }

                            @Override
                            public void stop() {
                                callOrder.add("projection.stop");
                            }
                        };
                    }

                    @Override
                    public MediaProjectionCaptureController.ImageReaderHandle createImageReader(
                            int apiLevel,
                            int width,
                            int height,
                            int format,
                            int maxImages,
                            long gpuUsageFlags,
                            Runnable onImageAvailable) {
                        callOrder.add("createImageReader:" + width + "x" + height);
                        capturedUsageFlags.set(gpuUsageFlags);
                        return new MediaProjectionCaptureController.ImageReaderHandle() {
                            @Override
                            public Surface getSurface() {
                                return mock(Surface.class);
                            }

                            @Override
                            public FrameCaptureSource.CaptureFrame acquireNextFrame(
                                    long frameId, int displayId, boolean singleAppCapture) {
                                return null;
                            }

                            @Override
                            public void close() {
                                readerCloseCount.incrementAndGet();
                            }
                        };
                    }

                    @Override
                    public MediaProjectionCaptureController.VirtualDisplayHandle createVirtualDisplay(
                            MediaProjectionCaptureController.ProjectionHandle projection,
                            String name,
                            int width,
                            int height,
                            int densityDpi,
                            int flags,
                            Surface surface) {
                        callOrder.add("createVirtualDisplay");
                        createVdCount.incrementAndGet();
                        capturedVdFlags.set(flags);
                        return new MediaProjectionCaptureController.VirtualDisplayHandle() {
                            @Override
                            public void resize(int w, int h, int dpi) {
                                resizeCount.incrementAndGet();
                            }

                            @Override
                            public void setSurface(Surface s) {
                                setSurfaceCount.incrementAndGet();
                            }

                            @Override
                            public void release() {
                                callOrder.add("virtualDisplay.release");
                            }
                        };
                    }
                };

        MediaProjectionCaptureController controller = new MediaProjectionCaptureController(34, bridge);
        List<String> events = new ArrayList<>();
        FrameCaptureSource.CaptureListener listener = new FrameCaptureSource.CaptureListener() {
            @Override public void onConsentRequired(Object consentIntent) { events.add("consent_required"); }
            @Override public void onConsentDenied(String reason) { events.add("consent_denied:" + reason); }
            @Override public void onCaptureStarted(boolean singleApp, int w, int h) { events.add("started:" + singleApp); }
            @Override public void onFrameAvailable(FrameCaptureSource.CaptureFrame frame) { events.add("frame"); }
            @Override public void onSecureContentDetected(String reason) { events.add("secure"); }
            @Override public void onCapturedContentResized(int w, int h) { events.add("resized:" + w + "x" + h); }
            @Override public void onCapturedContentVisibilityChanged(boolean v) { events.add("visible:" + v); }
            @Override public void onCaptureStopped(String reason) { events.add("stopped"); }
            @Override public void onCaptureError(String reason, Throwable cause) { events.add("error:" + reason); }
        };

        FrameCaptureSource.CaptureSessionConfig cfg =
                new FrameCaptureSource.CaptureSessionConfig(1280, 720, 320, 4, 0, true);
        controller.startCapture(cfg, listener);
        assertTrue(singleAppConfigRequested.get());

        // 1. Missing FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION MUST be rejected BEFORE getMediaProjection!
        controller.onConsentResult(Activity.RESULT_OK, mock(Intent.class), false, true);
        assertFalse(controller.isCapturing());
        assertFalse(callOrder.contains("getMediaProjection"));
        assertTrue(events.get(events.size() - 1).contains("FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION"));

        // 2. Now pass fgsStarted=true -> verify strict AOSP order & zero-copy flags & NO FLAG_SECURE!
        controller.onConsentResult(Activity.RESULT_OK, mock(Intent.class), true, true);
        assertTrue(controller.isCapturing());
        assertTrue(controller.isSingleAppCaptureActive());
        int idxGetMp = callOrder.indexOf("getMediaProjection");
        int idxRegCb = callOrder.indexOf("registerCallback");
        int idxCreateVd = callOrder.indexOf("createVirtualDisplay");
        assertTrue("getMediaProjection must happen before registerCallback", idxGetMp >= 0 && idxGetMp < idxRegCb);
        assertTrue("registerCallback MUST happen strictly before createVirtualDisplay (API 34+)", idxRegCb < idxCreateVd);

        // Zero-copy AHardwareBuffer usage: USAGE_GPU_SAMPLED_IMAGE with ZERO CPU flags!
        assertTrue(MediaProjectionCaptureController.isValidZeroCopyGpuUsage(capturedUsageFlags.get()));
        assertEquals(HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE, capturedUsageFlags.get());
        assertEquals(0L, capturedUsageFlags.get() & MediaProjectionCaptureController.PROHIBITED_CPU_USAGE_MASK);

        // Strict FLAG_SECURE policy: VIRTUAL_DISPLAY_FLAG_SECURE MUST NEVER be set!
        assertEquals(0, capturedVdFlags.get() & DisplayManager.VIRTUAL_DISPLAY_FLAG_SECURE);
        assertEquals(
                0,
                MediaProjectionCaptureController.sanitizeVirtualDisplayFlags(
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_SECURE | DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR)
                        & DisplayManager.VIRTUAL_DISPLAY_FLAG_SECURE);

        // 3. Reusing the same single-use API 34+ consent token MUST be refused cleanly
        controller.onConsentResult(Activity.RESULT_OK, mock(Intent.class), true, true);
        assertTrue(events.get(events.size() - 1).contains("single-use"));

        // 4. Dynamic onCapturedContentResize reuses existing VirtualDisplay without creating a 2nd one
        assertNotNull(registeredCb[0]);
        registeredCb[0].onCapturedContentResize(1440, 900);
        assertEquals(1, createVdCount.get());
        assertEquals(1, resizeCount.get());
        assertEquals(1, setSurfaceCount.get());
        assertEquals(1, readerCloseCount.get());
        assertTrue(events.contains("resized:1440x900"));

        // 5. Visibility callback + onStop revocation
        registeredCb[0].onCapturedContentVisibilityChanged(false);
        assertFalse(controller.isContentVisible());
        assertTrue(events.contains("visible:false"));

        registeredCb[0].onStop();
        assertFalse(controller.isCapturing());
        assertTrue(events.contains("stopped"));
        assertTrue(callOrder.contains("virtualDisplay.release"));
    }

    // -------------------------------------------------------------------------
    // 2. Vulkan Init Failure -> GLES -> Shader Failure -> Basic GPU -> Bypass
    // -------------------------------------------------------------------------

    @Test
    public void testVulkanInitFailureFallsBackToGlesAndShaderFailureFallsBackToBasicAndBypass() {
        FakeCaptureSource capture = new FakeCaptureSource();
        FakePresentationSink sink = new FakePresentationSink();

        // Case A: Vulkan device init fails -> automatic fallback to OpenGL ES (MEDIAPROJECTION_GLES)
        FakeGpuBackend brokenVulkan = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                "vulkan_broken",
                SrAlgorithm.AMD_FSR1, SrAlgorithm.AMD_CAS, SrAlgorithm.BILINEAR);
        brokenVulkan.failDeviceInit = true;

        FakeGpuBackend gles = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.OPENGLES,
                "gles_3.2",
                SrAlgorithm.AMD_FSR1, SrAlgorithm.AMD_CAS, SrAlgorithm.BILINEAR);

        SuperResolutionEngine engine = SuperResolutionEngine.builder()
                .captureSource(capture)
                .vulkanBackend(brokenVulkan)
                .glesBackend(gles)
                .presentationSink(sink)
                .build();

        SrConfig config = SrConfig.builder()
                .algorithm(SrAlgorithm.AMD_FSR1)
                .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                .build();

        engine.start(config);
        capture.grantConsentAndStart(true, 1280, 720);

        SrTelemetry afterGlesFallback = engine.getTelemetry();
        assertEquals(SrExecutionPath.MEDIAPROJECTION_GLES, afterGlesFallback.getActivePath());
        assertEquals(SrAlgorithm.AMD_FSR1, afterGlesFallback.getActiveAlgorithm());
        assertEquals("gles_3.2", afterGlesFallback.getActiveBackend());
        assertEquals(SrState.DEGRADED, afterGlesFallback.getState());
        assertTrue(afterGlesFallback.getDowngradeCount() >= 1);

        // Case B: Mid-stream GLES FSR1 shader compile error -> automatic fallback to BASIC_GPU_SCALE_SHARPEN (AMD_CAS)
        gles.failProcessShaderFor.add(SrAlgorithm.AMD_FSR1);
        gles.failInitShaderFor.add(SrAlgorithm.AMD_FSR1);

        FrameCaptureSource.CaptureFrame f1 = FrameCaptureSource.CaptureFrame.builder()
                .frameId(1).timestampNs(10_000_000L).size(1280, 720)
                .lumaGrid64(makePatternLumaGrid(1)).build();
        SrTelemetry afterBasicFallback = engine.processFrame(f1);
        assertEquals(SrExecutionPath.BASIC_GPU_SCALE_SHARPEN, afterBasicFallback.getActivePath());
        assertEquals(SrAlgorithm.AMD_CAS, afterBasicFallback.getActiveAlgorithm());
        assertEquals(SrState.DEGRADED, afterBasicFallback.getState());
        assertTrue(f1.isReleased());

        // Case C: Remaining basic GPU shaders fail too -> clean fallback to NATIVE_BYPASS (zero crash!)
        gles.failProcessShaderFor.add(SrAlgorithm.AMD_CAS);
        gles.failInitShaderFor.add(SrAlgorithm.AMD_CAS);
        gles.failInitShaderFor.add(SrAlgorithm.BILINEAR);

        FrameCaptureSource.CaptureFrame f2 = FrameCaptureSource.CaptureFrame.builder()
                .frameId(2).timestampNs(26_000_000L).size(1280, 720)
                .lumaGrid64(makePatternLumaGrid(2)).build();
        SrTelemetry afterBypass = engine.processFrame(f2);
        assertEquals(SrExecutionPath.NATIVE_BYPASS, afterBypass.getActivePath());
        assertEquals(SrAlgorithm.NATIVE_BYPASS, afterBypass.getActiveAlgorithm());
        assertEquals("none", afterBypass.getActiveBackend());
        assertEquals(SrState.DEGRADED, afterBypass.getState());
        assertTrue(f2.isReleased());
    }

    // -------------------------------------------------------------------------
    // 3. SelfCaptureLoopDetector: Static Collision & Perceptual Recursion
    // -------------------------------------------------------------------------

    @Test
    public void testSelfCaptureLoopDetectorSameDisplayOverlayCollisionAutoPausesAndRecommendsFallback() {
        FakeCaptureSource capture = new FakeCaptureSource();
        FakeGpuBackend vulkan = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                "vulkan_1.3",
                SrAlgorithm.AMD_FSR1);
        FakePresentationSink sink = new FakePresentationSink();
        sink.hasExternalDisplay = false;
        sink.excludedFromCapture = false;

        SuperResolutionEngine engine = SuperResolutionEngine.builder()
                .captureSource(capture)
                .vulkanBackend(vulkan)
                .presentationSink(sink)
                .build();

        // Full-viewport NON_INTERACTIVE_VIDEO on display 0 capturing display 0 WITHOUT single-app capture
        SrConfig collidingConfig = SrConfig.builder()
                .algorithm(SrAlgorithm.AMD_FSR1)
                .presentationMode(SrPresentationMode.NON_INTERACTIVE_VIDEO)
                .captureDisplayId(0)
                .presentDisplayId(0)
                .build();

        engine.start(collidingConfig);
        capture.grantConsentAndStart(false, 1280, 720);

        SrTelemetry paused = engine.getTelemetry();
        assertEquals(SrState.PAUSED_FEEDBACK_LOOP, paused.getState());
        assertTrue(paused.isFeedbackLoopDetected());
        assertEquals(SrPresentationMode.FLOATING_PREVIEW, paused.getActivePresentationMode());
        assertTrue(sink.switchedModes.contains(SrPresentationMode.FLOATING_PREVIEW));
        assertTrue(paused.getLastStatusReason().contains("SAME_DISPLAY_FULL_OVERLAY_COLLISION"));

        // Safe resume into FLOATING_PREVIEW clears feedback loop pause
        SrTelemetry resumed = engine.resumeWithSafePresentationMode(SrPresentationMode.FLOATING_PREVIEW, 0);
        assertEquals(SrState.RUNNING, resumed.getState());
        assertFalse(resumed.isFeedbackLoopDetected());
        assertEquals(SrPresentationMode.FLOATING_PREVIEW, resumed.getActivePresentationMode());

        // When external display IS available, static collision recommends EXTERNAL_DISPLAY
        SelfCaptureLoopDetector detector = new SelfCaptureLoopDetector();
        SelfCaptureLoopDetector.LoopDetectionResult extResult = detector.checkDisplayCollision(
                0, 0, SrPresentationMode.NON_INTERACTIVE_VIDEO, false, false, true, true);
        assertTrue(extResult.isLoopDetected());
        assertEquals(SrPresentationMode.EXTERNAL_DISPLAY, extResult.getRecommendedFallbackMode());

        // Single-app capture on API 34+ avoids structural same-display collision
        SelfCaptureLoopDetector.LoopDetectionResult singleAppSafe = detector.checkDisplayCollision(
                0, 0, SrPresentationMode.NON_INTERACTIVE_VIDEO, true, false, true, false);
        assertFalse(singleAppSafe.isLoopDetected());
    }

    @Test
    public void testSelfCaptureLoopDetectorPerceptualOscillationAndDrosteRecursionButNotStaticFrames() {
        SelfCaptureLoopDetector detector = new SelfCaptureLoopDetector();

        // 1. Static desktop frames (A -> A -> A -> A -> A -> A) MUST NOT trigger feedback loop!
        int[] staticGrid = makePatternLumaGrid(7);
        for (int i = 0; i < 8; i++) {
            SelfCaptureLoopDetector.LoopDetectionResult r = detector.analyzeLumaGrid(
                    staticGrid, SrPresentationMode.FLOATING_PREVIEW, false);
            assertFalse("Static idle frames must never be flagged as a loop", r.isLoopDetected());
        }

        // 2. Period-2 FNV-1a oscillation (A -> B -> A -> B -> A) in live engine -> PAUSED_FEEDBACK_LOOP!
        FakeCaptureSource capture = new FakeCaptureSource();
        FakeGpuBackend vulkan = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                "vulkan_1.3",
                SrAlgorithm.AMD_FSR1);
        FakePresentationSink sink = new FakePresentationSink();

        SuperResolutionEngine engine = SuperResolutionEngine.builder()
                .captureSource(capture)
                .vulkanBackend(vulkan)
                .presentationSink(sink)
                .loopDetector(new SelfCaptureLoopDetector())
                .build();

        SrConfig config = SrConfig.builder()
                .algorithm(SrAlgorithm.AMD_FSR1)
                .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                .build();

        engine.start(config);
        capture.grantConsentAndStart(true, 1280, 720);
        assertEquals(SrState.RUNNING, engine.getState());

        int[] gridA = makePatternLumaGrid(1);
        int[] gridB = makePatternLumaGrid(99);
        assertNotEquals(
                SelfCaptureLoopDetector.computeLumaGridSignature(gridA),
                SelfCaptureLoopDetector.computeLumaGridSignature(gridB));

        SrTelemetry latest = engine.getTelemetry();
        for (int i = 0; i < 6; i++) {
            int[] grid = (i % 2 == 0) ? gridA : gridB;
            FrameCaptureSource.CaptureFrame f = FrameCaptureSource.CaptureFrame.builder()
                    .frameId(i + 1)
                    .timestampNs((i + 1) * 16_000_000L)
                    .size(1280, 720)
                    .lumaGrid64(grid)
                    .build();
            latest = engine.processFrame(f);
            if (latest.getState() == SrState.PAUSED_FEEDBACK_LOOP) {
                break;
            }
        }

        assertEquals(SrState.PAUSED_FEEDBACK_LOOP, latest.getState());
        assertTrue(latest.isFeedbackLoopDetected());
        assertTrue(latest.getLastStatusReason().contains("SIGNATURE_OSCILLATION"));

        // 3. Droste hall-of-mirrors spatial recursion: inner 4x4 mirrors previous full-frame 4x4 thumbnail
        SelfCaptureLoopDetector drosteDetector = new SelfCaptureLoopDetector();
        int[] cur = new int[64];
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                cur[y * 8 + x] = ((x + y) % 2 == 0) ? 10 : 54;
            }
        }
        SelfCaptureLoopDetector.LoopDetectionResult drosteResult =
                drosteDetector.analyzeLumaGrid(cur, SrPresentationMode.NON_INTERACTIVE_VIDEO, false);
        assertFalse(drosteResult.isLoopDetected());

        for (int step = 1; step <= 4; step++) {
            int[] next = new int[64];
            // Change border each step so signature changes (not a static frame)
            Arrays.fill(next, (step * 9) % 50 + 5);
            // Embed previous frame's 2x2-downsampled 4x4 thumbnail into inner 4x4 (rows 2..5, cols 2..5)
            for (int ty = 0; ty < 4; ty++) {
                for (int tx = 0; tx < 4; tx++) {
                    int sy = ty * 2;
                    int sx = tx * 2;
                    int avg = (cur[sy * 8 + sx] + cur[sy * 8 + sx + 1]
                            + cur[(sy + 1) * 8 + sx] + cur[(sy + 1) * 8 + sx + 1] + 2) >> 2;
                    next[(ty + 2) * 8 + (tx + 2)] = avg;
                }
            }
            drosteResult = drosteDetector.analyzeLumaGrid(
                    next, SrPresentationMode.NON_INTERACTIVE_VIDEO, false);
            cur = next;
            if (drosteResult.isLoopDetected()) {
                break;
            }
        }
        assertTrue("Droste spatial recursion must be detected", drosteResult.isLoopDetected());
        assertEquals(SelfCaptureLoopDetector.LoopCause.SPATIAL_RECURSION_DROSTE, drosteResult.getCause());
        assertEquals(SrPresentationMode.FLOATING_PREVIEW, drosteResult.getRecommendedFallbackMode());
    }

    // -------------------------------------------------------------------------
    // 4. FLAG_SECURE / DRM Zero-Frame Detection -> PAUSED_SECURE_CONTENT
    // -------------------------------------------------------------------------

    @Test
    public void testFlagSecureDrmZeroFrameDetectionTransitionsToPausedSecureContentAndResumes() {
        // Static detector verifies both (0,0,0,0) and opaque-black (0,0,0,255) redaction
        byte[] allZeroRgba = createSolidRgbaFrame(32, 32, 0, 0, 0, 0);
        byte[] opaqueBlackRgba = createSolidRgbaFrame(32, 32, 0, 0, 0, 255);
        byte[] visibleContentRgba = createSolidRgbaFrame(32, 32, 120, 180, 90, 255);

        assertTrue(MediaProjectionCaptureController.isAllZeroSecureFrame(allZeroRgba, 32, 32, 32 * 4, 4));
        assertTrue(MediaProjectionCaptureController.isAllZeroSecureFrame(opaqueBlackRgba, 32, 32, 32 * 4, 4));
        assertFalse(MediaProjectionCaptureController.isAllZeroSecureFrame(visibleContentRgba, 32, 32, 32 * 4, 4));

        FakeCaptureSource capture = new FakeCaptureSource();
        FakeGpuBackend vulkan = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                "vulkan_1.3",
                SrAlgorithm.AMD_FSR1);
        FakePresentationSink sink = new FakePresentationSink();

        SuperResolutionEngine engine = SuperResolutionEngine.builder()
                .captureSource(capture)
                .vulkanBackend(vulkan)
                .presentationSink(sink)
                .secureFramePauseThreshold(2)
                .build();

        engine.start(SrConfig.builder()
                .algorithm(SrAlgorithm.AMD_FSR1)
                .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                .build());
        capture.grantConsentAndStart(true, 32, 32);

        // Two consecutive all-zero DRM frames -> PAUSED_SECURE_CONTENT, zero frames presented!
        for (int i = 1; i <= 2; i++) {
            FrameCaptureSource.CaptureFrame secureFrame = FrameCaptureSource.CaptureFrame.builder()
                    .frameId(i)
                    .timestampNs(i * 16_000_000L)
                    .size(32, 32)
                    .rgbaSampleBytes(allZeroRgba, 32 * 4, 4)
                    .build();
            engine.processFrame(secureFrame);
            assertTrue(secureFrame.isReleased());
        }

        SrTelemetry paused = engine.getTelemetry();
        assertEquals(SrState.PAUSED_SECURE_CONTENT, paused.getState());
        assertTrue(paused.isSecureContentBlocked());
        assertEquals(0, sink.presentCount);
        assertEquals(0, vulkan.processCalls);
        assertEquals(2L, paused.getDroppedFrames());

        // Normal non-DRM frame arrives -> cleanly resumes RUNNING and presents!
        FrameCaptureSource.CaptureFrame normalFrame = FrameCaptureSource.CaptureFrame.builder()
                .frameId(3)
                .timestampNs(48_000_000L)
                .size(32, 32)
                .rgbaSampleBytes(visibleContentRgba, 32 * 4, 4)
                .build();
        SrTelemetry resumed = engine.processFrame(normalFrame);
        assertEquals(SrState.RUNNING, resumed.getState());
        assertFalse(resumed.isSecureContentBlocked());
        assertEquals(1, sink.presentCount);
    }

    // -------------------------------------------------------------------------
    // 5. Performance Budget Overrun -> ANIME4K -> AMD_FSR1 -> AMD_CAS -> BILINEAR -> NATIVE_BYPASS
    // -------------------------------------------------------------------------

    @Test
    public void testPerformanceBudgetOverrunTriggersFullAlgorithmComplexityStepDownLadder() {
        FakeCaptureSource capture = new FakeCaptureSource();
        FakeGpuBackend vulkan = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                "vulkan_1.3",
                SrAlgorithm.ANIME4K,
                SrAlgorithm.AMD_FSR1,
                SrAlgorithm.AMD_CAS,
                SrAlgorithm.BILINEAR);
        // Simulate sustained GPU processing time exceeding 16.67ms budget
        vulkan.simulatedProcessTimeMs = 24.5;
        FakePresentationSink sink = new FakePresentationSink();

        SuperResolutionEngine engine = SuperResolutionEngine.builder()
                .captureSource(capture)
                .vulkanBackend(vulkan)
                .presentationSink(sink)
                .budgetOverrunWindowFrames(2)
                .build();

        SrConfig config = SrConfig.builder()
                .algorithm(SrAlgorithm.ANIME4K)
                .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                .autoPerformanceAdjust(true)
                .targetFrameTimeBudgetMs(16.67)
                .build();

        engine.start(config);
        capture.grantConsentAndStart(true, 1280, 720);
        assertEquals(SrAlgorithm.ANIME4K, engine.getTelemetry().getActiveAlgorithm());

        long frameId = 1;
        // Step 1: ANIME4K -> AMD_FSR1 (after 2 over-budget frames)
        for (int i = 0; i < 2; i++, frameId++) {
            engine.processFrame(FrameCaptureSource.CaptureFrame.builder()
                    .frameId(frameId).timestampNs(frameId * 16_000_000L)
                    .size(1280, 720).lumaGrid64(makePatternLumaGrid((int) frameId * 7)).build());
        }
        assertEquals(SrAlgorithm.AMD_FSR1, engine.getTelemetry().getActiveAlgorithm());
        assertEquals(SrState.DEGRADED, engine.getState());

        // Step 2: AMD_FSR1 -> AMD_CAS
        for (int i = 0; i < 2; i++, frameId++) {
            engine.processFrame(FrameCaptureSource.CaptureFrame.builder()
                    .frameId(frameId).timestampNs(frameId * 16_000_000L)
                    .size(1280, 720).lumaGrid64(makePatternLumaGrid((int) frameId * 7)).build());
        }
        assertEquals(SrAlgorithm.AMD_CAS, engine.getTelemetry().getActiveAlgorithm());
        assertEquals(SrExecutionPath.BASIC_GPU_SCALE_SHARPEN, engine.getTelemetry().getActivePath());

        // Step 3: AMD_CAS -> BILINEAR
        for (int i = 0; i < 2; i++, frameId++) {
            engine.processFrame(FrameCaptureSource.CaptureFrame.builder()
                    .frameId(frameId).timestampNs(frameId * 16_000_000L)
                    .size(1280, 720).lumaGrid64(makePatternLumaGrid((int) frameId * 7)).build());
        }
        assertEquals(SrAlgorithm.BILINEAR, engine.getTelemetry().getActiveAlgorithm());
        assertEquals(SrExecutionPath.BASIC_GPU_SCALE_SHARPEN, engine.getTelemetry().getActivePath());

        // Step 4: BILINEAR -> NATIVE_BYPASS
        for (int i = 0; i < 2; i++, frameId++) {
            engine.processFrame(FrameCaptureSource.CaptureFrame.builder()
                    .frameId(frameId).timestampNs(frameId * 16_000_000L)
                    .size(1280, 720).lumaGrid64(makePatternLumaGrid((int) frameId * 7)).build());
        }
        SrTelemetry finalTelemetry = engine.getTelemetry();
        assertEquals(SrAlgorithm.NATIVE_BYPASS, finalTelemetry.getActiveAlgorithm());
        assertEquals(SrExecutionPath.NATIVE_BYPASS, finalTelemetry.getActivePath());
        assertEquals("none", finalTelemetry.getActiveBackend());
        assertEquals(4, finalTelemetry.getDowngradeCount());
        assertEquals(
                Arrays.asList(SrAlgorithm.AMD_FSR1, SrAlgorithm.AMD_CAS, SrAlgorithm.BILINEAR),
                vulkan.reconfiguredHistory);
    }

    // -------------------------------------------------------------------------
    // 6. Neural SR Benchmark Gate (Reject Over-Budget & Allow Within-Budget)
    // -------------------------------------------------------------------------

    @Test
    public void testNeuralBenchmarkGateRejectsSlowDeviceAndAllowsFastDevice() {
        FakeCaptureSource capture = new FakeCaptureSource();
        FakeGpuBackend vulkan = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE,
                "vulkan_1.3",
                SrAlgorithm.ANIME4K, SrAlgorithm.AMD_FSR1, SrAlgorithm.AMD_CAS, SrAlgorithm.BILINEAR);
        FakeGpuBackend ncnn = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.NEURAL_NCNN,
                "ncnn_vulkan_fp16",
                SrAlgorithm.FSRCNN, SrAlgorithm.ESPCN, SrAlgorithm.FSRCNNX);
        ncnn.supportsNeural = true;
        FakePresentationSink sink = new FakePresentationSink();

        SuperResolutionEngine engine = SuperResolutionEngine.builder()
                .captureSource(capture)
                .vulkanBackend(vulkan)
                .neuralBackend(ncnn)
                .presentationSink(sink)
                .build();

        // A) Slow device: benchmarked 27.4ms > 16.67ms budget -> REJECT FSRCNNX, fall back to spatial ANIME4K
        ncnn.benchmarkMs = 27.4;
        SrConfig slowConfig = SrConfig.builder()
                .algorithm(SrAlgorithm.FSRCNNX)
                .targetFrameTimeBudgetMs(16.67)
                .enableNeuralBenchmarkGate(true)
                .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                .build();

        engine.start(slowConfig);
        capture.grantConsentAndStart(true, 1280, 720);

        SrTelemetry rejectedTel = engine.getTelemetry();
        assertEquals(SrExecutionPath.MEDIAPROJECTION_AHB_VULKAN, rejectedTel.getActivePath());
        assertEquals(SrAlgorithm.ANIME4K, rejectedTel.getActiveAlgorithm());
        assertEquals("vulkan_1.3", rejectedTel.getActiveBackend());
        assertEquals(0, ncnn.initCalls);
        assertTrue(rejectedTel.getDowngradeCount() >= 1);

        engine.stop();

        // B) Fast device: benchmarked 9.8ms <= 16.67ms budget -> ALLOW FSRCNN on LIGHTWEIGHT_NEURAL_SR!
        ncnn.benchmarkMs = 9.8;
        SrConfig fastConfig = SrConfig.builder()
                .algorithm(SrAlgorithm.FSRCNN)
                .targetFrameTimeBudgetMs(16.67)
                .enableNeuralBenchmarkGate(true)
                .presentationMode(SrPresentationMode.FLOATING_PREVIEW)
                .build();

        engine.start(fastConfig);
        capture.grantConsentAndStart(true, 1280, 720);

        SrTelemetry approvedTel = engine.getTelemetry();
        assertEquals(SrState.RUNNING, approvedTel.getState());
        assertEquals(SrExecutionPath.LIGHTWEIGHT_NEURAL_SR, approvedTel.getActivePath());
        assertEquals(SrAlgorithm.FSRCNN, approvedTel.getActiveAlgorithm());
        assertEquals("ncnn_vulkan_fp16", approvedTel.getActiveBackend());
        assertEquals(1, ncnn.initCalls);
        assertEquals(0, approvedTel.getDowngradeCount());
    }

    // -------------------------------------------------------------------------
    // 7. Truthfulness Guards & Android 12+ Untrusted Touch Safety
    // -------------------------------------------------------------------------

    @Test
    public void testTruthfulnessNeverClaimsFsr2Or3OrLabelsSystemScaleAsFsrOrAiSr() {
        // Every algorithm strictly declares isTrueFsr2Or3 == false
        for (SrAlgorithm alg : SrAlgorithm.values()) {
            assertFalse("No algorithm may claim FSR 2 or FSR 3: " + alg, alg.isTrueFsr2Or3());
        }

        // Every presentation mode strictly enforces Android 12+ untrusted touch safety
        for (SrPresentationMode mode : SrPresentationMode.values()) {
            assertTrue(mode.enforcesAndroid12UntrustedTouchSafety());
            assertFalse(mode.attemptsUntrustedTouchOrSelinuxBypass());
            if (mode.requiresOverlayWindow()) {
                assertTrue("Overlay modes must prefer TextureView over SurfaceView",
                        mode.prefersTextureViewOverSurfaceView());
            }
        }

        // System resolution scaling path is NEVER considered real GPU SR or FSR/AI SR
        assertFalse(SuperResolutionEngine.isSystemResolutionScaleConsideredSuperResolution());
        assertFalse(SrExecutionPath.SYSTEM_RESOLUTION_SCALE.isRealSuperResolution());
        assertTrue(SrExecutionPath.SYSTEM_RESOLUTION_SCALE.isSystemResolutionScaling());
        assertTrue(SrExecutionPath.SYSTEM_RESOLUTION_SCALE.getHonestLabel().contains("Not FSR"));
        assertTrue(SrExecutionPath.SYSTEM_RESOLUTION_SCALE.getHonestLabel().contains("Not AI"));

        // When all GPU backends fail and optional system resolution scale fallback runs, telemetry stays honest
        FakeGpuBackend brokenVulkan = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.VULKAN_COMPUTE, "vulkan", SrAlgorithm.AMD_FSR1);
        brokenVulkan.failDeviceInit = true;
        FakeGpuBackend systemScale = new FakeGpuBackend(
                GpuProcessingBackend.BackendType.SYSTEM_RESOLUTION_SCALE, "wm_size_scaler");

        SuperResolutionEngine engine = SuperResolutionEngine.builder()
                .vulkanBackend(brokenVulkan)
                .systemScaleBackend(systemScale)
                .build();

        assertFalse(engine.isTrueFsr2Or3Supported());

        SrTelemetry tel = engine.start(SrConfig.builder()
                .algorithm(SrAlgorithm.AMD_FSR1)
                .allowSystemResolutionScaleFallback(true)
                .build());

        assertEquals(SrExecutionPath.SYSTEM_RESOLUTION_SCALE, tel.getActivePath());
        assertEquals(SrAlgorithm.NATIVE_BYPASS, tel.getActiveAlgorithm());
        assertFalse(tel.isTrueFsr2Or3());
        assertTrue(tel.getHonestPipelineLabel().contains("System Resolution Scaling"));
        assertTrue(tel.getHonestPipelineLabel().contains("Not FSR"));
        assertTrue(tel.getHonestPipelineLabel().contains("Not AI"));
    }
}
