package com.hzlock.coloros.core.engine;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable snapshot of probed device hardware, OS/ROM identity, display capabilities,
 * read-only probed Binder services/descriptors, GPU API support, and already-granted backend IDs.
 */
public final class DeviceCapabilities {

    public static final class DisplayModeInfo {
        private final int displayId;
        private final int modeId;
        private final int width;
        private final int height;
        private final float refreshRateHz;

        public DisplayModeInfo(int displayId, int modeId, int width, int height, float refreshRateHz) {
            this.displayId = displayId;
            this.modeId = modeId;
            this.width = width;
            this.height = height;
            this.refreshRateHz = refreshRateHz;
        }

        public int getDisplayId() {
            return displayId;
        }

        public int getModeId() {
            return modeId;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public float getRefreshRateHz() {
            return refreshRateHz;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof DisplayModeInfo)) return false;
            DisplayModeInfo that = (DisplayModeInfo) o;
            return displayId == that.displayId
                    && modeId == that.modeId
                    && width == that.width
                    && height == that.height
                    && Float.compare(that.refreshRateHz, refreshRateHz) == 0;
        }

        @Override
        public int hashCode() {
            return Objects.hash(displayId, modeId, width, height, refreshRateHz);
        }

        @Override
        public String toString() {
            return width + "x" + height + "@" + String.format(Locale.US, "%.1fHz", refreshRateHz)
                    + "(id=" + modeId + ",d=" + displayId + ")";
        }
    }

    private final String manufacturer;
    private final String brand;
    private final String model;
    private final String device;
    private final String fingerprint;
    private final int apiLevel;
    private final String romFamily;
    private final String romVersion;
    private final String firmwareVersion;
    private final Set<String> availableServices;
    private final Map<String, String> serviceDescriptors;
    private final List<DisplayModeInfo> displayModes;
    private final boolean supportsLtpo;
    private final boolean supportsVrr;
    private final boolean supportsArr;
    private final String vulkanVersion;
    private final String glesVersion;
    private final Set<String> grantedBackendIds;
    private final Set<String> grantedPermissions;

    private DeviceCapabilities(Builder builder) {
        this.manufacturer = nonNull(builder.manufacturer, "Unknown");
        this.brand = nonNull(builder.brand, "Unknown");
        this.model = nonNull(builder.model, "Unknown");
        this.device = nonNull(builder.device, "Unknown");
        this.fingerprint = nonNull(builder.fingerprint, "");
        this.apiLevel = builder.apiLevel;
        this.romFamily = nonNull(builder.romFamily, "aosp");
        this.romVersion = nonNull(builder.romVersion, "");
        this.firmwareVersion = nonNull(builder.firmwareVersion, "");
        this.availableServices = Collections.unmodifiableSet(new LinkedHashSet<>(builder.availableServices));
        this.serviceDescriptors = Collections.unmodifiableMap(new LinkedHashMap<>(builder.serviceDescriptors));
        this.displayModes = Collections.unmodifiableList(new ArrayList<>(builder.displayModes));
        this.supportsLtpo = builder.supportsLtpo;
        this.supportsVrr = builder.supportsVrr;
        this.supportsArr = builder.supportsArr;
        this.vulkanVersion = nonNull(builder.vulkanVersion, "N/A");
        this.glesVersion = nonNull(builder.glesVersion, "N/A");
        this.grantedBackendIds = Collections.unmodifiableSet(new LinkedHashSet<>(builder.grantedBackendIds));
        this.grantedPermissions = Collections.unmodifiableSet(new LinkedHashSet<>(builder.grantedPermissions));
    }

    public static Builder builder() {
        return new Builder();
    }

    public String getManufacturer() {
        return manufacturer;
    }

    public String getBrand() {
        return brand;
    }

    public String getModel() {
        return model;
    }

    public String getDevice() {
        return device;
    }

    public String getFingerprint() {
        return fingerprint;
    }

    public int getApiLevel() {
        return apiLevel;
    }

    public String getRomFamily() {
        return romFamily;
    }

    public String getRomVersion() {
        return romVersion;
    }

    public String getFirmwareVersion() {
        return firmwareVersion;
    }

    public Set<String> getAvailableServices() {
        return availableServices;
    }

    public Map<String, String> getServiceDescriptors() {
        return serviceDescriptors;
    }

    public List<DisplayModeInfo> getDisplayModes() {
        return displayModes;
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

    public String getVulkanVersion() {
        return vulkanVersion;
    }

    public String getGlesVersion() {
        return glesVersion;
    }

    public Set<String> getGrantedBackendIds() {
        return grantedBackendIds;
    }

    public Set<String> getGrantedPermissions() {
        return grantedPermissions;
    }

    public boolean hasService(String serviceName) {
        return serviceName != null && availableServices.contains(serviceName);
    }

    public String getServiceDescriptor(String serviceName) {
        return serviceName != null ? serviceDescriptors.get(serviceName) : null;
    }

    public boolean hasBackend(String backendId) {
        return backendId != null && grantedBackendIds.contains(backendId);
    }

    public boolean hasPermission(String permission) {
        return permission == null || permission.trim().isEmpty() || grantedPermissions.contains(permission);
    }

    public float getMaxRefreshRateHz() {
        float max = 0f;
        for (DisplayModeInfo mode : displayModes) {
            if (mode.getRefreshRateHz() > max) {
                max = mode.getRefreshRateHz();
            }
        }
        return max;
    }

    private static String nonNull(String value, String fallback) {
        return value == null ? fallback : value;
    }

    public static final class Builder {
        private String manufacturer = "Unknown";
        private String brand = "Unknown";
        private String model = "Unknown";
        private String device = "Unknown";
        private String fingerprint = "";
        private int apiLevel = 28;
        private String romFamily = "aosp";
        private String romVersion = "";
        private String firmwareVersion = "";
        private final Set<String> availableServices = new LinkedHashSet<>();
        private final Map<String, String> serviceDescriptors = new LinkedHashMap<>();
        private final List<DisplayModeInfo> displayModes = new ArrayList<>();
        private boolean supportsLtpo;
        private boolean supportsVrr;
        private boolean supportsArr;
        private String vulkanVersion = "N/A";
        private String glesVersion = "N/A";
        private final Set<String> grantedBackendIds = new LinkedHashSet<>();
        private final Set<String> grantedPermissions = new LinkedHashSet<>();

        public Builder manufacturer(String manufacturer) {
            this.manufacturer = manufacturer;
            return this;
        }

        public Builder brand(String brand) {
            this.brand = brand;
            return this;
        }

        public Builder model(String model) {
            this.model = model;
            return this;
        }

        public Builder device(String device) {
            this.device = device;
            return this;
        }

        public Builder fingerprint(String fingerprint) {
            this.fingerprint = fingerprint;
            return this;
        }

        public Builder apiLevel(int apiLevel) {
            this.apiLevel = apiLevel;
            return this;
        }

        public Builder romFamily(String romFamily) {
            this.romFamily = romFamily;
            return this;
        }

        public Builder romVersion(String romVersion) {
            this.romVersion = romVersion;
            return this;
        }

        public Builder firmwareVersion(String firmwareVersion) {
            this.firmwareVersion = firmwareVersion;
            return this;
        }

        public Builder addService(String serviceName, String descriptor) {
            if (serviceName != null && !serviceName.trim().isEmpty()) {
                this.availableServices.add(serviceName.trim());
                if (descriptor != null && !descriptor.trim().isEmpty()) {
                    this.serviceDescriptors.put(serviceName.trim(), descriptor.trim());
                }
            }
            return this;
        }

        public Builder availableServices(Collection<String> services) {
            this.availableServices.clear();
            if (services != null) {
                this.availableServices.addAll(services);
            }
            return this;
        }

        public Builder serviceDescriptors(Map<String, String> descriptors) {
            this.serviceDescriptors.clear();
            if (descriptors != null) {
                this.serviceDescriptors.putAll(descriptors);
            }
            return this;
        }

        public Builder addDisplayMode(DisplayModeInfo mode) {
            if (mode != null) {
                this.displayModes.add(mode);
            }
            return this;
        }

        public Builder displayModes(Collection<DisplayModeInfo> modes) {
            this.displayModes.clear();
            if (modes != null) {
                this.displayModes.addAll(modes);
            }
            return this;
        }

        public Builder supportsLtpo(boolean supportsLtpo) {
            this.supportsLtpo = supportsLtpo;
            return this;
        }

        public Builder supportsVrr(boolean supportsVrr) {
            this.supportsVrr = supportsVrr;
            return this;
        }

        public Builder supportsArr(boolean supportsArr) {
            this.supportsArr = supportsArr;
            return this;
        }

        public Builder vulkanVersion(String vulkanVersion) {
            this.vulkanVersion = vulkanVersion;
            return this;
        }

        public Builder glesVersion(String glesVersion) {
            this.glesVersion = glesVersion;
            return this;
        }

        public Builder addGrantedBackendId(String backendId) {
            if (backendId != null && !backendId.trim().isEmpty()) {
                this.grantedBackendIds.add(backendId.trim());
            }
            return this;
        }

        public Builder grantedBackendIds(Collection<String> backendIds) {
            this.grantedBackendIds.clear();
            if (backendIds != null) {
                this.grantedBackendIds.addAll(backendIds);
            }
            return this;
        }

        public Builder addGrantedPermission(String permission) {
            if (permission != null && !permission.trim().isEmpty()) {
                this.grantedPermissions.add(permission.trim());
            }
            return this;
        }

        public Builder grantedPermissions(Collection<String> permissions) {
            this.grantedPermissions.clear();
            if (permissions != null) {
                this.grantedPermissions.addAll(permissions);
            }
            return this;
        }

        public DeviceCapabilities build() {
            return new DeviceCapabilities(this);
        }
    }
}
