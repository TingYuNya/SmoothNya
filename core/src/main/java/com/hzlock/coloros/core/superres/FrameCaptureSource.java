package com.hzlock.coloros.core.superres;

import android.hardware.HardwareBuffer;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Decoupled frame capture contract feeding {@link SuperResolutionEngine}.
 *
 * <p>Allows production Android {@code MediaProjection} capture ({@link MediaProjectionCaptureController})
 * to be cleanly swapped with deterministic test doubles or future single-app capture sources without
 * coupling the orchestrator to framework static state.
 */
public interface FrameCaptureSource {

    /**
     * Configuration for starting a capture session.
     */
    final class CaptureSessionConfig {
        public static final int DEFAULT_MAX_IMAGES = 4;
        public static final int DEFAULT_DENSITY_DPI = 320;

        private final int width;
        private final int height;
        private final int densityDpi;
        private final int maxImages;
        private final int captureDisplayId;
        private final boolean preferSingleAppCaptureApi34;

        public CaptureSessionConfig(
                int width,
                int height,
                int densityDpi,
                int maxImages,
                int captureDisplayId,
                boolean preferSingleAppCaptureApi34) {
            this.width = Math.max(2, width);
            this.height = Math.max(2, height);
            this.densityDpi = Math.max(72, densityDpi);
            this.maxImages = Math.max(2, Math.min(8, maxImages));
            this.captureDisplayId = Math.max(0, captureDisplayId);
            this.preferSingleAppCaptureApi34 = preferSingleAppCaptureApi34;
        }

        public static CaptureSessionConfig fromSrConfig(SrConfig config) {
            Objects.requireNonNull(config, "config");
            return new CaptureSessionConfig(
                    config.getInputWidth(),
                    config.getInputHeight(),
                    DEFAULT_DENSITY_DPI,
                    DEFAULT_MAX_IMAGES,
                    config.getCaptureDisplayId(),
                    config.isPreferSingleAppCaptureApi34());
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public int getDensityDpi() {
            return densityDpi;
        }

        public int getMaxImages() {
            return maxImages;
        }

        public int getCaptureDisplayId() {
            return captureDisplayId;
        }

        public boolean isPreferSingleAppCaptureApi34() {
            return preferSingleAppCaptureApi34;
        }
    }

    /**
     * Captured frame lease carrying a zero-copy {@link HardwareBuffer} (when on API 29+ AHB path)
     * and optional lightweight metadata/samples for feedback-loop and {@code FLAG_SECURE} guards.
     * Callers MUST invoke {@link #release()} exactly once after GPU retirement to avoid leaking
     * {@code ImageReader} slots.
     */
    final class CaptureFrame implements AutoCloseable {
        private final long frameId;
        private final long timestampNs;
        private final int width;
        private final int height;
        private final int displayId;
        private final boolean singleAppCapture;
        private final boolean secureBlackFrame;
        private final HardwareBuffer hardwareBuffer;
        private final Object nativeFrameHandle;
        private final int[] lumaGrid64;
        private final byte[] rgbaSampleBytes;
        private final int rowStride;
        private final int pixelStride;
        private final Runnable releaseAction;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private CaptureFrame(Builder builder) {
            this.frameId = builder.frameId;
            this.timestampNs = builder.timestampNs;
            this.width = Math.max(1, builder.width);
            this.height = Math.max(1, builder.height);
            this.displayId = Math.max(0, builder.displayId);
            this.singleAppCapture = builder.singleAppCapture;
            this.secureBlackFrame = builder.secureBlackFrame;
            this.hardwareBuffer = builder.hardwareBuffer;
            this.nativeFrameHandle = builder.nativeFrameHandle;
            this.lumaGrid64 = builder.lumaGrid64;
            this.rgbaSampleBytes = builder.rgbaSampleBytes;
            this.rowStride = builder.rowStride > 0 ? builder.rowStride : this.width * 4;
            this.pixelStride = builder.pixelStride > 0 ? builder.pixelStride : 4;
            this.releaseAction = builder.releaseAction;
        }

        public static Builder builder() {
            return new Builder();
        }

        public long getFrameId() {
            return frameId;
        }

