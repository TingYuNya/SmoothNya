package com.hzlock.coloros.core.vendor;

import com.hzlock.coloros.core.engine.DeviceCapabilities;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.BackendReport;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-signal device and ROM identity snapshot used for capability-first vendor adapter matching.
 * Combines hardware build identity, verified OEM ROM properties, live read-only Binder service
 * presence/descriptors, and physical display modes.
 */
public final class DeviceIdentity {

    public static final String PROP_OPLUS_ROM = "ro.build.version.oplusrom";
    public static final String PROP_OPPO_ROM = "ro.build.version.opporom";
    public static final String PROP_OPLUS_REGION = "ro.vendor.oplus.regionmark";
    public static final String PROP_OXYGEN_VERSION = "ro.oxygen.version";
    public static final String PROP_REALME_UI = "ro.build.version.realmeui";
    public static final String PROP_HYPEROS_NAME = "ro.mi.os.version.name";
    public static final String PROP_HYPEROS_INCREMENTAL = "ro.mi.os.version.incremental";
    public static final String PROP_MIUI_NAME = "ro.miui.ui.version.name";
    public static final String PROP_EMUI_VERSION = "ro.build.version.emui";
    public static final String PROP_MAGIC_VERSION = "ro.build.version.magic";
    public static final String PROP_HARMONY_PLATFORM = "hw_sc.build.platform.version";
    public static final String PROP_HARMONY_NEXT = "ro.build.version.harmony.next";
    public static final String PROP_VIVO_OS_NAME = "ro.vivo.os.name";
    public static final String PROP_VIVO_OS_VERSION = "ro.vivo.os.version";
    public static final String PROP_ONEUI_VERSION = "ro.build.version.oneui";
    public static final String PROP_ZUI_VERSION = "ro.build.version.zui";
    public static final String PROP_LINEAGE_VERSION = "ro.lineage.version";
    public static final String PROP_NOTHING_VERSION = "ro.nothing.version";
    public static final String PROP_HIOS_VERSION = "ro.hios.version";
    public static final String PROP_XOS_VERSION = "ro.xos.version";

