package com.hzlock.coloros.core.vendor;

import com.hzlock.coloros.core.engine.ExecutionStrategy;
import com.hzlock.coloros.core.engine.VerificationStatus;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.refresh.RefreshRequest;
import com.hzlock.coloros.core.resolution.ResolutionRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Configurable, strictly honest AOSP-standards adapter powering the remaining 17 vendor/ROM
 * profiles:
 * {@code AOSP}, {@code GOOGLE_PIXEL}, {@code LINEAGE_OS}, {@code NOTHING_OS}, {@code MOTOROLA},
 * {@code SONY_XPERIA}, {@code ASUS_ZENUI}, {@code ASUS_ROG_UI}, {@code HONOR_MAGIC_OS},
 * {@code HUAWEI_EMUI}, {@code HARMONYOS_APK_LEGACY}, {@code NUBIA_MYOS}, {@code REDMAGIC_OS},
 * {@code LENOVO_ZUI}, {@code TECNO_HIOS}, {@code INFINIX_XOS}, and {@code GENERIC_ANDROID}.
 *
 * <p>Uses ONLY verified AOSP {@code DisplayModeDirector} safe write sequencing
 * ({@code min_refresh_rate=0.0 -> peak_refresh_rate -> min_refresh_rate}),
 * {@code match_content_frame_rate}, public SDK window/surface hints, and Android 13+
 * {@code cmd game set}. Contains ZERO fabricated OEM private Settings keys or unverified Binder
 * transaction IDs, and explicitly avoids writing {@code secure/refresh_rate_mode} (preventing
 * Lenovo ZUI Adaptive-Hz Issue #36).
 */
public final class AospGenericVendorAdapter implements VendorAdapter {

    private final VendorId vendorId;
    private final VerificationStatus verificationStatus;
    private final List<String> caveats;

    public AospGenericVendorAdapter(
            VendorId vendorId,
            VerificationStatus verificationStatus,
            List<String> additionalCaveats) {
        this.vendorId = Objects.requireNonNull(vendorId, "vendorId");
        this.verificationStatus = verificationStatus != null ? verificationStatus : VerificationStatus.UNTESTED;
        List<String> allCaveats = new ArrayList<>();
        allCaveats.add("Uses verified AOSP DisplayModeDirector safe write sequence (min=0.0 -> peak -> min) with zero fabricated OEM private keys.");
        allCaveats.add("AOSP DisplayModeDirector places min_refresh_rate at Priority 3 (below App Request 5-7, Low Power 18, and Thermal 20); MediaTek/PowerVR ROMs may silently ignore writes without Display.Mode verification.");
        if (vendorId == VendorId.LENOVO_ZUI) {
            allCaveats.add("Explicitly avoids writing secure/refresh_rate_mode on Lenovo ZUI (prevents Adaptive-Hz Issue #36 resetting Lenovo display mode to Intelligent).");
        }
        if (vendorId == VendorId.HARMONYOS_APK_LEGACY) {
            allCaveats.add("Supports legacy APK-compatible HarmonyOS 2/3/4 via AOSP paths only; HarmonyOS NEXT (non-Android) is explicitly rejected as UNSUPPORTED.");
        }
        if (additionalCaveats != null) {
            allCaveats.addAll(additionalCaveats);
        }
        this.caveats = Collections.unmodifiableList(allCaveats);
    }

    @Override
    public VendorId getVendorId() {
        return vendorId;
    }

    @Override
    public String getDisplayName() {
        return vendorId.getDisplayName();
    }

    @Override
    public boolean isExplicitlyUnsupported(DeviceIdentity identity) {
        return identity != null && identity.isHarmonyOsNextNative();
    }

    @Override
    public VerificationStatus getVerificationStatus() {
        return verificationStatus;
    }

    @Override
    public int matchScore(DeviceIdentity identity) {
        if (identity == null || identity.isHarmonyOsNextNative()) {
            return 0;
        }
        String mfr = identity.getManufacturer().toLowerCase(Locale.US);
        String brand = identity.getBrand().toLowerCase(Locale.US);
        String model = identity.getModel().toLowerCase(Locale.US);
        String device = identity.getDevice().toLowerCase(Locale.US);
        String fp = identity.getFingerprint().toLowerCase(Locale.US);
        String combined = mfr + " " + brand + " " + model + " " + device + " " + fp;

        return switch (vendorId) {
            case GOOGLE_PIXEL -> {
                int s = 0;
                if (mfr.contains("google") || brand.contains("google")) s += 60;
                if (model.contains("pixel") || fp.contains("google/")) s += 30;
                if (identity.hasService("display")) s += 10;
                yield Math.min(100, s);
            }
            case LINEAGE_OS -> {
                int s = 0;
                if (identity.hasRomProperty(DeviceIdentity.PROP_LINEAGE_VERSION)) s += 75;
                if (fp.contains("lineage")) s += 20;
                if (s > 0 && identity.hasService("display")) s += 5;
                yield Math.min(100, s);
            }
            case NOTHING_OS -> {
                int s = 0;
                if (identity.hasRomProperty(DeviceIdentity.PROP_NOTHING_VERSION)) s += 55;
                if (mfr.contains("nothing") || brand.contains("nothing") || brand.contains("cmf")) s += 40;
                if (s > 0 && identity.hasService("display")) s += 5;
                yield Math.min(100, s);
            }
            case MOTOROLA -> {
                int s = 0;
                if (mfr.contains("motorola") || brand.contains("motorola") || brand.contains("moto")) s += 80;
                if (s > 0 && identity.hasService("display")) s += 10;
                yield Math.min(100, s);
            }
            case LENOVO_ZUI -> {
                int s = 0;
                if (identity.hasRomProperty(DeviceIdentity.PROP_ZUI_VERSION)) s += 55;
                if (mfr.contains("lenovo") || brand.contains("lenovo")) s += 35;
                if (s > 0 && identity.hasService("display")) s += 10;
                yield Math.min(100, s);
            }
            case SONY_XPERIA -> {
                int s = 0;
                if (mfr.contains("sony") || brand.contains("sony")) s += 75;
                if (model.contains("xq-") || combined.contains("xperia")) s += 20;
                if (s > 0 && identity.hasService("display")) s += 5;
                yield Math.min(100, s);
            }
            case ASUS_ROG_UI -> {
                int s = 0;
                boolean isAsus = mfr.contains("asus") || brand.contains("asus");
                boolean isRog = combined.contains("rog") || model.contains("ai22") || model.contains("ai24");
                if (isAsus && isRog) {
                    s = 90 + (identity.hasService("display") ? 10 : 0);
                }
                yield Math.min(100, s);
            }
            case ASUS_ZENUI -> {
                int s = 0;
                boolean isAsus = mfr.contains("asus") || brand.contains("asus");
                boolean isRog = combined.contains("rog");
                if (isAsus && !isRog) {
                    s = 80 + (identity.hasService("display") ? 10 : 0);
                }
                yield Math.min(100, s);
            }
            case HONOR_MAGIC_OS -> {
                int s = 0;
                if (identity.hasRomProperty(DeviceIdentity.PROP_MAGIC_VERSION)) s += 55;
                if (mfr.contains("honor") || brand.contains("honor")) s += 40;
                if (s > 0 && identity.hasService("display")) s += 5;
                yield Math.min(100, s);
            }
            case HARMONYOS_APK_LEGACY -> {
                // Legacy APK-compatible HarmonyOS 2/3/4 (HarmonyOS NEXT already rejected above)
                int s = 0;
                if (identity.hasRomProperty(DeviceIdentity.PROP_HARMONY_PLATFORM)) s += 65;
                if (mfr.contains("huawei") || brand.contains("huawei")) s += 25;
                if (s > 0 && identity.hasService("display")) s += 10;
                yield s >= 65 ? Math.min(100, s) : 0;
            }
            case HUAWEI_EMUI -> {
                if (identity.hasRomProperty(DeviceIdentity.PROP_HARMONY_PLATFORM)) {
                    yield 0;
                }
                int s = 0;
                if (identity.hasRomProperty(DeviceIdentity.PROP_EMUI_VERSION)) s += 55;
                if (mfr.contains("huawei") || brand.contains("huawei")) s += 40;
                if (s > 0 && identity.hasService("display")) s += 5;
                yield Math.min(100, s);
            }
            case REDMAGIC_OS -> {
                int s = 0;
                boolean isRedMagic = combined.contains("redmagic") || model.startsWith("nx7") || model.startsWith("nx6");
                if (isRedMagic && (mfr.contains("nubia") || brand.contains("nubia") || brand.contains("redmagic"))) {
                    s = 90 + (identity.hasService("display") ? 10 : 0);
                }
                yield Math.min(100, s);
            }
            case NUBIA_MYOS -> {
                int s = 0;
                boolean isRedMagic = combined.contains("redmagic");
                if (!isRedMagic && (mfr.contains("nubia") || brand.contains("nubia") || mfr.contains("zte"))) {
                    s = 80 + (identity.hasService("display") ? 10 : 0);
                }
                yield Math.min(100, s);
            }
            case TECNO_HIOS -> {
                int s = 0;
                if (identity.hasRomProperty(DeviceIdentity.PROP_HIOS_VERSION)) s += 55;
                if (mfr.contains("tecno") || brand.contains("tecno")) s += 40;
                if (s > 0 && identity.hasService("display")) s += 5;
                yield Math.min(100, s);
            }
            case INFINIX_XOS -> {
                int s = 0;
                if (identity.hasRomProperty(DeviceIdentity.PROP_XOS_VERSION)) s += 55;
                if (mfr.contains("infinix") || brand.contains("infinix")) s += 40;
                if (s > 0 && identity.hasService("display")) s += 5;
                yield Math.min(100, s);
            }
            case AOSP -> {
                int s = 0;
                if (fp.contains("aosp") || mfr.contains("android") || brand.contains("android") || brand.contains("generic")) {
                    s += 45;
                }
                if (identity.hasService("display") && identity.getRomProperties().isEmpty()) {
                    s += 15;
                }
                yield Math.min(100, s);
            }
            case GENERIC_ANDROID -> 10; // Universal catch-all fallback for any non-NEXT Android device
            default -> 0;
        };
    }

    @Override
    public List<ExecutionStrategy> buildRefreshStrategies(
            DeviceIdentity identity,
            RefreshRequest request,
            BackendManager backendManager) {
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(request, "request");

        if (isExplicitlyUnsupported(identity)) {
            return Collections.emptyList();
        }

        String prefix = vendorId.name().toLowerCase(Locale.US);
        List<ExecutionStrategy> strategies = new ArrayList<>();

        // 1. Verified AOSP DisplayModeDirector ordered write sequence: min=0.0 -> peak -> min
        // Note: NEVER writes secure/refresh_rate_mode (avoids Lenovo ZUI bug & unverified OEM guesses).
        strategies.add(VendorStrategyHelper.buildAospOrderedMinPeakStrategy(
                prefix + "_aosp_min_peak_ordered",
                request,
                backendManager,
                verificationStatus,
                20));

        // 2. Per-app Android Game Mode FPS override on API 33+
        if (request.isPerApp() && identity.getSdkInt() >= 33) {
            strategies.add(VendorStrategyHelper.buildAndroidGameModeFpsStrategy(
                    prefix + "_cmd_game_fps",
                    identity,
                    request,
                    backendManager));
        }

        // 3. Zero-privilege public SDK window/surface frame-rate hint fallback
        strategies.add(VendorStrategyHelper.buildPublicSdkWindowHintStrategy(
                prefix + "_sdk_window_hint",
                request));

        return Collections.unmodifiableList(strategies);
    }

    @Override
    public List<ExecutionStrategy> buildResolutionStrategies(
            DeviceIdentity identity,
            ResolutionRequest request,
            BackendManager backendManager) {
        if (isExplicitlyUnsupported(identity)) {
            return Collections.emptyList();
        }
        return VendorStrategyHelper.buildStandardResolutionStrategies(vendorId, identity, request, backendManager);
    }

    @Override
    public List<String> getKnownCaveats() {
        return caveats;
    }
}
