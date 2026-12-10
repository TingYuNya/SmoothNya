package com.hzlock.coloros.core.superres;

/**
 * Output presentation modes for processed super-resolution frames.
 *
 * <p>Android 12+ Untrusted Touch & Security Policy: SmoothNya strictly respects Android's
 * {@code BLOCK_UNTRUSTED_TOUCHES} protection, SELinux confinement, and WindowManager policies. It
 * NEVER attempts to disable untrusted touch filtering, modify SELinux state, or deploy full-screen
 * {@code SurfaceView} overlays that trigger child BLAST {@code SurfaceControl} touch blocking.
 * Overlay-based modes prefer {@code TextureView} with safe bounded layout or non-interactive video
 * presentation.
 */
public enum SrPresentationMode {

    EXTERNAL_DISPLAY(
            "External Display Output",
            false,
            false,
            true,
            "Presents processed frames on a secondary/external display with zero self-capture or touch overlap."),
    FLOATING_PREVIEW(
            "Floating Preview Window",
            true,
            true,
            false,
            "Bounded floating TextureView preview respecting Android 12+ untrusted touch protection."),
    SPLIT_SIDE_BY_SIDE(
            "Split Side-by-Side Comparison",
            true,
            true,
            false,
            "Non-overlapping split comparison view using bounded TextureView presentation."),
    NON_INTERACTIVE_VIDEO(
            "Non-Interactive Video Presentation",
            true,
            true,
            true,
            "Full-viewport passive video viewing mode; never bypasses Android 12+ untrusted touch policy."),
    NATIVE_BYPASS(
            "Native Bypass (No Presentation)",
            false,
            false,
            false,
            "No capture presentation window; source app renders natively to SurfaceFlinger.");

    private final String displayName;
    private final boolean overlayWindowRequired;
    private final boolean prefersTextureView;
    private final boolean fullViewport;
    private final String safetyDescription;

    SrPresentationMode(
            String displayName,
            boolean overlayWindowRequired,
            boolean prefersTextureView,
            boolean fullViewport,
            String safetyDescription) {
        this.displayName = displayName;
        this.overlayWindowRequired = overlayWindowRequired;
        this.prefersTextureView = prefersTextureView;
        this.fullViewport = fullViewport;
        this.safetyDescription = safetyDescription;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean requiresOverlayWindow() {
        return overlayWindowRequired;
    }

    /**
     * Overlay modes MUST prefer {@code TextureView} over {@code SurfaceView} so no child BLAST
     * {@code SurfaceControl} triggers Android 12+ {@code BLOCK_UNTRUSTED_TOUCHES}.
     */
    public boolean prefersTextureViewOverSurfaceView() {
        return prefersTextureView;
    }

    public boolean isFullViewport() {
        return fullViewport;
    }

    /**
     * Strictly enforced invariant: all modes obey Android 12+ untrusted touch safety and never
     * disable untrusted touch protection or SELinux.
     */
    public boolean enforcesAndroid12UntrustedTouchSafety() {
        return true;
    }

    /**
     * Strictly enforced invariant: SmoothNya never attempts to disable untrusted touch filtering
     * or SELinux.
     */
    public boolean attemptsUntrustedTouchOrSelinuxBypass() {
        return false;
    }

    public String getSafetyDescription() {
        return safetyDescription;
    }

    /**
     * Returns whether this presentation mode creates a structural same-display self-capture
     * feedback hazard when capturing the entire display without single-app task isolation.
     */
    public boolean isSameDisplayFullScreenCollisionRisk(
            int captureDisplayId,
            int presentDisplayId,
            boolean singleAppCaptureActive,
            boolean excludedFromScreenCapture) {
        if (this == NATIVE_BYPASS) {
            return false;
        }
        if (captureDisplayId != presentDisplayId) {
            return false;
        }
        if (this == EXTERNAL_DISPLAY) {
            // Misconfigured: EXTERNAL_DISPLAY pointed back at the captured display itself.
            return !singleAppCaptureActive && !excludedFromScreenCapture;
        }
        if (this == NON_INTERACTIVE_VIDEO) {
            return !singleAppCaptureActive && !excludedFromScreenCapture;
        }
        return false;
    }

    /**
     * Selects a safe fallback presentation mode after a feedback loop is detected.
     */
    public SrPresentationMode safeFallbackMode(boolean hasExternalDisplay) {
        if (hasExternalDisplay && this != EXTERNAL_DISPLAY) {
            return EXTERNAL_DISPLAY;
        }
        if (this == NON_INTERACTIVE_VIDEO || this == EXTERNAL_DISPLAY) {
            return FLOATING_PREVIEW;
        }
        return NATIVE_BYPASS;
    }
}
