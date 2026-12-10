package com.hzlock.coloros.core.vendor;

import android.content.Context;

import com.hzlock.coloros.core.engine.ExecutionContext;
import com.hzlock.coloros.core.engine.ExecutionStrategy;
import com.hzlock.coloros.core.engine.SnapshotTarget;
import com.hzlock.coloros.core.engine.StrategyApplyResult;
import com.hzlock.coloros.core.engine.StrategyRiskLevel;
import com.hzlock.coloros.core.engine.VerificationStatus;
import com.hzlock.coloros.core.permission.BackendCapability;
import com.hzlock.coloros.core.permission.BackendId;
import com.hzlock.coloros.core.permission.BackendManager;
import com.hzlock.coloros.core.permission.ExecResult;
import com.hzlock.coloros.core.permission.PermissionBackend;
import com.hzlock.coloros.core.permission.SettingNamespace;
import com.hzlock.coloros.core.refresh.RefreshModeType;
import com.hzlock.coloros.core.refresh.RefreshRequest;
import com.hzlock.coloros.core.resolution.ResolutionRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Oplus display framework adapter handling {@link VendorId#OPPO_COLOROS},
 * {@link VendorId#ONEPLUS_COLOROS}, {@link VendorId#ONEPLUS_OXYGENOS}, and
 * {@link VendorId#REALME_UI}.
 *
 * <p>Preserves all SmoothNya v1.4.4 Oplus Binder paths ({@code oplusscreenmode} /
 * {@code opposcreenmode}, Strong 140, NearFlash 150, FOD 130, Normal 70, MEMC 21, Legacy 11,
 * ADFR anti-1Hz, PWM ceiling detection) via {@link LegacyOplusHostBridge}, adds the empirically
 * documented ColorOS 16+ UID-2000 {@code system/peak_refresh_rate=1} strategy behind
 * {@code SHIZUKU}/{@code WIRELESS_ADB} + {@link com.hzlock.coloros.core.engine.VerificationEngine},
 * and explicitly rejects pre-merge OxygenOS 11 and stripped realme UI Go/S/T/R Edition builds from
 * Oplus Binder paths.
 */
public final class OplusVendorAdapter implements VendorAdapter {

    public static final String SERVICE_OPLUS_SCREENMODE = "oplusscreenmode";
    public static final String SERVICE_OPPO_LEGACY = "opposcreenmode";
    public static final String DESCRIPTOR_OPLUS = "com.oplus.screenmode.IOplusScreenMode";
    public static final String DESCRIPTOR_OPPO_LEGACY = "com.oppo.screenmode.IOppoScreenMode";

    private static final Set<VendorId> SUPPORTED_IDS = EnumSet.of(
            VendorId.OPPO_COLOROS,
            VendorId.ONEPLUS_COLOROS,
            VendorId.ONEPLUS_OXYGENOS,
            VendorId.REALME_UI);

    private final VendorId vendorId;
    private final LegacyOplusHostBridge legacyBridge;

    public OplusVendorAdapter(VendorId vendorId, LegacyOplusHostBridge legacyBridge) {
        if (!SUPPORTED_IDS.contains(vendorId)) {
            throw new IllegalArgumentException("Unsupported Oplus VendorId: " + vendorId);
        }
        this.vendorId = Objects.requireNonNull(vendorId, "vendorId");
        this.legacyBridge = legacyBridge != null ? legacyBridge : LegacyOplusHostBridge.UNAVAILABLE;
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
        return vendorId == VendorId.OPPO_COLOROS
                ? VerificationStatus.VERIFIED
                : VerificationStatus.THEORETICAL;
    }

    @Override
    public int matchScore(DeviceIdentity identity) {
        if (identity == null || identity.isHarmonyOsNextNative()) {
            return 0;
        }
        String mfr = identity.getManufacturer().toLowerCase(Locale.US);
        String brand = identity.getBrand().toLowerCase(Locale.US);
        String combined = mfr + " " + brand;
        String region = identity.getRomProperty(DeviceIdentity.PROP_OPLUS_REGION).toUpperCase(Locale.US);

        boolean hasOplusSvc = identity.hasService(SERVICE_OPLUS_SCREENMODE);
        boolean hasOppoSvc = identity.hasService(SERVICE_OPPO_LEGACY);
        boolean hasAnySvc = hasOplusSvc || hasOppoSvc;
        boolean hasOplusDesc = DESCRIPTOR_OPLUS.equals(identity.getBinderDescriptor(SERVICE_OPLUS_SCREENMODE))
                || DESCRIPTOR_OPLUS.equals(identity.getBinderDescriptor(SERVICE_OPPO_LEGACY))
                || DESCRIPTOR_OPPO_LEGACY.equals(identity.getBinderDescriptor(SERVICE_OPPO_LEGACY));
        boolean hasOplusRomProp = identity.hasRomProperty(DeviceIdentity.PROP_OPLUS_ROM)
                || identity.hasRomProperty(DeviceIdentity.PROP_OPPO_ROM);
        boolean hasOxygenProp = identity.hasRomProperty(DeviceIdentity.PROP_OXYGEN_VERSION);
        boolean hasRealmeProp = identity.hasRomProperty(DeviceIdentity.PROP_REALME_UI);

        boolean isOppo = combined.contains("oppo");
        boolean isOnePlus = combined.contains("oneplus");
        boolean isRealme = combined.contains("realme");

        int score = 0;
        switch (vendorId) {
            case OPPO_COLOROS -> {
                if (isOnePlus || isRealme) {
                    return 0;
                }
                if (hasAnySvc) score += 35;
                if (hasOplusDesc) score += 15;
                if (hasOplusRomProp) score += 25;
                if (isOppo) score += 25;
            }
            case ONEPLUS_COLOROS -> {
                if (!isOnePlus || hasOxygenProp) {
                    return 0;
                }
                // Non-CN OnePlus devices run OxygenOS unless explicitly lacking Oxygen prop and CN region
                if (!region.isEmpty() && !"CN".equals(region)) {
                    return 0;
                }
                if (identity.isPreMergeOxygenOs11()) {
                    return 0;
                }
                score += 30;
                if (hasAnySvc) score += 30;
                if (hasOplusDesc) score += 15;
                if (hasOplusRomProp) score += 25;
            }
            case ONEPLUS_OXYGENOS -> {
                if (!isOnePlus) {
                    return 0;
                }
                if (!hasOxygenProp && "CN".equals(region) && hasOplusRomProp) {
                    return 0;
                }
                score += 30;
                if (hasOxygenProp) {
                    score += 35;
                } else if (hasOplusRomProp && !region.isEmpty() && !"CN".equals(region)) {
                    score += 25;
                } else if (identity.isPreMergeOxygenOs11()) {
                    score += 25;
                }
                if (hasAnySvc) score += 25;
                if (hasOplusDesc) score += 10;
            }
            case REALME_UI -> {
                if (!isRealme && !hasRealmeProp) {
                    return 0;
                }
                if (isRealme) score += 35;
                if (hasRealmeProp) score += 30;
                if (hasAnySvc) score += 25;
                if (hasOplusDesc || hasOplusRomProp) score += 10;
            }
            default -> {
                return 0;
            }
        }
        return Math.max(0, Math.min(100, score));
    }

    /**
     * Returns {@code true} when Oplus Binder paths ({@code oplusscreenmode}/{@code opposcreenmode})
     * are allowed for this device identity. Explicitly rejects pre-merge OxygenOS 11 and stripped
     * realme UI Go/S/T/R Edition devices.
     */
    public boolean isOplusBinderPathAllowed(DeviceIdentity identity) {
        if (identity == null || identity.isHarmonyOsNextNative()) {
            return false;
        }
        if (identity.isPreMergeOxygenOs11() || identity.isRealmeUiStrippedLite()) {
            return false;
        }
        return identity.hasAnyOplusScreenModeService();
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

        List<ExecutionStrategy> strategies = new ArrayList<>();

        // 1. Preserved Oplus Binder paths (strictly gated against pre-merge OxygenOS 11 & realme UI Go/S/T/R)
        if (isOplusBinderPathAllowed(identity)) {
            String activeService = identity.hasService(SERVICE_OPLUS_SCREENMODE)
                    ? SERVICE_OPLUS_SCREENMODE
                    : SERVICE_OPPO_LEGACY;
            String probedDesc = identity.getBinderDescriptor(activeService);
            String requiredDescriptor = (probedDesc != null && !probedDesc.isEmpty())
                    ? probedDesc
                    : (SERVICE_OPLUS_SCREENMODE.equals(activeService) ? DESCRIPTOR_OPLUS : DESCRIPTOR_OPPO_LEGACY);
            boolean isLegacyService = SERVICE_OPPO_LEGACY.equals(activeService);

            VerificationStatus primaryStatus = vendorId == VendorId.OPPO_COLOROS
                    ? VerificationStatus.VERIFIED
                    : VerificationStatus.THEORETICAL;

            if (request.getModeType() == RefreshModeType.AUTO_SYSTEM) {
                strategies.add(buildOplusPathStrategy(
                        "oplus_auto_release",
                        "Oplus Binder Release to Auto",
                        LegacyOplusHostBridge.OplusPath.AUTO_RELEASE,
                        activeService,
                        requiredDescriptor,
                        28,
                        99,
                        primaryStatus,
                        5,
                        StrategyRiskLevel.LOW,
                        request));
            } else {
                // Strong 140 persistent & session token
                strategies.add(buildOplusPathStrategy(
                        "oplus_ps140_null",
                        "Oplus Strong 140 Persistent Lock",
                        LegacyOplusHostBridge.OplusPath.PS140_NULL,
                        activeService,
                        requiredDescriptor,
                        31,
                        99,
                        primaryStatus,
                        request.isStrongLock() ? 8 : 22,
                        StrategyRiskLevel.LOW,
                        request));

                strategies.add(buildOplusPathStrategy(
                        "oplus_ps140_token",
                        "Oplus Strong 140 Session Token Lock",
                        LegacyOplusHostBridge.OplusPath.PS140_TOKEN,
                        activeService,
                        requiredDescriptor,
                        31,
                        99,
                        primaryStatus,
                        request.isStrongLock() ? 12 : 25,
                        StrategyRiskLevel.LOW,
                        request));

                // NearFlash 150 (Android 14+ / API 34+)
                strategies.add(buildOplusPathStrategy(
                        "oplus_nearflash_150",
                        "Oplus NearFlash 150 High-Priority Lock",
                        LegacyOplusHostBridge.OplusPath.NEARFLASH_150,
                        activeService,
                        requiredDescriptor,
                        34,
                        99,
                        VerificationStatus.PARTIAL,
                        request.isStrongLock() ? 18 : 34,
                        StrategyRiskLevel.MEDIUM,
                        request));

                // Normal 70 persistent (guarded strictly by VerificationEngine.rejectUnverifiedOplusNorm70)
                strategies.add(buildOplusPathStrategy(
                        "oplus_norm70_null",
                        "Oplus Normal 70 Thermal-Friendly Lock",
                        LegacyOplusHostBridge.OplusPath.NORM70_NULL,
                        activeService,
                        requiredDescriptor,
                        28,
                        99,
                        primaryStatus,
                        request.isStrongLock() ? 24 : 10,
                        StrategyRiskLevel.LOW,
                        request));

                // MEMC tx 21 (Android 13+ / API 33+)
                strategies.add(buildOplusPathStrategy(
                        "oplus_memc_21",
                        "Oplus MEMC 70 Direct Rate Lock (tx 21)",
                        LegacyOplusHostBridge.OplusPath.MEMC_21,
                        activeService,
                        requiredDescriptor,
                        33,
                        99,
                        VerificationStatus.PARTIAL,
                        28,
                        StrategyRiskLevel.MEDIUM,
                        request));

                // FOD 130 keepHighRefreshRate (Android 13+ / API 33+)
                strategies.add(buildOplusPathStrategy(
                        "oplus_fod_130",
                        "Oplus FOD 130 High Refresh Lock",
                        LegacyOplusHostBridge.OplusPath.FOD_130,
                        activeService,
                        requiredDescriptor,
                        33,
                        99,
                        VerificationStatus.PARTIAL,
                        32,
                        StrategyRiskLevel.MEDIUM,
                        request));

                // Legacy ColorOS 11 tx 11 / opposcreenmode
                if (isLegacyService || identity.getSdkInt() <= 30) {
                    strategies.add(buildOplusPathStrategy(
                            "oplus_legacy_11",
                            "Oplus ColorOS 11 Legacy Lock (tx 11)",
                            LegacyOplusHostBridge.OplusPath.LEGACY_11,
                            activeService,
                            requiredDescriptor,
                            28,
                            31,
                            VerificationStatus.THEORETICAL,
                            16,
                            StrategyRiskLevel.LOW,
                            request));
                }
            }
        }

        // 2. ColorOS 16+ Experimental UID-2000 peak_refresh_rate=1 strategy behind SHIZUKU / WIRELESS_ADB
        int colorOsMajor = identity.detectColorOsMajorVersion();
        boolean eligibleColorOs16 = !identity.isPreMergeOxygenOs11()
                && !identity.isRealmeUiStrippedLite()
                && (colorOsMajor >= 16 || identity.getSdkInt() >= 35);
        if (eligibleColorOs16
                && request.getModeType() == RefreshModeType.FIXED
                && request.getTargetHz() >= 90f) {
            strategies.add(buildColorOs16PeakRateOneStrategy(request, backendManager));
        }

        // 3. Per-app Android Game Mode FPS override when per-app target is specified on API 33+
        if (request.isPerApp() && identity.getSdkInt() >= 33) {
            strategies.add(VendorStrategyHelper.buildAndroidGameModeFpsStrategy(
                    "oplus_cmd_game_fps", identity, request, backendManager));
        }

        // 4. Verified AOSP DisplayModeDirector ordered min=0 -> peak -> min fallback
        strategies.add(VendorStrategyHelper.buildAospOrderedMinPeakStrategy(
                "oplus_aosp_min_peak_ordered",
                request,
                backendManager,
                VerificationStatus.THEORETICAL,
                45));

        return Collections.unmodifiableList(strategies);
    }

    private ExecutionStrategy buildOplusPathStrategy(
            String strategyId,
            String displayName,
            LegacyOplusHostBridge.OplusPath path,
            String serviceName,
            String descriptor,
            int minApi,
            int maxApi,
            VerificationStatus status,
            int costScore,
            StrategyRiskLevel riskLevel,
            RefreshRequest request) {
        return new ExecutionStrategy() {
            @Override
            public String id() {
                return strategyId;
            }

            @Override
            public String featureKey() {
                return VendorStrategyHelper.FEATURE_REFRESH;
            }

            @Override
            public String displayName() {
                return displayName;
            }

            @Override
            public String requiredBackendId() {
                return BackendId.NORMAL_SDK.getWireKey();
            }

            @Override
            public String requiredServiceName() {
                return serviceName;
            }

            @Override
            public String requiredDescriptor() {
                return descriptor;
            }

            @Override
            public int minApi() {
                return minApi;
            }

            @Override
            public int maxApi() {
                return maxApi;
            }

            @Override
            public VerificationStatus verificationStatus() {
                return status;
            }

            @Override
            public int estimatedCostScore() {
                return costScore;
            }

            @Override
            public boolean supportsRollback() {
                return true;
            }

            @Override
            public StrategyRiskLevel riskLevel() {
                return riskLevel;
            }

            @Override
            public List<SnapshotTarget> snapshotTargets(ExecutionContext context) {
                if (request.isDisableAdfr() && legacyBridge.hasVrrService()) {
                    return Collections.singletonList(
                            new SnapshotTarget(context.getScope(), "secure", "settings_shutdown_adfr_oti", "3"));
                }
                return Collections.emptyList();
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                LegacyOplusHostBridge.BridgeOutcome outcome;
                if (path == LegacyOplusHostBridge.OplusPath.AUTO_RELEASE) {
                    outcome = legacyBridge.releaseAllOplusLocks(request.getDisplayId());
                } else {
                    outcome = legacyBridge.invokePath(
                            path,
                            request.getDisplayId(),
                            request.getTargetHz(),
                            request.isStrongLock(),
                            request.isDisableAdfr());
                }
                if (outcome == null || !outcome.isInvoked()) {
                    return StrategyApplyResult.failed(
                            path.getTag(),
                            outcome != null ? outcome.getDetail() : "null_oplus_bridge_outcome",
                            outcome != null ? outcome.getElapsedMs() : 0L);
                }
                String rawTag = outcome.getRawPathTag().isEmpty() ? path.getTag() : outcome.getRawPathTag();
                if (outcome.isExitCodeOnly()) {
                    return StrategyApplyResult.exitCodeZeroOnly(rawTag, outcome.getElapsedMs());
                }
                String detail = outcome.getDetail();
                if (path == LegacyOplusHostBridge.OplusPath.NORM70_NULL
                        && !rawTag.toLowerCase(Locale.US).contains("norm70_null")) {
                    rawTag = "norm70_null:ok";
                }
                return StrategyApplyResult.ok(rawTag, detail, outcome.getElapsedMs());
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                LegacyOplusHostBridge.BridgeOutcome rel = legacyBridge.releaseAllOplusLocks(request.getDisplayId());
                return rel != null && rel.isInvoked();
            }
        };
    }

    /**
     * Empirically documented ColorOS 16+ UID-2000 strategy ({@code settings put system
     * peak_refresh_rate 1}) strictly gated behind ALREADY-granted {@code SHIZUKU} or
     * {@code WIRELESS_ADB} and mandatory {@link com.hzlock.coloros.core.engine.VerificationEngine}
     * physical display read-back.
     */
    private ExecutionStrategy buildColorOs16PeakRateOneStrategy(
            RefreshRequest request,
            BackendManager backendManager) {
        BackendId selectedBackend = selectPrivilegedShellBackend(backendManager);
        String requiredBackendWire = selectedBackend.getWireKey();

        return new ExecutionStrategy() {
            @Override
            public String id() {
                return "oplus_coloros16_peak_refresh_rate_1";
            }

            @Override
            public String featureKey() {
                return VendorStrategyHelper.FEATURE_REFRESH;
            }

            @Override
            public String displayName() {
                return "ColorOS 16+ Experimental UID-2000 peak_refresh_rate=1";
            }

            @Override
            public String requiredBackendId() {
                return requiredBackendWire;
            }

            @Override
            public String requiredServiceName() {
                return null;
            }

            @Override
            public String requiredDescriptor() {
                return null;
            }

            @Override
            public int minApi() {
                return 35;
            }

            @Override
            public int maxApi() {
                return 99;
            }

            @Override
            public VerificationStatus verificationStatus() {
                return VerificationStatus.PARTIAL;
            }

            @Override
            public int estimatedCostScore() {
                return 38;
            }

            @Override
            public boolean supportsRollback() {
                return true;
            }

            @Override
            public StrategyRiskLevel riskLevel() {
                return StrategyRiskLevel.HIGH;
            }

            @Override
            public List<SnapshotTarget> snapshotTargets(ExecutionContext context) {
                return Collections.singletonList(
                        new SnapshotTarget(context.getScope(), "system", "peak_refresh_rate", "1"));
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                long start = System.nanoTime();
                Context androidCtx = VendorStrategyHelper.extractAndroidContext(context);
                PermissionBackend backend = resolveShellUid2000Backend(backendManager, selectedBackend);
                if (backend == null) {
                    return StrategyApplyResult.failed(
                            id(),
                            "Requires already-granted SHIZUKU or WIRELESS_ADB backend (UID 2000)",
                            VendorStrategyHelper.elapsedMs(start));
                }
                ExecResult res = backend.writeSetting(
                        androidCtx, SettingNamespace.SYSTEM, "peak_refresh_rate", "1");
                long elapsed = VendorStrategyHelper.elapsedMs(start);
                if (!res.isOk()) {
                    return res.isTimedOut()
                            ? StrategyApplyResult.timedOut(id(), elapsed)
                            : StrategyApplyResult.failed(id(), res.getError(), elapsed);
                }
                // Force independent Display.Mode Hz verification — exit 0 alone is never trusted.
                return StrategyApplyResult.exitCodeZeroOnly("coloros16_peak_refresh_rate_1", elapsed);
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                Context androidCtx = VendorStrategyHelper.extractAndroidContext(context);
                PermissionBackend backend = resolveShellUid2000Backend(backendManager, selectedBackend);
                if (backend == null) {
                    return false;
                }
                return backend.deleteSetting(androidCtx, SettingNamespace.SYSTEM, "peak_refresh_rate").isOk();
            }
        };
    }

    private static BackendId selectPrivilegedShellBackend(BackendManager backendManager) {
        if (backendManager != null) {
            List<PermissionBackend> candidates = backendManager.getActiveCandidatesFor(
                    BackendCapability.SHELL_EXEC,
                    BackendCapability.WRITE_SYSTEM_SETTINGS);
            for (PermissionBackend backend : candidates) {
                if (backend.getId() == BackendId.SHIZUKU || backend.getId() == BackendId.WIRELESS_ADB) {
                    return backend.getId();
                }
            }
        }
        return BackendId.SHIZUKU;
    }

    private static PermissionBackend resolveShellUid2000Backend(
            BackendManager backendManager,
            BackendId preferred) {
        if (backendManager == null) {
            return null;
        }
        PermissionBackend candidate = VendorStrategyHelper.resolveBackendForExecution(
                backendManager,
                preferred,
                BackendCapability.SHELL_EXEC,
                BackendCapability.WRITE_SYSTEM_SETTINGS);
        if (candidate != null
                && (candidate.getId() == BackendId.SHIZUKU || candidate.getId() == BackendId.WIRELESS_ADB)) {
            return candidate;
        }
        return null;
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
        List<String> caveats = new ArrayList<>();
        caveats.add("norm70_null:ok Binder return does NOT prove global lock without physical Display.Mode read-back.");
        caveats.add("Pre-merge OnePlus OxygenOS 11 and stripped realme UI Go/S/T/R Edition lack oplusscreenmode/opposcreenmode and are excluded from Oplus Binder paths.");
        caveats.add("Single-pulse DC dimming / PWM switch on ColorOS can cap 144Hz OLED panels to 120Hz.");
        caveats.add("ColorOS 16+ UID-2000 peak_refresh_rate=1 requires Shizuku or Wireless ADB, disables LTPO down-clocking, and resets on reboot.");
        if (vendorId != VendorId.OPPO_COLOROS) {
            caveats.add(vendorId.getDisplayName() + " Oplus framework path is THEORETICAL until real-device verified.");
        }
        return Collections.unmodifiableList(caveats);
    }
}
