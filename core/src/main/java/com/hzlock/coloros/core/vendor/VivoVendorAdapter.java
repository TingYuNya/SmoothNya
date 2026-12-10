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

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * vivo / iQOO (OriginOS & Funtouch OS) display adapter ({@link VerificationStatus#THEORETICAL}).
 *
 * <p>Uses verified mechanisms from {@code RESEARCH.md}:
 * <ul>
 *   <li>{@code system/vivo_screen_refresh_rate_mode} (plus optional {@code global} mirror when
 *       privileged backend supports global writes).</li>
 *   <li>Capability-gated {@code rms} Binder strategy ({@code tx=36} FixRate / {@code tx=24} release)
 *       emitted ONLY when {@code identity.hasService("rms")} is confirmed and a
 *       {@link BackendCapability#BINDER_SHELL_PROXY} backend ({@code SHIZUKU}) is granted — NEVER
 *       blindly transacting when {@code rms} is absent.</li>
 * </ul>
 */
public final class VivoVendorAdapter implements VendorAdapter {

    public static final String KEY_VIVO_REFRESH_RATE_MODE = "vivo_screen_refresh_rate_mode";
    public static final String SERVICE_RMS = "rms";
    public static final int VIVO_RMS_TX_SET_FIX_RATE = 36;
    public static final int VIVO_RMS_TX_RELEASE = 24;
    public static final long VIVO_RMS_MAGIC_HANDLE = 831204701L;

    private static final Set<VendorId> SUPPORTED_IDS = EnumSet.of(
            VendorId.VIVO_ORIGINOS,
            VendorId.VIVO_FUNTOUCH_OS,
            VendorId.IQOO);

    private final VendorId vendorId;

    public VivoVendorAdapter(VendorId vendorId) {
        if (!SUPPORTED_IDS.contains(vendorId)) {
            throw new IllegalArgumentException("Unsupported vivo VendorId: " + vendorId);
        }
        this.vendorId = Objects.requireNonNull(vendorId, "vendorId");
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
        return VerificationStatus.THEORETICAL;
    }

    @Override
    public int matchScore(DeviceIdentity identity) {
        if (identity == null || identity.isHarmonyOsNextNative()) {
            return 0;
        }
        String mfr = identity.getManufacturer().toLowerCase(Locale.US);
        String brand = identity.getBrand().toLowerCase(Locale.US);
        String model = identity.getModel().toLowerCase(Locale.US);
        String osName = identity.getRomProperty(DeviceIdentity.PROP_VIVO_OS_NAME).toLowerCase(Locale.US);
        boolean hasVivoVersion = identity.hasRomProperty(DeviceIdentity.PROP_VIVO_OS_VERSION);
        boolean hasRms = identity.hasService(SERVICE_RMS);

        boolean isIqoo = brand.contains("iqoo") || model.contains("iqoo");
        boolean isVivo = mfr.contains("vivo") || brand.contains("vivo");
        boolean isOriginOs = osName.contains("origin");
        boolean isFuntouch = osName.contains("funtouch");

        if (!isVivo && !isIqoo && osName.isEmpty() && !hasVivoVersion) {
            return 0;
        }

        int score = 0;
        switch (vendorId) {
            case IQOO -> {
                if (!isIqoo) {
                    return 0;
                }
                score += 60;
                if (isOriginOs || isFuntouch || hasVivoVersion) score += 25;
                if (hasRms) score += 15;
            }
            case VIVO_ORIGINOS -> {
                if (isIqoo || isFuntouch) {
                    return 0;
                }
                if (isVivo) score += 40;
                if (isOriginOs) {
                    score += 45;
                } else if (hasVivoVersion) {
                    score += 30;
                }
                if (hasRms) score += 15;
            }
            case VIVO_FUNTOUCH_OS -> {
                if (isIqoo || isOriginOs) {
                    return 0;
                }
                if (!isFuntouch) {
                    return 0;
                }
                if (isVivo) score += 40;
                score += 45;
                if (hasRms) score += 10;
            }
            default -> {
                return 0;
            }
        }
        return Math.max(0, Math.min(100, score));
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

        // 1. Verified vivo_screen_refresh_rate_mode Settings strategy (never writes Hz to secure/refresh_rate_mode)
        strategies.add(buildVivoSettingsStrategy(request, backendManager));

        // 2. Capability-gated OriginOS rms Binder strategy — ONLY emitted when rms service is present!
        if (identity.hasService(SERVICE_RMS)) {
            strategies.add(buildVivoRmsBinderStrategy(identity, request, backendManager));
        }

        // 3. Per-app Android Game Mode FPS override on API 33+
        if (request.isPerApp() && identity.getSdkInt() >= 33) {
            strategies.add(VendorStrategyHelper.buildAndroidGameModeFpsStrategy(
                    "vivo_cmd_game_fps", identity, request, backendManager));
        }

        // 4. Verified AOSP ordered min/peak_refresh_rate fallback
        strategies.add(VendorStrategyHelper.buildAospOrderedMinPeakStrategy(
                "vivo_aosp_min_peak_ordered",
                request,
                backendManager,
                VerificationStatus.THEORETICAL,
                42));

        return Collections.unmodifiableList(strategies);
    }

    private ExecutionStrategy buildVivoSettingsStrategy(
            RefreshRequest request,
            BackendManager backendManager) {
        String reqBackendWire = VendorStrategyHelper.resolveRequiredBackendWireKey(
                backendManager,
                BackendId.WRITE_SETTINGS,
                BackendCapability.WRITE_SYSTEM_SETTINGS);
        BackendId boundBackend = BackendId.fromWireKey(reqBackendWire);

        return new ExecutionStrategy() {
            @Override
            public String id() {
                return "vivo_settings_refresh_rate_mode";
            }

            @Override
            public String featureKey() {
                return VendorStrategyHelper.FEATURE_REFRESH;
            }

            @Override
            public String displayName() {
                return "vivo/iQOO vivo_screen_refresh_rate_mode";
            }

            @Override
            public String requiredBackendId() {
                return reqBackendWire;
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
                return 29;
            }

            @Override
            public int maxApi() {
                return 99;
            }

            @Override
            public VerificationStatus verificationStatus() {
                return VerificationStatus.THEORETICAL;
            }

            @Override
            public int estimatedCostScore() {
                return 18;
            }

            @Override
            public boolean supportsRollback() {
                return true;
            }

            @Override
            public StrategyRiskLevel riskLevel() {
                return StrategyRiskLevel.LOW;
            }

            @Override
            public List<SnapshotTarget> snapshotTargets(ExecutionContext context) {
                String scope = context.getScope();
                String expected = request.getModeType() == RefreshModeType.AUTO_SYSTEM
                        ? "1"
                        : VendorStrategyHelper.formatHzInt(request.getTargetHz());
                List<SnapshotTarget> targets = new ArrayList<>();
                targets.add(new SnapshotTarget(scope, "system", KEY_VIVO_REFRESH_RATE_MODE, expected));
                if (VendorStrategyHelper.selectGrantedBackend(
                        backendManager, BackendCapability.WRITE_GLOBAL_SETTINGS).isPresent()) {
                    targets.add(new SnapshotTarget(scope, "global", KEY_VIVO_REFRESH_RATE_MODE, expected));
                }
                return targets;
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                long start = System.nanoTime();
                Context androidCtx = VendorStrategyHelper.extractAndroidContext(context);
                String value = request.getModeType() == RefreshModeType.AUTO_SYSTEM
                        ? "1"
                        : VendorStrategyHelper.formatHzInt(request.getTargetHz());

                ExecResult sysRes = VendorStrategyHelper.writeSettingViaBackend(
                        backendManager, boundBackend, androidCtx, SettingNamespace.SYSTEM, KEY_VIVO_REFRESH_RATE_MODE, value);
                if (!sysRes.isOk()) {
                    return StrategyApplyResult.failed(
                            id(),
                            "Failed writing system/vivo_screen_refresh_rate_mode=" + value + ": " + sysRes.getError(),
                            VendorStrategyHelper.elapsedMs(start));
                }

                // Mirror to global if an already-granted backend supports global writes
                if (VendorStrategyHelper.selectGrantedBackend(
                        backendManager, BackendCapability.WRITE_GLOBAL_SETTINGS).isPresent()) {
                    VendorStrategyHelper.writeSettingViaBackend(
                            backendManager, boundBackend, androidCtx, SettingNamespace.GLOBAL, KEY_VIVO_REFRESH_RATE_MODE, value);
                }

                return StrategyApplyResult.ok(
                        id(),
                        "vivo_screen_refresh_rate_mode=" + value,
                        VendorStrategyHelper.elapsedMs(start));
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                return true;
            }
        };
    }

    /**
     * Capability-gated OriginOS {@code rms} Binder FixRate strategy ({@code tx=36} / {@code tx=24}).
     * Only built when {@code identity.hasService("rms")} is true, and requires {@code SHIZUKU}
     * {@link BackendCapability#BINDER_SHELL_PROXY}.
     */
    private ExecutionStrategy buildVivoRmsBinderStrategy(
            DeviceIdentity identity,
            RefreshRequest request,
            BackendManager backendManager) {
        String rmsDescriptor = identity.getBinderDescriptor(SERVICE_RMS);

        return new ExecutionStrategy() {
            @Override
            public String id() {
                return "vivo_rms_binder_fix_rate";
            }

            @Override
            public String featureKey() {
                return VendorStrategyHelper.FEATURE_REFRESH;
            }

            @Override
            public String displayName() {
                return "vivo/iQOO OriginOS rms Binder FixRate (tx=36/24, capability-gated)";
            }

            @Override
            public String requiredBackendId() {
                return BackendId.SHIZUKU.getWireKey();
            }

            @Override
            public String requiredServiceName() {
                return SERVICE_RMS;
            }

            @Override
            public String requiredDescriptor() {
                return (rmsDescriptor != null && !rmsDescriptor.isEmpty()) ? rmsDescriptor : null;
            }

            @Override
            public int minApi() {
                return 30;
            }

            @Override
            public int maxApi() {
                return 99;
            }

            @Override
            public VerificationStatus verificationStatus() {
                return VerificationStatus.THEORETICAL;
            }

            @Override
            public int estimatedCostScore() {
                return 26;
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
                String expected = request.getModeType() == RefreshModeType.AUTO_SYSTEM
                        ? "1"
                        : VendorStrategyHelper.formatHzInt(request.getTargetHz());
                return Collections.singletonList(
                        new SnapshotTarget(context.getScope(), "system", KEY_VIVO_REFRESH_RATE_MODE, expected));
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                long start = System.nanoTime();
                PermissionBackend shizuku = VendorStrategyHelper.resolveBackendForExecution(
                        backendManager, BackendId.SHIZUKU, BackendCapability.BINDER_SHELL_PROXY);
                if (shizuku == null) {
                    return StrategyApplyResult.failed(
                            id(),
                            "OriginOS rms Binder requires already-granted SHIZUKU BINDER_SHELL_PROXY",
                            VendorStrategyHelper.elapsedMs(start));
                }
                Context androidCtx = VendorStrategyHelper.extractAndroidContext(context);
                int targetHz = Math.round(request.getTargetHz());
                if (request.getModeType() == RefreshModeType.AUTO_SYSTEM) {
                    ExecResult release = shizuku.transactBinder(
                            SERVICE_RMS, rmsDescriptor, VIVO_RMS_TX_RELEASE, buildReleasePayload(), 3_000L);
                    long elapsed = VendorStrategyHelper.elapsedMs(start);
                    return release.isOk()
                            ? StrategyApplyResult.ok(id(), "vivo_rms:released", elapsed)
                            : StrategyApplyResult.failed(id(), release.getError(), elapsed);
                }

                // Per RESEARCH.md: write vivo_screen_refresh_rate_mode BEFORE rms tx=36 FixRate
                VendorStrategyHelper.writeSettingViaBackend(
                        backendManager, BackendId.SHIZUKU, androidCtx, SettingNamespace.SYSTEM,
                        KEY_VIVO_REFRESH_RATE_MODE, String.valueOf(targetHz));

                ExecResult txRes = shizuku.transactBinder(
                        SERVICE_RMS, rmsDescriptor, VIVO_RMS_TX_SET_FIX_RATE, buildFixRatePayload(targetHz), 3_000L);
                long elapsed = VendorStrategyHelper.elapsedMs(start);
                if (!txRes.isOk()) {
                    return txRes.isTimedOut()
                            ? StrategyApplyResult.timedOut(id(), elapsed)
                            : StrategyApplyResult.failed(id(), txRes.getError(), elapsed);
                }
                return StrategyApplyResult.exitCodeZeroOnly("vivo_rms_fix_rate:" + targetHz + "Hz", elapsed);
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                PermissionBackend shizuku = VendorStrategyHelper.resolveBackendForExecution(
                        backendManager, BackendId.SHIZUKU, BackendCapability.BINDER_SHELL_PROXY);
                if (shizuku == null) {
                    return false;
                }
                return shizuku.transactBinder(
                        SERVICE_RMS, rmsDescriptor, VIVO_RMS_TX_RELEASE, buildReleasePayload(), 3_000L).isOk();
            }
        };
    }

    static byte[] buildFixRatePayload(int targetHz) {
        byte[] tagBytes = ("FixRate:SmoothNya_Fixed" + targetHz).getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(8 + 4 + tagBytes.length + 14 * 4).order(ByteOrder.LITTLE_ENDIAN);
        buf.putLong(VIVO_RMS_MAGIC_HANDLE);
        buf.putInt(tagBytes.length);
        buf.put(tagBytes);
        int[] fields = {0, 0, targetHz, 0, 0, 0, 100, 0, 0, 0, 15, 0, 0, 0};
        for (int v : fields) {
            buf.putInt(v);
        }
        return buf.array();
    }

    static byte[] buildReleasePayload() {
        ByteBuffer buf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(0);
        buf.putLong(VIVO_RMS_MAGIC_HANDLE);
        return buf.array();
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
        return Collections.unmodifiableList(Arrays.asList(
                "THEORETICAL: derived from upstream open-source research (GameUpscaler), pending direct SmoothNya device verification.",
                "OriginOS rms Binder (tx=36 FixRate / tx=24 release) is strictly capability-gated behind rms service presence and requires ShizukuBinderWrapper (not plain Root shell).",
                "OriginOS GameCube may ignore AOSP cmd game set interventions on certain firmware builds."));
    }
}
