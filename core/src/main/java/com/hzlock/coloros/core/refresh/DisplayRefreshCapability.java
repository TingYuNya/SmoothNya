package com.hzlock.coloros.core.refresh;

import android.view.Display;

import com.hzlock.coloros.core.engine.DeviceCapabilities;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable refresh-rate hardware capability descriptor for a single physical display.
 */
public final class DisplayRefreshCapability {

    private final int displayId;
    private final List<Float> supportedHzList;
    private final boolean supportsLtpo;
    private final boolean supportsVrr;
    private final boolean supportsArr;
    private final int activeModeId;
    private final float nominalHz;

    public DisplayRefreshCapability(
            int displayId,
            Collection<Float> supportedHzList,
            boolean supportsLtpo,
            boolean supportsVrr,
            boolean supportsArr,
            int activeModeId,
            float nominalHz) {
        this.displayId = displayId;
        List<Float> sorted = new ArrayList<>();
        if (supportedHzList != null) {
            Set<Integer> seenRounded = new LinkedHashSet<>();
            for (Float hz : supportedHzList) {
                if (hz != null && RefreshMetrics.isKnown(hz)) {
                    int rounded = Math.round(hz * 10f);
                    if (seenRounded.add(rounded)) {
                        sorted.add(hz);
                    }
                }
            }
        }
        Collections.sort(sorted);
        this.supportedHzList = Collections.unmodifiableList(sorted);
        this.supportsLtpo = supportsLtpo;
        this.supportsVrr = supportsVrr;
        this.supportsArr = supportsArr;
        this.activeModeId = activeModeId;
        this.nominalHz = RefreshMetrics.normalize(nominalHz);
    }

    public static DisplayRefreshCapability fromDisplayModes(
            int displayId,
            List<DeviceCapabilities.DisplayModeInfo> modes,
            int activeModeId,
            boolean supportsLtpo,
            boolean supportsVrr,
            boolean supportsArr) {
        List<Float> rates = new ArrayList<>();
        float activeHz = RefreshMetrics.UNKNOWN;
        if (modes != null) {
            for (DeviceCapabilities.DisplayModeInfo mode : modes) {
                if (mode != null && mode.getDisplayId() == displayId) {
                    rates.add(mode.getRefreshRateHz());
                    if (mode.getModeId() == activeModeId) {
                        activeHz = mode.getRefreshRateHz();
                    }
                }
            }
        }
        if (!RefreshMetrics.isKnown(activeHz) && !rates.isEmpty()) {
            activeHz = rates.get(0);
        }
        return new DisplayRefreshCapability(
                displayId, rates, supportsLtpo, supportsVrr, supportsArr, activeModeId, activeHz);
    }

    public static DisplayRefreshCapability fromAndroidDisplay(
            Display display,
            boolean supportsLtpo,
            boolean supportsVrr,
            boolean supportsArr) {
        if (display == null) {
            return new DisplayRefreshCapability(
                    0, Collections.emptyList(), supportsLtpo, supportsVrr, supportsArr, -1, RefreshMetrics.UNKNOWN);
        }
        List<Float> rates = new ArrayList<>();
        int activeId = -1;
        float activeHz = RefreshMetrics.UNKNOWN;
        try {
            Display.Mode[] supported = display.getSupportedModes();
            if (supported != null) {
                for (Display.Mode m : supported) {
                    if (m != null) {
                        rates.add(m.getRefreshRate());
                    }
                }
            }
            Display.Mode active = display.getMode();
            if (active != null) {
                activeId = active.getModeId();
                activeHz = active.getRefreshRate();
                rates.add(activeHz);
            }
        } catch (Throwable ignored) {
            // Safe degradation when framework display query fails.
        }
        return new DisplayRefreshCapability(
                display.getDisplayId(), rates, supportsLtpo, supportsVrr, supportsArr, activeId, activeHz);
    }

    public int getDisplayId() {
        return displayId;
    }

    public List<Float> getSupportedHzList() {
        return supportedHzList;
    }

    public boolean supportsLtpo() {
        return supportsLtpo;
    }

    public boolean supportsVrr() {
        return supportsVrr;
    }

    public boolean supportsArr() {
        return supportsArr;
    }

    public int getActiveModeId() {
        return activeModeId;
    }

    public float getNominalHz() {
        return nominalHz;
    }

    public float getMaxHz() {
        return supportedHzList.isEmpty() ? nominalHz : supportedHzList.get(supportedHzList.size() - 1);
    }

    public float getMinHz() {
        return supportedHzList.isEmpty() ? nominalHz : supportedHzList.get(0);
    }

    public boolean supportsHz(float targetHz, float toleranceHz) {
        if (!RefreshMetrics.isKnown(targetHz)) {
            return false;
        }
        if (supportedHzList.isEmpty()) {
            return !RefreshMetrics.isKnown(nominalHz)
                    || Math.abs(nominalHz - targetHz) <= Math.max(0.5f, toleranceHz);
        }
        float tol = Math.max(0.5f, toleranceHz);
        for (float hz : supportedHzList) {
            if (Math.abs(hz - targetHz) <= tol) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof DisplayRefreshCapability that)) return false;
        return displayId == that.displayId
                && supportsLtpo == that.supportsLtpo
                && supportsVrr == that.supportsVrr
                && supportsArr == that.supportsArr
                && activeModeId == that.activeModeId
                && Float.compare(that.nominalHz, nominalHz) == 0
                && Objects.equals(supportedHzList, that.supportedHzList);
    }

    @Override
    public int hashCode() {
        return Objects.hash(displayId, supportedHzList, supportsLtpo, supportsVrr, supportsArr, activeModeId, nominalHz);
    }

    @Override
    public String toString() {
        return "DisplayRefreshCapability{"
                + "displayId=" + displayId
                + ", supportedHzList=" + supportedHzList
                + ", ltpo=" + supportsLtpo
                + ", vrr=" + supportsVrr
                + ", arr=" + supportsArr
                + ", activeModeId=" + activeModeId
                + ", nominalHz=" + RefreshMetrics.formatHzOrUnknown(nominalHz)
                + '}';
    }
}
