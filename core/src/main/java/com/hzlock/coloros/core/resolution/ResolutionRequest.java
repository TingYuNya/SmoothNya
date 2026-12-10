package com.hzlock.coloros.core.resolution;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable resolution scaling request for either a specific application package or an individual
 * physical display (inner/outer/external).
 */
public final class ResolutionRequest {

    public static final int DEFAULT_DISPLAY_ID = 0;
    public static final float MIN_SCALE_RATIO = 0.50f;
    public static final float MAX_DOWNSCALE_RATIO = 1.00f;
    public static final float MAX_SUPERSAMPLE_RATIO = 1.50f;

    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$");

    private final int displayId;
    private final String packageName;
    private final float scaleRatio;
    private final int customWidth;
    private final int customHeight;
    private final int customDpi;
    private final boolean preserveAspectRatio;
    private final boolean allowGlobalWmFallback;
    private final boolean appIsGameCategory;
    private final String gameModeTarget;

    private ResolutionRequest(Builder builder) {
        if (builder.displayId < 0) {
            throw new IllegalArgumentException("displayId must be >= 0: " + builder.displayId);
        }
        String normalizedPkg = builder.packageName != null ? builder.packageName.trim() : null;
        if (normalizedPkg != null && normalizedPkg.isEmpty()) {
            normalizedPkg = null;
        }
        if (normalizedPkg != null && !PACKAGE_NAME_PATTERN.matcher(normalizedPkg).matches()) {
            throw new IllegalArgumentException("Invalid Android packageName: " + normalizedPkg);
        }
        if (Float.isNaN(builder.scaleRatio) || Float.isInfinite(builder.scaleRatio)
                || builder.scaleRatio < MIN_SCALE_RATIO || builder.scaleRatio > MAX_SUPERSAMPLE_RATIO) {
            throw new IllegalArgumentException(
                    "scaleRatio must be within [" + MIN_SCALE_RATIO + ", " + MAX_SUPERSAMPLE_RATIO
                            + "]: " + builder.scaleRatio);
        }
        this.displayId = builder.displayId;
        this.packageName = normalizedPkg;
        this.scaleRatio = builder.scaleRatio;
        this.customWidth = builder.customWidth;
        this.customHeight = builder.customHeight;
        this.customDpi = builder.customDpi;
        this.preserveAspectRatio = builder.preserveAspectRatio;
        this.allowGlobalWmFallback = builder.allowGlobalWmFallback;
        this.appIsGameCategory = builder.appIsGameCategory;
        this.gameModeTarget = normalizeGameMode(builder.gameModeTarget);
    }

    private static String normalizeGameMode(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "performance";
        }
        String lower = raw.trim().toLowerCase(Locale.US);
        return switch (lower) {
            case "battery", "3" -> "battery";
            case "custom", "4" -> "custom";
            case "standard", "1" -> "standard";
            default -> "performance";
        };
    }

    public static Builder builder() {
        return new Builder();
    }

    public int getDisplayId() {
        return displayId;
    }

    public String getPackageName() {
        return packageName;
    }

    public boolean isPerApp() {
        return packageName != null;
    }

    public float getScaleRatio() {
        return scaleRatio;
    }

    public int getCustomWidth() {
        return customWidth;
    }

    public int getCustomHeight() {
        return customHeight;
    }

    public int getCustomDpi() {
        return customDpi;
    }

    public boolean isPreserveAspectRatio() {
        return preserveAspectRatio;
    }

    public boolean isAllowGlobalWmFallback() {
        return allowGlobalWmFallback;
    }

    public boolean isAppIsGameCategory() {
        return appIsGameCategory;
    }

    public String getGameModeTarget() {
        return gameModeTarget;
    }

    public boolean hasExplicitDimensions() {
        return customWidth > 0 || customHeight > 0;
    }

    public String getDisplayScope() {
        return "resolution:display:" + displayId;
    }

    public String getAppScope() {
        return packageName != null
                ? ("resolution:app:" + packageName + ":display:" + displayId)
                : getDisplayScope();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ResolutionRequest that)) return false;
        return displayId == that.displayId
                && Float.compare(that.scaleRatio, scaleRatio) == 0
                && customWidth == that.customWidth
                && customHeight == that.customHeight
                && customDpi == that.customDpi
                && preserveAspectRatio == that.preserveAspectRatio
                && allowGlobalWmFallback == that.allowGlobalWmFallback
                && appIsGameCategory == that.appIsGameCategory
                && Objects.equals(packageName, that.packageName)
                && Objects.equals(gameModeTarget, that.gameModeTarget);
    }

    @Override
    public int hashCode() {
        return Objects.hash(displayId, packageName, scaleRatio, customWidth, customHeight, customDpi,
                preserveAspectRatio, allowGlobalWmFallback, appIsGameCategory, gameModeTarget);
    }

    public static final class Builder {
        private int displayId = DEFAULT_DISPLAY_ID;
        private String packageName;
        private float scaleRatio = 1.0f;
        private int customWidth = 0;
        private int customHeight = 0;
        private int customDpi = 0;
        private boolean preserveAspectRatio = true;
        private boolean allowGlobalWmFallback = false;
        private boolean appIsGameCategory = true;
        private String gameModeTarget = "performance";

        public Builder displayId(int displayId) {
            this.displayId = displayId;
            return this;
        }

        public Builder packageName(String packageName) {
            this.packageName = packageName;
            return this;
        }

        public Builder scaleRatio(float scaleRatio) {
            this.scaleRatio = scaleRatio;
            return this;
        }

        public Builder customWidth(int customWidth) {
            this.customWidth = customWidth;
            return this;
        }

        public Builder customHeight(int customHeight) {
            this.customHeight = customHeight;
            return this;
        }

        public Builder customDpi(int customDpi) {
            this.customDpi = customDpi;
            return this;
        }

        public Builder preserveAspectRatio(boolean preserveAspectRatio) {
            this.preserveAspectRatio = preserveAspectRatio;
            return this;
        }

        public Builder allowGlobalWmFallback(boolean allowGlobalWmFallback) {
            this.allowGlobalWmFallback = allowGlobalWmFallback;
            return this;
        }

        public Builder appIsGameCategory(boolean appIsGameCategory) {
            this.appIsGameCategory = appIsGameCategory;
            return this;
        }

        public Builder gameModeTarget(String gameModeTarget) {
            this.gameModeTarget = gameModeTarget;
            return this;
        }

        public ResolutionRequest build() {
            return new ResolutionRequest(this);
        }
    }
}
