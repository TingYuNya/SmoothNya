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
import com.hzlock.coloros.core.permission.SettingNamespace;
import com.hzlock.coloros.core.refresh.RefreshModeType;
import com.hzlock.coloros.core.refresh.RefreshRequest;
import com.hzlock.coloros.core.resolution.ResolutionRequest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Xiaomi / Redmi / POCO (MIUI & HyperOS 1/2/3) display adapter ({@link VerificationStatus#THEORETICAL}).
 *
 * <p>Fixes upstream {@code akihz}'s POCO omission by explicitly recognizing {@code poco},
 * {@code redmi}, and {@code xiaomi}. Routes HyperOS 1 & MIUI to
 * {@code Settings.Secure.user_refresh_rate} and HyperOS 2/3 to
 * {@code Settings.Secure.miui_refresh_rate} while ALWAYS snapshotting BOTH keys prior to mutation.
 */
public final class XiaomiVendorAdapter implements VendorAdapter {

    public static final String KEY_USER_REFRESH_RATE = "user_refresh_rate";
    public static final String KEY_MIUI_REFRESH_RATE = "miui_refresh_rate";

    private static final Set<VendorId> SUPPORTED_IDS = EnumSet.of(
            VendorId.XIAOMI_MIUI,
            VendorId.XIAOMI_HYPEROS,
            VendorId.REDMI,
            VendorId.POCO);

    private final VendorId vendorId;

    public XiaomiVendorAdapter(VendorId vendorId) {
        if (!SUPPORTED_IDS.contains(vendorId)) {
            throw new IllegalArgumentException("Unsupported Xiaomi VendorId: " + vendorId);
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

    /**
     * Resolves the verified primary {@code Settings.Secure} key for this Xiaomi/Redmi/POCO build:
     * HyperOS 2/3 -> {@code miui_refresh_rate}, HyperOS 1 / MIUI -> {@code user_refresh_rate}.
     */
    public static String resolvePrimarySecureKey(DeviceIdentity identity) {
        int hyperMajor = identity != null ? identity.detectHyperOsMajorVersion() : 0;
        return hyperMajor >= 2 ? KEY_MIUI_REFRESH_RATE : KEY_USER_REFRESH_RATE;
    }

    public static String resolveSecondarySecureKey(DeviceIdentity identity) {
        return KEY_MIUI_REFRESH_RATE.equals(resolvePrimarySecureKey(identity))
                ? KEY_USER_REFRESH_RATE
                : KEY_MIUI_REFRESH_RATE;
    }

    @Override
    public int matchScore(DeviceIdentity identity) {
        if (identity == null || identity.isHarmonyOsNextNative()) {
            return 0;
        }
        String mfr = identity.getManufacturer().toLowerCase(Locale.US);
        String brand = identity.getBrand().toLowerCase(Locale.US);
        String model = identity.getModel().toLowerCase(Locale.US);
        String fp = identity.getFingerprint().toLowerCase(Locale.US);
        String combined = mfr + " " + brand + " " + model + " " + fp;

        boolean isPoco = brand.contains("poco") || model.contains("poco") || fp.contains("poco");
        boolean isRedmi = !isPoco && (brand.contains("redmi") || model.contains("redmi"));
        boolean isXiaomiFamily = isPoco || isRedmi || mfr.contains("xiaomi") || brand.contains("xiaomi");

        int hyperMajor = identity.detectHyperOsMajorVersion();
        boolean hasHyperProp = hyperMajor >= 1 || identity.hasRomProperty(DeviceIdentity.PROP_HYPEROS_NAME);
        boolean hasMiuiProp = identity.hasRomProperty(DeviceIdentity.PROP_MIUI_NAME);

        if (!isXiaomiFamily && !hasHyperProp && !hasMiuiProp) {
            return 0;
        }

        int score = 0;
        switch (vendorId) {
            case POCO -> {
                if (!isPoco) {
                    return 0;
                }
                score += 60;
                if (hasHyperProp || hasMiuiProp) score += 30;
                if (mfr.contains("xiaomi")) score += 10;
            }
            case REDMI -> {
                if (!isRedmi) {
                    return 0;
                }
                score += 60;
                if (hasHyperProp || hasMiuiProp) score += 30;
                if (mfr.contains("xiaomi")) score += 10;
            }
            case XIAOMI_HYPEROS -> {
                if (!hasHyperProp) {
                    return 0;
                }
                if (isPoco || isRedmi) {
                    // Yield to dedicated POCO / REDMI adapters while keeping secondary relevance.
                    score += 40;
                } else {
                    score += 60;
                }
                if (mfr.contains("xiaomi") || brand.contains("xiaomi")) score += 35;
                if (combined.contains("hyper") || hyperMajor >= 1) score += 5;
            }
            case XIAOMI_MIUI -> {
                if (hasHyperProp) {
                    return 0;
                }
                if (isPoco || isRedmi) {
                    score += 35;
                } else if (mfr.contains("xiaomi") || brand.contains("xiaomi")) {
                    score += 55;
                }
                if (hasMiuiProp) score += 40;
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

        String primaryKey = resolvePrimarySecureKey(identity);
        String secondaryKey = resolveSecondarySecureKey(identity);

        List<ExecutionStrategy> strategies = new ArrayList<>();

        // 1. Primary HyperOS/MIUI key with mandatory dual-key snapshot (user_refresh_rate + miui_refresh_rate)
        strategies.add(buildHyperOsKeyStrategy(
                "xiaomi_secure_" + primaryKey,
                "Xiaomi/HyperOS Primary Key (secure/" + primaryKey + ")",
                primaryKey,
                16,
                request,
                backendManager));

        // 2. Secondary alternate key fallback (handles OTA key-routing transitions cleanly)
        strategies.add(buildHyperOsKeyStrategy(
                "xiaomi_secure_" + secondaryKey + "_fallback",
                "Xiaomi/HyperOS Alternate Key Fallback (secure/" + secondaryKey + ")",
                secondaryKey,
                28,
                request,
                backendManager));

        // 3. Per-app Android Game Mode FPS override on API 33+
        if (request.isPerApp() && identity.getSdkInt() >= 33) {
            strategies.add(VendorStrategyHelper.buildAndroidGameModeFpsStrategy(
                    "xiaomi_cmd_game_fps", identity, request, backendManager));
        }

        // 4. Verified AOSP ordered min/peak_refresh_rate fallback
        strategies.add(VendorStrategyHelper.buildAospOrderedMinPeakStrategy(
                "xiaomi_aosp_min_peak_ordered",
                request,
                backendManager,
                VerificationStatus.THEORETICAL,
                42));

        return Collections.unmodifiableList(strategies);
    }

    private ExecutionStrategy buildHyperOsKeyStrategy(
            String strategyId,
            String displayName,
            String targetKey,
            int costScore,
            RefreshRequest request,
            BackendManager backendManager) {
        String reqBackendWire = VendorStrategyHelper.resolveRequiredBackendWireKey(
                backendManager,
                BackendId.SECURE_SETTINGS,
                BackendCapability.WRITE_SECURE_SETTINGS);
        BackendId boundBackend = BackendId.fromWireKey(reqBackendWire);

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
                return costScore;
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
                // Dual-key snapshot invariant: ALWAYS capture BOTH user_refresh_rate and miui_refresh_rate
                String scope = context.getScope();
                String expectedVal = request.getModeType() == RefreshModeType.AUTO_SYSTEM
                        ? "0"
                        : VendorStrategyHelper.formatHzInt(request.getTargetHz());
                List<SnapshotTarget> targets = new ArrayList<>(2);
                targets.add(new SnapshotTarget(
                        scope,
                        "secure",
                        KEY_MIUI_REFRESH_RATE,
                        KEY_MIUI_REFRESH_RATE.equals(targetKey) ? expectedVal : null));
                targets.add(new SnapshotTarget(
                        scope,
                        "secure",
                        KEY_USER_REFRESH_RATE,
                        KEY_USER_REFRESH_RATE.equals(targetKey) ? expectedVal : null));
                return targets;
            }

            @Override
            public StrategyApplyResult apply(ExecutionContext context) {
                long start = System.nanoTime();
                Context androidCtx = VendorStrategyHelper.extractAndroidContext(context);
                String value = request.getModeType() == RefreshModeType.AUTO_SYSTEM
                        ? "0"
                        : VendorStrategyHelper.formatHzInt(request.getTargetHz());

                ExecResult res = VendorStrategyHelper.writeSettingViaBackend(
                        backendManager, boundBackend, androidCtx, SettingNamespace.SECURE, targetKey, value);
                long elapsed = VendorStrategyHelper.elapsedMs(start);
                if (!res.isOk()) {
                    return res.isTimedOut()
                            ? StrategyApplyResult.timedOut(strategyId, elapsed)
                            : StrategyApplyResult.failed(strategyId, res.getError(), elapsed);
                }
                return StrategyApplyResult.ok(
                        strategyId,
                        "secure/" + targetKey + "=" + value,
                        elapsed);
            }

            @Override
            public boolean rollback(ExecutionContext context) {
                return true;
            }
        };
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
                "THEORETICAL: derived from upstream open-source research (Adaptive-Hz / onehz), pending direct SmoothNya device verification.",
                "HyperOS 1 & MIUI use Settings.Secure user_refresh_rate; HyperOS 2/3 route to Settings.Secure miui_refresh_rate.",
                "Both user_refresh_rate and miui_refresh_rate are snapshotted prior to every mutation for clean rollback.",
                "HyperOS PowerKeeper / DisplayFeature may revert writes unless physical Display.Mode read-back is verified."));
    }
}
