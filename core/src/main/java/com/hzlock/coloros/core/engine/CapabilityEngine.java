package com.hzlock.coloros.core.engine;

import android.content.Context;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.IBinder;
import android.view.Display;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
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
 * Strictly read-only device capability prober.
 *
 * Probes Android build identity, ROM system properties, DisplayManager physical modes, VRR/ARR
 * ({@code Display.hasArrSupport()} on API 35+), GPU feature flags (Vulkan / OpenGL ES), and
 * allowlisted Binder service presence + {@link IBinder#getInterfaceDescriptor()} — NEVER sending
 * blind write Binder transactions during capability discovery.
 */
public final class CapabilityEngine {

    /**
     * Read-only allowlist of system Binder service names checked for presence and descriptor only.
     */
    public static final List<String> DEFAULT_READONLY_SERVICES = Collections.unmodifiableList(Arrays.asList(
            "oplusscreenmode",
            "opposcreenmode",
            "oplus_vrr_service",
            "display",
            "window",
            "SurfaceFlinger",
            "rms",
            "game"
    ));

    /**
     * Injectable read-only platform probe seam enabling deterministic unit testing without mocking
     * Android framework statics.
     */
    public interface SystemProbe {
        String manufacturer();

        String brand();

        String model();

        String device();

        String fingerprint();

        int apiLevel();

        String firmwareDisplay();

        String getSystemProperty(String key);

        List<DeviceCapabilities.DisplayModeInfo> queryDisplayModes();

        boolean queryArrSupport();

        boolean queryVrrSupport(List<DeviceCapabilities.DisplayModeInfo> modes);

        String queryVulkanVersion();

        String queryGlesVersion();

        /**
         * Strictly read-only service check: returns interface descriptor if the service exists and
         * exposes a descriptor, empty string if the service exists without a readable descriptor,
         * or {@code null} if the service is absent.
         */
        String probeServiceDescriptorReadOnly(String serviceName);
    }

    private final SystemProbe probe;
    private final List<String> serviceProbeAllowlist;

    public CapabilityEngine(Context context) {
        this(new AndroidSystemProbe(context.getApplicationContext()), DEFAULT_READONLY_SERVICES);
    }

    public CapabilityEngine(SystemProbe probe) {
        this(probe, DEFAULT_READONLY_SERVICES);
    }

    public CapabilityEngine(SystemProbe probe, List<String> serviceProbeAllowlist) {
        this.probe = Objects.requireNonNull(probe, "probe");
        this.serviceProbeAllowlist = serviceProbeAllowlist != null
                ? Collections.unmodifiableList(new ArrayList<>(serviceProbeAllowlist))
                : DEFAULT_READONLY_SERVICES;
    }

    public DeviceCapabilities probe(Collection<String> grantedBackendIds) {
        return probe(grantedBackendIds, Collections.emptySet());
    }

    public DeviceCapabilities probe(
            Collection<String> grantedBackendIds,
            Collection<String> grantedPermissions) {
        String manufacturer = safe(probe.manufacturer(), "Unknown");
        String brand = safe(probe.brand(), manufacturer);
        String model = safe(probe.model(), "Unknown");
        String device = safe(probe.device(), "Unknown");
        String fingerprint = safe(probe.fingerprint(), "");
        int apiLevel = probe.apiLevel();
        String firmware = safe(probe.firmwareDisplay(), "");

        RomIdentity romIdentity = detectRomIdentity(manufacturer, brand, firmware);

        Set<String> availableServices = new LinkedHashSet<>();
        Map<String, String> descriptors = new LinkedHashMap<>();
        for (String serviceName : serviceProbeAllowlist) {
            String descriptor = probe.probeServiceDescriptorReadOnly(serviceName);
            if (descriptor != null) {
                availableServices.add(serviceName);
                if (!descriptor.trim().isEmpty()) {
                    descriptors.put(serviceName, descriptor.trim());
                }
            }
        }

        List<DeviceCapabilities.DisplayModeInfo> modes = probe.queryDisplayModes();
        if (modes == null) {
            modes = Collections.emptyList();
        }

        boolean supportsArr = probe.queryArrSupport();
        boolean supportsVrr = supportsArr || probe.queryVrrSupport(modes);
        boolean supportsLtpo = detectLtpoReadOnly(availableServices, supportsArr, supportsVrr, modes);

        DeviceCapabilities.Builder builder = DeviceCapabilities.builder()
                .manufacturer(manufacturer)
                .brand(brand)
                .model(model)
                .device(device)
                .fingerprint(fingerprint)
                .apiLevel(apiLevel)
                .romFamily(romIdentity.family)
                .romVersion(romIdentity.version)
                .firmwareVersion(firmware)
                .availableServices(availableServices)
                .serviceDescriptors(descriptors)
                .displayModes(modes)
                .supportsLtpo(supportsLtpo)
                .supportsVrr(supportsVrr)
                .supportsArr(supportsArr)
                .vulkanVersion(safe(probe.queryVulkanVersion(), "N/A"))
                .glesVersion(safe(probe.queryGlesVersion(), "N/A"));

        if (grantedBackendIds != null) {
            builder.grantedBackendIds(grantedBackendIds);
        }
        if (grantedPermissions != null) {
            builder.grantedPermissions(grantedPermissions);
        }
        return builder.build();
    }

    private boolean detectLtpoReadOnly(
            Set<String> services,
            boolean supportsArr,
            boolean supportsVrr,
            List<DeviceCapabilities.DisplayModeInfo> modes) {
        if (services.contains("oplus_vrr_service") || supportsArr) {
            return true;
        }
        boolean hasLowFloor = false;
        boolean hasHighRate = false;
        for (DeviceCapabilities.DisplayModeInfo mode : modes) {
            float hz = mode.getRefreshRateHz();
            if (hz > 0f && hz <= 30.5f) {
                hasLowFloor = true;
            }
            if (hz >= 119.5f) {
                hasHighRate = true;
            }
        }
        return supportsVrr && hasLowFloor && hasHighRate;
    }

    private RomIdentity detectRomIdentity(String manufacturer, String brand, String firmware) {
        String harmonyApi = prop("hw_sc.build.os.apiversion");
        String harmonyVer = prop("ro.build.version.harmony");
        if (!harmonyApi.isEmpty() || !harmonyVer.isEmpty()) {
            String ver = !harmonyVer.isEmpty() ? harmonyVer : harmonyApi;
            return new RomIdentity("harmonyos", ver);
        }

        String realmeVer = firstNonEmpty(
                prop("ro.realme.ui.version"),
                prop("ro.build.version.realmeui"));
        if (!realmeVer.isEmpty()) {
            String lower = realmeVer.toLowerCase(Locale.US);
            if (lower.contains("go") || lower.contains("s edition")
                    || lower.contains("t edition") || lower.contains("r edition")) {
                return new RomIdentity("realmeui_lite", realmeVer);
            }
            return new RomIdentity("realmeui", realmeVer);
        }

        String oxygenVer = firstNonEmpty(
                prop("ro.oxygen.version"),
                prop("ro.rom.version"));
        if (!oxygenVer.isEmpty() && oxygenVer.toLowerCase(Locale.US).contains("oxygen")) {
            return new RomIdentity("oxygenos", oxygenVer);
        }

        String oplusVer = firstNonEmpty(
                prop("ro.build.version.oplusrom.display.version"),
                prop("ro.build.version.oplusrom"),
                prop("ro.build.version.opporom"));
        if (!oplusVer.isEmpty()) {
            String brandLower = brand.toLowerCase(Locale.US);
            if (brandLower.contains("realme")) {
                return new RomIdentity("realmeui", oplusVer);
            }
            if (brandLower.contains("oneplus") && !oxygenVer.isEmpty()) {
                return new RomIdentity("oxygenos", oxygenVer);
            }
            return new RomIdentity("coloros", oplusVer);
        }

        String hyperOs = prop("ro.mi.os.version.name");
        if (!hyperOs.isEmpty()) {
            return new RomIdentity("hyperos", hyperOs);
        }
        String miuiVer = prop("ro.miui.ui.version.name");
        if (!miuiVer.isEmpty()) {
            return new RomIdentity("miui", miuiVer);
        }

        String oneUi = prop("ro.build.version.oneui");
        if (!oneUi.isEmpty() || "samsung".equalsIgnoreCase(manufacturer)) {
            return new RomIdentity("oneui", oneUi);
        }

        String originOs = firstNonEmpty(
                prop("ro.vivo.os.version"),
                prop("ro.vivo.os.build.display.id"));
        if (!originOs.isEmpty()
                || "vivo".equalsIgnoreCase(manufacturer)
                || "iqoo".equalsIgnoreCase(brand)) {
            return new RomIdentity("originos", originOs);
        }

        if ("google".equalsIgnoreCase(manufacturer)) {
            return new RomIdentity("aosp_pixel", firmware);
        }

        return new RomIdentity("aosp", firmware);
    }

    private String prop(String key) {
        String val = probe.getSystemProperty(key);
        return val == null ? "" : val.trim();
    }

    private static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v.trim();
            }
        }
        return "";
    }

    private static String safe(String value, String fallback) {
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        return value.trim();
    }

    private static final class RomIdentity {
        final String family;
        final String version;

        RomIdentity(String family, String version) {
            this.family = family;
            this.version = version;
        }
    }

    /**
     * Production Android implementation using only read-only framework queries.
     */
    public static final class AndroidSystemProbe implements SystemProbe {
        private final Context context;

        public AndroidSystemProbe(Context context) {
            this.context = Objects.requireNonNull(context, "context");
        }

        @Override
        public String manufacturer() {
            return Build.MANUFACTURER;
        }

        @Override
        public String brand() {
            return Build.BRAND;
        }

        @Override
        public String model() {
            return Build.MODEL;
        }

        @Override
        public String device() {
            return Build.DEVICE;
        }

        @Override
        public String fingerprint() {
            return Build.FINGERPRINT;
        }

        @Override
        public int apiLevel() {
            return Build.VERSION.SDK_INT;
        }

        @Override
        public String firmwareDisplay() {
            return Build.DISPLAY;
        }

        @Override
        public String getSystemProperty(String key) {
            try {
                Class<?> sp = Class.forName("android.os.SystemProperties");
                Method get = sp.getMethod("get", String.class, String.class);
                Object result = get.invoke(null, key, "");
                return result instanceof String ? (String) result : "";
            } catch (Throwable ignored) {
                return "";
            }
        }

        @Override
        public List<DeviceCapabilities.DisplayModeInfo> queryDisplayModes() {
            DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (dm == null) {
                return Collections.emptyList();
            }
            Display[] displays = dm.getDisplays();
            if (displays == null || displays.length == 0) {
                return Collections.emptyList();
            }
            List<DeviceCapabilities.DisplayModeInfo> modes = new ArrayList<>();
            for (Display display : displays) {
                if (display == null) {
                    continue;
                }
                int flags = display.getFlags();
                // Skip virtual/presentation displays when probing panel capabilities
                if ((flags & Display.FLAG_PRESENTATION) != 0) {
                    continue;
                }
                Display.Mode[] supported = display.getSupportedModes();
                if (supported == null) {
                    continue;
                }
                for (Display.Mode m : supported) {
                    if (m != null) {
                        modes.add(new DeviceCapabilities.DisplayModeInfo(
                                display.getDisplayId(),
                                m.getModeId(),
                                m.getPhysicalWidth(),
                                m.getPhysicalHeight(),
                                m.getRefreshRate()));
                    }
                }
            }
            return Collections.unmodifiableList(modes);
        }

        @Override
        public boolean queryArrSupport() {
            if (Build.VERSION.SDK_INT < 35) {
                return false;
            }
            DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            if (dm == null) {
                return false;
            }
            Display primary = dm.getDisplay(Display.DEFAULT_DISPLAY);
            if (primary == null) {
                return false;
            }
            try {
                Method hasArrMethod = Display.class.getMethod("hasArrSupport");
                Object result = hasArrMethod.invoke(primary);
                return Boolean.TRUE.equals(result);
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Override
        public boolean queryVrrSupport(List<DeviceCapabilities.DisplayModeInfo> modes) {
            if (Build.VERSION.SDK_INT >= 31) {
                DisplayManager dm = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
                if (dm != null) {
                    Display primary = dm.getDisplay(Display.DEFAULT_DISPLAY);
                    if (primary != null) {
                        try {
                            Display.Mode active = primary.getMode();
                            if (active != null) {
                                float[] alts = active.getAlternativeRefreshRates();
                                if (alts != null && alts.length > 0) {
                                    return true;
                                }
                            }
                        } catch (Throwable ignored) {
                            // Fall through to mode count check
                        }
                    }
                }
            }
            Set<Integer> distinctRates = new LinkedHashSet<>();
            for (DeviceCapabilities.DisplayModeInfo mode : modes) {
                distinctRates.add(Math.round(mode.getRefreshRateHz()));
            }
            return distinctRates.size() > 1;
        }

        @Override
        public String queryVulkanVersion() {
            PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return "N/A";
            }
            FeatureInfo[] features = pm.getSystemAvailableFeatures();
            if (features == null) {
                return "N/A";
            }
            for (FeatureInfo info : features) {
                if (info != null && PackageManager.FEATURE_VULKAN_HARDWARE_VERSION.equals(info.name)) {
                    int version = info.version;
                    int major = (version >> 22) & 0x3FF;
                    int minor = (version >> 12) & 0x3FF;
                    int patch = version & 0xFFF;
                    return major + "." + minor + "." + patch;
                }
            }
            return "N/A";
        }

        @Override
        public String queryGlesVersion() {
            PackageManager pm = context.getPackageManager();
            if (pm == null) {
                return "N/A";
            }
            FeatureInfo[] features = pm.getSystemAvailableFeatures();
            if (features == null) {
                return "N/A";
            }
            for (FeatureInfo info : features) {
                if (info != null && info.name == null && info.reqGlEsVersion != FeatureInfo.GL_ES_VERSION_UNDEFINED) {
                    int major = (info.reqGlEsVersion & 0xffff0000) >> 16;
                    int minor = info.reqGlEsVersion & 0x0000ffff;
                    return major + "." + minor;
                }
            }
            return "N/A";
        }

        @Override
        public String probeServiceDescriptorReadOnly(String serviceName) {
            try {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                IBinder binder = null;
                try {
                    Method checkService = sm.getMethod("checkService", String.class);
                    binder = (IBinder) checkService.invoke(null, serviceName);
                } catch (Throwable ignored) {
                    // Fallback to getService if checkService is hidden/blocked
                }
                if (binder == null) {
                    Method getService = sm.getMethod("getService", String.class);
                    binder = (IBinder) getService.invoke(null, serviceName);
                }
                if (binder == null) {
                    return null;
                }
                String descriptor = binder.getInterfaceDescriptor();
                return descriptor != null ? descriptor : "";
            } catch (Throwable ignored) {
                return null;
            }
        }
    }
}
