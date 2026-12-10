package com.hzlock.coloros.core.resolution;

import java.util.Objects;

/**
 * Computed resolution scaling plan capturing canonical orientation-safe dimensions, selected
 * blast-radius tier, logical-vs-render truthfulness warning, and preview command.
 */
public final class ResolutionPlan {

    private final int displayId;
    private final ResolutionTier selectedTier;
    private final int nativeWidth;
    private final int nativeHeight;
    private final int nativeDpi;
    private final int targetWidth;
    private final int targetHeight;
    private final int targetDpi;
    private final float effectiveScaleRatio;
    private final boolean isLogicalOnly;
    private final boolean requiresConfirmationCountdown;
    private final boolean currentlyLandscape;
    private final String plannedCommand;
    private final String warningMessage;

    public ResolutionPlan(
            int displayId,
            ResolutionTier selectedTier,
            int nativeWidth,
            int nativeHeight,
            int nativeDpi,
            int targetWidth,
            int targetHeight,
            int targetDpi,
            float effectiveScaleRatio,
            boolean isLogicalOnly,
            boolean requiresConfirmationCountdown,
            boolean currentlyLandscape,
            String plannedCommand,
            String warningMessage) {
        this.displayId = displayId;
        this.selectedTier = Objects.requireNonNull(selectedTier, "selectedTier");
        this.nativeWidth = nativeWidth;
        this.nativeHeight = nativeHeight;
        this.nativeDpi = nativeDpi;
        this.targetWidth = targetWidth;
        this.targetHeight = targetHeight;
        this.targetDpi = targetDpi;
        this.effectiveScaleRatio = effectiveScaleRatio;
        this.isLogicalOnly = isLogicalOnly;
        this.requiresConfirmationCountdown = requiresConfirmationCountdown;
        this.currentlyLandscape = currentlyLandscape;
        this.plannedCommand = plannedCommand != null ? plannedCommand : "";
        this.warningMessage = warningMessage != null ? warningMessage : "";
    }

    public int getDisplayId() {
        return displayId;
    }

    public ResolutionTier getSelectedTier() {
        return selectedTier;
    }

    /**
     * Canonical natural-orientation native panel width.
     */
    public int getNativeWidth() {
        return nativeWidth;
    }

    /**
     * Canonical natural-orientation native panel height.
     */
    public int getNativeHeight() {
        return nativeHeight;
    }

    public int getNativeDpi() {
        return nativeDpi;
    }

    /**
     * Canonical natural-orientation target width (even-pixel rounded).
     */
    public int getTargetWidth() {
        return targetWidth;
    }

    /**
     * Canonical natural-orientation target height (even-pixel rounded).
     */
    public int getTargetHeight() {
        return targetHeight;
    }

    public int getTargetDpi() {
        return targetDpi;
    }

    /**
     * Orientation-safe width mapping canonical natural dimensions into the requested screen orientation.
     */
    public int getTargetWidthForOrientation(boolean landscape) {
        boolean naturalIsLandscape = nativeWidth > nativeHeight;
        return (landscape == naturalIsLandscape) ? targetWidth : targetHeight;
    }

    /**
     * Orientation-safe height mapping canonical natural dimensions into the requested screen orientation.
     */
    public int getTargetHeightForOrientation(boolean landscape) {
        boolean naturalIsLandscape = nativeWidth > nativeHeight;
        return (landscape == naturalIsLandscape) ? targetHeight : targetWidth;
    }

    public float getEffectiveScaleRatio() {
        return effectiveScaleRatio;
    }

    /**
     * Returns {@code true} when this plan adjusts only logical compositor/window dimensions
     * (e.g., {@code wm size}) rather than guaranteeing a true in-app GPU render resolution change.
     */
    public boolean isLogicalOnly() {
        return isLogicalOnly;
    }

    public boolean requiresConfirmationCountdown() {
        return requiresConfirmationCountdown;
    }

    public boolean isCurrentlyLandscape() {
        return currentlyLandscape;
    }

    public String getPlannedCommand() {
        return plannedCommand;
    }

    public String getWarningMessage() {
        return warningMessage;
    }

    @Override
    public String toString() {
        return "ResolutionPlan{"
                + "displayId=" + displayId
                + ", tier=" + selectedTier
                + ", native=" + nativeWidth + "x" + nativeHeight + "@" + nativeDpi + "dpi"
                + ", target=" + targetWidth + "x" + targetHeight + "@" + targetDpi + "dpi"
                + ", scale=" + effectiveScaleRatio
                + ", isLogicalOnly=" + isLogicalOnly
                + ", cmd='" + plannedCommand + '\''
                + '}';
    }
}
