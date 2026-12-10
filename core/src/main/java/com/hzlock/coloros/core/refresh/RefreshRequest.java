package com.hzlock.coloros.core.refresh;

import com.hzlock.coloros.core.recovery.SnapshotValue;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable refresh-rate change request supporting global display control, per-display isolation
 * (inner/outer/external screens), and per-app rules.
 */
public final class RefreshRequest {

    public static final int DEFAULT_DISPLAY_ID = 0;

    private static final Pattern PACKAGE_NAME_PATTERN =
            Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$");

    private final int displayId;
    private final String packageName;
    private final float targetHz;
    private final RefreshModeType modeType;
    private final boolean strongLock;
    private final boolean disableAdfr;

    private RefreshRequest(Builder builder) {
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
        RefreshModeType effectiveMode = builder.modeType != null ? builder.modeType : RefreshModeType.FIXED;
        float effectiveHz = builder.targetHz;
        if (effectiveMode == RefreshModeType.AUTO_SYSTEM) {
            effectiveHz = 0f;
        } else if (Float.isNaN(effectiveHz) || Float.isInfinite(effectiveHz) || effectiveHz <= 0f) {
            throw new IllegalArgumentException("targetHz must be positive for mode " + effectiveMode + ": " + effectiveHz);
        }

        this.displayId = builder.displayId;
        this.packageName = normalizedPkg;
        this.targetHz = effectiveHz;
        this.modeType = effectiveMode;
        this.strongLock = builder.strongLock;
        this.disableAdfr = builder.disableAdfr;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static RefreshRequest autoSystem(int displayId) {
        return builder()
                .displayId(displayId)
                .modeType(RefreshModeType.AUTO_SYSTEM)
                .targetHz(0f)
                .build();
    }

    public static RefreshRequest fixedGlobal(float targetHz, boolean strongLock) {
        return builder()
                .displayId(DEFAULT_DISPLAY_ID)
                .targetHz(targetHz)
                .modeType(RefreshModeType.FIXED)
                .strongLock(strongLock)
                .build();
    }

    public int getDisplayId() {
        return displayId;
    }

    /**
     * Target application package name for per-app overrides, or {@code null} for display-global control.
     */
    public String getPackageName() {
        return packageName;
    }

    public boolean isPerApp() {
        return packageName != null;
    }

    public float getTargetHz() {
        return targetHz;
    }

    public RefreshModeType getModeType() {
        return modeType;
    }

    public boolean isStrongLock() {
        return strongLock;
    }

    public boolean isDisableAdfr() {
        return disableAdfr;
    }

    /**
     * Canonical snapshot scope isolating per-app and secondary/external displays from the primary
     * global display scope.
     */
    public String getScope() {
        if (packageName != null) {
            return displayId == DEFAULT_DISPLAY_ID
                    ? ("app:" + packageName)
                    : ("app:" + packageName + ":display:" + displayId);
        }
        return displayId == DEFAULT_DISPLAY_ID
                ? SnapshotValue.SCOPE_GLOBAL
                : ("display:" + displayId);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof RefreshRequest that)) return false;
        return displayId == that.displayId
                && Float.compare(that.targetHz, targetHz) == 0
                && strongLock == that.strongLock
                && disableAdfr == that.disableAdfr
                && Objects.equals(packageName, that.packageName)
                && modeType == that.modeType;
    }

    @Override
    public int hashCode() {
        return Objects.hash(displayId, packageName, targetHz, modeType, strongLock, disableAdfr);
    }

    @Override
    public String toString() {
        return "RefreshRequest{"
                + "displayId=" + displayId
                + ", packageName=" + packageName
                + ", targetHz=" + targetHz
                + ", modeType=" + modeType
                + ", strongLock=" + strongLock
                + ", disableAdfr=" + disableAdfr
                + '}';
    }

    public static final class Builder {
        private int displayId = DEFAULT_DISPLAY_ID;
        private String packageName;
        private float targetHz = 120f;
        private RefreshModeType modeType = RefreshModeType.FIXED;
        private boolean strongLock;
        private boolean disableAdfr;

        public Builder displayId(int displayId) {
            this.displayId = displayId;
            return this;
        }

        public Builder packageName(String packageName) {
            this.packageName = packageName;
            return this;
        }

        public Builder targetHz(float targetHz) {
            this.targetHz = targetHz;
            return this;
        }

        public Builder modeType(RefreshModeType modeType) {
            this.modeType = modeType;
            return this;
        }

        public Builder strongLock(boolean strongLock) {
            this.strongLock = strongLock;
            return this;
        }

        public Builder disableAdfr(boolean disableAdfr) {
            this.disableAdfr = disableAdfr;
            return this;
        }

        public RefreshRequest build() {
            return new RefreshRequest(this);
        }
    }
}