    private static final Pattern HYPEROS_WORD_PATTERN =
            Pattern.compile("(?:HYPER\\s*OS|HYPEROS)\\s*[_\\- ]?(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern HYPEROS_OS_PATTERN =
            Pattern.compile("(?:^|[^A-Z])OS\\s*[_\\- ]?(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_INT_PATTERN = Pattern.compile("(\\d+)");

    private final String manufacturer;
    private final String brand;
    private final String model;
    private final String device;
    private final String fingerprint;
    private final int sdkInt;
    private final Map<String, String> romProperties;
    private final Set<String> availableServices;
    private final Map<String, String> binderDescriptors;
    private final List<DeviceCapabilities.DisplayModeInfo> displayModes;
    private final boolean supportsLtpo;
    private final boolean supportsVrr;
    private final boolean supportsArr;

    private DeviceIdentity(Builder builder) {
        this.manufacturer = nonNull(builder.manufacturer, "Unknown");
        this.brand = nonNull(builder.brand, this.manufacturer);
        this.model = nonNull(builder.model, "Unknown");
        this.device = nonNull(builder.device, "Unknown");
        this.fingerprint = nonNull(builder.fingerprint, "");
        this.sdkInt = builder.sdkInt > 0 ? builder.sdkInt : 28;
        this.romProperties = Collections.unmodifiableMap(new LinkedHashMap<>(builder.romProperties));
        this.availableServices = Collections.unmodifiableSet(new LinkedHashSet<>(builder.availableServices));
        this.binderDescriptors = Collections.unmodifiableMap(new LinkedHashMap<>(builder.binderDescriptors));
        this.displayModes = Collections.unmodifiableList(new ArrayList<>(builder.displayModes));
        this.supportsLtpo = builder.supportsLtpo;
        this.supportsVrr = builder.supportsVrr;
        this.supportsArr = builder.supportsArr;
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

    public int getSdkInt() {
        return sdkInt;
    }

    public Map<String, String> getRomProperties() {
        return romProperties;
    }

    public String getRomProperty(String key) {
        if (key == null) {
            return "";
        }
        String value = romProperties.get(key);
        return value != null ? value.trim() : "";
    }

    public boolean hasRomProperty(String key) {
        return !getRomProperty(key).isEmpty();
    }

    public Set<String> getAvailableServices() {
        return availableServices;
    }

    public boolean hasService(String serviceName) {
        return serviceName != null && availableServices.contains(serviceName);
    }

    public Map<String, String> getBinderDescriptors() {
        return binderDescriptors;
    }

    public String getBinderDescriptor(String serviceName) {
        if (serviceName == null) {
            return null;
        }
        return binderDescriptors.get(serviceName);
    }

    public List<DeviceCapabilities.DisplayModeInfo> getDisplayModes() {
        return displayModes;
    }

    public boolean supportsLtpo() {
        return supportsLtpo || hasService("oplus_vrr_service");
    }

    public boolean supportsVrr() {
        if (supportsVrr || supportsArr) {
            return true;
        }
        Set<Integer> rates = new LinkedHashSet<>();
        for (DeviceCapabilities.DisplayModeInfo mode : displayModes) {
            rates.add(Math.round(mode.getRefreshRateHz()));
        }
        return rates.size() > 1;
    }

    public boolean supportsArr() {
        return supportsArr;
    }

    public boolean hasAnyOplusScreenModeService() {
        return hasService("oplusscreenmode") || hasService("opposcreenmode");
    }

    /**
     * Detects HarmonyOS NEXT (non-Android OS lacking AOSP runtime, Binder, SettingsProvider, and
     * DisplayManager). Explicitly distinguishes HarmonyOS NEXT from legacy APK-compatible
     * HarmonyOS 2/3/4 builds.
     */
    public boolean isHarmonyOsNextNative() {
        String nextProp = getRomProperty(PROP_HARMONY_NEXT);
        if (!nextProp.isEmpty()
                && !"0".equals(nextProp)
                && !"false".equalsIgnoreCase(nextProp)
                && !"none".equalsIgnoreCase(nextProp)) {
            return true;
        }
        String fpLower = fingerprint.toLowerCase(Locale.US);
        if (fpLower.contains("harmonyos next")
                || fpLower.contains("harmony_next")
                || fpLower.contains("harmonyos-next")
                || fpLower.contains("openharmony_next")) {
            return true;
        }
        String platform = getRomProperty(PROP_HARMONY_PLATFORM);
        if (!platform.isEmpty()) {
            String platLower = platform.toLowerCase(Locale.US);
            if (platLower.contains("next")) {
                return true;
            }
            int major = parseLeadingInt(platform);
            // HarmonyOS 5+ (NEXT) has no Android DisplayManager/WindowManager/SurfaceFlinger services.
            if (major >= 5 && !hasService("display") && !hasService("window") && !hasService("SurfaceFlinger")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Detects pre-merge OnePlus OxygenOS 11 (Android 11 / API <= 30) which predates the unified
     * Oplus display scheduling framework and lacks {@code oplusscreenmode}/{@code opposcreenmode}.
     */
    public boolean isPreMergeOxygenOs11() {
        String combined = (manufacturer + " " + brand).toLowerCase(Locale.US);
        if (!combined.contains("oneplus")) {
            return false;
        }
        if (hasAnyOplusScreenModeService()) {
            return false;
        }
        String oxygen = getRomProperty(PROP_OXYGEN_VERSION);
        int oxygenMajor = parseLeadingInt(oxygen);
        if (oxygenMajor > 0 && oxygenMajor <= 11) {
            return true;
        }
        return sdkInt <= 30 && !hasRomProperty(PROP_OPLUS_ROM) && !hasRomProperty(PROP_OPPO_ROM);
    }

    /**
     * Detects stripped entry-level realme UI Go / S / T / R Edition builds that omit Oplus
     * display scheduling services.
     */
    public boolean isRealmeUiStrippedLite() {
        String combined = (manufacturer + " " + brand).toLowerCase(Locale.US);
        if (!combined.contains("realme")) {
            return false;
        }
        String rui = getRomProperty(PROP_REALME_UI).toLowerCase(Locale.US);
        if (rui.contains(" go") || rui.startsWith("go")
                || rui.contains("s edition")
                || rui.contains("t edition")
                || rui.contains("r edition")
                || rui.contains("lite")) {
            return true;
        }
        return !hasAnyOplusScreenModeService()
                && !hasRomProperty(PROP_OPLUS_ROM)
                && !hasRomProperty(PROP_OPPO_ROM);
    }

    /**
     * Parses Xiaomi HyperOS major version (1, 2, 3, ...) from verified system properties
     * ({@code ro.mi.os.version.name}, {@code ro.mi.os.version.incremental}, {@code fingerprint}).
     * Returns {@code 0} when the device is not running HyperOS.
     */
    public int detectHyperOsMajorVersion() {
        String[] candidates = {
                getRomProperty(PROP_HYPEROS_NAME),
                getRomProperty(PROP_HYPEROS_INCREMENTAL),
                getRomProperty("ro.build.version.incremental"),
                fingerprint
        };
        for (String candidate : candidates) {
            if (candidate == null || candidate.isEmpty()) {
                continue;
            }
            Matcher wordMatcher = HYPEROS_WORD_PATTERN.matcher(candidate);
            if (wordMatcher.find()) {
                return safeParseInt(wordMatcher.group(1));
            }
            Matcher osMatcher = HYPEROS_OS_PATTERN.matcher(candidate);
            if (osMatcher.find()) {
                return safeParseInt(osMatcher.group(1));
            }
        }
        String explicitHyper = getRomProperty(PROP_HYPEROS_NAME);
        if (!explicitHyper.isEmpty()) {
            int leading = parseLeadingInt(explicitHyper);
            return leading > 0 ? leading : 1;
        }
        return 0;
    }

    /**
     * Parses ColorOS / OplusROM major version (e.g., 12..17) from {@code ro.build.version.oplusrom}
     * or {@code ro.build.version.opporom}. Returns {@code 0} if unavailable.
     */
    public int detectColorOsMajorVersion() {
        String raw = getRomProperty(PROP_OPLUS_ROM);
        if (raw.isEmpty()) {
            raw = getRomProperty(PROP_OPPO_ROM);
        }
        return parseLeadingInt(raw);
    }

    public List<Float> getSupportedRatesForDisplay(int displayId) {
        List<Float> result = new ArrayList<>();
        Set<Integer> seen = new LinkedHashSet<>();
        for (DeviceCapabilities.DisplayModeInfo mode : displayModes) {
            if (mode.getDisplayId() == displayId && mode.getRefreshRateHz() > 0f) {
                if (seen.add(Math.round(mode.getRefreshRateHz() * 10f))) {
                    result.add(mode.getRefreshRateHz());
                }
            }
        }
        Collections.sort(result);
        return Collections.unmodifiableList(result);
    }

    public float getMaxRefreshRateHz(int displayId) {
        float max = 0f;
        for (DeviceCapabilities.DisplayModeInfo mode : displayModes) {
            if (mode.getDisplayId() == displayId && mode.getRefreshRateHz() > max) {
                max = mode.getRefreshRateHz();
            }
        }
        return max;
    }

    /**
     * Converts this {@link DeviceIdentity} and ALREADY-connected {@link BackendManager} state into
     * an immutable {@link DeviceCapabilities} snapshot for {@link com.hzlock.coloros.core.engine.FallbackEngine}.
     * Never activates or silently escalates ungranted backends.
     */
    public DeviceCapabilities toDeviceCapabilities(
            BackendManager backendManager,
            String romFamily,
            String romVersion,
            Collection<String> grantedPermissions) {
        Set<String> grantedBackends = new LinkedHashSet<>();
        if (backendManager != null) {
            for (BackendReport report : backendManager.getReports()) {
                if (report != null && report.isOperational()) {
                    grantedBackends.add(report.getId().getWireKey());
                }
            }
        }
        DeviceCapabilities.Builder builder = DeviceCapabilities.builder()
                .manufacturer(manufacturer)
                .brand(brand)
                .model(model)
                .device(device)
                .fingerprint(fingerprint)
                .apiLevel(sdkInt)
                .romFamily(romFamily != null && !romFamily.isEmpty() ? romFamily : "aosp")
                .romVersion(romVersion != null ? romVersion : "")
                .firmwareVersion(fingerprint)
                .availableServices(availableServices)
                .serviceDescriptors(binderDescriptors)
                .displayModes(displayModes)
                .supportsLtpo(supportsLtpo())
                .supportsVrr(supportsVrr())
                .supportsArr(supportsArr())
                .grantedBackendIds(grantedBackends);
        if (grantedPermissions != null) {
            builder.grantedPermissions(grantedPermissions);
        }
        return builder.build();
    }

    private static int parseLeadingInt(String raw) {
        if (raw == null || raw.isEmpty()) {
            return 0;
        }
        Matcher m = LEADING_INT_PATTERN.matcher(raw);
        if (m.find()) {
            return safeParseInt(m.group(1));
        }
        return 0;
    }

    private static int safeParseInt(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String nonNull(String value, String fallback) {
        return (value == null || value.trim().isEmpty()) ? fallback : value.trim();
    }

    public static final class Builder {
        private String manufacturer = "Unknown";
        private String brand = "";
        private String model = "Unknown";
        private String device = "Unknown";
        private String fingerprint = "";
        private int sdkInt = 34;
        private final Map<String, String> romProperties = new LinkedHashMap<>();
        private final Set<String> availableServices = new LinkedHashSet<>();
        private final Map<String, String> binderDescriptors = new LinkedHashMap<>();
        private final List<DeviceCapabilities.DisplayModeInfo> displayModes = new ArrayList<>();
        private boolean supportsLtpo;
        private boolean supportsVrr;
        private boolean supportsArr;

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

        public Builder sdkInt(int sdkInt) {
            this.sdkInt = sdkInt;
            return this;
        }

        public Builder romProperty(String key, String value) {
            if (key != null && !key.trim().isEmpty() && value != null) {
                this.romProperties.put(key.trim(), value.trim());
            }
            return this;
        }

        public Builder romProperties(Map<String, String> props) {
            if (props != null) {
                for (Map.Entry<String, String> entry : props.entrySet()) {
                    romProperty(entry.getKey(), entry.getValue());
                }
            }
            return this;
        }

        public Builder addService(String serviceName, String descriptor) {
            if (serviceName != null && !serviceName.trim().isEmpty()) {
                String trimmed = serviceName.trim();
                this.availableServices.add(trimmed);
                if (descriptor != null && !descriptor.trim().isEmpty()) {
                    this.binderDescriptors.put(trimmed, descriptor.trim());
                }
            }
            return this;
        }

        public Builder availableServices(Collection<String> services) {
            if (services != null) {
                for (String s : services) {
                    if (s != null && !s.trim().isEmpty()) {
                        this.availableServices.add(s.trim());
                    }
                }
            }
            return this;
        }

        public Builder binderDescriptors(Map<String, String> descriptors) {
            if (descriptors != null) {
                for (Map.Entry<String, String> e : descriptors.entrySet()) {
                    addService(e.getKey(), e.getValue());
                }
            }
            return this;
        }

        public Builder addDisplayMode(DeviceCapabilities.DisplayModeInfo mode) {
            if (mode != null) {
                this.displayModes.add(mode);
            }
            return this;
        }

        public Builder displayModes(Collection<DeviceCapabilities.DisplayModeInfo> modes) {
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

        public DeviceIdentity build() {
            return new DeviceIdentity(this);
        }
    }
}
