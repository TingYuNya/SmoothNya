package com.hzlock.coloros.core.superres;

import java.util.Objects;

/**
 * Decoupled presentation contract for displaying processed super-resolution frames.
 *
 * <p>Supports external displays, bounded floating previews, split side-by-side comparison,
 * non-interactive video presentation, and native bypass — always enforcing Android 12+ untrusted
 * touch safety and safe fallback switching when {@link SelfCaptureLoopDetector} triggers.
 */
public interface PresentationSink {

    final class PresentationConfig {
        private final SrPresentationMode mode;
        private final int targetDisplayId;
        private final int width;
        private final int height;
        private final boolean preferTextureView;
        private final boolean opaqueFullScreen;

        public PresentationConfig(
                SrPresentationMode mode,
                int targetDisplayId,
                int width,
                int height,
                boolean opaqueFullScreen) {
            this.mode = Objects.requireNonNull(mode, "mode");
            this.targetDisplayId = Math.max(0, targetDisplayId);
            this.width = Math.max(2, width);
            this.height = Math.max(2, height);
            this.preferTextureView = mode.prefersTextureViewOverSurfaceView();
            this.opaqueFullScreen = opaqueFullScreen;
        }

        public static PresentationConfig fromSrConfig(SrConfig config) {
            Objects.requireNonNull(config, "config");
            SrPresentationMode mode = config.getPresentationMode();
            boolean fullOpaque = (mode == SrPresentationMode.NON_INTERACTIVE_VIDEO);
            return new PresentationConfig(
                    mode,
                    config.getPresentDisplayId(),
                    config.getOutputWidth(),
                    config.getOutputHeight(),
                    fullOpaque);
        }

        public SrPresentationMode getMode() {
            return mode;
        }

        public int getTargetDisplayId() {
            return targetDisplayId;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public boolean isPreferTextureView() {
            return preferTextureView;
        }

        public boolean isOpaqueFullScreen() {
            return opaqueFullScreen;
        }
    }

    final class PresentationResult {
        private final boolean presented;
        private final double presentTimeMs;
        private final String errorReason;

        private PresentationResult(boolean presented, double presentTimeMs, String errorReason) {
            this.presented = presented;
            this.presentTimeMs = Math.max(0.0, Double.isFinite(presentTimeMs) ? presentTimeMs : 0.0);
            this.errorReason = errorReason != null ? errorReason : "";
        }

        public static PresentationResult ok(double presentTimeMs) {
            return new PresentationResult(true, presentTimeMs, "");
        }

        public static PresentationResult failed(String errorReason) {
            return new PresentationResult(false, 0.0, errorReason);
        }

        public boolean isPresented() {
            return presented;
        }

        public double getPresentTimeMs() {
            return presentTimeMs;
        }

        public String getErrorReason() {
            return errorReason;
        }
    }

    boolean supportsMode(SrPresentationMode mode);

    boolean hasExternalDisplay();

    int getActiveDisplayId();

    boolean isOverlayExcludedFromCapture();

    boolean isOpaqueFullScreenActive();

    boolean open(PresentationConfig config);

    PresentationResult presentFrame(Object outputFrameHandle, int width, int height, long timestampNs);

    /**
     * Switches the active presentation surface to a safer fallback mode (for example when a
     * self-capture feedback loop is detected).
     */
    boolean switchMode(SrPresentationMode newMode, int targetDisplayId);

    void hideAndRelease();
}
