package com.hzlock.coloros.core.display;

import android.view.Display;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Immutable physical and logical descriptor for a single Android display panel.
 */
public final class DisplayDescriptor {

    /**
     * Immutable description of a hardware {@link Display.Mode}.
     */
    public static final class ModeInfo {
        private final int modeId;
        private final int physicalWidth;
        private final int physicalHeight;
        private final float refreshRateHz;

        public ModeInfo(int modeId, int physicalWidth, int physicalHeight, float refreshRateHz) {
            this.modeId = modeId;
            this.physicalWidth = Math.max(0, physicalWidth);
            this.physicalHeight = Math.max(0, physicalHeight);
            this.refreshRateHz = (Float.isNaN(refreshRateHz) || Float.isInfinite(refreshRateHz) || refreshRateHz < 0f)
                    ? 0.0f
                    : refreshRateHz;
        }

        public int getModeId() {
            return modeId;
        }

        public int getPhysicalWidth() {
            return physicalWidth;
        }

        public int getPhysicalHeight() {
            return physicalHeight;
        }

        public float getRefreshRateHz() {
            return refreshRateHz;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ModeInfo that)) return false;
            return modeId == that.modeId
                    && physicalWidth == that.physicalWidth
                    && physicalHeight == that.physicalHeight
                    && Float.compare(that.refreshRateHz, refreshRateHz) == 0;
        }

        @Override
        public int hashCode() {
            return Objects.hash(modeId, physicalWidth, physicalHeight, refreshRateHz);
        }

        @Override
        public String toString() {
            return physicalWidth + "x" + physicalHeight
                    + "@" + String.format(Locale.US, "%.1fHz", refreshRateHz)
                    + "(mode=" + modeId + ")";
        }
    }

    private final int displayId;
    private final String uniqueId;
    private final String name;
    private final int physicalWidth;
    private final int physicalHeight;
    private final int logicalWidth;
    private final int logicalHeight;
    private final int rotation;
    private final boolean inMultiWindow;
    private final int activeModeId;
    private final float nominalHz;
    private final List<ModeInfo> supportedModes;
    private final FoldPosture foldPosture;
    private final boolean isInternal;

    private DisplayDescriptor(Builder builder) {
        this.displayId = builder.displayId;
        String trimmedUnique = builder.uniqueId != null ? builder.uniqueId.trim() : "";
        this.uniqueId = trimmedUnique.isEmpty() ? ("display-" + builder.displayId) : trimmedUnique;
        this.name = builder.name != null ? builder.name.trim() : ("Display " + builder.displayId);
        this.physicalWidth = Math.max(0, builder.physicalWidth);
        this.physicalHeight = Math.max(0, builder.physicalHeight);
        this.logicalWidth = builder.logicalWidth > 0 ? builder.logicalWidth : this.physicalWidth;
        this.logicalHeight = builder.logicalHeight > 0 ? builder.logicalHeight : this.physicalHeight;
        this.rotation = ((builder.rotation % 4) + 4) % 4;
        this.inMultiWindow = builder.inMultiWindow;
        this.activeModeId = builder.activeModeId;
        this.nominalHz = (Float.isNaN(builder.nominalHz) || Float.isInfinite(builder.nominalHz) || builder.nominalHz < 0f)
                ? 0.0f
                : builder.nominalHz;
        this.supportedModes = Collections.unmodifiableList(new ArrayList<>(builder.supportedModes));
        this.foldPosture = Objects.requireNonNull(builder.foldPosture, "foldPosture");
        this.isInternal = builder.isInternal;
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Safely probes a live Android {@link Display} into an immutable {@link DisplayDescriptor}.
     */
    public static DisplayDescriptor fromAndroidDisplay(
            Display display,
            FoldPosture foldPosture,
            boolean inMultiWindow) {
        Objects.requireNonNull(display, "display");
        int id = display.getDisplayId();
        boolean internal = detectInternalDisplay(display);
        FoldPosture resolvedPosture = foldPosture != null
                ? foldPosture
                : (internal ? FoldPosture.UNKNOWN : FoldPosture.EXTERNAL_MONITOR);

        String uniqueId = readUniqueIdSafe(display, id);
        String name = display.getName();
        int rotation = display.getRotation();

        int physW = 0;
        int physH = 0;
        int activeModeId = -1;
        float nominalHz = 0.0f;
        try {
            Display.Mode active = display.getMode();
            if (active != null) {
                activeModeId = active.getModeId();
                physW = active.getPhysicalWidth();
                physH = active.getPhysicalHeight();
                nominalHz = active.getRefreshRate();
            }
        } catch (Throwable ignored) {
            // Fall back to zeroed/unknown mode fields.
        }

        List<ModeInfo> modes = new ArrayList<>();
        try {
            Display.Mode[] rawModes = display.getSupportedModes();
            if (rawModes != null) {
                for (Display.Mode m : rawModes) {
                    if (m != null) {
                        modes.add(new ModeInfo(
                                m.getModeId(),
                                m.getPhysicalWidth(),
                                m.getPhysicalHeight(),
                                m.getRefreshRate()));
                    }
                }
            }
        } catch (Throwable ignored) {
            // Leave supportedModes empty if inaccessible.
        }

        return builder()
                .displayId(id)
                .uniqueId(uniqueId)
                .name(name)
                .physicalWidth(physW)
                .physicalHeight(physH)
                .logicalWidth(physW)
                .logicalHeight(physH)
                .rotation(rotation)
                .inMultiWindow(inMultiWindow)
                .activeModeId(activeModeId)
                .nominalHz(nominalHz)
                .supportedModes(modes)
                .foldPosture(resolvedPosture)
                .isInternal(internal)
                .build();
    }

    private static String readUniqueIdSafe(Display display, int displayId) {
        try {
            Method getUniqueId = Display.class.getMethod("getUniqueId");
            Object result = getUniqueId.invoke(display);
            if (result instanceof String s && !s.trim().isEmpty()) {
                return s.trim();
            }
        } catch (Throwable ignored) {
            // Hidden or absent on some API/OEM builds.
        }
        return "display-" + displayId;
    }

    private static boolean detectInternalDisplay(Display display) {
        if (display.getDisplayId() == Display.DEFAULT_DISPLAY) {
            return true;
        }
        try {
            Method getType = Display.class.getMethod("getType");
            Object val = getType.invoke(display);
            if (val instanceof Integer type) {
                return type == 1; // Display.TYPE_INTERNAL
            }
        } catch (Throwable ignored) {
            // Fall through to flags/name heuristics.
        }
        int flags = display.getFlags();
        if ((flags & (Display.FLAG_PRESENTATION | Display.FLAG_PRIVATE)) != 0) {
            return false;
        }
        String name = display.getName();
        if (name != null) {
            String low = name.toLowerCase(Locale.US);
            if (low.contains("hdmi") || low.contains("external") || low.contains("virtual")
                    || low.contains("cast") || low.contains("wireless") || low.contains("scrcpy")) {
                return false;
            }
            if (low.contains("built-in") || low.contains("internal")) {
                return true;
            }
        }
        return false;
    }

    public int getDisplayId() {
        return displayId;
    }

    public String getUniqueId() {
        return uniqueId;
    }

    public String getName() {
        return name;
    }

    public int getPhysicalWidth() {
        return physicalWidth;
    }

    public int getPhysicalHeight() {
        return physicalHeight;
    }

    public int getLogicalWidth() {
        return logicalWidth;
    }

    public int getLogicalHeight() {
        return logicalHeight;
    }

    public int getRotation() {
        return rotation;
    }

    public boolean isInMultiWindow() {
        return inMultiWindow;
    }

    public int getActiveModeId() {
        return activeModeId;
    }

    public float getNominalHz() {
        return nominalHz;
    }

    public List<ModeInfo> getSupportedModes() {
        return supportedModes;
    }

    public FoldPosture getFoldPosture() {
        return foldPosture;
    }

    public boolean isInternal() {
        return isInternal;
    }

    public DisplayProfileKey getProfileKey() {
        return new DisplayProfileKey(displayId, uniqueId, foldPosture);
    }

    public float getMaxSupportedHz() {
        float max = nominalHz;
        for (ModeInfo mode : supportedModes) {
            if (mode.getRefreshRateHz() > max) {
                max = mode.getRefreshRateHz();
            }
        }
        return max;
    }

    public boolean supportsRefreshRate(float targetHz, float toleranceHz) {
        if (targetHz <= 0.0f) {
            return true;
        }
        float tol = Math.max(0.1f, toleranceHz);
        if (!supportedModes.isEmpty()) {
            for (ModeInfo mode : supportedModes) {
                if (Math.abs(mode.getRefreshRateHz() - targetHz) <= tol) {
                    return true;
                }
            }
            return false;
        }
        return nominalHz > 0.0f && Math.abs(nominalHz - targetHz) <= tol;
    }

    public DisplayDescriptor withConfiguration(
            int newLogicalWidth,
            int newLogicalHeight,
            int newRotation,
            boolean newInMultiWindow) {
        return toBuilder()
                .logicalWidth(newLogicalWidth)
                .logicalHeight(newLogicalHeight)
                .rotation(newRotation)
                .inMultiWindow(newInMultiWindow)
                .build();
    }

    public DisplayDescriptor withPosture(FoldPosture newPosture) {
        return toBuilder()
                .foldPosture(Objects.requireNonNull(newPosture, "newPosture"))
                .build();
    }

    public DisplayDescriptor withActiveMode(int newActiveModeId, float newNominalHz) {
        return toBuilder()
                .activeModeId(newActiveModeId)
                .nominalHz(newNominalHz)
                .build();
    }

    public Builder toBuilder() {
        return builder()
                .displayId(displayId)
                .uniqueId(uniqueId)
                .name(name)
                .physicalWidth(physicalWidth)
                .physicalHeight(physicalHeight)
                .logicalWidth(logicalWidth)
                .logicalHeight(logicalHeight)
                .rotation(rotation)
                .inMultiWindow(inMultiWindow)
                .activeModeId(activeModeId)
                .nominalHz(nominalHz)
                .supportedModes(supportedModes)
                .foldPosture(foldPosture)
                .isInternal(isInternal);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DisplayDescriptor that)) return false;
        return displayId == that.displayId
                && physicalWidth == that.physicalWidth
                && physicalHeight == that.physicalHeight
                && logicalWidth == that.logicalWidth
                && logicalHeight == that.logicalHeight
                && rotation == that.rotation
                && inMultiWindow == that.inMultiWindow
                && activeModeId == that.activeModeId
                && Float.compare(that.nominalHz, nominalHz) == 0
                && isInternal == that.isInternal
                && uniqueId.equals(that.uniqueId)
                && name.equals(that.name)
                && supportedModes.equals(that.supportedModes)
                && foldPosture == that.foldPosture;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                displayId,
                uniqueId,
                name,
                physicalWidth,
                physicalHeight,
                logicalWidth,
                logicalHeight,
                rotation,
                inMultiWindow,
                activeModeId,
                nominalHz,
                supportedModes,
                foldPosture,
                isInternal);
    }

    @Override
    public String toString() {
        return "DisplayDescriptor{id=" + displayId
                + ", uniqueId='" + uniqueId + '\''
                + ", name='" + name + '\''
                + ", phys=" + physicalWidth + "x" + physicalHeight
                + ", logical=" + logicalWidth + "x" + logicalHeight
                + ", rot=" + rotation
                + ", multiWindow=" + inMultiWindow
                + ", modeId=" + activeModeId
                + ", hz=" + String.format(Locale.US, "%.1f", nominalHz)
                + ", posture=" + foldPosture
                + ", internal=" + isInternal
                + '}';
    }

    public static final class Builder {
        private int displayId = 0;
        private String uniqueId = "";
        private String name = "";
        private int physicalWidth = 0;
        private int physicalHeight = 0;
        private int logicalWidth = 0;
        private int logicalHeight = 0;
        private int rotation = 0;
        private boolean inMultiWindow = false;
        private int activeModeId = -1;
        private float nominalHz = 0.0f;
        private final List<ModeInfo> supportedModes = new ArrayList<>();
        private FoldPosture foldPosture = FoldPosture.UNKNOWN;
        private boolean isInternal = true;

        public Builder displayId(int displayId) {
            this.displayId = displayId;
            return this;
        }

        public Builder uniqueId(String uniqueId) {
            this.uniqueId = uniqueId;
            return this;
        }

        public Builder name(String name) {
            this.name = name;
            return this;
        }

        public Builder physicalWidth(int physicalWidth) {
            this.physicalWidth = physicalWidth;
            return this;
        }

        public Builder physicalHeight(int physicalHeight) {
            this.physicalHeight = physicalHeight;
            return this;
        }

        public Builder logicalWidth(int logicalWidth) {
            this.logicalWidth = logicalWidth;
            return this;
        }

        public Builder logicalHeight(int logicalHeight) {
            this.logicalHeight = logicalHeight;
            return this;
        }

        public Builder rotation(int rotation) {
            this.rotation = rotation;
            return this;
        }

        public Builder inMultiWindow(boolean inMultiWindow) {
            this.inMultiWindow = inMultiWindow;
            return this;
        }

        public Builder activeModeId(int activeModeId) {
            this.activeModeId = activeModeId;
            return this;
        }

        public Builder nominalHz(float nominalHz) {
            this.nominalHz = nominalHz;
            return this;
        }

        public Builder addSupportedMode(ModeInfo mode) {
            if (mode != null) {
                this.supportedModes.add(mode);
            }
            return this;
        }

        public Builder supportedModes(Collection<ModeInfo> modes) {
            this.supportedModes.clear();
            if (modes != null) {
                for (ModeInfo m : modes) {
                    if (m != null) {
                        this.supportedModes.add(m);
                    }
                }
            }
            return this;
        }

        public Builder foldPosture(FoldPosture foldPosture) {
            this.foldPosture = Objects.requireNonNull(foldPosture, "foldPosture");
            return this;
        }

        public Builder isInternal(boolean isInternal) {
            this.isInternal = isInternal;
            return this;
        }

        public DisplayDescriptor build() {
            return new DisplayDescriptor(this);
        }
    }
}
