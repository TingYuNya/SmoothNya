package com.hzlock.coloros.core.superres;

import android.app.Activity;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Rootless, Shizuku-free Android {@link MediaProjection} capture controller strictly complying with
 * AOSP platform security and Android 14+ (API 34+) lifecycle rules:
 * <ul>
 *   <li>Uses {@link MediaProjectionConfig#createConfigForUserChoice()} on API 34+ to let the user
 *       choose single-app task capture ({@code RECORD_CONTENT_TASK}) without self-capture feedback
 *       loops, falling back to standard capture intent on API 28–33.</li>
 *   <li>Enforces that a foreground service with {@code FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION}
 *       is ALREADY running BEFORE invoking {@link MediaProjectionManager#getMediaProjection}.</li>
 *   <li>Enforces single-use consent tokens on API 34+ (refuses reuse rather than crashing with
 *       {@link SecurityException}).</li>
 *   <li>Registers {@link MediaProjection.Callback} STRICTLY BEFORE invoking
 *       {@link MediaProjection#createVirtualDisplay} (preventing API 34+
 *       {@link IllegalStateException}).</li>
 *   <li>Allocates zero-copy {@code AHardwareBuffer} {@link ImageReader}s on API 29+ with
 *       {@link HardwareBuffer#USAGE_GPU_SAMPLED_IMAGE} and ZERO CPU read/write usage flags so
 *       gralloc retains hardware AFBC/UBWC compression, with an API 28 fallback.</li>
 *   <li><strong>Strict {@code FLAG_SECURE} / DRM Policy</strong>: NEVER sets
 *       {@link DisplayManager#VIRTUAL_DISPLAY_FLAG_SECURE}, NEVER attempts DRM bypass, and detects
 *       redacted blank/black secure frames via {@link #isAllZeroSecureFrame} to transition cleanly
 *       to {@link SrState#PAUSED_SECURE_CONTENT}.</li>
 *   <li>Reuses the single {@link VirtualDisplay} on {@code onCapturedContentResize} via
 *       {@link VirtualDisplay#resize} and {@link VirtualDisplay#setSurface}, and cleans up
 *       immediately on {@code onStop()} revocation.</li>
 * </ul>
 */
public final class MediaProjectionCaptureController implements FrameCaptureSource {

    /**
     * Zero-copy GPU-only usage flag for API 29+ {@link ImageReader} allocation: zero CPU read and
     * zero CPU write flags so AFBC/UBWC framebuffer compression stays intact.
     */
    public static final long ZERO_COPY_GPU_USAGE = HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE;

    /**
     * Bitmask of CPU access flags prohibited on the zero-copy {@link HardwareBuffer} capture path.
     */
    public static final long PROHIBITED_CPU_USAGE_MASK =
            HardwareBuffer.USAGE_CPU_READ_RARELY
                    | HardwareBuffer.USAGE_CPU_READ_OFTEN
                    | HardwareBuffer.USAGE_CPU_WRITE_RARELY
                    | HardwareBuffer.USAGE_CPU_WRITE_OFTEN;

    public static final String VIRTUAL_DISPLAY_NAME = "SmoothNya-SR-Capture";
    public static final int DEFAULT_SECURE_BLACK_FRAME_THRESHOLD = 3;

    /**
     * Injectable platform bridge allowing deterministic pure-JVM unit testing of AOSP call order,
     * flags, zero-copy usage masks, resize reuse, and {@code onStop()} cleanup.
     */
    public interface PlatformBridge {
        Intent createScreenCaptureIntent(int apiLevel, boolean preferSingleAppCaptureApi34);

        ProjectionHandle acquireMediaProjection(int resultCode, Intent resultData);

        ImageReaderHandle createImageReader(
                int apiLevel,
                int width,
                int height,
                int format,
                int maxImages,
                long gpuUsageFlags,
                Runnable onImageAvailable);

        VirtualDisplayHandle createVirtualDisplay(
                ProjectionHandle projection,
                String name,
                int width,
                int height,
                int densityDpi,
                int flags,
                Surface surface);
    }

    public interface ProjectionHandle {
        void registerCallback(ProjectionLifecycleCallback callback);

        void unregisterCallback(ProjectionLifecycleCallback callback);

        void stop();
    }

    public interface ProjectionLifecycleCallback {
        void onStop();

        void onCapturedContentResize(int width, int height);

        void onCapturedContentVisibilityChanged(boolean isVisible);
    }

    public interface ImageReaderHandle {
        Surface getSurface();

        CaptureFrame acquireNextFrame(long frameId, int displayId, boolean singleAppCapture);

        void close();
    }

    public interface VirtualDisplayHandle {
        void resize(int width, int height, int densityDpi);

        void setSurface(Surface surface);

        void release();
    }

    private final int apiLevel;
    private final PlatformBridge bridge;
    private final int secureBlackFrameThreshold;
    private final AtomicLong frameCounter = new AtomicLong(0L);

    private final Object lock = new Object();
    private CaptureSessionConfig currentConfig;
    private CaptureListener listener;
    private ProjectionHandle projection;
    private ProjectionLifecycleCallback activeCallback;
    private ImageReaderHandle imageReader;
    private VirtualDisplayHandle virtualDisplay;
    private boolean capturing = false;
    private boolean singleAppCaptureActive = false;
    private boolean contentVisible = true;
    private boolean awaitingConsent = false;
    private boolean consentTokenConsumed = false;
    private int consecutiveZeroSecureFrames = 0;

    public MediaProjectionCaptureController(
            MediaProjectionManager projectionManager,
            Handler callbackHandler) {
        this(
                Build.VERSION.SDK_INT,
                new AndroidPlatformBridge(
                        Objects.requireNonNull(projectionManager, "projectionManager"),
                        callbackHandler),
                DEFAULT_SECURE_BLACK_FRAME_THRESHOLD);
    }

    public MediaProjectionCaptureController(int apiLevel, PlatformBridge bridge) {
        this(apiLevel, bridge, DEFAULT_SECURE_BLACK_FRAME_THRESHOLD);
    }

    public MediaProjectionCaptureController(
            int apiLevel,
            PlatformBridge bridge,
            int secureBlackFrameThreshold) {
        this.apiLevel = Math.max(Build.VERSION_CODES.P, apiLevel);
        this.bridge = Objects.requireNonNull(bridge, "bridge");
        this.secureBlackFrameThreshold = Math.max(1, secureBlackFrameThreshold);
    }

    /**
     * Static helper building the proper Android consent {@link Intent}: uses
     * {@link MediaProjectionConfig#createConfigForUserChoice()} on API 34+ when single-app capture
     * is preferred, and the standard intent on API 28–33.
     */
    public static Intent buildScreenCaptureIntent(
            MediaProjectionManager projectionManager,
            int apiLevel,
            boolean preferSingleAppCaptureApi34) {
        Objects.requireNonNull(projectionManager, "projectionManager");
        if (apiLevel >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            MediaProjectionConfig config = preferSingleAppCaptureApi34
                    ? MediaProjectionConfig.createConfigForUserChoice()
                    : MediaProjectionConfig.createConfigForDefaultDisplay();
            return projectionManager.createScreenCaptureIntent(config);
        }
        return projectionManager.createScreenCaptureIntent();
    }

    /**
     * Builds VirtualDisplay flags strictly enforcing SmoothNya's {@code FLAG_SECURE} policy:
     * {@link DisplayManager#VIRTUAL_DISPLAY_FLAG_SECURE} is NEVER set.
     */
    public static int buildSafeVirtualDisplayFlags(int apiLevel, boolean singleAppCapture) {
        int rawFlags = (apiLevel >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && singleAppCapture)
                ? 0
                : DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR;
        return sanitizeVirtualDisplayFlags(rawFlags);
    }

    /**
     * Strips {@link DisplayManager#VIRTUAL_DISPLAY_FLAG_SECURE} unconditionally.
     */
    public static int sanitizeVirtualDisplayFlags(int flags) {
        return flags & ~DisplayManager.VIRTUAL_DISPLAY_FLAG_SECURE;
    }

    /**
     * Validates that the supplied {@link HardwareBuffer} usage mask has zero CPU read/write bits
     * and requests {@link HardwareBuffer#USAGE_GPU_SAMPLED_IMAGE}.
     */
    public static boolean isValidZeroCopyGpuUsage(long usageFlags) {
        return (usageFlags & ZERO_COPY_GPU_USAGE) != 0L
                && (usageFlags & PROHIBITED_CPU_USAGE_MASK) == 0L;
    }

    /**
     * Detects redacted blank/black {@code FLAG_SECURE} / DRM frames from an RGBA_8888 byte buffer.
     *
     * <p>SurfaceFlinger redacts {@code FLAG_SECURE} surfaces into solid zero-RGB black frames
     * ({@code R=0, G=0, B=0} with alpha 0 or 255). Samples an 8x8 interior+border grid and returns
     * {@code true} only when the frame is non-empty and EVERY sampled pixel has {@code R=G=B=0}.
     */
    public static boolean isAllZeroSecureFrame(
            byte[] rgbaBytes,
            int width,
            int height,
            int rowStride,
            int pixelStride) {
        if (rgbaBytes == null || rgbaBytes.length < 3 || width <= 0 || height <= 0 || pixelStride < 3) {
            return false;
        }
        int effectiveRowStride = Math.max(rowStride, width * pixelStride);
        int samplesChecked = 0;
        for (int gy = 0; gy < 8; gy++) {
            int y = (gy * (height - 1)) / 7;
            int rowOff = y * effectiveRowStride;
            for (int gx = 0; gx < 8; gx++) {
                int x = (gx * (width - 1)) / 7;
                int off = rowOff + x * pixelStride;
                if (off + 2 >= rgbaBytes.length) {
                    continue;
                }
                samplesChecked++;
                if (rgbaBytes[off] != 0 || rgbaBytes[off + 1] != 0 || rgbaBytes[off + 2] != 0) {
                    return false;
                }
            }
        }
        return samplesChecked > 0;
    }

    /**
     * Detects redacted blank/black {@code FLAG_SECURE} / DRM frames from a {@link ByteBuffer}
     * without mutating its position.
     */
    public static boolean isAllZeroSecureFrame(
            ByteBuffer rgbaBuffer,
            int width,
            int height,
            int rowStride,
            int pixelStride) {
        if (rgbaBuffer == null || rgbaBuffer.remaining() < 3
                || width <= 0 || height <= 0 || pixelStride < 3) {
            return false;
        }
        int effectiveRowStride = Math.max(rowStride, width * pixelStride);
        int base = rgbaBuffer.position();
        int limit = rgbaBuffer.limit();
        int samplesChecked = 0;
        for (int gy = 0; gy < 8; gy++) {
            int y = (gy * (height - 1)) / 7;
            int rowOff = base + y * effectiveRowStride;
            for (int gx = 0; gx < 8; gx++) {
                int x = (gx * (width - 1)) / 7;
                int off = rowOff + x * pixelStride;
                if (off + 2 >= limit) {
                    continue;
                }
                samplesChecked++;
                if (rgbaBuffer.get(off) != 0
                        || rgbaBuffer.get(off + 1) != 0
                        || rgbaBuffer.get(off + 2) != 0) {
                    return false;
                }
            }
        }
        return samplesChecked > 0;
    }

    /**
     * Detects redacted blank/black {@code FLAG_SECURE} / DRM frames from an 8x8 luma grid.
     */
    public static boolean isAllZeroSecureFrame(int[] lumaGrid64) {
        if (lumaGrid64 == null || lumaGrid64.length == 0) {
            return false;
        }
        for (int v : lumaGrid64) {
            if (v != 0) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public boolean isSingleAppCaptureSupported() {
        return apiLevel >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE;
    }

    @Override
    public boolean isCapturing() {
        synchronized (lock) {
            return capturing;
        }
    }

    @Override
    public int getCapturedDisplayId() {
        synchronized (lock) {
            return currentConfig != null ? currentConfig.getCaptureDisplayId() : 0;
        }
    }

    @Override
    public boolean isSingleAppCaptureActive() {
        synchronized (lock) {
            return singleAppCaptureActive;
        }
    }

    public boolean isContentVisible() {
        synchronized (lock) {
            return contentVisible;
        }
    }

    public boolean isAwaitingConsent() {
        synchronized (lock) {
            return awaitingConsent;
        }
    }

    /**
     * Initiates consent acquisition. Emits {@link CaptureListener#onConsentRequired(Object)} with
     * the API-appropriate {@link Intent}.
     */
    @Override
    public void startCapture(CaptureSessionConfig config, CaptureListener listener) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(listener, "listener");
        Intent consentIntent;
        synchronized (lock) {
            stopCaptureLocked(false, null);
            this.currentConfig = config;
            this.listener = listener;
            this.awaitingConsent = true;
            this.consentTokenConsumed = false;
            this.consecutiveZeroSecureFrames = 0;
            this.contentVisible = true;
            consentIntent = bridge.createScreenCaptureIntent(
                    apiLevel, config.isPreferSingleAppCaptureApi34());
        }
        listener.onConsentRequired(consentIntent);
    }

    /**
     * Completes session startup after the user responds to the system {@link MediaProjection}
     * consent dialog.
     *
     * @param resultCode                  Activity result code ({@link Activity#RESULT_OK} on approval).
     * @param resultData                  Consent {@link Intent} data returned by the system dialog.
     * @param mediaProjectionFgsStarted   MUST be {@code true} on API 29+/34+ confirming a foreground
     *                                    service with {@code FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION}
     *                                    is ALREADY running before calling {@code getMediaProjection}.
     * @param userSelectedSingleAppTask   Whether the session is capturing a single-app task (API 34+).
     */
    public void onConsentResult(
            int resultCode,
            Intent resultData,
            boolean mediaProjectionFgsStarted,
            boolean userSelectedSingleAppTask) {
        CaptureListener targetListener;
        CaptureSessionConfig config;
        synchronized (lock) {
            targetListener = this.listener;
            config = this.currentConfig;
            if (targetListener == null || config == null) {
                return;
            }
            if (resultCode != Activity.RESULT_OK || resultData == null) {
                this.awaitingConsent = false;
                targetListener.onConsentDenied("User cancelled or denied MediaProjection consent");
                return;
            }
            if (apiLevel >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && consentTokenConsumed) {
                targetListener.onCaptureError(
                        "MediaProjection consent token is single-use on Android 14+ (API 34+); "
                                + "request fresh user consent",
                        new SecurityException("Single-use MediaProjection consent token already consumed"));
                return;
            }
            if (apiLevel >= Build.VERSION_CODES.Q && !mediaProjectionFgsStarted) {
                targetListener.onCaptureError(
                        "FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION must be started BEFORE "
                                + "getMediaProjection() on Android 10+ (API 29+/34+)",
                        new IllegalStateException("MediaProjection FGS not started before getMediaProjection"));
                return;
            }

            this.awaitingConsent = false;
            this.consentTokenConsumed = true;
            this.singleAppCaptureActive =
                    apiLevel >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && userSelectedSingleAppTask;

            try {
                // 1. Acquire MediaProjection AFTER FGS precondition check.
                ProjectionHandle handle = bridge.acquireMediaProjection(resultCode, resultData);
                if (handle == null) {
                    throw new IllegalStateException("MediaProjectionManager returned null MediaProjection");
                }
                this.projection = handle;

                // 2. Register MediaProjection.Callback STRICTLY BEFORE createVirtualDisplay()!
                ProjectionLifecycleCallback callback = new ProjectionLifecycleCallback() {
                    @Override
                    public void onStop() {
                        handleSystemProjectionStop();
                    }

                    @Override
                    public void onCapturedContentResize(int width, int height) {
                        handleCapturedContentResize(width, height);
                    }

                    @Override
                    public void onCapturedContentVisibilityChanged(boolean isVisible) {
                        handleCapturedContentVisibilityChanged(isVisible);
                    }
                };
                this.activeCallback = callback;
                handle.registerCallback(callback);

                // 3. Create zero-copy AHardwareBuffer ImageReader (GPU_SAMPLED_IMAGE only on API 29+).
                long usage = (apiLevel >= Build.VERSION_CODES.Q) ? ZERO_COPY_GPU_USAGE : 0L;
                ImageReaderHandle reader = bridge.createImageReader(
                        apiLevel,
                        config.getWidth(),
                        config.getHeight(),
                        PixelFormat.RGBA_8888,
                        config.getMaxImages(),
                        usage,
                        this::onImageAvailableInternal);
                this.imageReader = reader;

                // 4. Create VirtualDisplay WITHOUT VIRTUAL_DISPLAY_FLAG_SECURE!
                int safeFlags = buildSafeVirtualDisplayFlags(apiLevel, singleAppCaptureActive);
                if ((safeFlags & DisplayManager.VIRTUAL_DISPLAY_FLAG_SECURE) != 0) {
                    throw new SecurityException("VIRTUAL_DISPLAY_FLAG_SECURE is strictly prohibited");
                }
                VirtualDisplayHandle vd = bridge.createVirtualDisplay(
                        handle,
                        VIRTUAL_DISPLAY_NAME,
                        config.getWidth(),
                        config.getHeight(),
                        config.getDensityDpi(),
                        safeFlags,
                        reader.getSurface());
                this.virtualDisplay = vd;
                this.capturing = true;
            } catch (Throwable t) {
                stopCaptureLocked(false, null);
                targetListener.onCaptureError("Failed to start MediaProjection capture: " + t.getMessage(), t);
                return;
            }
        }

        targetListener.onCaptureStarted(singleAppCaptureActive, config.getWidth(), config.getHeight());
    }

    /**
     * Reuses the existing {@link VirtualDisplay} (never creating a second VirtualDisplay on a
     * single-use API 34+ token) by swapping the {@link ImageReader} surface and resizing in-place.
     */
    @Override
    public void resizeCapture(int width, int height, int densityDpi) {
        if (width < 2 || height < 2) {
            return;
        }
        synchronized (lock) {
            if (!capturing || virtualDisplay == null || currentConfig == null) {
                return;
            }
            int effectiveDpi = densityDpi >= 72 ? densityDpi : currentConfig.getDensityDpi();
            long usage = (apiLevel >= Build.VERSION_CODES.Q) ? ZERO_COPY_GPU_USAGE : 0L;
            ImageReaderHandle oldReader = this.imageReader;
            ImageReaderHandle newReader = bridge.createImageReader(
                    apiLevel,
                    width,
                    height,
                    PixelFormat.RGBA_8888,
                    currentConfig.getMaxImages(),
                    usage,
                    this::onImageAvailableInternal);
            virtualDisplay.resize(width, height, effectiveDpi);
            virtualDisplay.setSurface(newReader.getSurface());
            this.imageReader = newReader;
            if (oldReader != null) {
                oldReader.close();
            }
            this.currentConfig = new CaptureSessionConfig(
                    width,
                    height,
                    effectiveDpi,
                    currentConfig.getMaxImages(),
                    currentConfig.getCaptureDisplayId(),
                    currentConfig.isPreferSingleAppCaptureApi34());
        }
    }

    @Override
    public void stopCapture() {
        CaptureListener notifyListener;
        synchronized (lock) {
            notifyListener = capturing ? this.listener : null;
            stopCaptureLocked(true, null);
        }
        if (notifyListener != null) {
            notifyListener.onCaptureStopped("capture_stopped_by_caller");
        }
    }

    /**
     * Manually pumps one frame from the active {@link ImageReaderHandle} (invoked by the
     * {@code OnImageAvailableListener} or deterministic tests).
     */
    public void onImageAvailableInternal() {
        CaptureFrame frame;
        CaptureListener targetListener;
        boolean notifySecure = false;
        synchronized (lock) {
            if (!capturing || imageReader == null || currentConfig == null || listener == null) {
                return;
            }
            targetListener = this.listener;
            long id = frameCounter.incrementAndGet();
            frame = imageReader.acquireNextFrame(
                    id, currentConfig.getCaptureDisplayId(), singleAppCaptureActive);
            if (frame == null) {
                return;
            }

            boolean zeroSecure = frame.isSecureBlackFrame();
            if (!zeroSecure && frame.getRgbaSampleBytes() != null) {
                zeroSecure = isAllZeroSecureFrame(
                        frame.getRgbaSampleBytes(),
                        frame.getWidth(),
                        frame.getHeight(),
                        frame.getRowStride(),
                        frame.getPixelStride());
            } else if (!zeroSecure && frame.getLumaGrid64() != null) {
                zeroSecure = isAllZeroSecureFrame(frame.getLumaGrid64());
            }

            if (zeroSecure) {
                consecutiveZeroSecureFrames++;
                if (consecutiveZeroSecureFrames >= secureBlackFrameThreshold || frame.isSecureBlackFrame()) {
                    notifySecure = true;
                }
            } else {
                consecutiveZeroSecureFrames = 0;
            }
        }

        if (notifySecure) {
            frame.release();
            targetListener.onSecureContentDetected(
                    "Detected redacted blank/black FLAG_SECURE or DRM content; pausing capture presentation");
            return;
        }
        targetListener.onFrameAvailable(frame);
    }

    private void handleSystemProjectionStop() {
        CaptureListener notifyListener;
        synchronized (lock) {
            notifyListener = this.listener;
            stopCaptureLocked(false, null);
        }
        if (notifyListener != null) {
            notifyListener.onCaptureStopped("MediaProjection stopped or revoked by system/user");
        }
    }

    private void handleCapturedContentResize(int width, int height) {
        CaptureListener notifyListener;
        int dpi;
        synchronized (lock) {
            if (!capturing || currentConfig == null) {
                return;
            }
            notifyListener = this.listener;
            dpi = currentConfig.getDensityDpi();
        }
        if (width >= 2 && height >= 2) {
            resizeCapture(width, height, dpi);
            if (notifyListener != null) {
                notifyListener.onCapturedContentResized(width, height);
            }
        }
    }

    private void handleCapturedContentVisibilityChanged(boolean isVisible) {
        CaptureListener notifyListener;
        synchronized (lock) {
            this.contentVisible = isVisible;
            notifyListener = this.listener;
        }
        if (notifyListener != null) {
            notifyListener.onCapturedContentVisibilityChanged(isVisible);
        }
    }

    private void stopCaptureLocked(boolean stopProjectionHandle, String ignoredReason) {
        capturing = false;
        awaitingConsent = false;
        singleAppCaptureActive = false;
        consecutiveZeroSecureFrames = 0;

        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Throwable ignored) {
                // Best-effort resource cleanup.
            }
            virtualDisplay = null;
        }
        if (imageReader != null) {
            try {
                imageReader.close();
            } catch (Throwable ignored) {
                // Best-effort resource cleanup.
            }
            imageReader = null;
        }
        if (projection != null) {
            if (activeCallback != null) {
                try {
                    projection.unregisterCallback(activeCallback);
                } catch (Throwable ignored) {
                    // Best-effort cleanup.
                }
                activeCallback = null;
            }
            if (stopProjectionHandle) {
                try {
                    projection.stop();
                } catch (Throwable ignored) {
                    // Best-effort cleanup.
                }
            }
            projection = null;
        }
    }

    /**
     * Production Android SDK implementation of {@link PlatformBridge}.
     */
    private static final class AndroidPlatformBridge implements PlatformBridge {
        private final MediaProjectionManager projectionManager;
        private final Handler callbackHandler;

        AndroidPlatformBridge(MediaProjectionManager projectionManager, Handler callbackHandler) {
            this.projectionManager = projectionManager;
            this.callbackHandler = callbackHandler;
        }

        @Override
        public Intent createScreenCaptureIntent(int apiLevel, boolean preferSingleAppCaptureApi34) {
            return buildScreenCaptureIntent(projectionManager, apiLevel, preferSingleAppCaptureApi34);
        }

        @Override
        public ProjectionHandle acquireMediaProjection(int resultCode, Intent resultData) {
            MediaProjection mp = projectionManager.getMediaProjection(resultCode, resultData);
            if (mp == null) {
                return null;
            }
            return new AndroidProjectionHandle(mp, callbackHandler);
        }

        @Override
        public ImageReaderHandle createImageReader(
                int apiLevel,
                int width,
                int height,
                int format,
                int maxImages,
                long gpuUsageFlags,
                Runnable onImageAvailable) {
            ImageReader reader;
            if (apiLevel >= Build.VERSION_CODES.Q) {
                long safeUsage = (gpuUsageFlags & ~PROHIBITED_CPU_USAGE_MASK) | ZERO_COPY_GPU_USAGE;
                reader = ImageReader.newInstance(width, height, format, maxImages, safeUsage);
            } else {
                reader = ImageReader.newInstance(width, height, format, maxImages);
            }
            reader.setOnImageAvailableListener(r -> onImageAvailable.run(), callbackHandler);
            return new AndroidImageReaderHandle(reader, apiLevel);
        }

        @Override
        public VirtualDisplayHandle createVirtualDisplay(
                ProjectionHandle projection,
                String name,
                int width,
                int height,
                int densityDpi,
                int flags,
                Surface surface) {
            AndroidProjectionHandle androidHandle = (AndroidProjectionHandle) projection;
            int safeFlags = sanitizeVirtualDisplayFlags(flags);
            VirtualDisplay vd = androidHandle.mediaProjection.createVirtualDisplay(
                    name,
                    width,
                    height,
                    densityDpi,
                    safeFlags,
                    surface,
                    null,
                    callbackHandler);
            return new AndroidVirtualDisplayHandle(vd);
        }
    }

    private static final class AndroidProjectionHandle implements ProjectionHandle {
        final MediaProjection mediaProjection;
        private final Handler handler;
        private MediaProjection.Callback frameworkCallback;

        AndroidProjectionHandle(MediaProjection mediaProjection, Handler handler) {
            this.mediaProjection = mediaProjection;
            this.handler = handler;
        }

        @Override
        public void registerCallback(ProjectionLifecycleCallback callback) {
            frameworkCallback = new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    callback.onStop();
                }

                @Override
                public void onCapturedContentResize(int width, int height) {
                    callback.onCapturedContentResize(width, height);
                }

                @Override
                public void onCapturedContentVisibilityChanged(boolean isVisible) {
                    callback.onCapturedContentVisibilityChanged(isVisible);
                }
            };
            mediaProjection.registerCallback(frameworkCallback, handler);
        }

        @Override
        public void unregisterCallback(ProjectionLifecycleCallback callback) {
            if (frameworkCallback != null) {
                mediaProjection.unregisterCallback(frameworkCallback);
                frameworkCallback = null;
            }
        }

        @Override
        public void stop() {
            mediaProjection.stop();
        }
    }

    private static final class AndroidImageReaderHandle implements ImageReaderHandle {
        private final ImageReader imageReader;
        private final int apiLevel;

        AndroidImageReaderHandle(ImageReader imageReader, int apiLevel) {
            this.imageReader = imageReader;
            this.apiLevel = apiLevel;
        }

        @Override
        public Surface getSurface() {
            return imageReader.getSurface();
        }

        @Override
        public CaptureFrame acquireNextFrame(long frameId, int displayId, boolean singleAppCapture) {
            Image image = imageReader.acquireNextImage();
            if (image == null) {
                return null;
            }
            HardwareBuffer hb = image.getHardwareBuffer();
            CaptureFrame.Builder builder = CaptureFrame.builder()
                    .frameId(frameId)
                    .timestampNs(image.getTimestamp())
                    .size(image.getWidth(), image.getHeight())
                    .displayId(displayId)
                    .singleAppCapture(singleAppCapture)
                    .hardwareBuffer(hb)
                    .releaseAction(() -> {
                        if (hb != null) {
                            hb.close();
                        }
                        image.close();
                    });

            // Only touch CPU planes on API 28 fallback where GPU-only zero-copy usage isn't set.
            if (apiLevel < Build.VERSION_CODES.Q) {
                try {
                    Image.Plane[] planes = image.getPlanes();
                    if (planes != null && planes.length > 0 && planes[0].getBuffer() != null) {
                        ByteBuffer buf = planes[0].getBuffer();
                        boolean allZero = isAllZeroSecureFrame(
                                buf,
                                image.getWidth(),
                                image.getHeight(),
                                planes[0].getRowStride(),
                                planes[0].getPixelStride());
                        builder.secureBlackFrame(allZero);
                    }
                } catch (UnsupportedOperationException ignored) {
                    // GPU-only buffer; do not force CPU map.
                }
            }
            return builder.build();
        }

        @Override
        public void close() {
            imageReader.close();
        }
    }

    private static final class AndroidVirtualDisplayHandle implements VirtualDisplayHandle {
        private final VirtualDisplay virtualDisplay;

        AndroidVirtualDisplayHandle(VirtualDisplay virtualDisplay) {
            this.virtualDisplay = virtualDisplay;
        }

        @Override
        public void resize(int width, int height, int densityDpi) {
            virtualDisplay.resize(width, height, densityDpi);
        }

        @Override
        public void setSurface(Surface surface) {
            virtualDisplay.setSurface(surface);
        }

        @Override
        public void release() {
            virtualDisplay.release();
        }
    }
}