        public long getTimestampNs() {
            return timestampNs;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public int getDisplayId() {
            return displayId;
        }

        public boolean isSingleAppCapture() {
            return singleAppCapture;
        }

        public boolean isSecureBlackFrame() {
            return secureBlackFrame;
        }

        public HardwareBuffer getHardwareBuffer() {
            return hardwareBuffer;
        }

        public Object getNativeFrameHandle() {
            return nativeFrameHandle != null ? nativeFrameHandle : hardwareBuffer;
        }

        public int[] getLumaGrid64() {
            return lumaGrid64;
        }

        public byte[] getRgbaSampleBytes() {
            return rgbaSampleBytes;
        }

        public int getRowStride() {
            return rowStride;
        }

        public int getPixelStride() {
            return pixelStride;
        }

        public boolean isReleased() {
            return released.get();
        }

        /**
         * Idempotently releases the underlying capture lease (e.g. {@code Image.close()}).
         */
        public void release() {
            if (released.compareAndSet(false, true) && releaseAction != null) {
                releaseAction.run();
            }
        }

        @Override
        public void close() {
            release();
        }

        public static final class Builder {
            private long frameId;
            private long timestampNs;
            private int width = 1280;
            private int height = 720;
            private int displayId = 0;
            private boolean singleAppCapture = false;
            private boolean secureBlackFrame = false;
            private HardwareBuffer hardwareBuffer;
            private Object nativeFrameHandle;
            private int[] lumaGrid64;
            private byte[] rgbaSampleBytes;
            private int rowStride;
            private int pixelStride = 4;
            private Runnable releaseAction;

            public Builder frameId(long frameId) {
                this.frameId = frameId;
                return this;
            }

            public Builder timestampNs(long timestampNs) {
                this.timestampNs = timestampNs;
                return this;
            }

            public Builder size(int width, int height) {
                this.width = width;
                this.height = height;
                return this;
            }

            public Builder displayId(int displayId) {
                this.displayId = displayId;
                return this;
            }

            public Builder singleAppCapture(boolean singleAppCapture) {
                this.singleAppCapture = singleAppCapture;
                return this;
            }

            public Builder secureBlackFrame(boolean secureBlackFrame) {
                this.secureBlackFrame = secureBlackFrame;
                return this;
            }

            public Builder hardwareBuffer(HardwareBuffer hardwareBuffer) {
                this.hardwareBuffer = hardwareBuffer;
                return this;
            }

            public Builder nativeFrameHandle(Object nativeFrameHandle) {
                this.nativeFrameHandle = nativeFrameHandle;
                return this;
            }

            public Builder lumaGrid64(int[] lumaGrid64) {
                this.lumaGrid64 = lumaGrid64;
                return this;
            }

            public Builder rgbaSampleBytes(byte[] rgbaSampleBytes, int rowStride, int pixelStride) {
                this.rgbaSampleBytes = rgbaSampleBytes;
                this.rowStride = rowStride;
                this.pixelStride = pixelStride;
                return this;
            }

            public Builder releaseAction(Runnable releaseAction) {
                this.releaseAction = releaseAction;
                return this;
            }

            public CaptureFrame build() {
                return new CaptureFrame(this);
            }
        }
    }

    /**
     * Lifecycle and frame delivery callbacks from {@link FrameCaptureSource}.
     */
    interface CaptureListener {
        void onConsentRequired(Object consentIntent);

        void onConsentDenied(String reason);

        void onCaptureStarted(boolean singleAppCapture, int width, int height);

        void onFrameAvailable(CaptureFrame frame);

        void onSecureContentDetected(String reason);

        void onCapturedContentResized(int width, int height);

        void onCapturedContentVisibilityChanged(boolean visible);

        void onCaptureStopped(String reason);

        void onCaptureError(String reason, Throwable cause);
    }

    boolean isAvailable();

    boolean isSingleAppCaptureSupported();

    boolean isCapturing();

    int getCapturedDisplayId();

    boolean isSingleAppCaptureActive();

    void startCapture(CaptureSessionConfig config, CaptureListener listener);

    void resizeCapture(int width, int height, int densityDpi);

    void stopCapture();
}
